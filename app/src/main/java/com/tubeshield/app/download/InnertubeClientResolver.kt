package com.tubeshield.app.download

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Resolves direct progressive MP4/WebM stream URLs using YouTube's Innertube player API
 * across standard mobile/VR client profiles, avoiding PO-token HTTP 403 errors seen when
 * fetching MWEB/WEB player URLs outside the WebView context.
 */
object InnertubeClientResolver {

    private const val PLAYER_ENDPOINT = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
    private const val TIMEOUT_MS = 10_000
    private val VIDEO_ID_REGEX = Regex("""^[A-Za-z0-9_-]{11}$""")

    data class ClientProfile(
        val name: String,
        val clientNameHeader: String,
        val version: String,
        val userAgent: String,
        val deviceMake: String? = null,
        val deviceModel: String? = null,
        val osName: String? = null,
        val osVersion: String? = null,
        val androidSdkVersion: Int? = null
    )

    // Ordered by reliability for unencrypted direct progressive MP4 streams without PO-token 403s.
    val PROFILES: List<ClientProfile> = listOf(
        ClientProfile(
            name = "ANDROID_VR",
            clientNameHeader = "28",
            version = "1.61.48",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            osName = "Android",
            osVersion = "12L",
            androidSdkVersion = 32
        ),
        ClientProfile(
            name = "ANDROID",
            clientNameHeader = "3",
            version = "20.10.38",
            userAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip",
            osName = "Android",
            osVersion = "11",
            androidSdkVersion = 30
        ),
        ClientProfile(
            name = "IOS",
            clientNameHeader = "5",
            version = "20.10.4",
            userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
            osName = "iPhone",
            osVersion = "18.3.2.22D82"
        )
    )

    suspend fun fetchProgressiveFormats(
        videoId: String,
        stopOnFirstSuccess: Boolean = false
    ): List<VideoFormatOption> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (!VIDEO_ID_REGEX.matches(cleanId)) return@withContext emptyList()

        val allCandidates = mutableListOf<VideoFormatOption>()
        for (profile in PROFILES) {
            val found = fetchForProfile(cleanId, profile)
            if (found.isNotEmpty()) {
                allCandidates.addAll(found)
                if (stopOnFirstSuccess) break
            }
        }
        deduplicateAndSort(allCandidates)
    }

    private fun fetchForProfile(videoId: String, profile: ClientProfile): List<VideoFormatOption> {
        var conn: HttpURLConnection? = null
        return try {
            val payload = buildRequestPayload(videoId, profile)
            conn = (URL(PLAYER_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", profile.userAgent)
                setRequestProperty("X-YouTube-Client-Name", profile.clientNameHeader)
                setRequestProperty("X-YouTube-Client-Version", profile.version)
                setRequestProperty("Origin", "https://www.youtube.com")
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload)
                writer.flush()
            }

            if (conn.responseCode !in 200..299) {
                return emptyList()
            }

            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use {
                it.readText()
            }
            parsePlayerFormatsResponse(body, videoId, profile)
        } catch (_: Exception) {
            emptyList()
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {}
        }
    }

    fun buildRequestPayload(videoId: String, profile: ClientProfile): String {
        val client = JSONObject().apply {
            put("clientName", profile.name)
            put("clientVersion", profile.version)
            put("hl", "en")
            put("gl", "US")
            profile.deviceMake?.let { put("deviceMake", it) }
            profile.deviceModel?.let { put("deviceModel", it) }
            profile.osName?.let { put("osName", it) }
            profile.osVersion?.let { put("osVersion", it) }
            profile.androidSdkVersion?.let { put("androidSdkVersion", it) }
        }
        val context = JSONObject().apply {
            put("client", client)
        }
        return JSONObject().apply {
            put("videoId", videoId)
            put("context", context)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }.toString()
    }

    fun parsePlayerFormatsResponse(
        jsonBody: String,
        videoId: String,
        profile: ClientProfile
    ): List<VideoFormatOption> {
        val root = try {
            JSONObject(jsonBody)
        } catch (_: Exception) {
            return emptyList()
        }

        val streamingData = root.optJSONObject("streamingData") ?: return emptyList()
        val formatsArr = streamingData.optJSONArray("formats") ?: return emptyList()
        val results = mutableListOf<VideoFormatOption>()

        for (i in 0 until formatsArr.length()) {
            val f = formatsArr.optJSONObject(i) ?: continue
            val url = f.optString("url", "").trim()
            if (!VideoDownloadHelper.isDirectHttpUrl(url)) continue

            val mimeType = f.optString("mimeType", "video/mp4").ifBlank { "video/mp4" }
            if (!mimeType.startsWith("video/", ignoreCase = true)) continue

            val qualityLabel = f.optString("qualityLabel", "").ifBlank {
                f.optString("quality", "Video").ifBlank { "Video" }
            }
            val contentLength = f.optString("contentLength", "0").toLongOrNull()
                ?: f.optLong("contentLength", 0L).coerceAtLeast(0L)
            val itag = f.optInt("itag", 0)

            results.add(
                VideoFormatOption(
                    url = url,
                    qualityLabel = qualityLabel,
                    mimeType = mimeType,
                    contentLengthBytes = contentLength.coerceAtLeast(0L),
                    itag = itag,
                    videoId = videoId,
                    customUserAgent = profile.userAgent,
                    origin = "https://www.youtube.com",
                    referer = "https://www.youtube.com/",
                    includeCookies = false
                )
            )
        }

        return VideoDownloadHelper.sortFormats(results)
    }

    fun deduplicateAndSort(candidates: List<VideoFormatOption>): List<VideoFormatOption> {
        val seenUrls = HashSet<String>()
        val filtered = candidates.filter { seenUrls.add(it.url) }
        return VideoDownloadHelper.sortFormats(filtered)
    }
}
