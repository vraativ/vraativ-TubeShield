package com.tubeshield.app.adblock

import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.net.URI
import java.util.Locale

data class BlockDecision(
    val blocked: Boolean,
    val reason: String = "",
    val isJsonResponse: Boolean = false,
    val failFastStatus: Int = 204,
    val jsBody: String? = null
)

/**
 * High-precision network ad blocker for YouTube WebView requests.
 * Avoids blocking core playback endpoints so normal video streams stay reliable.
 */
object AdBlockEngine {

    private val blockedDomains: Set<String> = hashSetOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "googletagservices.com",
        "googletagmanager.com",
        "google-analytics.com",
        "analytics.google.com",
        "adservice.google.com",
        "ads.youtube.com",
        "2mdn.net",
        "imasdk.googleapis.com",
        "moatads.com",
        "scorecardresearch.com",
        "innovid.com",
        "serving-sys.com",
        "adnxs.com",
        "adsafeprotected.com",
        "amazon-adsystem.com",
        "criteo.com",
        "taboola.com",
        "outbrain.com",
        "pubmatic.com",
        "rubiconproject.com",
        "quantserve.com",
        "zedo.com",
        "doubleverify.com",
        "fwmrm.net",
        "adform.net",
        "openx.net",
        "casalemedia.com",
        "yieldlab.net"
    )

    private val youtubeAdPaths: List<String> = listOf(
        "/pagead/",
        "/api/stats/ads",
        "/api/stats/atr",
        "/get_midroll_info",
        "/youtubei/v1/player/ad_break",
        "/ptracking",
        "/pcs/activeview"
    )

    private val jsonAdPaths: Set<String> = hashSetOf(
        "/youtubei/v1/player/ad_break",
        "/get_midroll_info"
    )

    private val adServiceRegex = Regex("""^([a-z0-9-]+\.)*adservice\.google\.[a-z.]+$""")
    private val googleWwwRegex = Regex("""^www\.google\.(com|[a-z]{2}|co\.[a-z]{2}|com\.[a-z]{2})$""")

    fun evaluateUrl(rawUrl: String?): BlockDecision {
        if (rawUrl.isNullOrBlank()) return BlockDecision(false)

        // Fast-path common safe asset/stream requests before URI parsing & regex matching (zero extra allocations)
        if (rawUrl.startsWith("https://i.ytimg.com/", ignoreCase = true) ||
            rawUrl.startsWith("https://yt3.ggpht.com/", ignoreCase = true) ||
            rawUrl.startsWith("https://fonts.gstatic.com/", ignoreCase = true) ||
            rawUrl.startsWith("https://www.gstatic.com/", ignoreCase = true) ||
            rawUrl.startsWith("https://m.youtube.com/s/", ignoreCase = true) ||
            rawUrl.startsWith("https://www.youtube.com/s/", ignoreCase = true)
        ) {
            return BlockDecision(false)
        }
        if (rawUrl.startsWith("https://", ignoreCase = true)) {
            val authStart = 8
            val len = rawUrl.length
            var authEnd = len
            for (i in authStart until len) {
                val c = rawUrl[i]
                if (c == '/' || c == '?' || c == '#' || c == ':') {
                    authEnd = i
                    break
                }
            }
            val authority = rawUrl.substring(authStart, authEnd)
            if (authority.indexOf('@') == -1 &&
                authority.endsWith(".googlevideo.com", ignoreCase = true) &&
                rawUrl.indexOf("adformat=", ignoreCase = true) == -1 &&
                rawUrl.indexOf("adformat%3d", ignoreCase = true) == -1
            ) {
                return BlockDecision(false)
            }
        }

        val uri = try {
            URI(rawUrl)
        } catch (_: Exception) {
            return BlockDecision(false)
        }

        val scheme = uri.scheme?.lowercase(Locale.US) ?: return BlockDecision(false)
        if (scheme != "http" && scheme != "https") {
            return BlockDecision(false)
        }

        val host = uri.host?.lowercase(Locale.US)?.trimEnd('.') ?: return BlockDecision(false)
        val path = uri.rawPath?.lowercase(Locale.US) ?: ""
        val query = uri.rawQuery?.lowercase(Locale.US) ?: ""

        // 1. Exact or subdomain match against known ad/tracker domains
        val matchedDomain = findBlockedDomain(host)
        if (matchedDomain != null) {
            if (matchedDomain == "doubleclick.net" && path == "/instream/ad_status.js") {
                return BlockDecision(true, "doubleclick (ad_status)", jsBody = AD_STATUS_STUB_JS)
            }
            return BlockDecision(true, matchedDomain)
        }

        // 2. Localized Google adservice domains (e.g., adservice.google.co.in)
        if (adServiceRegex.matches(host)) {
            return BlockDecision(true, host)
        }

        // 3. YouTube first-party ad/telemetry endpoints
        if (isYouTubeHost(host)) {
            for (adPath in youtubeAdPaths) {
                if (path.startsWith(adPath) || path.contains(adPath)) {
                    return BlockDecision(true, "$host$adPath", isJsonResponse = adPath in jsonAdPaths)
                }
            }
            if (path == "/generate_204" && (query.contains("ad_type=") || query.contains("adview="))) {
                return BlockDecision(true, "$host/generate_204 (ad)")
            }
        }

        // 4. GoogleVideo ad-tagged playback URLs only (leave normal streams untouched).
        // Return 404 instead of 204 so Chromium/YouTube's ad decoder fails fast instead of stalling ~10s.
        if (host.endsWith(".googlevideo.com") || host == "googlevideo.com") {
            if (query.contains("adformat=") || query.contains("adformat%3d")) {
                return BlockDecision(true, "googlevideo (ad stream)", failFastStatus = 404)
            }
        }

        // 5. Generic Google activeview / pagead paths on google.* hosts
        if (googleWwwRegex.matches(host) &&
            (path.startsWith("/pagead/") || path.startsWith("/ads/"))
        ) {
            return BlockDecision(true, "$host$path")
        }

        return BlockDecision(false)
    }

    fun isYouTubeHost(host: String): Boolean {
        val h = host.lowercase(Locale.US).trimEnd('.')
        return h == "youtube.com" ||
            h.endsWith(".youtube.com") ||
            h == "youtube-nocookie.com" ||
            h.endsWith(".youtube-nocookie.com")
    }

    fun isYouTubeOrRelatedUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val uri = try {
            URI(rawUrl)
        } catch (_: Exception) {
            return false
        }
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        if (scheme != "https") return false
        if (!uri.rawUserInfo.isNullOrEmpty()) return false
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host?.lowercase(Locale.US)?.trimEnd('.') ?: return false
        return isYouTubeHost(host) || host == "youtu.be"
    }

    private const val AD_STATUS_STUB_JS = "window.google_ad_status = 1;"

    fun isTrustedCorsOrigin(origin: String?): Boolean {
        if (origin.isNullOrBlank()) return false
        val uri = try {
            URI(origin)
        } catch (_: Exception) {
            return false
        }
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        if (scheme != "https") return false
        if (!uri.rawUserInfo.isNullOrEmpty()) return false
        if (uri.port != -1 && uri.port != 443) return false
        if (!uri.rawPath.isNullOrEmpty() && uri.rawPath != "/") return false
        if (!uri.rawQuery.isNullOrEmpty() || !uri.rawFragment.isNullOrEmpty()) return false
        val host = uri.host?.lowercase(Locale.US)?.trimEnd('.') ?: return false
        return isYouTubeHost(host)
    }

    fun buildCorsHeaders(requestOrigin: String?): Map<String, String> {
        return if (isTrustedCorsOrigin(requestOrigin)) {
            mapOf(
                "Cache-Control" to "no-store",
                "Access-Control-Allow-Origin" to requestOrigin!!,
                "Access-Control-Allow-Credentials" to "true",
                "Vary" to "Origin"
            )
        } else {
            mapOf(
                "Cache-Control" to "no-store",
                "Access-Control-Allow-Origin" to "*"
            )
        }
    }

    fun createEmptyResponse(
        isJson: Boolean = false,
        statusCode: Int = 204,
        requestOrigin: String? = null,
        jsBody: String? = null
    ): WebResourceResponse {
        val headers = buildCorsHeaders(requestOrigin)
        if (jsBody != null) {
            return WebResourceResponse(
                "application/javascript",
                "UTF-8",
                200,
                "OK",
                headers,
                ByteArrayInputStream(jsBody.toByteArray(Charsets.UTF_8))
            )
        }
        if (isJson) {
            return WebResourceResponse(
                "application/json",
                "UTF-8",
                200,
                "OK",
                headers,
                ByteArrayInputStream("{}".toByteArray(Charsets.UTF_8))
            )
        }
        val code = if (statusCode == 404) 404 else 204
        val reason = if (code == 404) "Not Found" else "No Content"
        return WebResourceResponse(
            "text/plain",
            "UTF-8",
            code,
            reason,
            headers,
            ByteArrayInputStream(ByteArray(0))
        )
    }

    private fun findBlockedDomain(host: String): String? {
        var current = host
        while (true) {
            if (current in blockedDomains) return current
            val dot = current.indexOf('.')
            if (dot <= 0 || dot >= current.length - 1) return null
            current = current.substring(dot + 1)
        }
    }
}
