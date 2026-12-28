package com.tubeshield.app.player

import java.net.URI
import java.util.Locale

/**
 * Pure Kotlin decision & estimation helpers for TubeShield's Audio-Only Full Data Saver Mode.
 */
object DataSaverHelper {

    const val BITRATE_ULTRA = "ultra"       // ~48 kbps HE-AAC / ~50 kbps Opus (~22 MB/hr)
    const val BITRATE_STANDARD = "standard" // ~128 kbps AAC (~57 MB/hr)

    // Baseline typical mobile video stream bitrate (~480p video + audio ≈ 950 kbps)
    private const val TYPICAL_VIDEO_KBPS = 950.0

    fun normalizeBitrateMode(raw: String?): String {
        return when (raw?.trim()?.lowercase(Locale.ROOT)) {
            BITRATE_STANDARD -> BITRATE_STANDARD
            else -> BITRATE_ULTRA
        }
    }

    fun targetKbpsLabel(bitrateMode: String): String {
        return if (normalizeBitrateMode(bitrateMode) == BITRATE_STANDARD) "128 kbps" else "48 kbps"
    }

    // Known YouTube video-only & muxed video itags (used to guarantee zero video bytes in Audio-Only mode)
    private val VIDEO_ITAGS = setOf(
        17, 18, 22, 36, 37, 38, 43, 82, 83, 84, 85,
        133, 134, 135, 136, 137, 138, 160, 212,
        242, 243, 244, 245, 246, 247, 248, 264, 266, 271, 272, 278,
        298, 299, 302, 303, 308, 313, 315,
        330, 331, 332, 333, 334, 335, 336, 337,
        394, 395, 396, 397, 398, 399, 400, 401, 571,
        694, 695, 696, 697, 698, 699, 700, 701, 702
    )

    private val ITAG_QUERY_REGEX = Regex("""(?:^|[&?])itag=(\d+)""")

    /**
     * Ranks all direct audio-only streams for Android's MediaPlayer with automatic fallback order:
     * - MP4/AAC (m4a) streams come first for universal Android 7–15 hardware decoding.
     * - WebM/Opus streams follow as fallback if MP4 fails on a given client/device.
     * - In [BITRATE_ULTRA], lowest bitrate comes first (~31–50 kbps, saves ~94–97% data).
     * - In [BITRATE_STANDARD], closest to ~128 kbps comes first (capped <= 160 kbps preferred).
     */
    fun rankAudioStreams(
        candidates: List<com.tubeshield.app.download.VideoFormatOption>,
        bitrateMode: String
    ): List<com.tubeshield.app.download.VideoFormatOption> {
        val seenUrls = HashSet<String>()
        val audioOnly = candidates.filter {
            (it.isAudioOnly || it.mimeType.startsWith("audio/", ignoreCase = true)) &&
                it.url.isNotBlank() &&
                seenUrls.add(it.url)
        }
        if (audioOnly.isEmpty()) return emptyList()

        val mode = normalizeBitrateMode(bitrateMode)
        val isMp4: (com.tubeshield.app.download.VideoFormatOption) -> Int = {
            if (com.tubeshield.app.download.VideoDownloadHelper.isMp4AacAudio(it.mimeType) ||
                it.mimeType.startsWith("audio/mp4", ignoreCase = true)
            ) 0 else 1
        }

        return if (mode == BITRATE_ULTRA) {
            audioOnly.sortedWith(
                compareBy<com.tubeshield.app.download.VideoFormatOption>(isMp4)
                    .thenBy { if (it.audioKbps > 0) it.audioKbps else Int.MAX_VALUE }
                    .thenBy { if (it.contentLengthBytes > 0L) it.contentLengthBytes else Long.MAX_VALUE }
            )
        } else {
            audioOnly.sortedWith(
                compareBy<com.tubeshield.app.download.VideoFormatOption>(isMp4)
                    .thenBy { if (it.audioKbps > 160) 1 else 0 }
                    .thenBy {
                        val k = it.audioKbps
                        if (k <= 0) 999 else kotlin.math.abs(k - 128)
                    }
            )
        }
    }

    /**
     * Picks the best direct audio-only stream for Android's MediaPlayer:
     * - Prefers MP4/AAC (m4a) because MediaPlayer supports it on every Android 7–15 device.
     * - In [BITRATE_ULTRA], selects the smallest bitrate (~31–48 kbps `itag 599/139`) to save ~94–97% data.
     * - In [BITRATE_STANDARD], selects ~128 kbps (`itag 140`) or closest stream <= 160 kbps.
     */
    fun pickBestAudioStream(
        candidates: List<com.tubeshield.app.download.VideoFormatOption>,
        bitrateMode: String
    ): com.tubeshield.app.download.VideoFormatOption? {
        return rankAudioStreams(candidates, bitrateMode).firstOrNull()
    }

    /**
     * Estimates bytes saved over [elapsedSeconds] when streaming audio-only at [audioKbps]
     * compared to a typical mobile YouTube video stream (~950 kbps).
     */
    fun estimateBytesSaved(elapsedSeconds: Double, audioKbps: Int): Long {
        if (!elapsedSeconds.isFinite() || elapsedSeconds <= 0.0) return 0L
        val safeAudioKbps = audioKbps.coerceIn(24, 256).toDouble()
        val savedKbps = (TYPICAL_VIDEO_KBPS - safeAudioKbps).coerceAtLeast(0.0)
        // kbps * 1000 / 8 = bytes/sec
        return ((savedKbps * 1000.0 / 8.0) * elapsedSeconds).toLong().coerceAtLeast(0L)
    }

    fun estimateSavingsPercent(audioKbps: Int): Int {
        val safeAudioKbps = audioKbps.coerceIn(24, 256).toDouble()
        val pct = ((TYPICAL_VIDEO_KBPS - safeAudioKbps) / TYPICAL_VIDEO_KBPS) * 100.0
        return pct.toInt().coerceIn(0, 98)
    }

    fun formatDataSaved(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            safe >= gb -> String.format(Locale.US, "%.2f GB", safe / gb)
            safe >= mb -> String.format(Locale.US, "%.1f MB", safe / mb)
            safe >= kb -> String.format(Locale.US, "%.0f KB", safe / kb)
            else -> "0 KB"
        }
    }

    /**
     * Returns true when a WebView request should be blocked by Audio-Only Full Data Saver.
     *
     * - Blocks YouTube storyboards (`i.ytimg.com/sb/`), animated hover previews (`an_webp/`).
     * - When [blockMediaStreams] is true (native AudioOnlyPlayer active), blocks ALL WebView
     *   `googlevideo.com/videoplayback` streams (zero WebView video/audio bytes downloaded).
     * - When [blockVideoOnly] is true (even during WebView fallback), strictly blocks `mime=video`
     *   and video itag streams while allowing `mime=audio` streams through.
     * - When [blockImages] is true, also blocks thumbnail/avatar image assets.
     */
    fun shouldBlockForDataSaver(
        rawUrl: String?,
        audioOnlyEnabled: Boolean,
        blockMediaStreams: Boolean,
        blockImages: Boolean,
        blockVideoOnly: Boolean = false
    ): Boolean {
        if (!audioOnlyEnabled || rawUrl.isNullOrBlank()) return false

        val lower = rawUrl.lowercase(Locale.US)
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) return false

        val uri = try {
            URI(rawUrl)
        } catch (_: Exception) {
            return false
        }
        val host = uri.host?.lowercase(Locale.US)?.trimEnd('.') ?: return false
        val path = uri.rawPath?.lowercase(Locale.US) ?: ""
        val query = uri.rawQuery?.lowercase(Locale.US) ?: ""

        // 1. Always block storyboards & animated webp previews in Data Saver mode
        if (matchesDomain(host, "ytimg.com")) {
            if (path.startsWith("/sb/") || path.contains("/an_webp/") || path.contains("/hq720_custom")) {
                return true
            }
            if (blockImages && (path.startsWith("/vi/") || path.startsWith("/vi_webp/") || path.startsWith("/an/"))) {
                return true
            }
        }
        if (blockImages && (matchesDomain(host, "ggpht.com") || matchesDomain(host, "googleusercontent.com"))) {
            if (path.contains("=s") || path.contains("=w") || path.endsWith(".jpg") || path.endsWith(".webp") || path.endsWith(".png")) {
                return true
            }
        }

        // 2. Block WebView googlevideo video/audio streams when native Audio-Only player is active,
        //    or strictly block video streams while allowing audio-only during WebView fallback.
        if (matchesDomain(host, "googlevideo.com")) {
            if (blockMediaStreams) {
                if (path.contains("/videoplayback") ||
                    query.contains("mime=video") || query.contains("mime%3dvideo") ||
                    query.contains("mime=audio") || query.contains("mime%3daudio")
                ) {
                    return true
                }
            } else if (blockVideoOnly) {
                val isVideoMime = query.contains("mime=video") || query.contains("mime%3dvideo")
                val isAudioMime = query.contains("mime=audio") || query.contains("mime%3daudio")
                if (isVideoMime) return true
                if (!isAudioMime) {
                    val itag = ITAG_QUERY_REGEX.find(query)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    if (itag != null && itag in VIDEO_ITAGS) return true
                }
            }
        }

        // 3. Block YouTube preview/storyboard endpoints
        if (matchesDomain(host, "youtube.com") && path.contains("/api/stats/qoe")) {
            // Leave playback init intact; only skip heavy extra preview assets
            return false
        }

        return false
    }

    private fun matchesDomain(host: String, domain: String): Boolean {
        return host == domain || host.endsWith(".$domain")
    }

    /**
     * Parses a `?t=` query param from a YouTube URL (supports `65`, `65s`, `1m30s`, `1h2m3s`).
     */
    fun parseStartSecondsFromUrl(rawUrl: String?): Int {
        if (rawUrl.isNullOrBlank()) return 0
        val uri = try {
            URI(rawUrl)
        } catch (_: Exception) {
            return 0
        }
        val query = uri.rawQuery ?: return 0
        val tValue = query.split('&')
            .firstOrNull { it.startsWith("t=") || it.startsWith("start=") }
            ?.substringAfter('=')
            ?.lowercase(Locale.US)
            ?.trim()
            ?: return 0

        tValue.toIntOrNull()?.let { return it.coerceAtLeast(0) }

        val regex = Regex("""^(?:(\d+)h)?(?:(\d+)m)?(?:(\d+)s?)?$""")
        val m = regex.matchEntire(tValue) ?: return 0
        val h = m.groupValues[1].toIntOrNull() ?: 0
        val min = m.groupValues[2].toIntOrNull() ?: 0
        val sec = m.groupValues[3].toIntOrNull() ?: 0
        return (h * 3600 + min * 60 + sec).coerceAtLeast(0)
    }

    fun buildSeekUrl(videoId: String, positionSeconds: Int): String {
        val id = videoId.trim()
        if (!com.tubeshield.app.data.WatchHistoryHelper.isValidVideoId(id)) {
            return "https://m.youtube.com"
        }
        val pos = positionSeconds.coerceAtLeast(0)
        return if (pos >= 5) {
            "https://m.youtube.com/watch?v=$id&t=${pos}s"
        } else {
            "https://m.youtube.com/watch?v=$id"
        }
    }
}
