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

    /**
     * Picks the best direct audio-only stream for Android's MediaPlayer:
     * - Prefers MP4/AAC (m4a) because MediaPlayer supports it on every Android 7–15 device.
     * - In [BITRATE_ULTRA], selects the smallest bitrate (~48 kbps `itag 139`) to save ~94% data.
     * - In [BITRATE_STANDARD], selects ~128 kbps (`itag 140`) or closest stream <= 160 kbps.
     */
    fun pickBestAudioStream(
        candidates: List<com.tubeshield.app.download.VideoFormatOption>,
        bitrateMode: String
    ): com.tubeshield.app.download.VideoFormatOption? {
        val audioOnly = candidates.filter {
            it.isAudioOnly || it.mimeType.startsWith("audio/", ignoreCase = true)
        }
        if (audioOnly.isEmpty()) return null

        val mp4Audio = audioOnly.filter {
            com.tubeshield.app.download.VideoDownloadHelper.isMp4AacAudio(it.mimeType) ||
                it.mimeType.startsWith("audio/mp4", ignoreCase = true)
        }
        val pool = if (mp4Audio.isNotEmpty()) mp4Audio else audioOnly
        val mode = normalizeBitrateMode(bitrateMode)

        return if (mode == BITRATE_ULTRA) {
            pool.minWithOrNull(
                compareBy<com.tubeshield.app.download.VideoFormatOption> {
                    if (it.audioKbps > 0) it.audioKbps else Int.MAX_VALUE
                }.thenBy {
                    if (it.contentLengthBytes > 0L) it.contentLengthBytes else Long.MAX_VALUE
                }
            )
        } else {
            // Standard: prefer ~128 kbps (e.g. itag 140), capped at 160 kbps so it still saves huge data
            pool.minWithOrNull(
                compareBy<com.tubeshield.app.download.VideoFormatOption> {
                    val k = it.audioKbps
                    if (k <= 0) 999 else kotlin.math.abs(k - 128)
                }.thenBy {
                    if (it.audioKbps > 160) 1 else 0
                }
            )
        }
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
     * - Blocks YouTube storyboards (`i.ytimg.com/sb/`), animated hover previews (`an_webp/`),
     *   and WebView `googlevideo.com/videoplayback` streams (when [blockMediaStreams] is true,
     *   i.e., native AudioOnlyPlayer handles the stream with zero video bytes downloaded).
     * - When [blockImages] is true, also blocks thumbnail/avatar image assets.
     */
    fun shouldBlockForDataSaver(
        rawUrl: String?,
        audioOnlyEnabled: Boolean,
        blockMediaStreams: Boolean,
        blockImages: Boolean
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
        if (host.endsWith("ytimg.com") || host == "i.ytimg.com") {
            if (path.startsWith("/sb/") || path.contains("/an_webp/") || path.contains("/hq720_custom")) {
                return true
            }
            if (blockImages && (path.startsWith("/vi/") || path.startsWith("/vi_webp/") || path.startsWith("/an/"))) {
                return true
            }
        }
        if (blockImages && (host.endsWith("ggpht.com") || host.endsWith("googleusercontent.com"))) {
            if (path.contains("=s") || path.contains("=w") || path.endsWith(".jpg") || path.endsWith(".webp") || path.endsWith(".png")) {
                return true
            }
        }

        // 2. Block WebView googlevideo video/audio streams when native Audio-Only player is active
        if (blockMediaStreams && (host.endsWith(".googlevideo.com") || host == "googlevideo.com")) {
            if (path.contains("/videoplayback") || query.contains("mime=video") || query.contains("mime=audio")) {
                return true
            }
        }

        // 3. Block YouTube preview/storyboard endpoints
        if (host.endsWith("youtube.com") && path.contains("/api/stats/qoe")) {
            // Leave playback init intact; only skip heavy extra preview assets
            return false
        }

        return false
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
        val pos = positionSeconds.coerceAtLeast(0)
        return if (pos >= 5) {
            "https://m.youtube.com/watch?v=$id&t=${pos}s"
        } else {
            "https://m.youtube.com/watch?v=$id"
        }
    }
}
