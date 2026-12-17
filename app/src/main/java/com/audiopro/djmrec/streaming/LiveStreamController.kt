package com.audiopro.djmrec.streaming

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.media.MediaCodec
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceView
import com.pedro.common.ConnectChecker
import com.pedro.common.VideoCodec
import com.pedro.encoder.CodecErrorCallback
import com.pedro.encoder.input.sources.video.Camera2Source
import com.pedro.encoder.input.sources.video.VideoSource
import com.pedro.encoder.input.video.CameraCallbacks
import com.pedro.encoder.input.video.CameraHelper
import com.pedro.encoder.input.video.FrameCapturedCallback
import com.pedro.encoder.utils.CodecUtil.CodecTypeError
import com.pedro.library.base.recording.RecordController
import com.pedro.library.rtmp.RtmpStream
import com.audiopro.djmrec.storage.PendingVideoOutput
import com.audiopro.djmrec.storage.RecordingOutputManager
import com.audiopro.djmrec.storage.VideoOutputManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.FileDescriptor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

class LiveStreamController(context: Context) : ConnectChecker {
    private companion object {
        const val TAG = "LiveStreamController"
        /** Reconnect attempts per outage; refilled after every successful (re)connect. */
        const val MAX_RECONNECT_ATTEMPTS = 10
        const val RECONNECT_DELAY_MS = 3_000L
        /** RootEncoder wants a path; SegmentedMp4RecordController takes files from its sink. */
        const val VIDEO_RECORD_LABEL = "djmrec-video-segments"
        const val STORAGE_CHECK_SECONDS = 10L
        /** Heat protection: frame rate and share of the chosen bitrate while overheating. */
        const val OVERHEAT_FPS = 15
        const val OVERHEAT_BITRATE_PERCENT = 60
    }

    private val appContext = context.applicationContext
    private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "DjmRtmpController")
    }
    private val _state = MutableStateFlow(LiveStreamState())
    val state: StateFlow<LiveStreamState> = _state.asStateFlow()

    private val _savedVideos = MutableStateFlow<List<android.net.Uri>>(emptyList())
    /** MP4 segments published by the current (or last) video recording, oldest first. */
    val savedVideos: StateFlow<List<android.net.Uri>> = _savedVideos.asStateFlow()

    @Volatile
    private var stream: RtmpStream? = null
    @Volatile
    private var config: LiveStreamConfig? = null
    /** Setup of the open camera or stream, to reopen it with other audio. */
    val currentConfig: LiveStreamConfig? get() = config
    private var previewView: SurfaceView? = null
    @Volatile
    private var validationFuture: ScheduledFuture<*>? = null
    private var progressFuture: ScheduledFuture<*>? = null
    private val progressWatchdog = MediaProgressWatchdog()
    private val cameraFramesCaptured = AtomicLong(0)
    // Replaced per stream on the executor; only read by onNewBitrate on the main thread.
    @Volatile
    private var adaptiveVideoBitrate: AdaptiveVideoBitrate? = null
    @Volatile
    private var userStopping = false
    private var storageFuture: ScheduledFuture<*>? = null
    /** Open MP4 segments by index; written from RootEncoder's muxer coroutine. */
    private val videoSegments = ConcurrentHashMap<Int, PendingVideoOutput>()
    private var recordBitrate = 0
    @Volatile
    private var overheating = false
    /** Latest lens focus distance from the camera, used to freeze focus where it is. */
    @Volatile
    private var lastFocusDistance: Float? = null
    /** Latest automatic ISO and shutter time, the starting point for manual exposure. */
    @Volatile
    private var lastIso: Int? = null
    @Volatile
    private var lastExposureTimeNs: Long? = null

    /**
     * Camera control requests (locks, manual exposure) run here. RootEncoder re-issues the
     * repeating request without a Handler, so Camera2 delivers its per-frame callbacks to the
     * calling thread's Looper; from [executor], which has no Looper, Camera2 throws and the
     * change is silently dropped (the lock switches never turned on).
     */
    private val cameraControlThread = HandlerThread("DjmCameraControl").apply { start() }
    /** Camera output size of the prepared stream (sensor orientation, e.g. 3840x2160). */
    @Volatile
    private var cameraOutputSize: android.util.Size? = null
    /** Camera frame rate of the current session: [LiveStreamConfig.fps] if the camera supports it. */
    @Volatile
    private var cameraFps = 30
    /**
     * Frame rate asked for ([LiveStreamConfig.fps]). Manual exposure runs the sensor at exactly
     * this rate (e.g. 25 or 50 fps for 50 Hz club lighting) even when the camera only offers
     * 30/60 fps ranges to automatic exposure.
     */
    @Volatile
    private var targetFps = 30
    // Live readout: latest ISO/shutter from capture results and frames counted per second.
    @Volatile
    private var hudIso = 0
    @Volatile
    private var hudExposureNs = 0L
    private var hudWindowStartMs = 0L
    private var hudFrames = 0
    /** Exposure compensation step of the open camera (EV per index); 0 when unsupported. */
    @Volatile
    private var evStep = 0f
    @Volatile
    private var evIndexRange: android.util.Range<Int>? = null
    private val cameraControl = Handler(cameraControlThread.looper)

    private val recordListener = object : RecordController.Listener {
        override fun onStatusChange(status: RecordController.Status) {
            Log.i(TAG, "Video recording: $status")
        }

        override fun onError(e: Exception?) {
            val reason = e?.message ?: "write error"
            runCatching { executor.execute { stopVideoRecording("La grabación de vídeo se detuvo: $reason") } }
        }
    }

    fun start(config: LiveStreamConfig, sampleRate: Int) {
        val endpoint = if (!config.streams) null else runCatching { config.endpoint() }.getOrElse {
            _state.value = LiveStreamState(
                LiveStreamStatus.ERROR,
                it.message ?: "Ajustes de emisión no válidos",
                config.platform,
                config.videoMode
            )
            return
        }
        if (!config.streams && config.videoMode == LiveVideoMode.ARTWORK) {
            reject("Elige la cámara trasera o la frontal para grabar vídeo", config.platform, config.videoMode)
            return
        }
        if (_state.value.isActive) {
            // A phone-video preview may be replaced (new mode, quality, orientation...): the
            // camera reopens with the new setup. Never while recording, never for a stream.
            val current = this.config
            val replaceable = current != null && !current.streams && !config.streams &&
                !_state.value.recordingVideo
            if (!replaceable) return
        }
        _state.value = LiveStreamState(
            LiveStreamStatus.PREPARING,
            "Preparando los codificadores AAC y H.264",
            config.platform,
            config.videoMode
        )
        executor.execute {
            runCatching { startInternal(config, sampleRate, endpoint) }.onFailure { error ->
                stopInternal(LiveStreamState(LiveStreamStatus.ERROR,
                    "Falló la preparación (${error.javaClass.simpleName}). Revisa el acceso a la cámara e inténtalo de nuevo.",
                    config.platform, config.videoMode))
            }
        }
    }

    private fun startInternal(config: LiveStreamConfig, sampleRate: Int, endpoint: String?) {
        // Compose can create its SurfaceView before the service handles ACTION_START_LIVE.
        // Keep that view across stream replacement or preview remains permanently black.
        stopInternal(null, preservePreview = true)
        if (config.videoMode == LiveVideoMode.ARTWORK && config.artworkUri.isNullOrBlank()) {
            stopInternal(
                LiveStreamState(
                    LiveStreamStatus.ERROR,
                    "Elige una imagen antes de empezar",
                    config.platform,
                    config.videoMode
                )
            )
            return
        }
        // No mixer (rate 0): the phone's microphone feeds the camera instead.
        val phoneMic = sampleRate <= 0
        val audioFormat = if (phoneMic) StreamAudioFormat(48_000, 48_000) else StreamAudioFormat.fromCapture(sampleRate)
        if (audioFormat == null) {
            stopInternal(LiveStreamState(LiveStreamStatus.ERROR,
                "La mesa indicó una frecuencia no compatible ($sampleRate Hz). Vuelve a conectarla para detectarla otra vez.",
                config.platform, config.videoMode))
            return
        }
        this.config = config
        cameraFramesCaptured.set(0)
        adaptiveVideoBitrate = AdaptiveVideoBitrate(config.videoBitrate)
        targetFps = if (config.videoMode == LiveVideoMode.ARTWORK) 15 else config.fps
        val front = config.videoMode == LiveVideoMode.FRONT_CAMERA
        // The camera session runs at a rate its automatic exposure offers: the asked rate if
        // possible, else 60 for 50 fps (manual exposure then holds 50), else 30.
        cameraFps = when {
            config.videoMode == LiveVideoMode.ARTWORK || config.fps <= 30 -> 30
            cameraSupportsFps(front, config.quality.width, config.quality.height, config.fps) -> config.fps
            cameraSupportsFps(front, config.quality.width, config.quality.height, 60) -> 60
            else -> 30
        }
        // More than 30 fps carries more pictures: give the file half again the bitrate.
        // HEVC needs about 70% of the H.264 bitrate for the same picture.
        recordBitrate = VideoRecordingPolicy.recordBitrate(config.quality.height) *
            (if (maxOf(cameraFps, targetFps) > 30) 3 else 2) / 2 *
            (if (config.hevc && !config.streams) 7 else 10) / 10
        lastFocusDistance = null
        lastIso = null
        lastExposureTimeNs = null
        userStopping = false
        // The saved file gets full mixer quality; the one AAC encoder feeds stream and file alike.
        val audioBitrate = if (config.recordVideo) VideoRecordingPolicy.AUDIO_BITRATE else config.audioBitrate
        val freeBytes = RecordingOutputManager.freeBytes()
        val videoStorageOk = !config.recordVideo || freeBytes == Long.MAX_VALUE ||
            VideoRecordingPolicy.minutesRemaining(freeBytes, recordBitrate) >= 5
        if (!config.streams && !videoStorageOk) {
            stopInternal(LiveStreamState(LiveStreamStatus.ERROR,
                "No hay espacio para el vídeo. Libera al menos ${VideoRecordingPolicy.MIN_FREE_BYTES / 1_000_000_000 + 1} GB e inténtalo de nuevo.",
                config.platform, config.videoMode))
            return
        }
        val recordVideo = config.recordVideo && videoStorageOk
        Log.i(TAG, "Preparing ${config.platform.label} stream: ${config.videoMode}, ${sampleRate}Hz")
        val sourceFailure: (String) -> Unit = { reason ->
            Log.e(TAG, "Livestream source failed: $reason")
            executor.execute {
                stopInternal(
                    LiveStreamState(
                        LiveStreamStatus.ERROR,
                        reason,
                        config.platform,
                        config.videoMode
                    )
                )
            }
        }
        val videoSource = createVideoSource(config, sourceFailure)
        val onPcmStats: (Long, Float) -> Unit = { totalBytes, peakDb ->
            _state.update { state ->
                if (state.isActive) state.copy(audioPcmBytes = totalBytes, audioPeakDb = peakDb)
                else state
            }
        }
        val audioSource = if (phoneMic) PhoneMicAudioSource(appContext, onPcmStats)
            else DjmPcmAudioSource(sampleRate, sourceFailure, onPcmStats)
        val candidate = RtmpStream(appContext, this, videoSource, audioSource)
        candidate.setEncoderErrorCallback(object : CodecErrorCallback {
            override fun onCodecError(type: CodecTypeError, e: MediaCodec.CodecException) {
                sourceFailure("Falló el codificador ${type.label()}: ${e.diagnosticInfo}")
            }

            override fun onEncodeError(type: CodecTypeError, e: IllegalStateException): Boolean {
                Log.e(TAG, "${type.label()} encoder crashed; attempting recovery", e)
                return true
            }
        })
        // prepareVideo owns both encoder shape and camera transform. Letting the sensor or a
        // later setOrientation call change only the transform stretches it inside the fixed frame.
        candidate.getGlInterface().autoHandleOrientation = false
        stream = candidate
        val preparation = runCatching {
            candidate.getStreamClient().apply {
                setLogs(false)
                setReTries(MAX_RECONNECT_ATTEMPTS)
                setCheckServerAlive(true)
            }
            com.audiopro.djmrec.diagnostics.RemoteDiagnostics.event("StreamingAudio",
                "LiveStreamController.prepare: capture=${audioFormat.captureRate}Hz stereo PCM16; " +
                    "AAC=${audioFormat.encoderRate}Hz/${audioBitrate}bps; FIR resampling=${sampleRate != audioFormat.encoderRate}")
            check(candidate.prepareAudio(sampleRate = audioFormat.encoderRate, isStereo = true,
                bitrate = audioBitrate)) {
                "No se pudo preparar el audio AAC a ${audioFormat.encoderRate} Hz estéreo."
            }
            check(prepareVideo(candidate, config, recordVideo)) {
                if (config.videoMode == LiveVideoMode.ARTWORK) "No se pudo preparar la imagen/H.264. Elige una imagen válida."
                else "No se pudo preparar la cámara/H.264. Cierra otras apps de cámara y revisa el permiso."
            }
        }
        if (preparation.isFailure) {
            stopInternal(LiveStreamState(LiveStreamStatus.ERROR,
                preparation.exceptionOrNull()?.message ?: "Falló la preparación",
                config.platform, config.videoMode))
            return
        }
        applyFilter(candidate, config.filter)
        _state.update { it.copy(filter = config.filter, shootingMode = config.shootingMode, phoneMic = phoneMic) }
        if (endpoint == null && config.previewFirst) {
            // Phone-only with preview: camera opens, nothing is recorded until Record is pressed.
            _state.update {
                it.copy(
                    status = LiveStreamStatus.LIVE,
                    message = "Cámara lista. Pulsa Grabar para empezar el vídeo.",
                    startedAtMillis = SystemClock.elapsedRealtime()
                )
            }
            previewView?.let(::startPreviewIfReady)
            if (overheating) applyThermalLimits()
            return
        }
        if (endpoint == null) {
            // Phone-only: the MP4 recording is the whole session.
            if (!startVideoRecording(candidate)) {
                stopInternal(LiveStreamState(LiveStreamStatus.ERROR,
                    "No se pudo empezar a grabar vídeo. Revisa el almacenamiento y el acceso a la cámara.",
                    config.platform, config.videoMode))
                return
            }
            _state.update {
                it.copy(
                    status = LiveStreamStatus.LIVE,
                    message = "Grabando vídeo en Movies/DJMRec",
                    startedAtMillis = SystemClock.elapsedRealtime()
                )
            }
            previewView?.let(::startPreviewIfReady)
            if (overheating) applyThermalLimits()
            return
        }
        _state.value = LiveStreamState(
            LiveStreamStatus.CONNECTING,
            "Conectando de forma segura con ${config.platform.label}",
            config.platform,
            config.videoMode,
            videoMessage = if (config.recordVideo && !recordVideo) "No hay espacio para guardar el vídeo" else null
        )
        runCatching {
            candidate.startStream(endpoint)
            previewView?.let(::startPreviewIfReady)
        }.onFailure { error ->
            Log.e(TAG, "Could not start RTMP stream", error)
            stopInternal(
                LiveStreamState(
                    LiveStreamStatus.ERROR,
                    "No se pudo iniciar la cámara, los codificadores o la conexión RTMP",
                    config.platform,
                    config.videoMode
                )
            )
            return
        }
        // A failed video start never takes the stream down; the state explains it instead.
        if (recordVideo) startVideoRecording(candidate)
        if (overheating) applyThermalLimits()
    }

    /** Starts MP4 segments on the prepared [candidate]. Executor thread only. */
    private fun startVideoRecording(candidate: RtmpStream): Boolean {
        val sessionId = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        _savedVideos.value = emptyList()
        val segments = SegmentedMp4RecordController(
            VideoRecordingPolicy.segmentDurationUs(config?.splitVideo == true),
            videoSegmentSink(sessionId)
        ) { index -> _state.update { if (it.recordingVideo) it.copy(videoSegment = index) else it } }
        return runCatching {
            candidate.setRecordController(segments)
            candidate.startRecord(VIDEO_RECORD_LABEL, RecordController.RecordTracks.ALL, recordListener)
            _state.update {
                it.copy(recordingVideo = true, videoSegment = 1, videoSplit = config?.splitVideo == true,
                    videoStartedAtMillis = SystemClock.elapsedRealtime(), videoMessage = null)
            }
            scheduleStorageChecks()
            Log.i(TAG, "Saving video: ${recordBitrate / 1000} kbps, split=${config?.splitVideo == true}")
            true
        }.getOrElse { error ->
            Log.e(TAG, "Could not start video recording", error)
            _state.update { it.copy(recordingVideo = false, videoMessage = "No se pudo empezar a grabar vídeo") }
            false
        }
    }

    private fun videoSegmentSink(sessionId: String) = object : VideoSegmentSink {
        override fun open(index: Int): FileDescriptor? {
            val output = VideoOutputManager.create(appContext, sessionId, index) ?: return null
            videoSegments[index] = output
            return output.descriptor.fileDescriptor
        }

        override fun close(index: Int, durationMillis: Long, playable: Boolean) {
            val output = videoSegments.remove(index) ?: return
            val published = playable && VideoOutputManager.finalize(appContext, output, durationMillis)
            if (!playable) VideoOutputManager.abandon(appContext, output)
            if (published) _savedVideos.update { it + output.uri }
            Log.i(TAG, "Video segment $index ${if (published) "saved (${durationMillis / 1000} s)" else "discarded"}")
        }
    }

    /** Stops video before free space runs out so the lossless audio recording can finish. */
    private fun scheduleStorageChecks() {
        storageFuture?.cancel(false)
        storageFuture = executor.scheduleWithFixedDelay({
            val freeBytes = RecordingOutputManager.freeBytes()
            if (freeBytes == Long.MAX_VALUE) return@scheduleWithFixedDelay
            if (freeBytes < VideoRecordingPolicy.MIN_FREE_BYTES) {
                stopVideoRecording("Almacenamiento casi lleno: se paró el vídeo para que el audio pueda terminar.")
                return@scheduleWithFixedDelay
            }
            val minutes = VideoRecordingPolicy.minutesRemaining(freeBytes, recordBitrate)
            val warning = if (minutes < VideoRecordingPolicy.WARN_MINUTES) "Almacenamiento: quedan unos $minutes min de vídeo" else null
            _state.update { if (it.recordingVideo && it.videoMessage != warning) it.copy(videoMessage = warning) else it }
        }, STORAGE_CHECK_SECONDS, STORAGE_CHECK_SECONDS, TimeUnit.SECONDS)
    }

    /** Stops saving video; a phone-only session ends, a livestream keeps running. */
    fun stopVideoRecording() {
        executor.execute { stopVideoRecording(null) }
    }

    /** Starts saving video in a phone-only preview session (see [LiveStreamConfig.previewFirst]). */
    fun startPreviewVideoRecording() {
        executor.execute {
            val active = stream ?: return@execute
            val current = config ?: return@execute
            if (current.streams || !current.previewFirst || active.isRecording) return@execute
            val freeBytes = RecordingOutputManager.freeBytes()
            if (freeBytes != Long.MAX_VALUE && VideoRecordingPolicy.minutesRemaining(freeBytes, recordBitrate) < 5) {
                _state.update { it.copy(videoMessage = "No hay espacio para el vídeo.") }
                return@execute
            }
            startVideoRecording(active)
        }
    }

    private fun stopVideoRecording(message: String?) {
        val active = stream ?: return
        storageFuture?.cancel(false)
        storageFuture = null
        if (active.isRecording) runCatching { active.stopRecord() }.onFailure { Log.e(TAG, "Stopping video failed", it) }
        val current = config
        if (current != null && !current.streams && current.previewFirst) {
            // Back to the preview, ready for the next clip.
            _state.update { it.copy(recordingVideo = false, videoSegment = 0, videoMessage = message) }
        } else if (current != null && !current.streams) {
            stopInternal(
                if (message == null) LiveStreamState()
                else LiveStreamState(LiveStreamStatus.ERROR, message, current.platform, current.videoMode)
            )
        } else {
            _state.update { it.copy(recordingVideo = false, videoSegment = 0, videoMessage = message) }
        }
    }

    /** Heat protection: lower frame rate and video bitrate while the phone is overheating. */
    fun setOverheating(hot: Boolean) {
        runCatching {
            executor.execute {
                if (overheating == hot) return@execute
                overheating = hot
                applyThermalLimits()
            }
        }
    }

    private fun applyThermalLimits() {
        val active = stream ?: return
        val current = config ?: return
        val fps = maxOf(videoFps(current), targetFps)
        runCatching { active.getGlInterface().forceFpsLimit(if (overheating) minOf(fps, OVERHEAT_FPS) else fps) }
        if (current.streams) {
            val cap = if (overheating) current.videoBitrate * OVERHEAT_BITRATE_PERCENT / 100 else null
            adaptiveVideoBitrate?.setCap(cap)?.let { runCatching { active.setVideoBitrateOnFly(it) } }
        } else {
            // Phone-only uses one encoder for the file: cap it directly.
            val bitrate = if (overheating) recordBitrate * OVERHEAT_BITRATE_PERCENT / 100 else recordBitrate
            runCatching { active.setVideoBitrateOnFly(bitrate) }
        }
        Log.i(TAG, if (overheating) "Overheating: ${OVERHEAT_FPS} fps, reduced bitrate" else "Temperature normal: full quality")
        _state.update { if (it.isActive) it.copy(overheated = overheating) else it }
    }

    /**
     * Freezes camera exposure, white balance and/or focus at their current values, so club
     * lights and strobes do not make the picture pump. Focus locks at the last measured distance.
     */
    fun setCameraLocks(locks: CameraLocks) {
        executor.execute {
            val camera = stream?.videoSource as? Camera2Source ?: return@execute
            onCameraControl {
                val focusDistance = lastFocusDistance
                val lockFocus = locks.focus && focusDistance != null
                val wasFocusLocked = _state.value.cameraLocks.focus
                // Manual exposure already holds exposure fixed; an AE lock has nothing to add.
                val lockExposure = locks.exposure && _state.value.manualExposure == null
                val applied = runCatching {
                    camera.setCustomRequest { builder ->
                        builder.set(CaptureRequest.CONTROL_AE_LOCK, lockExposure)
                        builder.set(CaptureRequest.CONTROL_AWB_LOCK, locks.whiteBalance)
                        if (lockFocus) {
                            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                            builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, focusDistance)
                        }
                    }
                }.getOrDefault(false)
                if (applied && wasFocusLocked && !lockFocus) restoreAutoFocus(camera)
                if (applied) {
                    _state.update { it.copy(cameraLocks = locks.copy(exposure = lockExposure, focus = lockFocus)) }
                } else {
                    Log.w(TAG, "Camera did not accept the lock request")
                }
            }
        }
    }

    /**
     * Switches to manual exposure (fixed shutter and ISO), so neither club lights nor strobes
     * change the brightness. Starts at 1/50 s (no flicker on 50 Hz power) with the ISO that keeps
     * the brightness automatic exposure was just using.
     */
    fun startManualExposure() {
        val range = _state.value.manualExposureRange ?: return
        // 1/50 s; at 60 fps a frame is shorter than that, so 1/100 s (also flicker-free at 50 Hz).
        val shutter = range.shutterTimesNs.firstOrNull { it == 1_000_000_000L / 50 }
            ?: range.shutterTimesNs.firstOrNull { it == 1_000_000_000L / 100 }
            ?: range.shutterTimesNs.first()
        val iso = lastIso
        val time = lastExposureTimeNs
        val startIso = if (iso != null && time != null && time > 0) {
            (iso.toDouble() * time / shutter).roundToInt()
        } else {
            range.isoMin * 4
        }
        setManualExposure(ManualExposure(shutter, startIso))
    }

    /** Sets manual shutter + ISO, or returns to automatic exposure when [exposure] is null. */
    fun setManualExposure(exposure: ManualExposure?) {
        executor.execute {
            val camera = stream?.videoSource as? Camera2Source ?: return@execute
            onCameraControl {
                if (!applyManualExposure(camera, exposure)) Log.w(TAG, "Camera did not accept manual exposure")
            }
        }
    }

    /** Camera-control thread only. */
    private fun applyManualExposure(camera: Camera2Source, exposure: ManualExposure?): Boolean {
        val frameDurationNs = 1_000_000_000L / targetFps.coerceAtLeast(1)
        val range = _state.value.manualExposureRange
        val target = if (exposure == null) null else range?.clamp(exposure) ?: return false
        val applied = runCatching {
            camera.setCustomRequest { builder ->
                // Manual exposure replaces any AE lock, and auto exposure starts unlocked.
                builder.set(CaptureRequest.CONTROL_AE_LOCK, false)
                if (target != null) {
                    builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                    builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, target.exposureTimeNs)
                    builder.set(CaptureRequest.SENSOR_SENSITIVITY, target.iso)
                    builder.set(CaptureRequest.SENSOR_FRAME_DURATION, frameDurationNs)
                } else {
                    builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                }
            }
        }.getOrDefault(false)
        if (applied) {
            _state.update {
                it.copy(manualExposure = target, cameraLocks = it.cameraLocks.copy(exposure = false))
            }
        }
        return applied
    }

    /** Colour look baked into preview and recording; takes effect at once. */
    fun setFilter(filter: CameraFilter) {
        executor.execute {
            val active = stream ?: return@execute
            applyFilter(active, filter)
            _state.update { it.copy(filter = filter) }
        }
    }

    private fun applyFilter(target: RtmpStream, filter: CameraFilter) {
        runCatching {
            val gl = target.getGlInterface()
            if (filter == CameraFilter.NATURAL) gl.clearFilters() else gl.setFilter(ColorGradeFilterRender(filter))
        }.onFailure { Log.e(TAG, "Applying filter ${filter.name} failed", it) }
    }

    /**
     * Fixed white balance in kelvin, or automatic when [kelvin] is null. Android 16 cameras that
     * offer the CCT colour-correction mode take the exact value; others get the nearest preset
     * (incandescent ~2850 K, warm fluorescent ~3000 K, fluorescent ~4000 K, daylight ~5500 K).
     */
    fun setWhiteBalance(kelvin: Int?) {
        executor.execute {
            val camera = stream?.videoSource as? Camera2Source ?: return@execute
            onCameraControl {
                if (!applyWhiteBalance(camera, kelvin)) Log.w(TAG, "Camera did not accept white balance")
            }
        }
    }

    /** Camera-control thread only. */
    private fun applyWhiteBalance(camera: Camera2Source, kelvin: Int?): Boolean {
        val cct = if (kelvin != null) cctControl(camera) else null
        val applied = runCatching {
            camera.setCustomRequest { builder ->
                builder.set(CaptureRequest.CONTROL_AWB_LOCK, false)
                when {
                    kelvin == null -> {
                        builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                        builder.set(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_FAST)
                    }
                    cct != null -> {
                        builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
                        builder.set(CaptureRequest.COLOR_CORRECTION_MODE, cct.second)
                        builder.set(cct.first, kelvin)
                    }
                    else -> builder.set(CaptureRequest.CONTROL_AWB_MODE, when {
                        kelvin < 2950 -> CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT
                        kelvin < 3500 -> CaptureRequest.CONTROL_AWB_MODE_WARM_FLUORESCENT
                        kelvin < 4800 -> CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT
                        kelvin < 6000 -> CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT
                        else -> CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
                    })
                }
            }
        }.getOrDefault(false)
        if (applied) {
            // Without exact kelvin the readout names the preset really in use.
            val label = when {
                kelvin == null -> "AWB"
                cct != null -> "${kelvin}K"
                kelvin < 2950 -> "≈2850K"
                kelvin < 3500 -> "≈3000K"
                kelvin < 4800 -> "≈4000K"
                kelvin < 6000 -> "≈5500K"
                else -> "≈6500K"
            }
            _state.update {
                it.copy(whiteBalanceKelvin = kelvin, whiteBalanceExact = kelvin != null && cct != null,
                    whiteBalanceLabel = label, cameraLocks = it.cameraLocks.copy(whiteBalance = false))
            }
        }
        return applied
    }

    /**
     * The Android 16 (API 36) colour-temperature request key, when the open camera lists the CCT
     * colour-correction mode, with that mode's value. Read by reflection: this build compiles
     * against API 35.
     */
    @Suppress("UNCHECKED_CAST")
    private fun cctControl(camera: Camera2Source): Pair<CaptureRequest.Key<Int>, Int>? = runCatching {
        if (Build.VERSION.SDK_INT < 36) return@runCatching null
        val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val characteristics = manager.getCameraCharacteristics(camera.getCurrentCameraId())
        val modesKey = CameraCharacteristics::class.java
            .getField("COLOR_CORRECTION_AVAILABLE_MODES").get(null) as CameraCharacteristics.Key<IntArray>
        val modes = characteristics.get(modesKey) ?: return@runCatching null
        val cctMode = CameraMetadata::class.java.getField("COLOR_CORRECTION_MODE_CCT").getInt(null)
        if (cctMode !in modes) return@runCatching null
        val key = CaptureRequest::class.java.getField("COLOR_CORRECTION_COLOR_TEMPERATURE")
            .get(null) as CaptureRequest.Key<Int>
        key to cctMode
    }.getOrNull()

    /** Exposure compensation in EV (automatic exposure only); 0 = neutral. */
    /**
     * Zoom ratio. On phones that join their lenses into one logical camera, the ratio also
     * switches lens (ultra-wide below 1, telephoto at its own ratios).
     */
    fun setZoom(level: Float) {
        executor.execute {
            val camera = stream?.videoSource as? Camera2Source ?: return@execute
            onCameraControl {
                val range = _state.value.zoomRange ?: return@onCameraControl
                val target = level.coerceIn(range.start, range.endInclusive)
                runCatching { camera.setZoom(target) }
                    .onSuccess { _state.update { it.copy(zoom = target) } }
                    .onFailure { Log.w(TAG, "Camera did not accept zoom $target", it) }
            }
        }
    }

    private fun readZoomRange(camera: Camera2Source): ClosedFloatingPointRange<Float>? = runCatching {
        val range = camera.getZoomRange()
        if (range.upper > range.lower) range.lower..range.upper else null
    }.getOrNull()

    fun setExposureCompensation(ev: Float) {
        executor.execute {
            val camera = stream?.videoSource as? Camera2Source ?: return@execute
            onCameraControl {
                if (!applyExposureCompensation(camera, ev)) Log.w(TAG, "Camera did not accept exposure compensation")
            }
        }
    }

    /** Camera-control thread only. */
    private fun applyExposureCompensation(camera: Camera2Source, ev: Float): Boolean {
        val range = evIndexRange ?: return false
        if (evStep <= 0f) return false
        val index = (ev / evStep).roundToInt().coerceIn(range.lower, range.upper)
        val applied = runCatching {
            camera.setCustomRequest { it.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, index) }
        }.getOrDefault(false)
        if (applied) _state.update { it.copy(exposureCompensationEv = index * evStep) }
        return applied
    }

    private fun readExposureCompensation(camera: Camera2Source): ClosedFloatingPointRange<Float>? = runCatching {
        val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val characteristics = manager.getCameraCharacteristics(camera.getCurrentCameraId())
        val range = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
            ?: return@runCatching null
        val step = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat()
            ?: return@runCatching null
        if (step <= 0f || range.lower >= range.upper) return@runCatching null
        evIndexRange = range
        evStep = step
        (range.lower * step)..(range.upper * step)
    }.getOrNull()

    /**
     * Tap to focus (and meter) at a point of the recorded frame, in 0..1 frame coordinates as
     * shown in the preview. With [lockExposure] the exposure is locked once it has settled there,
     * like holding a finger on the native camera.
     */
    fun focusAt(frameX: Float, frameY: Float, lockExposure: Boolean) {
        executor.execute {
            val camera = stream?.videoSource as? Camera2Source ?: return@execute
            val view = previewView ?: return@execute
            val current = config ?: return@execute
            val output = cameraOutputSize ?: return@execute
            onCameraControl {
                val point = sensorPoint(camera, current, output, frameX, frameY) ?: return@onCameraControl
                if (view.width <= 0 || view.height <= 0) return@onCameraControl
                // RootEncoder maps event x/y over the view onto the full sensor array.
                val now = SystemClock.uptimeMillis()
                val event = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN,
                    point.first * view.width, point.second * view.height, 0)
                val focused = runCatching { camera.tapToFocus(view, event) }.getOrDefault(false)
                event.recycle()
                meterAt(camera, point)
                _state.update {
                    it.copy(focusPoint = frameX to frameY,
                        cameraLocks = it.cameraLocks.copy(focus = false, exposure = false))
                }
                if (lockExposure && _state.value.manualExposure == null) {
                    cameraControl.postDelayed({
                        val locked = runCatching {
                            camera.setCustomRequest { it.set(CaptureRequest.CONTROL_AE_LOCK, true) }
                        }.getOrDefault(false)
                        if (locked) _state.update { it.copy(cameraLocks = it.cameraLocks.copy(exposure = true)) }
                    }, 800L)
                }
                if (!focused) Log.w(TAG, "Camera has no tap-to-focus support")
            }
        }
    }

    /** Back to automatic focus and exposure metering over the whole picture. */
    fun clearFocusPoint() {
        executor.execute {
            val camera = stream?.videoSource as? Camera2Source ?: return@execute
            onCameraControl {
                runCatching {
                    camera.setCustomRequest {
                        it.set(CaptureRequest.CONTROL_AF_REGIONS, null)
                        it.set(CaptureRequest.CONTROL_AE_REGIONS, null)
                        it.set(CaptureRequest.CONTROL_AE_LOCK, false)
                    }
                }
                restoreAutoFocus(camera)
                _state.update {
                    it.copy(focusPoint = null, cameraLocks = it.cameraLocks.copy(focus = false, exposure = false))
                }
            }
        }
    }

    private fun meterAt(camera: Camera2Source, point: Pair<Float, Float>) {
        runCatching {
            val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val array = manager.getCameraCharacteristics(camera.getCurrentCameraId())
                .get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
            val half = (minOf(array.width(), array.height()) * 0.08f).roundToInt()
            val x = (point.first * array.width()).roundToInt().coerceIn(half, array.width() - half)
            val y = (point.second * array.height()).roundToInt().coerceIn(half, array.height() - half)
            val region = android.hardware.camera2.params.MeteringRectangle(
                x - half, y - half, half * 2, half * 2, android.hardware.camera2.params.MeteringRectangle.METERING_WEIGHT_MAX - 1)
            camera.setCustomRequest { it.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(region)) }
        }
    }

    /**
     * Maps a point of the shown frame to normalized sensor-array coordinates. RootEncoder renders
     * portrait frames in the phone's natural orientation and landscape frames for the phone
     * turned left (ROTATION_90); the front preview is mirrored. The camera output is a centred
     * crop of the sensor when its aspect ratio differs.
     */
    private fun sensorPoint(
        camera: Camera2Source,
        current: LiveStreamConfig,
        output: android.util.Size,
        frameX: Float,
        frameY: Float
    ): Pair<Float, Float>? = runCatching {
        val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val characteristics = manager.getCameraCharacteristics(camera.getCurrentCameraId())
        val orientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val front = characteristics.get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_FRONT
        val array = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            ?: return@runCatching null
        var nx = if (current.portrait) frameX else 1f - frameY
        val ny = if (current.portrait) frameY else frameX
        if (front) nx = 1f - nx
        var (sx, sy) = when (orientation) {
            90 -> ny to 1f - nx
            180 -> 1f - nx to 1f - ny
            270 -> 1f - ny to nx
            else -> nx to ny
        }
        val sensorAspect = array.width().toFloat() / array.height()
        val outputAspect = output.width.toFloat() / output.height
        if (outputAspect > sensorAspect) {
            val k = sensorAspect / outputAspect
            sy = (1f - k) / 2f + sy * k
        } else {
            val k = outputAspect / sensorAspect
            sx = (1f - k) / 2f + sx * k
        }
        sx.coerceIn(0f, 1f) to sy.coerceIn(0f, 1f)
    }.getOrNull()

    /**
     * Sets the camera up for [mode] once it has opened (its session needs a moment, so this
     * retries a few times). See [ShootingMode].
     */
    private fun applyShootingMode(mode: ShootingMode) {
        if (mode == ShootingMode.NORMAL) return
        val camera = stream?.videoSource as? Camera2Source ?: return
        fun attempt(left: Int) {
            cameraControl.postDelayed({
                val done = when (mode) {
                    ShootingMode.CLUB_QUICK -> applyExposureCompensation(camera, -1.5f)
                    ShootingMode.CLUB_PRO -> {
                        val shutter = 1_000_000_000L / (targetFps.coerceAtLeast(1) * 2)
                        val exposure = _state.value.manualExposureRange?.let {
                            applyManualExposure(camera, ManualExposure(shutter, 400))
                        } ?: true
                        exposure && applyWhiteBalance(camera, 3800)
                    }
                    ShootingMode.PRO -> {
                        // Starts manual from what automatic exposure was just doing.
                        if (_state.value.manualExposureRange == null) true
                        else if (lastIso == null) false
                        else { startManualExposure(); true }
                    }
                    ShootingMode.NORMAL -> true
                }
                if (!done && left > 0) attempt(left - 1)
            }, 400L)
        }
        attempt(12)
    }

    /**
     * Changes the shooting mode on a running stream (a phone-video preview reopens instead):
     * back to automatic first, then the mode's own settings. The frame rate stays as it is.
     */
    fun applyShootingModeLive(mode: ShootingMode) {
        executor.execute {
            val camera = stream?.videoSource as? Camera2Source ?: return@execute
            config = config?.copy(shootingMode = mode)
            _state.update { it.copy(shootingMode = mode) }
            onCameraControl {
                applyManualExposure(camera, null)
                applyWhiteBalance(camera, null)
                applyExposureCompensation(camera, 0f)
                applyShootingMode(mode)
            }
        }
    }

    /** Manual focus at [diopters] (0 = infinity), or back to autofocus when null. */
    fun setManualFocus(diopters: Float?) {
        executor.execute {
            val camera = stream?.videoSource as? Camera2Source ?: return@execute
            onCameraControl {
                if (diopters == null) {
                    restoreAutoFocus(camera)
                    _state.update { it.copy(manualFocus = null, cameraLocks = it.cameraLocks.copy(focus = false)) }
                    return@onCameraControl
                }
                val max = _state.value.minFocusDiopters
                if (max <= 0f) return@onCameraControl
                val value = diopters.coerceIn(0f, max)
                val applied = runCatching {
                    camera.setCustomRequest { builder ->
                        builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                        builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, value)
                    }
                }.getOrDefault(false)
                if (applied) _state.update { it.copy(manualFocus = value, cameraLocks = it.cameraLocks.copy(focus = true)) }
            }
        }
    }

    private fun readMinFocusDiopters(camera: Camera2Source): Float = runCatching {
        val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        manager.getCameraCharacteristics(camera.getCurrentCameraId())
            .get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
    }.getOrDefault(0f)

    /** Called per captured frame: publishes ISO, shutter and the real frame rate once a second. */
    private fun updateHud() {
        val now = SystemClock.elapsedRealtime()
        if (hudWindowStartMs == 0L) hudWindowStartMs = now
        hudFrames++
        val window = now - hudWindowStartMs
        if (window >= 1000L) {
            val fps = (hudFrames * 1000f / window).roundToInt()
            hudFrames = 0
            hudWindowStartMs = now
            _state.update { it.copy(hud = CameraHud(hudIso, hudExposureNs, fps)) }
        }
    }

    /**
     * Back to continuous autofocus. RootEncoder's enableAutoFocus() leaves AF_TRIGGER_CANCEL in
     * the repeating request, which restarts the focus scan on every frame; reset it to IDLE.
     */
    private fun restoreAutoFocus(camera: Camera2Source) {
        runCatching {
            camera.enableAutoFocus()
            camera.setCustomRequest {
                it.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            }
        }.onFailure { Log.e(TAG, "Restoring autofocus failed", it) }
    }

    /**
     * Background blur through Camera2's continuous bokeh scene mode (Android 11+). Only phones
     * whose camera offers this mode to other apps, at the recording size, support it.
     */
    fun setBackgroundBlur(enabled: Boolean) {
        executor.execute {
            val camera = stream?.videoSource as? Camera2Source ?: return@execute
            onCameraControl {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@onCameraControl
                val bokehZoom = bokehZoomRange(camera)
                if (enabled && bokehZoom == null) return@onCameraControl
                val applied = runCatching {
                    camera.setCustomRequest { builder ->
                        // Checked above too; repeated so the API 30 keys sit inside the check.
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            if (enabled && bokehZoom != null) {
                                builder.set(CaptureRequest.CONTROL_EXTENDED_SCENE_MODE,
                                    CameraMetadata.CONTROL_EXTENDED_SCENE_MODE_BOKEH_CONTINUOUS)
                                // The mode only works inside its own zoom range (some phones blur
                                // with the telephoto lens only).
                                if (1f !in bokehZoom) builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, bokehZoom.start)
                            } else {
                                builder.set(CaptureRequest.CONTROL_EXTENDED_SCENE_MODE,
                                    CameraMetadata.CONTROL_EXTENDED_SCENE_MODE_DISABLED)
                                // Back to the zoom the user had chosen.
                                builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, _state.value.zoom)
                            }
                        }
                    }
                }.getOrDefault(false)
                if (applied) _state.update { it.copy(backgroundBlur = enabled) }
                else Log.w(TAG, "Camera did not accept background blur")
            }
        }
    }

    /**
     * Zoom range of the open camera's continuous-bokeh mode, or null when the camera does not
     * offer it at the recording size.
     */
    private fun bokehZoomRange(camera: Camera2Source): ClosedFloatingPointRange<Float>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return bokehZoomRangeR(camera)
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun bokehZoomRangeR(camera: Camera2Source): ClosedFloatingPointRange<Float>? {
        return runCatching {
            val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val characteristics = manager.getCameraCharacteristics(camera.getCurrentCameraId())
            val size = cameraOutputSize ?: return@runCatching null
            characteristics.get(CameraCharacteristics.CONTROL_AVAILABLE_EXTENDED_SCENE_MODE_CAPABILITIES)
                ?.firstOrNull { capability ->
                    val max = capability.maxStreamingSize
                    capability.mode == CameraMetadata.CONTROL_EXTENDED_SCENE_MODE_BOKEH_CONTINUOUS &&
                        max.width >= size.width && max.height >= size.height
                }
                ?.zoomRatioRange?.let { it.lower..it.upper }
        }.onFailure { Log.e(TAG, "Reading background blur support failed", it) }.getOrNull()
    }

    /** Electronic stabilization for handheld video (crops the picture slightly). */
    fun setStabilization(enabled: Boolean) {
        executor.execute {
            val camera = stream?.videoSource as? Camera2Source ?: return@execute
            onCameraControl {
                val applied = runCatching {
                    if (enabled) {
                        camera.enableOpticalVideoStabilization()
                        camera.enableVideoStabilization()
                    } else {
                        camera.disableVideoStabilization()
                        true
                    }
                }.getOrDefault(false)
                if (applied) _state.update { it.copy(stabilization = enabled) }
                else Log.w(TAG, "Camera did not accept video stabilization")
            }
        }
    }

    private fun stabilizationSupported(camera: Camera2Source): Boolean = runCatching {
        val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        manager.getCameraCharacteristics(camera.getCurrentCameraId())
            .get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
            ?.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true
    }.getOrDefault(false)

    private fun onCameraControl(block: () -> Unit) {
        cameraControl.post { runCatching(block).onFailure { Log.e(TAG, "Camera control failed", it) } }
    }

    /** Manual exposure limits of the open camera, or null without manual sensor control. */
    private fun readManualExposureRange(camera: Camera2Source): ManualExposureRange? = runCatching {
        val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val characteristics = manager.getCameraCharacteristics(camera.getCurrentCameraId())
        val capabilities = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?: return@runCatching null
        if (CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR !in capabilities) return@runCatching null
        val isoRange = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            ?: return@runCatching null
        val timeRange = characteristics.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            ?: return@runCatching null
        val frameDurationNs = 1_000_000_000L / targetFps.coerceAtLeast(1)
        val shutters = ManualExposureRange.SHUTTER_DENOMINATORS
            .map { 1_000_000_000L / it }
            .filter { it >= timeRange.lower && it <= timeRange.upper && it <= frameDurationNs }
        if (shutters.isEmpty()) null else ManualExposureRange(isoRange.lower, isoRange.upper, shutters)
    }.onFailure { Log.e(TAG, "Reading camera exposure range failed", it) }.getOrNull()

    fun stop() {
        userStopping = true
        Log.i(TAG, "Stopping livestream")
        executor.execute { stopInternal(LiveStreamState()) }
    }

    fun stopWithError(message: String) {
        userStopping = true
        val current = _state.value
        executor.execute {
            stopInternal(
                LiveStreamState(
                    LiveStreamStatus.ERROR,
                    message,
                    current.platform,
                    current.videoMode
                )
            )
        }
    }

    fun reject(message: String, platform: LivePlatform?, videoMode: LiveVideoMode) {
        _state.value = LiveStreamState(
            LiveStreamStatus.ERROR,
            message,
            platform,
            videoMode
        )
    }

    private fun stopInternal(finalState: LiveStreamState?, preservePreview: Boolean = false) {
        validationFuture?.cancel(false)
        validationFuture = null
        progressFuture?.cancel(false)
        progressFuture = null
        storageFuture?.cancel(false)
        storageFuture = null
        val active = stream
        stream = null
        // Finalize the open MP4 segment first, so a later teardown failure cannot lose it.
        runCatching { if (active?.isRecording == true) active.stopRecord() }
            .onFailure { Log.e(TAG, "Finalizing video failed", it) }
        runCatching {
            if (active?.isOnPreview == true) active.stopPreview(removeCallbacks = true)
            if (active?.isStreaming == true) active.stopStream()
            active?.release()
        }
        // Anything the muxer never handed back (e.g. teardown raced a segment switch) is unplayable.
        videoSegments.keys.toList().forEach { index ->
            videoSegments.remove(index)?.let { VideoOutputManager.abandon(appContext, it) }
        }
        config = null
        cameraOutputSize = null
        lastFocusDistance = null
        lastIso = null
        lastExposureTimeNs = null
        if (!preservePreview) previewView = null
        if (finalState != null) {
            _state.value = finalState.copy(
                recordingVideo = false,
                videoSegment = 0,
                overheated = false,
                cameraLocks = CameraLocks(),
                manualExposure = null,
                manualExposureRange = null,
                backgroundBlur = false,
                backgroundBlurSupported = false
            )
        }
    }

    fun attachPreview(surfaceView: SurfaceView) {
        executor.execute {
            if (previewView === surfaceView) {
                startPreviewIfReady(surfaceView)
                return@execute
            }
            val active = stream
            if (active?.isOnPreview == true) runCatching {
                active.stopPreview(removeCallbacks = true)
            }
            previewView = surfaceView
            startPreviewIfReady(surfaceView)
        }
    }

    fun detachPreview() {
        executor.execute {
            val active = stream
            if (active?.isOnPreview == true) runCatching {
                active.stopPreview(removeCallbacks = true)
            }
            previewView = null
        }
    }

    private fun startPreviewIfReady(surfaceView: SurfaceView) {
        val active = stream ?: return
        val usesCamera = config?.videoMode?.let {
            it == LiveVideoMode.BACK_CAMERA || it == LiveVideoMode.FRONT_CAMERA
        } == true
        if (!usesCamera || active.isOnPreview) return
        runCatching {
            active.startPreview(surfaceView, autoHandle = true)
        }.onFailure { Log.e(TAG, "Camera preview failed", it) }
    }

    fun switchCamera() {
        executor.execute {
            val camera = stream?.videoSource as? Camera2Source ?: return@execute
            onCameraControl {
                runCatching { camera.switchCamera() }
                // The other camera starts with automatic exposure, focus and white balance.
                lastFocusDistance = null
                lastIso = null
                lastExposureTimeNs = null
                _state.update {
                    it.copy(cameraLocks = CameraLocks(), manualExposure = null,
                        zoom = 1f, zoomRange = readZoomRange(camera),
                        manualFocus = null, minFocusDiopters = readMinFocusDiopters(camera),
                        manualExposureRange = readManualExposureRange(camera),
                        backgroundBlur = false, backgroundBlurSupported = bokehZoomRange(camera) != null)
                }
            }
        }
    }

    fun release() {
        userStopping = true
        executor.submit { stopInternal(LiveStreamState()) }.get()
        executor.shutdownNow()
        cameraControlThread.quitSafely()
    }

    override fun onConnectionStarted(url: String) = Unit

    override fun onConnectionSuccess() {
        executor.execute { connectionSucceeded() }
    }

    private fun connectionSucceeded() {
        val current = config ?: return
        Log.i(TAG, "Connected to ${current.platform.label}")
        // RootEncoder only refills its retry budget on a user stop, so without this every
        // network blip in a multi-hour set permanently spends one attempt until the stream dies.
        stream?.getStreamClient()?.setReTries(MAX_RECONNECT_ATTEMPTS)
        _state.update { state ->
            state.copy(
                status = LiveStreamStatus.CONNECTING,
                message = "RTMP conectado; comprobando audio y vídeo",
                platform = current.platform,
                videoMode = current.videoMode,
                startedAtMillis = state.startedAtMillis.takeIf { it > 0 } ?: SystemClock.elapsedRealtime()
            )
        }
        progressFuture?.cancel(false)
        progressWatchdog.reset(SystemClock.elapsedRealtime())
        progressFuture = executor.scheduleWithFixedDelay({
            val active = stream ?: return@scheduleWithFixedDelay
            val state = _state.value
            if (state.status != LiveStreamStatus.LIVE) return@scheduleWithFixedDelay
            val client = active.getStreamClient()
            progressWatchdog.failure(SystemClock.elapsedRealtime(), state.audioPcmBytes,
                client.getSentAudioFrames(), client.getSentVideoFrames())?.let { failure ->
                stopInternal(state.copy(status = LiveStreamStatus.ERROR, message = failure))
            }
        }, 1, 1, TimeUnit.SECONDS)
        validationFuture?.cancel(false)
        validationFuture = executor.schedule({
            val state = _state.value
            if (state.status == LiveStreamStatus.CONNECTING) {
                stopInternal(
                    state.copy(
                        status = LiveStreamStatus.ERROR,
                        message = mediaValidationFailure(state)
                    )
                )
            }
        }, 15, TimeUnit.SECONDS)
    }

    override fun onConnectionFailed(reason: String) {
        val active = stream ?: return
        val current = config ?: return
        val retrying = runCatching {
            active.getStreamClient().reTry(RECONNECT_DELAY_MS, reason, null)
        }.getOrDefault(false)
        if (retrying) {
            _state.update { it.copy(
                status = LiveStreamStatus.RECONNECTING,
                message = "Conexión interrumpida. Reconectando..."
            ) }
        } else {
            val safeReason = reason.replace(current.streamKey, "***").take(160)
            Log.e(TAG, "Livestream connection failed: $safeReason")
            executor.execute {
                stopInternal(
                    LiveStreamState(
                        LiveStreamStatus.ERROR,
                        "Falló la conexión de la emisión: $safeReason",
                        current.platform,
                        current.videoMode
                    )
                )
            }
        }
    }

    override fun onNewBitrate(bitrate: Long) {
        val active = stream ?: return
        val client = active.getStreamClient()
        if (_state.value.status == LiveStreamStatus.LIVE) {
            adaptiveVideoBitrate?.onSample(client.hasCongestion())?.let { video ->
                Log.i(TAG, "Adaptive video bitrate: ${video / 1000} kbps")
                runCatching { active.setVideoBitrateOnFly(video) }
            }
        }
        _state.update { current ->
            if (!current.isActive) {
                current
            } else {
                val audioSent = client.getSentAudioFrames()
                val videoSent = client.getSentVideoFrames()
                val mediaReady = audioSent > 0 && videoSent > 0
                if (mediaReady) {
                    validationFuture?.cancel(false)
                    validationFuture = null
                }
                current.copy(
                    status = if (mediaReady) LiveStreamStatus.LIVE else current.status,
                    bitrateBitsPerSecond = bitrate,
                    droppedAudioFrames = client.getDroppedAudioFrames(),
                    droppedVideoFrames = client.getDroppedVideoFrames(),
                    audioFramesSent = audioSent,
                    videoFramesSent = videoSent,
                    cameraFramesCaptured = cameraFramesCaptured.get(),
                    message = when {
                        mediaReady -> "Audio y vídeo emitiéndose"
                        current.audioPcmBytes == 0L -> "RTMP conectado; esperando audio de la mesa"
                        audioSent == 0L -> "Audio de la mesa recibido; esperando paquetes AAC"
                        current.videoMode != LiveVideoMode.ARTWORK && !current.cameraOpened ->
                            "AAC listo; esperando la cámara"
                        else -> "AAC listo; esperando paquetes H.264"
                    }
                )
            }
        }
    }

    override fun onDisconnect() {
        if (userStopping) {
            _state.value = LiveStreamState()
        } else {
            executor.execute {
                val state = _state.value
                if (state.isActive && !userStopping) {
                    stopInternal(state.copy(status = LiveStreamStatus.ERROR, message = "Directo desconectado"))
                }
            }
        }
    }

    override fun onAuthError() {
        val current = config ?: return
        Log.e(TAG, "${current.platform.label} rejected stream credentials")
        executor.execute {
            stopInternal(
                LiveStreamState(
                    LiveStreamStatus.ERROR,
                    "${current.platform.label} rechazó la clave de emisión",
                    current.platform,
                    current.videoMode
                )
            )
        }
    }

    override fun onAuthSuccess() = Unit

    private fun createVideoSource(
        config: LiveStreamConfig,
        onFailure: (String) -> Unit
    ): VideoSource = when (config.videoMode) {
        LiveVideoMode.ARTWORK -> ArtworkVideoSource(
            appContext,
            config.artworkUri.orEmpty(),
            onFailure
        )
        LiveVideoMode.BACK_CAMERA -> createCameraSource(front = false, onFailure)
        LiveVideoMode.FRONT_CAMERA -> createCameraSource(front = true, onFailure)
    }

    private fun createCameraSource(front: Boolean, onFailure: (String) -> Unit): Camera2Source =
        Camera2Source(appContext).apply {
            if (front) switchCamera()
            setCameraCallback(object : CameraCallbacks {
                override fun onCameraChanged(facing: CameraHelper.Facing) = Unit

                override fun onCameraError(error: String) {
                    onFailure("Falló la cámara: $error")
                }

                override fun onCameraOpened() {
                    val range = readManualExposureRange(this@apply)
                    val blur = bokehZoomRange(this@apply) != null
                    val stabilization = stabilizationSupported(this@apply)
                    // A (re)opened camera starts with automatic exposure, focus, colour and no blur.
                    val evRange = readExposureCompensation(this@apply)
                    _state.update {
                        it.copy(cameraOpened = true, manualExposureRange = range, backgroundBlurSupported = blur,
                            cameraLocks = CameraLocks(), manualExposure = null, backgroundBlur = false,
                            stabilizationSupported = stabilization, stabilization = false,
                            cameraFps = if (config?.shootingMode == ShootingMode.CLUB_PRO) targetFps else cameraFps,
                            whiteBalanceKelvin = null, whiteBalanceExact = false, whiteBalanceLabel = "AWB",
                            exposureCompensationEv = 0f, exposureCompensationRange = evRange, focusPoint = null,
                            zoom = 1f, zoomRange = readZoomRange(this@apply),
                            manualFocus = null, minFocusDiopters = readMinFocusDiopters(this@apply))
                    }
                    config?.shootingMode?.let { applyShootingMode(it) }
                }

                override fun onCameraDisconnected() {
                    onFailure("Cámara desconectada")
                }
            })
            enableFrameCaptureCallback(object : FrameCapturedCallback {
                override fun onFrameCaptured(frameNumber: Long, timestamp: Long) {
                    cameraFramesCaptured.incrementAndGet()
                }
            })
            setCustomOnCaptureCompletedCallback { _, _, result ->
                result.get(CaptureResult.LENS_FOCUS_DISTANCE)?.let { lastFocusDistance = it }
                result.get(CaptureResult.SENSOR_SENSITIVITY)?.let { hudIso = it }
                result.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { hudExposureNs = it }
                updateHud()
                if (_state.value.manualExposure == null) {
                    result.get(CaptureResult.SENSOR_SENSITIVITY)?.let { lastIso = it }
                    result.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { lastExposureTimeNs = it }
                }
            }
        }

    private fun videoFps(config: LiveStreamConfig): Int =
        if (config.videoMode == LiveVideoMode.ARTWORK) 15 else cameraFps

    /**
     * True if the first back (or front) camera offers a [fps] target range and can deliver
     * [width]x[height] that fast to a SurfaceTexture. Checked directly: RootEncoder's
     * getMaxSupportedFps() misreads frame durations shorter than 10 ms (120 fps cameras).
     */
    private fun cameraSupportsFps(front: Boolean, width: Int, height: Int, fps: Int): Boolean = runCatching {
        val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val facing = if (front) CameraMetadata.LENS_FACING_FRONT else CameraMetadata.LENS_FACING_BACK
        val id = manager.cameraIdList.firstOrNull {
            manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == facing
        } ?: return@runCatching false
        val characteristics = manager.getCameraCharacteristics(id)
        val ranges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?: return@runCatching false
        if (ranges.none { it.upper == fps }) return@runCatching false
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?: return@runCatching false
        val minFrameNs = map.getOutputMinFrameDuration(
            android.graphics.SurfaceTexture::class.java, android.util.Size(width, height))
        minFrameNs in 1..(1_000_000_000L / fps + 100_000L)
    }.onFailure { Log.e(TAG, "Checking $fps fps support failed", it) }.getOrDefault(false)

    /**
     * Streaming + saving video uses a second encoder for the file at [recordBitrate], so the
     * adaptive stream bitrate never lowers the saved quality. Phone-only uses one encoder.
     */
    private fun prepareVideo(candidate: RtmpStream, config: LiveStreamConfig, recordVideo: Boolean): Boolean {
        // Phone video may use HEVC; each size tries HEVC first and keeps H.264 as a fallback, so
        // a refused HEVC encoder never costs resolution. Streams stay H.264 for the platforms.
        val codecs = if (config.hevc && !config.streams) listOf(VideoCodec.H265, VideoCodec.H264)
            else listOf(VideoCodec.H264)
        return liveVideoProfiles(config.videoMode, config.portrait, config.quality).any { profile ->
            codecs.any { codec -> prepareVideoProfile(candidate, config, recordVideo, profile, codec) }
        }
    }

    private fun prepareVideoProfile(
        candidate: RtmpStream,
        config: LiveStreamConfig,
        recordVideo: Boolean,
        profile: LiveVideoProfile,
        codec: VideoCodec
    ): Boolean {
        val separateRecordEncoder = recordVideo && config.streams
        val prepared = runCatching {
            candidate.setVideoCodec(codec)
            candidate.prepareVideo(
                width = profile.sourceWidth,
                height = profile.sourceHeight,
                bitrate = if (config.streams) config.videoBitrate else recordBitrate,
                fps = videoFps(config),
                iFrameInterval = 2,
                rotation = profile.rotation,
                recordWidth = if (separateRecordEncoder) profile.sourceWidth else 0,
                recordHeight = if (separateRecordEncoder) profile.sourceHeight else 0,
                recordBitrate = recordBitrate
            )
        }.getOrDefault(false)
        if (prepared) {
            cameraOutputSize = android.util.Size(profile.sourceWidth, profile.sourceHeight)
            val label = if (codec == VideoCodec.H265) "HEVC" else "H.264"
            val shortSide = minOf(profile.sourceWidth, profile.sourceHeight)
            val sizeLabel = when {
                shortSide >= 2160 -> "4K"
                shortSide >= 1440 -> "1440p"
                shortSide >= 1080 -> "1080p"
                shortSide >= 720 -> "720p"
                else -> "${shortSide}p"
            }
            _state.update { it.copy(videoCodecLabel = label, videoSizeLabel = sizeLabel) }
            Log.i(
                TAG,
                "$label output ${profile.encodedWidth}x${profile.encodedHeight} at ${videoFps(config)}fps " +
                    "(target $targetFps) / ${(if (config.streams) config.videoBitrate else recordBitrate) / 1000} kbps" +
                    if (separateRecordEncoder) " + file ${recordBitrate / 1000} kbps" else ""
            )
        }
        return prepared
    }
}

internal data class LiveVideoProfile(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val rotation: Int
) {
    val encodedWidth: Int
        get() = if (rotation == 90 || rotation == 270) sourceHeight else sourceWidth
    val encodedHeight: Int
        get() = if (rotation == 90 || rotation == 270) sourceWidth else sourceHeight
}

internal fun liveVideoProfiles(
    videoMode: LiveVideoMode,
    portrait: Boolean,
    quality: LiveStreamQuality = LiveStreamQuality.P720
): List<LiveVideoProfile> {
    val rotation = if (portrait) 90 else 0
    // The requested quality leads; classic sizes remain as encoder-capability fallbacks.
    val sizes = buildList {
        add(quality.width to quality.height)
        // A phone that cannot open the camera or encoder at 4K/1440p still records Full HD.
        if (quality.height > 1080) add(1920 to 1080)
        add(1280 to 720)
        if (videoMode != LiveVideoMode.ARTWORK) add(640 to 480)
    }.distinct()
    return sizes.map { (width, height) -> LiveVideoProfile(width, height, rotation) }
}

internal fun mediaValidationFailure(state: LiveStreamState): String = when {
    state.audioPcmBytes == 0L -> "No llegó audio de la mesa al codificador"
    state.audioFramesSent == 0L -> "El codificador AAC no produjo paquetes"
    state.usesCamera && !state.cameraOpened -> "La cámara no se abrió"
    state.videoFramesSent == 0L -> "El codificador H.264 no produjo paquetes"
    else -> "Se agotó el tiempo comprobando audio y vídeo"
}

private fun CodecTypeError.label(): String = when (this) {
    CodecTypeError.AUDIO_CODEC -> "AAC"
    CodecTypeError.VIDEO_CODEC -> "H.264"
}
