package com.tubeshield.app.player

import org.json.JSONArray
import org.json.JSONObject

data class QualityOption(
    val id: String,
    val label: String
)

/**
 * Pure Kotlin helpers for YouTube Shorts quality codes, labels, and JSON parsing.
 */
object ShortsQualityHelper {

    val PRESET_OPTIONS: List<QualityOption> = listOf(
        QualityOption("auto", "Auto"),
        QualityOption("hd1080", "1080p"),
        QualityOption("hd720", "720p"),
        QualityOption("large", "480p"),
        QualityOption("medium", "360p"),
        QualityOption("small", "240p"),
        QualityOption("tiny", "144p")
    )

    val VIDEO_PRESET_OPTIONS: List<QualityOption> = listOf(
        QualityOption("auto", "Auto"),
        QualityOption("hd2160", "2160p"),
        QualityOption("hd1440", "1440p"),
        QualityOption("hd1080", "1080p"),
        QualityOption("hd720", "720p"),
        QualityOption("large", "480p"),
        QualityOption("medium", "360p"),
        QualityOption("small", "240p"),
        QualityOption("tiny", "144p")
    )

    val SPEED_PRESETS: List<Float> = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

    private val LABELS_BY_ID: Map<String, String> = mapOf(
        "auto" to "Auto",
        "highres" to "4K+",
        "hd2160" to "2160p",
        "hd1440" to "1440p",
        "hd1080" to "1080p",
        "hd720" to "720p",
        "large" to "480p",
        "medium" to "360p",
        "small" to "240p",
        "tiny" to "144p"
    )

    private val RANK_BY_ID: Map<String, Int> = mapOf(
        "auto" to 10_000,
        "highres" to 4320,
        "hd2160" to 2160,
        "hd1440" to 1440,
        "hd1080" to 1080,
        "hd720" to 720,
        "large" to 480,
        "medium" to 360,
        "small" to 240,
        "tiny" to 144
    )

    fun labelFor(qualityId: String?): String {
        val key = qualityId?.trim()?.lowercase().orEmpty()
        if (key.isBlank()) return "Auto"
        return LABELS_BY_ID[key] ?: key.uppercase()
    }

    fun shortBadgeLabel(qualityId: String?): String {
        val label = labelFor(qualityId)
        return if (label == "Auto") "Auto" else label
    }

    fun normalizeId(qualityId: String?): String {
        val key = qualityId?.trim()?.lowercase().orEmpty()
        return if (key in LABELS_BY_ID) key else "auto"
    }

    fun normalizeSpeed(speed: Float): Float {
        if (!speed.isFinite()) return 1.0f
        return SPEED_PRESETS.minByOrNull { kotlin.math.abs(it - speed) } ?: 1.0f
    }

    fun formatSpeedLabel(speed: Float): String {
        val normalized = normalizeSpeed(speed)
        return when (normalized) {
            1.0f -> "1×"
            2.0f -> "2×"
            1.5f -> "1.5×"
            0.5f -> "0.5×"
            else -> String.format(java.util.Locale.US, "%.2f×", normalized)
        }
    }

    fun isShortsUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        return Regex("""/shorts/[A-Za-z0-9_-]{6,}""").containsMatchIn(rawUrl) ||
            rawUrl.endsWith("/shorts") ||
            rawUrl.contains("/shorts?")
    }

    /**
     * Parses available quality options reported by the YouTube player, always keeping
     * "Auto" first and falling back to standard presets if the player exposes none.
     */
    fun parseAvailableOptions(
        jsonArray: JSONArray?,
        fallback: List<QualityOption> = PRESET_OPTIONS
    ): List<QualityOption> {
        if (jsonArray == null || jsonArray.length() == 0) return fallback

        val seen = LinkedHashSet<String>()
        val parsed = mutableListOf<QualityOption>()
        for (i in 0 until jsonArray.length()) {
            val item = jsonArray.opt(i)
            val id = when (item) {
                is JSONObject -> item.optString("id", "").trim().lowercase()
                is String -> item.trim().lowercase()
                else -> ""
            }
            if (id.isBlank() || id == "auto" || !seen.add(id)) continue
            val customLabel = (item as? JSONObject)?.optString("label", "")?.trim().orEmpty()
            val label = customLabel.ifBlank { labelFor(id) }
            parsed.add(QualityOption(id, label))
        }

        if (parsed.isEmpty()) return fallback
        val sorted = parsed.sortedByDescending { RANK_BY_ID[it.id] ?: 0 }
        return listOf(QualityOption("auto", "Auto")) + sorted
    }
}
