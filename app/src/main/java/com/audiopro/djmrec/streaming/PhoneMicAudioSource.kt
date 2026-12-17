package com.audiopro.djmrec.streaming

import android.content.Context
import android.media.AudioManager
import android.media.MediaRecorder
import com.pedro.encoder.Frame
import com.pedro.encoder.input.audio.GetMicrophoneData
import com.pedro.encoder.input.sources.audio.AudioSource
import com.pedro.encoder.input.sources.audio.MicrophoneSource
import kotlin.math.abs
import kotlin.math.log10

/**
 * The phone's own microphone, used when no mixer is connected so the camera still works.
 * Prefers the unprocessed source (no automatic gain, which pumps with loud music), then the
 * camcorder one. Reports the same PCM statistics as the mixer source.
 */
class PhoneMicAudioSource(
    context: Context,
    private val onPcmStats: (totalBytes: Long, peakDb: Float) -> Unit
) : AudioSource(), GetMicrophoneData {

    private val unprocessed = runCatching {
        (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
            .getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
    }.getOrDefault(false)
    private var mic = MicrophoneSource(
        if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.CAMCORDER
    )
    private var totalBytes = 0L
    private var intervalPeak = 0
    private var nextStatsAt = 0L

    override fun create(sampleRate: Int, isStereo: Boolean, echoCanceler: Boolean, noiseSuppressor: Boolean): Boolean {
        val ok = runCatching { mic.init(sampleRate, isStereo, echoCanceler, noiseSuppressor) }.getOrDefault(false)
        if (ok) return true
        // Some phones refuse stereo on the unprocessed source: fall back to the camcorder mic.
        mic = MicrophoneSource(MediaRecorder.AudioSource.CAMCORDER)
        return runCatching { mic.init(sampleRate, isStereo, echoCanceler, noiseSuppressor) }.getOrDefault(false)
    }

    override fun start(getMicrophoneData: GetMicrophoneData) {
        this.getMicrophoneData = getMicrophoneData
        totalBytes = 0L
        intervalPeak = 0
        nextStatsAt = android.os.SystemClock.elapsedRealtime() + 1_000L
        mic.start(this)
    }

    override fun inputPCMData(frame: Frame) {
        val buffer = frame.buffer
        var index = frame.offset
        val end = frame.offset + frame.size
        while (index + 1 < end) {
            val sample = ((buffer[index].toInt() and 0xFF) or (buffer[index + 1].toInt() shl 8)).toShort().toInt()
            intervalPeak = maxOf(intervalPeak, abs(sample).coerceAtMost(32_767))
            index += 2
        }
        totalBytes += frame.size
        val now = android.os.SystemClock.elapsedRealtime()
        if (now >= nextStatsAt) {
            val peakDb = if (intervalPeak == 0) -60f
                else (20.0 * log10(intervalPeak / 32767.0)).toFloat().coerceIn(-60f, 0f)
            onPcmStats(totalBytes, peakDb)
            intervalPeak = 0
            nextStatsAt = now + 1_000L
        }
        getMicrophoneData?.inputPCMData(frame)
    }

    override fun stop() {
        mic.stop()
        getMicrophoneData = null
    }

    override fun isRunning(): Boolean = mic.isRunning()

    override fun release() {
        stop()
        mic.release()
    }
}
