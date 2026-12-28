package com.tubeshield.app.download

import org.json.JSONArray
import java.util.Locale

data class ResolvedFormats(
    val videoOptions: List<VideoFormatOption>,
    val audioOptions: List<VideoFormatOption>
) {
    val allOptions: List<VideoFormatOption>
        get() = videoOptions + audioOptions

    val isEmpty: Boolean
        get() = videoOptions.isEmpty() && audioOptions.isEmpty()
}

data class VideoFormatOption(
    val url: String,
    val qualityLabel: String,
    val mimeType: String,
    val contentLengthBytes: Long = 0L,
    val itag: Int = 0,
    val videoId: String = "",
    val customUserAgent: String? = null,
    val origin: String? = null,
    val referer: String? = null,
    val includeCookies: Boolean = true,
    val isAudioOnly: Boolean = false,
    val isAdaptiveVideoOnly: Boolean = false,
    val pairedAudio: VideoFormatOption? = null,
    val clientName: String = "",
    val bitrate: Int = 0,
    val fps: Int = 0,
    val codecs: String = "",
    val height: Int = 0
) {
    val fileExtension: String
        get() = when {
            isAudioOnly && mimeType.contains("webm", ignoreCase = true) -> "webm"
            isAudioOnly -> "m4a"
            isAdaptiveVideoOnly -> "mp4"
            mimeType.contains("webm", ignoreCase = true) -> "webm"
            else -> "mp4"
        }

    val cleanMimeType: String
        get() = when {
            isAudioOnly && fileExtension == "m4a" -> "audio/mp4"
            isAudioOnly && fileExtension == "webm" -> "audio/webm"
            isAdaptiveVideoOnly -> "video/mp4"
            else -> mimeType.substringBefore(';').trim().ifBlank { "video/mp4" }
        }

    val estimatedTotalBytes: Long
        get() = if (isAdaptiveVideoOnly && pairedAudio != null && contentLengthBytes > 0L) {
            contentLengthBytes + pairedAudio.contentLengthBytes.coerceAtLeast(0L)
        } else {
            contentLengthBytes.coerceAtLeast(0L)
        }

    val effectiveHeight: Int
        get() = if (height > 0) height else VideoDownloadHelper.parseResolutionRank(qualityLabel)

    val audioKbps: Int
        get() = if (bitrate > 0) {
            ((bitrate + 500) / 1000).coerceAtLeast(1)
        } else {
            when (itag) {
                141 -> 256
                251 -> 160
                140 -> 128
                250 -> 70
                249 -> 50
                139 -> 48
                else -> 0
            }
        }

    val displayLabel: String
        get() {
            val ext = fileExtension.uppercase(Locale.US)
            val total = estimatedTotalBytes
            val sizePart = if (total > 0L) {
                " · ${VideoDownloadHelper.formatBytes(total)}"
            } else {
                ""
            }
            return if (isAudioOnly) {
                val kbpsPart = if (audioKbps > 0) " ${audioKbps} kbps" else ""
                "Audio · $ext$kbpsPart$sizePart"
            } else {
                val qLabel = qualityLabel.trim().ifBlank {
                    if (effectiveHeight > 0) "${effectiveHeight}p" else "Video"
                }
                val hdTag = if (effectiveHeight >= 1080) " HD" else ""
                "Video · $qLabel $ext$hdTag$sizePart"
            }
        }
}

object VideoDownloadHelper {

    fun parseFormatsJson(jsonStr: String?, videoId: String = ""): List<VideoFormatOption> {
        if (jsonStr.isNullOrBlank()) return emptyList()
        val array = try {
            JSONArray(jsonStr)
        } catch (_: Exception) {
            return emptyList()
        }

        val seenUrls = HashSet<String>()
        val result = mutableListOf<VideoFormatOption>()

        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val url = obj.optString("url", "").trim()
            if (!isDirectHttpUrl(url) || !seenUrls.add(url)) continue

            val qualityLabel = obj.optString("qualityLabel", "Video")
                .trim()
                .ifBlank { "Video" }
            val mimeType = obj.optString("mimeType", "video/mp4")
                .trim()
                .ifBlank { "video/mp4" }
            val contentLength = obj.optLong("contentLength", 0L).coerceAtLeast(0L)
            val itag = obj.optInt("itag", 0)
            val isAudio = obj.optBoolean("isAudioOnly", false) ||
                mimeType.startsWith("audio/", ignoreCase = true)
            val isAdaptive = obj.optBoolean("isAdaptiveVideoOnly", false)
            val bitrate = obj.optInt("bitrate", 0).coerceAtLeast(0)
            val fps = obj.optInt("fps", 0).coerceAtLeast(0)
            val height = obj.optInt("height", 0).coerceAtLeast(0)
            val codecs = extractCodecs(mimeType)

            result.add(
                VideoFormatOption(
                    url = url,
                    qualityLabel = qualityLabel,
                    mimeType = mimeType,
                    contentLengthBytes = contentLength,
                    itag = itag,
                    videoId = videoId,
                    isAudioOnly = isAudio,
                    isAdaptiveVideoOnly = isAdaptive && !isAudio,
                    bitrate = bitrate,
                    fps = fps,
                    codecs = codecs,
                    height = height
                )
            )
        }

        return sortFormats(result)
    }

    /**
     * Pairs adaptive H.264/MP4 video-only streams with the best M4A audio stream,
     * combines them with progressive formats, deduplicates cleanly per resolution
     * (preferring progressive for identical <=30fps resolution), and returns both
     * Video and Audio-only options sorted best-first.
     */
    fun buildResolvedFormats(
        progressiveVideos: List<VideoFormatOption>,
        adaptiveVideos: List<VideoFormatOption>,
        adaptiveAudios: List<VideoFormatOption>
    ): ResolvedFormats {
        val sortedAudios = deduplicateAudioOptions(adaptiveAudios)
        val bestMp4Audio = sortedAudios.firstOrNull { isMp4AacAudio(it.mimeType) }
            ?: sortedAudios.firstOrNull { it.fileExtension == "m4a" }

        // Only pair adaptive video when we have a compatible AAC/MP4 audio stream for MediaMuxer.
        val muxableVideos = if (bestMp4Audio != null) {
            adaptiveVideos
                .filter { isMuxableH264Mp4Video(it.mimeType) }
                .map { it.copy(isAdaptiveVideoOnly = true, pairedAudio = bestMp4Audio) }
        } else {
            emptyList()
        }

        val combinedVideos = mutableListOf<VideoFormatOption>()
        combinedVideos.addAll(progressiveVideos)
        combinedVideos.addAll(muxableVideos)

        val dedupedVideos = deduplicateVideoOptions(combinedVideos)
        return ResolvedFormats(
            videoOptions = dedupedVideos,
            audioOptions = sortedAudios
        )
    }

    fun deduplicateVideoOptions(candidates: List<VideoFormatOption>): List<VideoFormatOption> {
        val bestByBucket = LinkedHashMap<String, VideoFormatOption>()
        val sorted = candidates.sortedWith(
            compareByDescending<VideoFormatOption> { it.effectiveHeight }
                .thenByDescending { if (it.fps >= 50) 1 else 0 }
                // Prefer progressive MP4 when same resolution & fps (single-step download, no mux).
                .thenByDescending { if (!it.isAdaptiveVideoOnly) 1 else 0 }
                .thenByDescending { if (it.mimeType.contains("mp4", ignoreCase = true)) 1 else 0 }
                .thenByDescending { it.bitrate }
                .thenByDescending { it.contentLengthBytes }
        )

        for (opt in sorted) {
            val h = opt.effectiveHeight
            val highFps = opt.fps >= 50
            val bucket = if (h > 0) "${h}_${if (highFps) "60" else "30"}" else opt.qualityLabel.lowercase(Locale.US)
            if (!bestByBucket.containsKey(bucket)) {
                bestByBucket[bucket] = opt
            }
        }
        return sortFormats(bestByBucket.values.toList())
    }

    fun deduplicateAudioOptions(candidates: List<VideoFormatOption>): List<VideoFormatOption> {
        val mp4Audios = candidates.filter { isMp4AacAudio(it.mimeType) || it.mimeType.startsWith("audio/mp4", ignoreCase = true) }
        val source = if (mp4Audios.isNotEmpty()) mp4Audios else candidates.filter { it.isAudioOnly || it.mimeType.startsWith("audio/", ignoreCase = true) }

        val bestByBucket = LinkedHashMap<String, VideoFormatOption>()
        val sorted = source.sortedWith(
            compareByDescending<VideoFormatOption> { if (isMp4AacAudio(it.mimeType)) 1 else 0 }
                .thenByDescending { it.audioKbps }
                .thenByDescending { it.bitrate }
                .thenByDescending { it.contentLengthBytes }
        )
        for (opt in sorted) {
            // Group near-identical bitrates (e.g. 129 vs 128 kbps) so the picker stays clean.
            val kbps = opt.audioKbps
            val bucket = if (kbps > 0) "${opt.fileExtension}_${(kbps + 8) / 16 * 16}" else "${opt.fileExtension}_${opt.itag}"
            if (!bestByBucket.containsKey(bucket)) {
                bestByBucket[bucket] = opt
            }
        }
        return bestByBucket.values.toList()
    }

    fun isMuxableH264Mp4Video(mimeType: String): Boolean {
        val lower = mimeType.lowercase(Locale.US)
        if (!lower.startsWith("video/mp4")) return false
        val codecs = extractCodecs(lower)
        if (codecs.isBlank()) return true
        return codecs.contains("avc1") || codecs.contains("avc3")
    }

    fun isMp4AacAudio(mimeType: String): Boolean {
        val lower = mimeType.lowercase(Locale.US)
        if (!lower.startsWith("audio/mp4")) return false
        val codecs = extractCodecs(lower)
        if (codecs.isBlank()) return true
        return codecs.contains("mp4a")
    }

    fun extractCodecs(mimeType: String): String {
        val match = Regex("""codecs\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE).find(mimeType)
        return match?.groupValues?.getOrNull(1)?.trim().orEmpty()
    }

    fun sortFormats(formats: List<VideoFormatOption>): List<VideoFormatOption> {
        return formats.sortedWith(
            compareByDescending<VideoFormatOption> { it.effectiveHeight }
                .thenByDescending { if (it.fps >= 50) 1 else 0 }
                .thenByDescending { if (!it.isAdaptiveVideoOnly) 1 else 0 }
                .thenByDescending { it.estimatedTotalBytes }
        )
    }

    fun parseResolutionRank(qualityLabel: String): Int {
        val match = Regex("""(\d{3,4})p""").find(qualityLabel.lowercase(Locale.US))
        return match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }

    fun parseContentRangeTotal(header: String?): Long {
        if (header.isNullOrBlank()) return -1L
        val match = Regex("""bytes\s+\d+-\d+/(\d+)""", RegexOption.IGNORE_CASE).find(header.trim())
        return match?.groupValues?.getOrNull(1)?.toLongOrNull() ?: -1L
    }

    fun isDirectHttpUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim()
        val uri = try {
            java.net.URI(trimmed)
        } catch (_: Exception) {
            return false
        }
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        if (scheme != "https" && scheme != "http") return false
        if (!uri.rawUserInfo.isNullOrEmpty()) return false
        return !uri.host.isNullOrBlank()
    }

    fun sanitizeFileName(rawTitle: String?, qualityLabel: String?, extension: String): String {
        var base = (rawTitle ?: "YouTube_Video")
            .replace(Regex("""[\\/:*?"<>|\r\n\t]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('.')
        if (base.length > 64) {
            base = base.substring(0, 64)
            if (base.last().isHighSurrogate()) {
                base = base.dropLast(1)
            }
            base = base.trim().trim('.')
        }
        if (base.isBlank()) base = "YouTube_Video"

        val qual = (qualityLabel ?: "")
            .replace(Regex("""[^A-Za-z0-9_-]"""), "")
            .take(12)

        val ext = extension.lowercase(Locale.US).replace(Regex("""[^a-z0-9]"""), "").ifBlank { "mp4" }
        return if (qual.isNotBlank()) {
            "${base}_${qual}.$ext"
        } else {
            "$base.$ext"
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }
}
