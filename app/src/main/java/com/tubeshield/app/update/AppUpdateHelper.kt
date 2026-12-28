package com.tubeshield.app.update

import org.json.JSONObject

data class UpdateInfo(
    val versionName: String,
    val tagName: String,
    val releaseNotes: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val apkFileName: String,
    val htmlUrl: String,
    val sha256Digest: String = ""
)

/**
 * Pure Kotlin helpers for GitHub Releases parsing, trusted-host checks, and semantic version comparisons.
 */
object AppUpdateHelper {

    const val GITHUB_OWNER = "vraativ"
    const val GITHUB_REPO = "vraativ-TubeShield"
    const val LATEST_RELEASE_API = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
    const val RELEASES_PAGE_URL = "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases"

    private val TRUSTED_APK_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com"
    )

    fun isTrustedUpdateUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = try {
            java.net.URI(url.trim())
        } catch (_: Exception) {
            return false
        }
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "https") return false
        if (!uri.rawUserInfo.isNullOrEmpty()) return false
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
        return host in TRUSTED_APK_HOSTS
    }

    fun normalizeSha256Digest(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val clean = raw.trim().lowercase().removePrefix("sha256:")
        return if (clean.matches(Regex("^[0-9a-f]{64}$"))) clean else ""
    }

    /**
     * Compares two version strings (e.g. "v1.2.0" vs "1.10.0").
     * Returns > 0 if [remote] is newer than [local], 0 if equal, < 0 if older.
     */
    fun compareVersions(remote: String, local: String): Int {
        val rParts = extractVersionParts(remote)
        val lParts = extractVersionParts(local)
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r != l) return r.compareTo(l)
        }
        return 0
    }

    fun isUpdateAvailable(remoteTag: String, localVersion: String): Boolean {
        return compareVersions(remoteTag, localVersion) > 0
    }

    fun normalizeVersionLabel(raw: String): String {
        val trimmed = raw.trim().removePrefix("v").removePrefix("V")
        return if (trimmed.isBlank()) "0.0.0" else trimmed
    }

    private fun extractVersionParts(raw: String): List<Int> {
        val clean = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        if (clean.isBlank()) return listOf(0)
        return clean.split('.').map { part ->
            part.filter { it.isDigit() }.toIntOrNull() ?: 0
        }
    }

    /**
     * Parses a GitHub Releases `/releases/latest` JSON payload and returns [UpdateInfo]
     * only if an `.apk` asset exists on a trusted GitHub HTTPS host and is newer than [currentVersion].
     */
    fun parseLatestReleaseJson(jsonText: String, currentVersion: String): UpdateInfo? {
        val obj = try {
            JSONObject(jsonText)
        } catch (_: Exception) {
            return null
        }
        if (obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)) {
            return null
        }

        val tagName = obj.optString("tag_name", "").trim()
        if (tagName.isBlank() || !isUpdateAvailable(tagName, currentVersion)) {
            return null
        }

        val assets = obj.optJSONArray("assets") ?: return null
        var chosenUrl = ""
        var chosenName = "TubeShield-update.apk"
        var chosenSize = 0L
        var chosenDigest = ""

        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "").trim()
            val url = asset.optString("browser_download_url", "").trim()
            if (name.endsWith(".apk", ignoreCase = true) && isTrustedUpdateUrl(url)) {
                chosenUrl = url
                chosenName = name
                chosenSize = asset.optLong("size", 0L).coerceAtLeast(0L)
                chosenDigest = normalizeSha256Digest(asset.optString("digest", ""))
                break
            }
        }
        if (chosenUrl.isBlank()) return null

        val notes = obj.optString("body", "").trim().ifBlank { "Bug fixes and improvements." }
        val rawHtmlUrl = obj.optString("html_url", RELEASES_PAGE_URL).trim()
        val htmlUrl = if (isTrustedUpdateUrl(rawHtmlUrl)) rawHtmlUrl else RELEASES_PAGE_URL

        return UpdateInfo(
            versionName = normalizeVersionLabel(tagName),
            tagName = tagName,
            releaseNotes = notes,
            apkUrl = chosenUrl,
            apkSizeBytes = chosenSize,
            apkFileName = chosenName.replace(Regex("[^A-Za-z0-9._-]"), "_"),
            htmlUrl = htmlUrl,
            sha256Digest = chosenDigest
        )
    }
}
