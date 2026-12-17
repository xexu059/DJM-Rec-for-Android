package com.audiopro.djmrec.editor

import android.content.Context
import android.net.Uri
import android.util.Log
import com.audiopro.djmrec.audio.RecordingFormat
import com.audiopro.djmrec.storage.LibraryRecording
import com.audiopro.djmrec.storage.RecordingOutputManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

/** Result of one decoding pass over a recording, reused for every edit of it. */
class EditorAnalysis internal constructor(
    val recording: LibraryRecording,
    val sampleRate: Int,
    /** Channels in the source; the editor always writes stereo. */
    val sourceChannels: Int,
    val bitsPerSample: Int,
    val totalFrames: Long,
    /** Peak level (0-1) of every 100 ms hop, for the overview waveform. */
    val hopPeaks: FloatArray,
    private val meter: LoudnessMeter,
    /** Tone and band levels, the input for automatic mastering. */
    val spectrum: SpectralProfile,
    /** Per 100 ms hop: true where the audio sat at full scale for 3+ samples in a row (clipping). */
    val hopClipped: BooleanArray = BooleanArray(hopPeaks.size),
    /** Per hop, peak of the lows (<200 Hz), mids and highs (>2.5 kHz): for coloured waveforms. */
    val hopLow: FloatArray = FloatArray(0),
    val hopMid: FloatArray = FloatArray(0),
    val hopHigh: FloatArray = FloatArray(0)
) {
    val durationMillis: Long get() = totalFrames * 1000 / sampleRate

    /** Places worth checking by ear: clipping, and dropouts (silence of 1 s or more mid-set). */
    val issues: List<SetIssue> by lazy { SetIssue.find(hopPeaks, hopClipped) }

    val samplePeak: Double get() = meter.samplePeak

    /** Integrated loudness of the kept range, or null if it is silent. */
    fun loudnessLufs(startMillis: Long, endMillis: Long): Double? =
        meter.integratedLufs(
            (startMillis / LoudnessMeter.HOP_MILLIS).toInt(),
            (endMillis / LoudnessMeter.HOP_MILLIS).toInt()
        )
}

sealed interface EditorState {
    data object Idle : EditorState
    data class Analyzing(val recording: LibraryRecording, val progress: Float) : EditorState
    data class Ready(val analysis: EditorAnalysis) : EditorState
    data class Exporting(val analysis: EditorAnalysis, val progress: Float) : EditorState
    data class Exported(val analysis: EditorAnalysis, val uri: Uri, val displayName: String) : EditorState
    data class Failed(val message: String, val analysis: EditorAnalysis?) : EditorState
}

/**
 * Post-set editor session: one analysis pass (waveform overview, loudness, exact length), then
 * an export that trims, fades, normalizes loudness and writes a new MP3/WAV/FLAC next to the
 * original, which is never modified. Work runs on a process scope, so leaving the screen does
 * not cancel an export.
 */
object SetEditor {
    private const val TAG = "SetEditor"
    private const val BLOCK_FRAMES = 4096
    private const val CLIP_LEVEL = 0.999

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow<EditorState>(EditorState.Idle)
    val state: StateFlow<EditorState> = _state.asStateFlow()
    private var job: Job? = null

    /** Set before opening the editor from "Masterizar": the editor starts on the Auto profile. */
    @Volatile
    var openInMastering = false

    fun open(context: Context, recording: LibraryRecording) {
        val appContext = context.applicationContext
        job?.cancel()
        _state.value = EditorState.Analyzing(recording, 0f)
        job = scope.launch {
            runCatching { analyze(appContext, recording) }
                .onSuccess { _state.value = EditorState.Ready(it) }
                .onFailure { error ->
                    if (error is CancellationException) return@onFailure
                    Log.e(TAG, "Analysis failed", error)
                    _state.value = EditorState.Failed("No se pudo leer este set: ${error.message ?: "archivo no compatible"}", null)
                }
        }
    }

    fun export(context: Context, analysis: EditorAnalysis, settings: EditSettings) {
        val appContext = context.applicationContext
        job?.cancel()
        _state.value = EditorState.Exporting(analysis, 0f)
        job = scope.launch {
            runCatching { render(appContext, analysis, settings) }
                .onSuccess { (uri, name) -> _state.value = EditorState.Exported(analysis, uri, name) }
                .onFailure { error ->
                    if (error is CancellationException) {
                        _state.value = EditorState.Ready(analysis)
                        return@onFailure
                    }
                    Log.e(TAG, "Export failed", error)
                    _state.value = EditorState.Failed("Falló la exportación: ${error.message ?: "error de escritura"}", analysis)
                }
        }
    }

    /** Back to editing after an export finished or failed. */
    fun backToEditing() {
        when (val current = _state.value) {
            is EditorState.Exported -> _state.value = EditorState.Ready(current.analysis)
            is EditorState.Failed -> _state.value = current.analysis?.let { EditorState.Ready(it) } ?: EditorState.Idle
            else -> Unit
        }
    }

    fun cancel() {
        job?.cancel()
    }

    fun close() {
        job?.cancel()
        job = null
        _state.value = EditorState.Idle
    }

    private suspend fun analyze(context: Context, recording: LibraryRecording): EditorAnalysis {
        PcmDecoders.open(context, recording.uri, recording.extension).use { decoder ->
            val rate = decoder.sampleRate
            val meter = LoudnessMeter(rate, 2)
            val spectral = SpectralAnalyzer(rate)
            val hopFrames = max(1, rate / 10)
            var hopPeaks = FloatArray(4096)
            var hops = 0
            var hopPeak = 0.0
            var framesInHop = 0
            var hopClipped = BooleanArray(4096)
            var clipRun = 0
            var clippedNow = false
            // Three bands from two one-pole splits (cheap, enough to colour a waveform).
            val lowCoef = 1.0 - kotlin.math.exp(-2.0 * Math.PI * 200.0 / rate)
            val highCoef = 1.0 - kotlin.math.exp(-2.0 * Math.PI * 2500.0 / rate)
            var low1 = 0.0
            var low2 = 0.0
            var smooth = 0.0
            var bandLow = FloatArray(4096)
            var bandMid = FloatArray(4096)
            var bandHigh = FloatArray(4096)
            var peakLow = 0.0
            var peakMid = 0.0
            var peakHigh = 0.0
            val expectedFrames = max(1L, recording.duration * rate / 1000)
            val source = DoubleArray(BLOCK_FRAMES * max(1, decoder.channels))
            val stereo = DoubleArray(BLOCK_FRAMES * 2)
            var total = 0L
            var lastProgress = 0f
            while (true) {
                coroutineContext.ensureActive()
                val frames = decoder.read(source, BLOCK_FRAMES)
                if (frames <= 0) break
                toStereo(source, decoder.channels, stereo, frames)
                meter.process(stereo, frames)
                spectral.process(stereo, frames)
                for (frame in 0 until frames) {
                    val level = max(abs(stereo[frame * 2]), abs(stereo[frame * 2 + 1]))
                    hopPeak = max(hopPeak, level)
                    val mono = (stereo[frame * 2] + stereo[frame * 2 + 1]) * 0.5
                    low1 += lowCoef * (mono - low1)
                    low2 += lowCoef * (low1 - low2)
                    smooth += highCoef * (mono - smooth)
                    val high = mono - smooth
                    val mid = mono - low2 - high
                    peakLow = max(peakLow, abs(low2))
                    peakMid = max(peakMid, abs(mid))
                    peakHigh = max(peakHigh, abs(high))
                    // Full scale for 3+ samples in a row is clipping, not a single loud peak.
                    if (level >= CLIP_LEVEL) { if (++clipRun >= 3) clippedNow = true } else clipRun = 0
                    if (++framesInHop == hopFrames) {
                        if (hops == hopPeaks.size) {
                            hopPeaks = hopPeaks.copyOf(hops * 2)
                            hopClipped = hopClipped.copyOf(hops * 2)
                            bandLow = bandLow.copyOf(hops * 2)
                            bandMid = bandMid.copyOf(hops * 2)
                            bandHigh = bandHigh.copyOf(hops * 2)
                        }
                        bandLow[hops] = peakLow.toFloat().coerceAtMost(1f)
                        bandMid[hops] = peakMid.toFloat().coerceAtMost(1f)
                        bandHigh[hops] = peakHigh.toFloat().coerceAtMost(1f)
                        peakLow = 0.0
                        peakMid = 0.0
                        peakHigh = 0.0
                        hopClipped[hops] = clippedNow
                        hopPeaks[hops++] = hopPeak.toFloat().coerceAtMost(1f)
                        hopPeak = 0.0
                        framesInHop = 0
                        clippedNow = false
                    }
                }
                total += frames
                val progress = (total.toFloat() / expectedFrames).coerceAtMost(0.99f)
                if (progress - lastProgress >= 0.01f) {
                    lastProgress = progress
                    _state.value = EditorState.Analyzing(recording, progress)
                }
            }
            if (total == 0L) throw java.io.IOException("el archivo no tiene audio")
            return EditorAnalysis(
                recording, rate, decoder.channels, decoder.bitsPerSample, total,
                hopPeaks.copyOf(hops), meter, spectral.result(), hopClipped.copyOf(hops),
                bandLow.copyOf(hops), bandMid.copyOf(hops), bandHigh.copyOf(hops)
            )
        }
    }

    private suspend fun render(context: Context, analysis: EditorAnalysis, settings: EditSettings): Pair<Uri, String> {
        val recording = analysis.recording
        val keptEnd = minOf(settings.trimEndMillis, analysis.durationMillis)
        val preset = settings.mastering
        val plan = preset?.let { Mastering.plan(analysis.spectrum, it, settings.masterTweaks) }
        // Mastering changes the loudness, so it is measured on the mastered sound (a first,
        // silent pass) and the gain then lands the export on the profile's target.
        val gainDb = if (plan != null) {
            EditMath.normalizationGainDb(masteredLoudness(context, analysis, settings, plan), plan.preset.targetLufs)
        } else {
            EditMath.normalizationGainDb(analysis.loudnessLufs(settings.trimStartMillis, keptEnd), settings.targetLufs)
        }
        val progressBase = if (plan != null) 0.5f else 0f
        val format = settings.format
        val name = editedName(recording.title, format, mastered = plan != null)
        val output = RecordingOutputManager.createNamed(context, name, format)
            ?: throw java.io.IOException("no se pudo crear $name en Music/DJMRec")
        val bits = if (analysis.bitsPerSample >= 24) 24 else 16
        val handle = NativeAudioFileWriter.open(output.descriptor.fd, format.nativeValue, analysis.sampleRate, 2, bits)
        runCatching { output.descriptor.close() } // the native writer holds its own duplicate
        if (handle == 0L) {
            RecordingOutputManager.abandon(context, output)
            throw java.io.IOException("no se pudo abrir el codificador ${format.name}")
        }
        var handleOpen = true
        try {
            val chain = plan?.let { MasteringChain(analysis.sampleRate, it) }
            val processor = EditProcessor(analysis.sampleRate, 2, settings, gainDb, analysis.totalFrames,
                chain?.let { c -> { buffer: DoubleArray, frames: Int -> c.process(buffer, frames) } })
            val ints = IntArray(BLOCK_FRAMES * 2)
            var writeFailed = false
            val emit: (DoubleArray, Int) -> Unit = { buffer, count ->
                if (!writeFailed) {
                    for (i in 0 until count * 2) ints[i] = toInt32(buffer[i])
                    if (!NativeAudioFileWriter.write(handle, ints, count)) writeFailed = true
                }
            }
            PcmDecoders.open(context, recording.uri, recording.extension).use { decoder ->
                val source = DoubleArray(BLOCK_FRAMES * max(1, decoder.channels))
                val stereo = DoubleArray(BLOCK_FRAMES * 2)
                var position = 0L
                var lastProgress = 0f
                val endFrame = processor.sourceEndFrame
                while (position < endFrame) {
                    coroutineContext.ensureActive()
                    val frames = decoder.read(source, BLOCK_FRAMES)
                    if (frames <= 0) break
                    toStereo(source, decoder.channels, stereo, frames)
                    processor.process(stereo, frames, emit)
                    if (writeFailed) throw java.io.IOException("falló la escritura en el almacenamiento")
                    position += frames
                    val progress = progressBase +
                        (1f - progressBase) * (position.toFloat() / max(1L, endFrame)).coerceAtMost(0.99f)
                    if (progress - lastProgress >= 0.01f) {
                        lastProgress = progress
                        _state.value = EditorState.Exporting(analysis, progress)
                    }
                }
            }
            processor.finish(emit)
            if (writeFailed) throw java.io.IOException("falló la escritura en el almacenamiento")
            handleOpen = false
            if (!NativeAudioFileWriter.close(handle)) throw java.io.IOException("no se pudo cerrar el archivo")
            val durationMillis = processor.outputFrames * 1000 / analysis.sampleRate
            if (!RecordingOutputManager.finalize(context, output, durationMillis)) {
                throw java.io.IOException("no se pudo publicar $name")
            }
            return output.uri to name
        } catch (error: Throwable) {
            if (handleOpen) runCatching { NativeAudioFileWriter.close(handle) }
            RecordingOutputManager.abandon(context, output)
            throw error
        }
    }

    /** Stereo view of any decoder layout: mono is doubled, extra channels are dropped. */
    private fun toStereo(source: DoubleArray, channels: Int, stereo: DoubleArray, frames: Int) {
        for (frame in 0 until frames) {
            val base = frame * channels
            val left = source[base]
            stereo[frame * 2] = left
            stereo[frame * 2 + 1] = if (channels > 1) source[base + 1] else left
        }
    }

    private fun toInt32(sample: Double): Int =
        (sample * 2147483648.0).roundToLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

    internal fun editedName(title: String, format: RecordingFormat, mastered: Boolean = false): String {
        val base = title.removeSuffix(" (edit)").removeSuffix(" (master)").take(90)
        return "$base (${if (mastered) "master" else "edit"}).${format.extension}"
    }

    /**
     * Integrated loudness of the kept range after the mastering chain (and the limiter, at unity
     * gain), measured in a pass that writes nothing. Reports the first half of the export progress.
     */
    private suspend fun masteredLoudness(
        context: Context,
        analysis: EditorAnalysis,
        settings: EditSettings,
        plan: MasterPlan
    ): Double? {
        val chain = MasteringChain(analysis.sampleRate, plan)
        val probe = EditProcessor(analysis.sampleRate, 2, settings.copy(fadeInMillis = 0, fadeOutMillis = 0),
            0.0, analysis.totalFrames) { buffer, frames -> chain.process(buffer, frames) }
        val meter = LoudnessMeter(analysis.sampleRate, 2)
        val measure: (DoubleArray, Int) -> Unit = { buffer, count -> meter.process(buffer, count) }
        val endFrame = probe.sourceEndFrame
        PcmDecoders.open(context, analysis.recording.uri, analysis.recording.extension).use { decoder ->
            val source = DoubleArray(BLOCK_FRAMES * max(1, decoder.channels))
            val stereo = DoubleArray(BLOCK_FRAMES * 2)
            var position = 0L
            var lastProgress = 0f
            while (position < endFrame) {
                coroutineContext.ensureActive()
                val frames = decoder.read(source, BLOCK_FRAMES)
                if (frames <= 0) break
                toStereo(source, decoder.channels, stereo, frames)
                probe.process(stereo, frames, measure)
                position += frames
                val progress = 0.5f * (position.toFloat() / max(1L, endFrame)).coerceAtMost(0.99f)
                if (progress - lastProgress >= 0.01f) {
                    lastProgress = progress
                    _state.value = EditorState.Exporting(analysis, progress)
                }
            }
        }
        probe.finish(measure)
        return meter.integratedLufs()
    }
}

/** Something in the set worth checking: where it starts and ends, and what it is. */
data class SetIssue(val kind: Kind, val startMillis: Long, val endMillis: Long) {
    enum class Kind(val label: String) { CLIPPING("Saturación"), DROPOUT("Corte") }

    companion object {
        private const val HOP_MILLIS = 100L
        private const val SILENCE = 0.001f // -60 dBFS
        private const val MIN_DROPOUT_HOPS = 10 // 1 s

        fun find(peaks: FloatArray, clipped: BooleanArray): List<SetIssue> {
            val found = mutableListOf<SetIssue>()
            var i = 0
            while (i < clipped.size) {
                if (!clipped[i]) { i++; continue }
                var j = i
                // Clipping a moment apart is the same passage.
                while (j + 1 < clipped.size && (clipped[j + 1] || (j + 2 < clipped.size && clipped[j + 2]))) j++
                found += SetIssue(Kind.CLIPPING, i * HOP_MILLIS, (j + 1) * HOP_MILLIS)
                i = j + 1
            }
            val firstSound = peaks.indexOfFirst { it >= SILENCE }
            val lastSound = peaks.indexOfLast { it >= SILENCE }
            if (firstSound >= 0) {
                i = firstSound
                while (i <= lastSound) {
                    if (peaks[i] >= SILENCE) { i++; continue }
                    var j = i
                    while (j + 1 <= lastSound && peaks[j + 1] < SILENCE) j++
                    if (j - i + 1 >= MIN_DROPOUT_HOPS) found += SetIssue(Kind.DROPOUT, i * HOP_MILLIS, (j + 1) * HOP_MILLIS)
                    i = j + 1
                }
            }
            return found.sortedBy { it.startMillis }
        }
    }
}
