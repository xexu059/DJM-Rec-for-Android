package com.audiopro.djmrec.streaming

/** Bitrates, segment length and storage rules for MP4 video saved to the phone. */
object VideoRecordingPolicy {
    /**
     * Personal build: each recording is one complete MP4, from Record to Stop. Android's
     * MPEG4Writer only caps files at 4 GB on FAT32 (it sizes the limit from the filesystem and
     * writes 64-bit co64 offsets), so internal storage takes files of any length. Trade-off:
     * MediaMuxer writes the MP4 index on close, so if the app is killed mid-take that video is
     * lost (the audio set has its own crash recovery).
     */
    const val SPLIT_MINUTES = 10

    /** Whole take in one file, or (when [split]) a new file every [SPLIT_MINUTES] minutes. */
    fun segmentDurationUs(split: Boolean): Long =
        if (split) SPLIT_MINUTES * 60L * 1_000_000L else Long.MAX_VALUE
    /** The file gets the full mixer quality even when the stream uses less. */
    const val AUDIO_BITRATE = 320_000
    /** Video stops below this, leaving the space to the lossless audio recording. */
    const val MIN_FREE_BYTES = 1_000_000_000L
    const val WARN_MINUTES = 30L

    /** Saved-file bitrate, independent of (and higher than) the adaptive stream bitrate. */
    fun recordBitrate(height: Int): Int = when {
        height >= 2160 -> 48_000_000
        height >= 1440 -> 20_000_000
        height >= 1080 -> 12_000_000
        else -> 8_000_000
    }

    fun bytesPerSecond(videoBitrate: Int): Long = (videoBitrate.toLong() + AUDIO_BITRATE) / 8

    fun gigabytesPerHour(videoBitrate: Int): Double = bytesPerSecond(videoBitrate) * 3600 / 1e9

    /** Minutes of video that fit before [MIN_FREE_BYTES] is reached. */
    fun minutesRemaining(freeBytes: Long, videoBitrate: Int): Long =
        (freeBytes - MIN_FREE_BYTES).coerceAtLeast(0) / bytesPerSecond(videoBitrate) / 60

    fun storageSummary(freeBytes: Long, videoBitrate: Int): String {
        val perHour = String.format(java.util.Locale.US, "%.1f", gigabytesPerHour(videoBitrate))
        if (freeBytes == Long.MAX_VALUE) return "Unos $perHour GB por hora de vídeo."
        val minutes = minutesRemaining(freeBytes, videoBitrate)
        return "Unos $perHour GB por hora de vídeo; caben ${minutes / 60} h ${minutes % 60} min en este móvil."
    }
}
