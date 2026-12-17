package com.audiopro.djmrec.streaming

import java.net.URI

enum class LivePlatform(
    val label: String,
    val defaultServerUrl: String,
    val setupHint: String,
    val setupUrl: String?
) {
    YOUTUBE(
        "YouTube",
        "rtmps://a.rtmps.youtube.com/live2",
        "Conecta Google para crear automáticamente una emisión privada, oculta o pública.",
        "https://studio.youtube.com/"
    ),
    MIXCLOUD(
        "Mixcloud",
        "rtmp://rtmp.mixcloud.com/broadcast",
        "Necesitas Mixcloud Pro. Abre su configuración y pega la clave reutilizable.",
        "https://www.mixcloud.com/live/new/"
    ),
    CUSTOM("Personalizado", "", "Introduce los datos del servidor RTMP o RTMPS.", null),
    /** No stream: camera video with mixer audio is only saved to the phone. */
    LOCAL("Solo móvil (grabar vídeo)", "", "Guarda el vídeo de la cámara con el audio de la mesa en Movies/DJMRec. No se emite nada.", null)
}

enum class LiveVideoMode(val label: String) {
    ARTWORK("Imagen propia"),
    BACK_CAMERA("Cámara trasera"),
    FRONT_CAMERA("Cámara frontal")
}

/**
 * Concrete stream quality: encoder source size + video bitrate. Presets are named by
 * their resolution (720p/1080p/1440p); Custom carries the user-chosen size and a
 * 5-30 Mbps bitrate. [detail] renders resolution + bitrate for buttons and summaries.
 */
data class LiveStreamQuality(
    val id: String,
    val label: String,
    val width: Int,
    val height: Int,
    val videoBitrate: Int,
    val preset: Boolean = true
) {
    val detail: String
        get() = (if (preset) "" else "Personalizada \u00b7 ") + "${height}p \u00b7 ${videoBitrate / 1_000_000} Mbps"

    companion object {
        val P720 = LiveStreamQuality("720", "720p", 1280, 720, 5_000_000)
        val P1080 = LiveStreamQuality("1080", "1080p", 1920, 1080, 8_000_000)
        val P1440 = LiveStreamQuality("1440", "1440p", 2560, 1440, 15_000_000)
        /** 4K: phone recording only, at the 48 Mbps of [VideoRecordingPolicy.recordBitrate]. */
        val P2160 = LiveStreamQuality("2160", "4K", 3840, 2160, 48_000_000)
        val PRESETS = listOf(P720, P1080, P1440)
        /** Phone-only recording also offers 4K, which is too heavy to stream. */
        val LOCAL_PRESETS = PRESETS + P2160
    }
}

data class LiveStreamConfig(
    val platform: LivePlatform,
    val serverUrl: String,
    val streamKey: String,
    val videoMode: LiveVideoMode,
    val portrait: Boolean,
    val artworkUri: String? = null,
    val audioBitrate: Int = when (platform) {
        LivePlatform.YOUTUBE -> 128_000
        LivePlatform.MIXCLOUD -> 320_000
        else -> 256_000
    },
    val quality: LiveStreamQuality = LiveStreamQuality.P720,
    /** Also save camera video + mixer audio as MP4 segments in Movies/DJMRec. */
    val recordVideo: Boolean = platform == LivePlatform.LOCAL,
    /** Start the normal lossless audio recording together with the stream. */
    val alsoRecordAudio: Boolean = true,
    /**
     * Phone-only recording opens the camera as a preview first; video (and the audio set, with
     * [alsoRecordAudio]) starts only when the user presses Record, and stopping returns to the
     * preview for the next clip.
     */
    val previewFirst: Boolean = false,
    /** Camera frame rate asked for; 60 falls back to 30 where the camera cannot deliver it. */
    val fps: Int = 30,
    /** Save video in parts of [VideoRecordingPolicy.SPLIT_MINUTES] instead of one whole file. */
    val splitVideo: Boolean = false,
    /** Save phone video as HEVC (H.265); falls back to H.264 if the encoder refuses. */
    val hevc: Boolean = false,
    val shootingMode: ShootingMode = ShootingMode.NORMAL,
    val filter: CameraFilter = CameraFilter.NATURAL
) {
    /** Video bitrate follows the selected [quality] preset. */
    val videoBitrate: Int
        get() = quality.videoBitrate

    /** False for [LivePlatform.LOCAL], which only records video to the phone. */
    val streams: Boolean
        get() = platform != LivePlatform.LOCAL

    fun endpoint(): String {
        require(streams) { "La grabación en el móvil no tiene destino de emisión" }
        val server = serverUrl.trim().trimEnd('/')
        val key = streamKey.trim().trimStart('/')
        require(server.startsWith("rtmp://") || server.startsWith("rtmps://")) {
            "La URL del servidor debe empezar por rtmp:// o rtmps://"
        }
        require(runCatching { URI(server).host }.getOrNull()?.isNotBlank() == true) {
            "Introduce una URL de servidor RTMP válida"
        }
        require(key.isNotEmpty()) { "La clave de emisión es obligatoria" }
        require(!key.any(Char::isWhitespace)) { "La clave de emisión no puede tener espacios" }
        return "$server/$key"
    }
}

enum class LiveStreamStatus {
    IDLE,
    PREPARING,
    CONNECTING,
    RECONNECTING,
    LIVE,
    ERROR
}

data class LiveStreamState(
    val status: LiveStreamStatus = LiveStreamStatus.IDLE,
    val message: String = "Listo para emitir",
    val platform: LivePlatform? = null,
    val videoMode: LiveVideoMode = LiveVideoMode.ARTWORK,
    val bitrateBitsPerSecond: Long = 0,
    val droppedAudioFrames: Long = 0,
    val droppedVideoFrames: Long = 0,
    val audioFramesSent: Long = 0,
    val videoFramesSent: Long = 0,
    val cameraFramesCaptured: Long = 0,
    val cameraOpened: Boolean = false,
    val audioPcmBytes: Long = 0,
    val audioPeakDb: Float = -60f,
    val startedAtMillis: Long = 0,
    /** MP4 video is being saved to the phone (with or without a stream). */
    val recordingVideo: Boolean = false,
    /** 1-based index of the MP4 segment being written. */
    val videoSegment: Int = 0,
    /** The saved video is split into parts (otherwise one whole file). */
    val videoSplit: Boolean = false,
    val videoStartedAtMillis: Long = 0,
    /** Storage/recording warning for the video file, shown next to the stream status. */
    val videoMessage: String? = null,
    /** Frame rate and bitrate are reduced because the phone is overheating. */
    val overheated: Boolean = false,
    val cameraLocks: CameraLocks = CameraLocks(),
    /** The open camera can blur the background in video (Camera2 continuous bokeh). */
    val backgroundBlurSupported: Boolean = false,
    val backgroundBlur: Boolean = false,
    /** Electronic video stabilization (Camera2 CONTROL_VIDEO_STABILIZATION_MODE). */
    val stabilizationSupported: Boolean = false,
    val stabilization: Boolean = false,
    /** Frame rate the camera actually records at in this session. */
    val cameraFps: Int = 30,
    /** Live ISO, shutter and measured frame rate for the on-screen readout. */
    val hud: CameraHud = CameraHud(),
    val filter: CameraFilter = CameraFilter.NATURAL,
    val shootingMode: ShootingMode = ShootingMode.NORMAL,
    /** Fixed white balance in kelvin, or null for automatic. */
    val whiteBalanceKelvin: Int? = null,
    /** True when the camera takes an exact kelvin value; false when a nearby preset is used. */
    val whiteBalanceExact: Boolean = false,
    /** Exposure compensation in EV stops (automatic exposure only). */
    val exposureCompensationEv: Float = 0f,
    val exposureCompensationRange: ClosedFloatingPointRange<Float>? = null,
    /** Video codec of this session: "HEVC" or "H.264". */
    val videoCodecLabel: String = "H.264",
    /** Recorded resolution of this session: "4K", "1080p"... */
    val videoSizeLabel: String = "",
    /** White balance as shown: "AWB", "3800K", or "≈4000K" when a preset stands in. */
    val whiteBalanceLabel: String = "AWB",
    /** Tap-to-focus point in frame coordinates (0..1), shown as a ring; null when none. */
    val focusPoint: Pair<Float, Float>? = null,
    /** Fixed shutter + ISO chosen by the user; null while the camera sets exposure itself. */
    val manualExposure: ManualExposure? = null,
    /** What the open camera allows for manual exposure; null if it has no manual sensor control. */
    val manualExposureRange: ManualExposureRange? = null,
    /** True when the phone's microphone feeds the video because no mixer is connected. */
    val phoneMic: Boolean = false,
    /** Current zoom ratio (1 = main lens; below 1 = ultra-wide where the phone offers it). */
    val zoom: Float = 1f,
    /** Zoom ratios the open camera accepts; null until it opens. */
    val zoomRange: ClosedFloatingPointRange<Float>? = null,
    /** Manual focus distance in diopters (0 = infinity); null while focus is automatic. */
    val manualFocus: Float? = null,
    /** Closest focus in diopters the lens reaches; 0 = fixed-focus lens (no manual focus). */
    val minFocusDiopters: Float = 0f
) {
    val isActive: Boolean
        get() = status == LiveStreamStatus.PREPARING ||
            status == LiveStreamStatus.CONNECTING ||
            status == LiveStreamStatus.RECONNECTING ||
            status == LiveStreamStatus.LIVE

    val usesCamera: Boolean
        get() = videoMode == LiveVideoMode.BACK_CAMERA || videoMode == LiveVideoMode.FRONT_CAMERA

    /** Phone-only video recording: "live" means recording, nothing goes to viewers. */
    val localOnly: Boolean
        get() = platform == LivePlatform.LOCAL
}

/** Camera auto-adjustments frozen at their current values (club lights make them pump). */
data class CameraLocks(
    val exposure: Boolean = false,
    val focus: Boolean = false,
    val whiteBalance: Boolean = false
)

/** Manual exposure: shutter time in nanoseconds and sensor ISO, both held fixed. */
data class ManualExposure(val exposureTimeNs: Long, val iso: Int)

/**
 * Manual exposure limits of the open camera. [shutterTimesNs] holds only shutter speeds the
 * sensor supports that also fit inside one video frame.
 */
data class ManualExposureRange(
    val isoMin: Int,
    val isoMax: Int,
    val shutterTimesNs: List<Long>
) {
    fun clamp(exposure: ManualExposure): ManualExposure = ManualExposure(
        exposureTimeNs = shutterTimesNs.minByOrNull { kotlin.math.abs(it - exposure.exposureTimeNs) }
            ?: exposure.exposureTimeNs,
        iso = exposure.iso.coerceIn(isoMin, isoMax)
    )

    companion object {
        /**
         * Offered shutter speeds (1/x s). 1/50 and 1/100 do not flicker under lights on 50 Hz
         * power (Europe); 1/60 and 1/120 do the same on 60 Hz power (Americas).
         */
        val SHUTTER_DENOMINATORS = listOf(50, 60, 100, 120, 250)

        fun shutterLabel(exposureTimeNs: Long): String =
            "1/${(1_000_000_000.0 / exposureTimeNs).let { kotlin.math.round(it).toInt() }}"
    }
}
