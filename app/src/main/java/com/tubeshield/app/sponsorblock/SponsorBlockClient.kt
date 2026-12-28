package com.tubeshield.app.sponsorblock

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Fetches community-submitted sponsor/intro/outro segments using the official
 * SponsorBlock SHA-256 hash-prefix endpoint so the full video ID is never sent.
 */
class SponsorBlockClient {

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, CacheEntry>(MAX_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean {
            return size > MAX_CACHE_SIZE
        }
    }

    suspend fun fetchSegments(
        videoId: String,
        categories: Set<String>
    ): List<SponsorSegment> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (!VIDEO_ID_REGEX.matches(cleanId) || categories.isEmpty()) {
            return@withContext emptyList()
        }

        val sortedCats = categories.toSortedSet()
        val cacheKey = "$cleanId|${sortedCats.joinToString(",")}"
        val now = System.currentTimeMillis()

        synchronized(cacheLock) {
            val cached = cache[cacheKey]
            if (cached != null && now - cached.timestampMs < CACHE_TTL_MS) {
                return@withContext cached.segments
            }
        }

        var shouldCache = false
        val segments = try {
            val url = buildRequestUrl(cleanId, sortedCats)
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "TubeShield-Android/1.0")
            }

            try {
                when (connection.responseCode) {
                    HttpURLConnection.HTTP_OK -> {
                        shouldCache = true
                        val body = readBoundedText(connection.inputStream, MAX_RESPONSE_BYTES)
                        parseHashPrefixResponse(body, cleanId, sortedCats)
                    }
                    HttpURLConnection.HTTP_NOT_FOUND -> {
                        shouldCache = true
                        emptyList()
                    }
                    else -> emptyList()
                }
            } finally {
                connection.disconnect()
            }
        } catch (_: Exception) {
            emptyList()
        }

        if (shouldCache) {
            synchronized(cacheLock) {
                cache[cacheKey] = CacheEntry(segments, now)
            }
        }

        segments
    }

    fun clearCache() {
        synchronized(cacheLock) {
            cache.clear()
        }
    }

    private data class CacheEntry(
        val segments: List<SponsorSegment>,
        val timestampMs: Long
    )

    companion object {
        private const val BASE_URL = "https://sponsor.ajay.app/api/skipSegments"
        private const val MAX_CACHE_SIZE = 60
        private const val CACHE_TTL_MS = 10 * 60 * 1000L // 10 minutes
        private const val TIMEOUT_MS = 6_000
        private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        private val VIDEO_ID_REGEX = Regex("""^[A-Za-z0-9_-]{11}$""")

        private fun readBoundedText(inputStream: java.io.InputStream, maxBytes: Int): String {
            val buffer = ByteArray(8 * 1024)
            val out = java.io.ByteArrayOutputStream()
            var total = 0
            inputStream.use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        throw java.io.IOException("SponsorBlock response exceeds limit")
                    }
                    out.write(buffer, 0, read)
                }
            }
            return out.toString(Charsets.UTF_8.name())
        }

        fun sha256Prefix(videoId: String, length: Int = 4): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(videoId.toByteArray(Charsets.UTF_8))
            val hex = StringBuilder(digest.size * 2)
            for (b in digest) {
                hex.append(String.format("%02x", b))
            }
            return hex.substring(0, length.coerceIn(4, 32))
        }

        fun buildRequestUrl(videoId: String, categories: Collection<String>): String {
            val prefix = sha256Prefix(videoId, 4)
            val catArray = JSONArray()
            categories.forEach { catArray.put(it) }
            val encodedCats = URLEncoder.encode(catArray.toString(), "UTF-8")
            return "$BASE_URL/$prefix?categories=$encodedCats"
        }

        fun parseHashPrefixResponse(
            jsonBody: String,
            targetVideoId: String,
            allowedCategories: Set<String>
        ): List<SponsorSegment> {
            val result = mutableListOf<SponsorSegment>()
            val videos = try {
                JSONArray(jsonBody)
            } catch (_: Exception) {
                return emptyList()
            }

            for (i in 0 until videos.length()) {
                val videoObj = videos.optJSONObject(i) ?: continue
                if (videoObj.optString("videoID") != targetVideoId) continue

                val segmentsArr = videoObj.optJSONArray("segments") ?: continue
                for (j in 0 until segmentsArr.length()) {
                    val segObj = segmentsArr.optJSONObject(j) ?: continue
                    val actionType = segObj.optString("actionType", "skip")
                    if (actionType != "skip") continue

                    val category = segObj.optString("category", "")
                    if (category !in allowedCategories) continue

                    val bounds = segObj.optJSONArray("segment") ?: continue
                    if (bounds.length() < 2) continue

                    val start = bounds.optDouble(0, -1.0)
                    val end = bounds.optDouble(1, -1.0)
                    if (!start.isFinite() || !end.isFinite() || start < 0.0 || end <= start + 0.5) {
                        continue
                    }

                    val uuid = segObj.optString("UUID", "${category}_${start}_$end")
                    result.add(
                        SponsorSegment(
                            uuid = uuid,
                            category = category,
                            startTime = start,
                            endTime = end,
                            actionType = actionType
                        )
                    )
                }
            }

            return result.sortedBy { it.startTime }
        }

        fun segmentsToJson(segments: List<SponsorSegment>): String {
            val array = JSONArray()
            for (seg in segments) {
                val obj = org.json.JSONObject().apply {
                    put("uuid", seg.uuid)
                    put("category", seg.category)
                    put("start", seg.startTime)
                    put("end", seg.endTime)
                }
                array.put(obj)
            }
            return array.toString()
        }
    }
}
