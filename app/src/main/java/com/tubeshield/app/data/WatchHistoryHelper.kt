package com.tubeshield.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Pure Kotlin helpers for TubeShield's persistent Watch History.
 * Kept free of Android framework dependencies so all rules are unit-testable with JUnit.
 */
object WatchHistoryHelper {

    private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
    private const val MIN_RESUME_SECONDS = 10
    private const val END_RESUME_MARGIN_SECONDS = 15

    fun isValidVideoId(videoId: String): Boolean {
        return VIDEO_ID_REGEX.matches(videoId.trim())
    }

    fun cleanTitle(raw: String?): String {
        val trimmed = raw
            ?.replace(Regex("\\s*-\\s*YouTube\\s*$", RegexOption.IGNORE_CASE), "")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            .orEmpty()
        return if (trimmed.equals("YouTube", ignoreCase = true)) "" else trimmed
    }

    fun cleanChannel(raw: String?): String {
        return raw?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
    }

    fun buildThumbnailUrl(videoId: String): String {
        val id = videoId.trim()
        return if (isValidVideoId(id)) "https://i.ytimg.com/vi/$id/mqdefault.jpg" else ""
    }

    fun buildWatchUrl(
        videoId: String,
        isShort: Boolean,
        positionSeconds: Int = 0,
        durationSeconds: Int = 0
    ): String {
        val id = videoId.trim()
        if (!isValidVideoId(id)) return "https://m.youtube.com"
        if (isShort) {
            return "https://m.youtube.com/shorts/$id"
        }
        val canResume = positionSeconds >= MIN_RESUME_SECONDS &&
            (durationSeconds <= 0 || positionSeconds < durationSeconds - END_RESUME_MARGIN_SECONDS)
        return if (canResume) {
            "https://m.youtube.com/watch?v=$id&t=${positionSeconds}s"
        } else {
            "https://m.youtube.com/watch?v=$id"
        }
    }

    /**
     * Upserts [videoId] into [existing] (newest first) without removing any other entries.
     * Preserves previously captured real titles/channels if the new update arrives with
     * a placeholder ("YouTube" or blank) during SPA navigation.
     */
    fun upsert(
        existing: List<WatchHistoryItem>,
        videoId: String,
        rawTitle: String?,
        rawChannel: String?,
        isShort: Boolean,
        positionSeconds: Int,
        durationSeconds: Int,
        nowMs: Long,
        countAsNewWatch: Boolean
    ): List<WatchHistoryItem> {
        val id = videoId.trim()
        if (!isValidVideoId(id)) return existing

        val newTitle = cleanTitle(rawTitle)
        val newChannel = cleanChannel(rawChannel)
        val safePos = positionSeconds.coerceAtLeast(0)
        val safeDur = durationSeconds.coerceAtLeast(0)

        val prev = existing.firstOrNull { it.videoId == id }
        val resolvedTitle = when {
            newTitle.isNotBlank() -> newTitle
            prev != null && prev.title.isNotBlank() -> prev.title
            else -> "YouTube Video"
        }
        val resolvedChannel = when {
            newChannel.isNotBlank() -> newChannel
            prev != null -> prev.channel
            else -> ""
        }
        val resolvedDuration = when {
            safeDur > 0 -> safeDur
            prev != null -> prev.durationSeconds
            else -> 0
        }
        val resolvedPosition = when {
            safePos > 0 -> if (resolvedDuration > 0) safePos.coerceAtMost(resolvedDuration) else safePos
            prev != null && !countAsNewWatch -> prev.positionSeconds
            else -> 0
        }
        val resolvedCount = when {
            prev == null -> 1
            countAsNewWatch -> prev.watchCount + 1
            else -> prev.watchCount
        }
        val resolvedWatchedAt = if (prev == null) nowMs else maxOf(nowMs, prev.watchedAtMs)

        val updatedItem = WatchHistoryItem(
            videoId = id,
            title = resolvedTitle,
            channel = resolvedChannel,
            isShort = isShort || (prev?.isShort == true && newTitle.isBlank()),
            watchedAtMs = resolvedWatchedAt,
            positionSeconds = resolvedPosition,
            durationSeconds = resolvedDuration,
            watchCount = resolvedCount
        )

        val result = ArrayList<WatchHistoryItem>(existing.size + 1)
        result.add(updatedItem)
        for (item in existing) {
            if (item.videoId != id) {
                result.add(item)
            }
        }
        return result
    }

    fun filter(items: List<WatchHistoryItem>, query: String): List<WatchHistoryItem> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return items
        return items.filter {
            it.title.lowercase(Locale.ROOT).contains(q) ||
                it.channel.lowercase(Locale.ROOT).contains(q) ||
                it.videoId.lowercase(Locale.ROOT).contains(q)
        }
    }

    fun removeById(items: List<WatchHistoryItem>, videoId: String): List<WatchHistoryItem> {
        val id = videoId.trim()
        return items.filterNot { it.videoId == id }
    }

    fun toJsonString(items: List<WatchHistoryItem>): String {
        val arr = JSONArray()
        for (item in items) {
            val obj = JSONObject()
            obj.put("videoId", item.videoId)
            obj.put("title", item.title)
            obj.put("channel", item.channel)
            obj.put("isShort", item.isShort)
            obj.put("watchedAtMs", item.watchedAtMs)
            obj.put("positionSeconds", item.positionSeconds)
            obj.put("durationSeconds", item.durationSeconds)
            obj.put("watchCount", item.watchCount)
            arr.put(obj)
        }
        return arr.toString()
    }

    fun parseJsonString(json: String?): List<WatchHistoryItem> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val list = ArrayList<WatchHistoryItem>(arr.length())
            val seen = HashSet<String>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("videoId", "").trim()
                if (!isValidVideoId(id) || !seen.add(id)) continue
                val title = obj.optString("title", "").trim().ifBlank { "YouTube Video" }
                val channel = obj.optString("channel", "").trim()
                val isShort = obj.optBoolean("isShort", false)
                val watchedAtMs = obj.optLong("watchedAtMs", 0L).coerceAtLeast(0L)
                val positionSeconds = obj.optInt("positionSeconds", 0).coerceAtLeast(0)
                val durationSeconds = obj.optInt("durationSeconds", 0).coerceAtLeast(0)
                val watchCount = obj.optInt("watchCount", 1).coerceAtLeast(1)
                list.add(
                    WatchHistoryItem(
                        videoId = id,
                        title = title,
                        channel = channel,
                        isShort = isShort,
                        watchedAtMs = watchedAtMs,
                        positionSeconds = positionSeconds,
                        durationSeconds = durationSeconds,
                        watchCount = watchCount
                    )
                )
            }
            list.sortedByDescending { it.watchedAtMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun formatRelativeTime(watchedAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (watchedAtMs <= 0L) return ""
        val diffSec = ((nowMs - watchedAtMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60L -> "Just now"
            diffSec < 3600L -> "${diffSec / 60L}m ago"
            diffSec < 86_400L -> "${diffSec / 3600L}h ago"
            diffSec < 172_800L -> "Yesterday"
            diffSec < 604_800L -> "${diffSec / 86_400L}d ago"
            else -> {
                val cal = java.util.Calendar.getInstance().apply { timeInMillis = watchedAtMs }
                val nowCal = java.util.Calendar.getInstance().apply { timeInMillis = nowMs }
                val day = cal.get(java.util.Calendar.DAY_OF_MONTH)
                val month = cal.getDisplayName(java.util.Calendar.MONTH, java.util.Calendar.SHORT, Locale.US) ?: ""
                if (cal.get(java.util.Calendar.YEAR) == nowCal.get(java.util.Calendar.YEAR)) {
                    "$day $month"
                } else {
                    "$day $month ${cal.get(java.util.Calendar.YEAR)}"
                }
            }
        }
    }

    fun formatVideoDuration(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        val h = safe / 3600
        val m = (safe % 3600) / 60
        val s = safe % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }
}
