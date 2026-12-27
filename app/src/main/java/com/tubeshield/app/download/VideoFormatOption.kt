package com.tubeshield.app.download

import org.json.JSONArray
import java.util.Locale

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
    val includeCookies: Boolean = true
) {
    val fileExtension: String
        get() = when {
            mimeType.contains("webm", ignoreCase = true) -> "webm"
            else -> "mp4"
        }

    val cleanMimeType: String
        get() = mimeType.substringBefore(';').trim().ifBlank { "video/mp4" }

    val displayLabel: String
        get() {
            val ext = fileExtension.uppercase(Locale.US)
            val sizePart = if (contentLengthBytes > 0L) {
                " · ${VideoDownloadHelper.formatBytes(contentLengthBytes)}"
            } else {
                ""
            }
            return "$qualityLabel $ext$sizePart"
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

            result.add(
                VideoFormatOption(
                    url = url,
                    qualityLabel = qualityLabel,
                    mimeType = mimeType,
                    contentLengthBytes = contentLength,
                    itag = itag,
                    videoId = videoId
                )
            )
        }

        return sortFormats(result)
    }

    fun sortFormats(formats: List<VideoFormatOption>): List<VideoFormatOption> {
        return formats.sortedWith(
            compareByDescending<VideoFormatOption> { parseResolutionRank(it.qualityLabel) }
                .thenByDescending { it.contentLengthBytes }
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
        val lower = url.lowercase(Locale.US)
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) return false
        if (lower.startsWith("blob:") || lower.startsWith("data:")) return false
        return true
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
