package com.audiopro.djmrec.editor

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.max
import kotlin.math.min

/**
 * Plays the set through the mastering chain in real time, so the master can be heard before it
 * is exported. Original and master run side by side on the same audio: switching is instant and
 * lands on the same moment (a 20 ms crossfade, no click). The master's level is an estimate
 * from the analysis; the export measures it exactly.
 */
class MasterPreview(private val context: Context, private val analysis: EditorAnalysis) {
    /** True plays the master, false the original. Can change while playing. */
    @Volatile
    var mastered = true

    @Volatile
    private var plan: MasterPlan? = null
    @Volatile
    private var gainDb = 0.0
    /** Removed stretches are skipped while listening, as in the export. */
    @Volatile
    var cuts: List<EditCut> = emptyList()
    @Volatile
    private var running = false
    private var thread: Thread? = null

    private val _positionMillis = MutableStateFlow(0L)
    val positionMillis: StateFlow<Long> = _positionMillis.asStateFlow()
    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()

    /** New mastering setup; a playing preview picks it up on its next block. */
    fun configure(plan: MasterPlan?, gainDb: Double) {
        this.plan = plan
        this.gainDb = gainDb
    }

    fun play(fromMillis: Long, untilMillis: Long) {
        stop()
        running = true
        _playing.value = true
        _positionMillis.value = fromMillis
        thread = Thread({ run(fromMillis, untilMillis) }, "MasterPreview").apply { start() }
    }

    fun stop() {
        running = false
        thread?.let { runCatching { it.join(1_000) } }
        thread = null
        _playing.value = false
    }

    private fun run(fromMillis: Long, untilMillis: Long) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        var track: AudioTrack? = null
        try {
            PcmDecoders.open(context, analysis.recording.uri, analysis.recording.extension).use { decoder ->
                val rate = decoder.sampleRate
                val startFrame = decoder.skipFrames(fromMillis * rate / 1000)
                val endFrame = untilMillis * rate / 1000
                val minBuffer = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
                val output = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(AudioFormat.Builder()
                        .setSampleRate(rate)
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setBufferSizeInBytes(max(minBuffer, BLOCK * 2 * 4 * 4))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                track = output
                output.play()
                val source = DoubleArray(BLOCK * max(1, decoder.channels))
                val dry = DoubleArray(BLOCK * 2)
                val wet = DoubleArray(BLOCK * 2)
                val out = FloatArray(BLOCK * 2)
                var limiter = OfflineLimiter(rate, 2)
                // The original is delayed like the limiter delays the master, so they line up.
                var delay = DoubleArray(max(1, limiter.latencyFrames) * 2)
                var delayIndex = 0
                var activePlan: MasterPlan? = null
                var chain: MasteringChain? = null
                var mix = if (mastered && plan != null) 1.0 else 0.0
                val step = 1.0 / (0.02 * rate)
                var position = startFrame
                while (running && position < endFrame) {
                    val read = decoder.read(source, BLOCK)
                    if (read <= 0) break
                    toStereo(source, decoder.channels, dry, read)
                    // Drop frames inside removed stretches.
                    val activeCuts = cuts
                    var frames = read
                    if (activeCuts.isNotEmpty()) {
                        frames = 0
                        for (i in 0 until read) {
                            val millis = (position + i) * 1000 / rate
                            if (activeCuts.any { millis >= it.startMillis && millis < it.endMillis }) continue
                            dry[frames * 2] = dry[i * 2]
                            dry[frames * 2 + 1] = dry[i * 2 + 1]
                            frames++
                        }
                    }
                    if (frames == 0) {
                        position += read
                        _positionMillis.value = position * 1000 / rate
                        continue
                    }
                    val current = plan
                    if (current !== activePlan) {
                        activePlan = current
                        chain = current?.let { MasteringChain(rate, it) }
                        limiter = OfflineLimiter(rate, 2)
                        delay = DoubleArray(max(1, limiter.latencyFrames) * 2)
                        delayIndex = 0
                    }
                    System.arraycopy(dry, 0, wet, 0, frames * 2)
                    val activeChain = chain
                    if (activeChain != null) {
                        activeChain.process(wet, frames)
                        val gain = EditMath.dbToLinear(gainDb)
                        for (i in 0 until frames * 2) wet[i] *= gain
                        limiter.process(wet, frames)
                    }
                    val target = if (mastered && activeChain != null) 1.0 else 0.0
                    for (frame in 0 until frames) {
                        mix = if (mix < target) min(target, mix + step) else max(target, mix - step)
                        for (channel in 0 until 2) {
                            val i = frame * 2 + channel
                            // Without a chain there is no limiter delay: the original plays as is.
                            val original = if (activeChain == null) dry[i] else {
                                val delayed = delay[delayIndex + channel]
                                delay[delayIndex + channel] = dry[i]
                                delayed
                            }
                            out[i] = (wet[i] * mix + original * (1.0 - mix)).toFloat()
                        }
                        if (activeChain != null) delayIndex = (delayIndex + 2) % delay.size
                    }
                    output.write(out, 0, frames * 2, AudioTrack.WRITE_BLOCKING)
                    position += read
                    _positionMillis.value = position * 1000 / rate
                }
            }
        } catch (error: Throwable) {
            Log.w("MasterPreview", "Preview stopped", error)
        } finally {
            track?.let { runCatching { it.stop() }; runCatching { it.release() } }
            running = false
            _playing.value = false
        }
    }

    private fun toStereo(source: DoubleArray, channels: Int, stereo: DoubleArray, frames: Int) {
        when (channels) {
            1 -> for (frame in 0 until frames) {
                stereo[frame * 2] = source[frame]
                stereo[frame * 2 + 1] = source[frame]
            }
            2 -> System.arraycopy(source, 0, stereo, 0, frames * 2)
            else -> for (frame in 0 until frames) {
                stereo[frame * 2] = source[frame * channels]
                stereo[frame * 2 + 1] = source[frame * channels + 1]
            }
        }
    }

    private companion object {
        const val BLOCK = 2048
    }
}
