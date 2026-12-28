package com.tubeshield.app.download

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Resolves direct progressive + adaptive (video-only H.264 & audio-only M4A) stream URLs
 * using YouTube's Innertube player API with PO-token-free client profiles (VISIONOS and
 * IOS_PRODUCER first, matching yt-dlp late-2026 defaults), avoiding ANDROID_VR 403 errors
 * and omitting browser Origin/Referer headers on native/JS-less client calls.
 */
object InnertubeClientResolver {

    private const val PLAYER_ENDPOINT = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
    private const val TIMEOUT_MS = 10_000
    private const val MAX_RESPONSE_BYTES = 5 * 1024 * 1024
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
        val androidSdkVersion: Int? = null,
        val sendOriginReferer: Boolean = false
    )

    data class ParsedClientStreams(
        val progressiveVideos: List<VideoFormatOption>,
        val adaptiveVideos: List<VideoFormatOption>,
        val adaptiveAudios: List<VideoFormatOption>
    ) {
        val hasDirectStreams: Boolean
            get() = progressiveVideos.isNotEmpty() || adaptiveVideos.isNotEmpty() || adaptiveAudios.isNotEmpty()
    }

    // Ordered by late-2026 reliability without GVS PO tokens or JS signature deciphering.
    // Note: ANDROID_VR 1.65.10 returns HTTP 403 for all formats since August 2026, so it is excluded.
    val PROFILES: List<ClientProfile> = listOf(
        ClientProfile(
            name = "VISIONOS",
            clientNameHeader = "101",
            version = "1.02",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            deviceMake = "Apple",
            deviceModel = "RealityDevice17,1",
            osName = "visionOS",
            osVersion = "26.5.23O471",
            sendOriginReferer = false
        ),
        ClientProfile(
            name = "IOS_PRODUCER",
            clientNameHeader = "92",
            version = "0.147.945",
            userAgent = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
            osName = "iPhone",
            osVersion = "18.3.2.22D82",
            sendOriginReferer = false
        ),
        ClientProfile(
            name = "ANDROID",
            clientNameHeader = "3",
            version = "21.26.364",
            userAgent = "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip",
            osName = "Android",
            osVersion = "11",
            androidSdkVersion = 30,
            sendOriginReferer = false
        ),
        ClientProfile(
            name = "IOS",
            clientNameHeader = "5",
            version = "21.26.4",
            userAgent = "com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
            osName = "iPhone",
            osVersion = "18.3.2.22D82",
            sendOriginReferer = false
        )
    )

    suspend fun fetchAllFormats(
        videoId: String,
        excludedClients: Set<String> = emptySet(),
        stopOnFirstRichSuccess: Boolean = true
    ): ResolvedFormats = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (!VIDEO_ID_REGEX.matches(cleanId)) {
            return@withContext ResolvedFormats(emptyList(), emptyList())
        }

        val progressiveVideos = mutableListOf<VideoFormatOption>()
        val adaptiveVideos = mutableListOf<VideoFormatOption>()
        val adaptiveAudios = mutableListOf<VideoFormatOption>()

        for (profile in PROFILES) {
            if (profile.name in excludedClients) continue
            val parsed = fetchForProfile(cleanId, profile)
            if (parsed != null && parsed.hasDirectStreams) {
                progressiveVideos.addAll(parsed.progressiveVideos)
                adaptiveVideos.addAll(parsed.adaptiveVideos)
                adaptiveAudios.addAll(parsed.adaptiveAudios)

                val hasMuxableHd = parsed.adaptiveVideos.any { VideoDownloadHelper.isMuxableH264Mp4Video(it.mimeType) } &&
                    parsed.adaptiveAudios.any { VideoDownloadHelper.isMp4AacAudio(it.mimeType) }
                if (stopOnFirstRichSuccess && hasMuxableHd) {
                    break
                }
            }
        }

        VideoDownloadHelper.buildResolvedFormats(
            progressiveVideos = progressiveVideos,
            adaptiveVideos = adaptiveVideos,
            adaptiveAudios = adaptiveAudios
        )
    }

    /**
     * Fast audio-only stream resolver for Data Saver mode.
     * Stops at the first Innertube client returning direct audio-only URLs (including 48 kbps
     * HE-AAC itag 139 and 128 kbps AAC itag 140) so playback starts quickly with minimal overhead.
     */
    suspend fun fetchAudioOnlyStreams(
        videoId: String,
        excludedClients: Set<String> = emptySet()
    ): List<VideoFormatOption> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (!VIDEO_ID_REGEX.matches(cleanId)) return@withContext emptyList()

        val allAudios = mutableListOf<VideoFormatOption>()
        for (profile in PROFILES) {
            if (profile.name in excludedClients) continue
            val parsed = fetchForProfile(cleanId, profile) ?: continue
            if (parsed.adaptiveAudios.isNotEmpty()) {
                allAudios.addAll(parsed.adaptiveAudios)
                // Stop once we have at least one MP4/AAC audio stream for best MediaPlayer compatibility
                if (allAudios.any { VideoDownloadHelper.isMp4AacAudio(it.mimeType) }) {
                    break
                }
            }
        }
        allAudios
    }

    suspend fun fetchProgressiveFormats(
        videoId: String,
        stopOnFirstSuccess: Boolean = false
    ): List<VideoFormatOption> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (!VIDEO_ID_REGEX.matches(cleanId)) return@withContext emptyList()

        val allCandidates = mutableListOf<VideoFormatOption>()
        for (profile in PROFILES) {
            val parsed = fetchForProfile(cleanId, profile) ?: continue
            if (parsed.progressiveVideos.isNotEmpty()) {
                allCandidates.addAll(parsed.progressiveVideos)
                if (stopOnFirstSuccess) break
            }
        }
        deduplicateAndSort(allCandidates)
    }

    private fun fetchForProfile(videoId: String, profile: ClientProfile): ParsedClientStreams? {
        var conn: HttpURLConnection? = null
        return try {
            val payload = buildRequestPayload(videoId, profile)
            conn = (URL(PLAYER_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", profile.userAgent)
                setRequestProperty("X-YouTube-Client-Name", profile.clientNameHeader)
                setRequestProperty("X-YouTube-Client-Version", profile.version)
                if (profile.sendOriginReferer) {
                    setRequestProperty("Origin", "https://www.youtube.com")
                    setRequestProperty("Referer", "https://www.youtube.com/")
                }
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload)
                writer.flush()
            }

            if (conn.responseCode !in 200..299) {
                return null
            }

            val body = readBoundedText(conn.inputStream, MAX_RESPONSE_BYTES)
            parsePlayerAllStreamsResponse(body, videoId, profile)
        } catch (_: Exception) {
            null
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

    fun parsePlayerAllStreamsResponse(
        jsonBody: String,
        videoId: String,
        profile: ClientProfile
    ): ParsedClientStreams {
        val root = try {
            JSONObject(jsonBody)
        } catch (_: Exception) {
            return ParsedClientStreams(emptyList(), emptyList(), emptyList())
        }

        val streamingData = root.optJSONObject("streamingData")
            ?: return ParsedClientStreams(emptyList(), emptyList(), emptyList())

        val progressiveVideos = parseFormatArray(
            array = streamingData.optJSONArray("formats"),
            videoId = videoId,
            profile = profile,
            isAdaptive = false
        ).filter { !it.isAudioOnly }

        val adaptiveAll = parseFormatArray(
            array = streamingData.optJSONArray("adaptiveFormats"),
            videoId = videoId,
            profile = profile,
            isAdaptive = true
        )
        val adaptiveVideos = adaptiveAll.filter { !it.isAudioOnly }
        val adaptiveAudios = adaptiveAll.filter { it.isAudioOnly }

        return ParsedClientStreams(
            progressiveVideos = progressiveVideos,
            adaptiveVideos = adaptiveVideos,
            adaptiveAudios = adaptiveAudios
        )
    }

    fun parsePlayerFormatsResponse(
        jsonBody: String,
        videoId: String,
        profile: ClientProfile
    ): List<VideoFormatOption> {
        val parsed = parsePlayerAllStreamsResponse(jsonBody, videoId, profile)
        return VideoDownloadHelper.sortFormats(parsed.progressiveVideos)
    }

    private fun parseFormatArray(
        array: JSONArray?,
        videoId: String,
        profile: ClientProfile,
        isAdaptive: Boolean
    ): List<VideoFormatOption> {
        if (array == null) return emptyList()
        val results = mutableListOf<VideoFormatOption>()

        for (i in 0 until array.length()) {
            val f = array.optJSONObject(i) ?: continue
            val url = f.optString("url", "").trim()
            if (!VideoDownloadHelper.isDirectHttpUrl(url)) continue

            val mimeType = f.optString("mimeType", "").trim()
            val isAudio = mimeType.startsWith("audio/", ignoreCase = true)
            val isVideo = mimeType.startsWith("video/", ignoreCase = true)
            if (!isAudio && !isVideo) continue

            val contentLength = f.optString("contentLength", "0").toLongOrNull()
                ?: f.optLong("contentLength", 0L).coerceAtLeast(0L)
            val itag = f.optInt("itag", 0)
            val peakBitrate = f.optInt("bitrate", 0).coerceAtLeast(0)
            val avgBitrate = f.optInt("averageBitrate", 0).coerceAtLeast(0)
            val bitrate = if (isAudio && avgBitrate > 0) avgBitrate else peakBitrate
            val fps = f.optInt("fps", 0).coerceAtLeast(0)
            val height = f.optInt("height", 0).coerceAtLeast(0)
            val codecs = VideoDownloadHelper.extractCodecs(mimeType)

            val qualityLabel = if (isAudio) {
                val kbps = ((bitrate + 500) / 1000).coerceAtLeast(0)
                if (kbps > 0) "${kbps}kbps" else f.optString("audioQuality", "Audio")
            } else {
                f.optString("qualityLabel", "").ifBlank {
                    if (height > 0) "${height}p" else f.optString("quality", "Video").ifBlank { "Video" }
                }
            }

            results.add(
                VideoFormatOption(
                    url = url,
                    qualityLabel = qualityLabel,
                    mimeType = mimeType,
                    contentLengthBytes = contentLength.coerceAtLeast(0L),
                    itag = itag,
                    videoId = videoId,
                    customUserAgent = profile.userAgent,
                    origin = if (profile.sendOriginReferer) "https://www.youtube.com" else null,
                    referer = if (profile.sendOriginReferer) "https://www.youtube.com/" else null,
                    includeCookies = false,
                    isAudioOnly = isAudio,
                    isAdaptiveVideoOnly = isAdaptive && isVideo,
                    clientName = profile.name,
                    bitrate = bitrate,
                    fps = fps,
                    codecs = codecs,
                    height = height
                )
            )
        }
        return results
    }

    fun deduplicateAndSort(candidates: List<VideoFormatOption>): List<VideoFormatOption> {
        val seenUrls = HashSet<String>()
        val filtered = candidates.filter { seenUrls.add(it.url) }
        return VideoDownloadHelper.sortFormats(filtered)
    }

    /**
     * Lightweight online music search via Innertube /search (zero WebView / zero video bytes).
     */
    suspend fun searchMusicTracks(query: String, limit: Int = 20): List<com.tubeshield.app.music.MusicTrack> =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isBlank()) return@withContext emptyList()
            val payload = JSONObject().apply {
                put(
                    "context",
                    JSONObject().put(
                        "client",
                        JSONObject()
                            .put("clientName", "WEB")
                            .put("clientVersion", "2.20250101.00.00")
                            .put("hl", "en")
                            .put("gl", "IN")
                    )
                )
                put("query", q)
            }.toString()
            val raw = postInnertubeJson("https://www.youtube.com/youtubei/v1/search?prettyPrint=false", payload)
                ?: return@withContext emptyList()
            parseMusicTracksFromJson(raw, excludeVideoId = "", limit = limit)
        }

    /**
     * Lightweight online related/up-next song lookup via Innertube /next (zero WebView / zero video bytes).
     */
    suspend fun fetchRelatedMusicTracks(videoId: String, limit: Int = 20): List<com.tubeshield.app.music.MusicTrack> =
        withContext(Dispatchers.IO) {
            val cleanId = videoId.trim()
            if (!VIDEO_ID_REGEX.matches(cleanId)) return@withContext emptyList()
            val payload = JSONObject().apply {
                put(
                    "context",
                    JSONObject().put(
                        "client",
                        JSONObject()
                            .put("clientName", "WEB")
                            .put("clientVersion", "2.20250101.00.00")
                            .put("hl", "en")
                            .put("gl", "IN")
                    )
                )
                put("videoId", cleanId)
            }.toString()
            val raw = postInnertubeJson("https://www.youtube.com/youtubei/v1/next?prettyPrint=false", payload)
                ?: return@withContext emptyList()
            parseMusicTracksFromJson(raw, excludeVideoId = cleanId, limit = limit)
        }

    private fun postInnertubeJson(endpoint: String, jsonPayload: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                instanceFollowRedirects = false
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("X-YouTube-Client-Name", "1")
                setRequestProperty("X-YouTube-Client-Version", "2.20250101.00.00")
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(jsonPayload) }
            if (conn.responseCode !in 200..299) return null
            readBoundedText(conn.inputStream, MAX_RESPONSE_BYTES)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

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
                    throw java.io.IOException("Innertube response exceeds maximum allowed size")
                }
                out.write(buffer, 0, read)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    internal fun parseMusicTracksFromJson(
        rawJson: String,
        excludeVideoId: String,
        limit: Int
    ): List<com.tubeshield.app.music.MusicTrack> {
        val out = ArrayList<com.tubeshield.app.music.MusicTrack>(limit.coerceAtMost(24))
        val seen = HashSet<String>()
        if (excludeVideoId.isNotBlank()) seen.add(excludeVideoId)
        try {
            walkForMusicTracks(JSONObject(rawJson), out, seen, limit, depth = 0)
        } catch (_: Exception) {}
        return out
    }

    private fun walkForMusicTracks(
        node: Any?,
        out: MutableList<com.tubeshield.app.music.MusicTrack>,
        seen: MutableSet<String>,
        limit: Int,
        depth: Int
    ) {
        if (node == null || out.size >= limit || depth > 22) return
        when (node) {
            is JSONObject -> {
                val renderer = node.optJSONObject("videoRenderer")
                    ?: node.optJSONObject("compactVideoRenderer")
                    ?: node.optJSONObject("playlistPanelVideoRenderer")
                if (renderer != null) {
                    val vid = renderer.optString("videoId", "").trim()
                    val title = extractInnertubeText(renderer.optJSONObject("title")).trim()
                    if (VIDEO_ID_REGEX.matches(vid) && title.isNotBlank() && seen.add(vid)) {
                        val channel = extractInnertubeText(
                            renderer.optJSONObject("ownerText")
                                ?: renderer.optJSONObject("longBylineText")
                                ?: renderer.optJSONObject("shortBylineText")
                        ).trim()
                        val duration = extractInnertubeText(renderer.optJSONObject("lengthText")).trim()
                        out.add(
                            com.tubeshield.app.music.MusicTrack(
                                videoId = vid,
                                title = title,
                                channel = channel,
                                durationText = duration
                            )
                        )
                        if (out.size >= limit) return
                    }
                }
                val keys = node.keys()
                while (keys.hasNext() && out.size < limit) {
                    val k = keys.next()
                    walkForMusicTracks(node.opt(k), out, seen, limit, depth + 1)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= limit) return
                    walkForMusicTracks(node.opt(i), out, seen, limit, depth + 1)
                }
            }
        }
    }

    private fun extractInnertubeText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText", "")
        if (simple.isNotBlank()) return simple
        val runs = obj.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            val part = runs.optJSONObject(i)?.optString("text", "").orEmpty()
            sb.append(part)
        }
        return sb.toString()
    }
}
