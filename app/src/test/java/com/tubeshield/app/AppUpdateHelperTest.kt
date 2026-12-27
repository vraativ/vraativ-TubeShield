package com.tubeshield.app

import com.tubeshield.app.update.AppUpdateHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateHelperTest {

    @Test
    fun comparesSemanticVersionsCorrectly() {
        assertTrue(AppUpdateHelper.isUpdateAvailable("v1.0.1", "1.0.0"))
        assertTrue(AppUpdateHelper.isUpdateAvailable("v1.10.0", "1.2.0"))
        assertTrue(AppUpdateHelper.isUpdateAvailable("2.0", "1.9.9"))
        assertFalse(AppUpdateHelper.isUpdateAvailable("v1.0.0", "1.0.0"))
        assertFalse(AppUpdateHelper.isUpdateAvailable("v0.9.9", "1.0.0"))
        assertEquals(0, AppUpdateHelper.compareVersions("v1.2.0-beta", "1.2.0"))
    }

    @Test
    fun parsesGitHubReleaseWithApkAsset() {
        val json = """
            {
              "tag_name": "v1.2.0",
              "draft": false,
              "prerelease": false,
              "body": "Liquid Glass polish + faster video startup",
              "html_url": "https://github.com/vraativ/vraativ-TubeShield/releases/tag/v1.2.0",
              "assets": [
                {
                  "name": "TubeShield-v1.2.0.apk",
                  "size": 6291456,
                  "browser_download_url": "https://github.com/vraativ/vraativ-TubeShield/releases/download/v1.2.0/TubeShield-v1.2.0.apk"
                }
              ]
            }
        """.trimIndent()

        val info = AppUpdateHelper.parseLatestReleaseJson(json, "1.0.0")
        assertNotNull(info)
        assertEquals("1.2.0", info!!.versionName)
        assertEquals("v1.2.0", info.tagName)
        assertEquals("TubeShield-v1.2.0.apk", info.apkFileName)
        assertEquals(6291456L, info.apkSizeBytes)
        assertTrue(info.releaseNotes.contains("Liquid Glass"))
    }

    @Test
    fun ignoresOlderDraftOrMissingApkReleases() {
        val older = """{"tag_name":"v1.0.0","assets":[{"name":"app.apk","browser_download_url":"https://github.com/a/b.apk"}]}"""
        val draft = """{"tag_name":"v2.0.0","draft":true,"assets":[{"name":"app.apk","browser_download_url":"https://github.com/a/b.apk"}]}"""
        val noApk = """{"tag_name":"v2.0.0","assets":[{"name":"notes.txt","browser_download_url":"https://github.com/a/notes.txt"}]}"""

        assertNull(AppUpdateHelper.parseLatestReleaseJson(older, "1.0.0"))
        assertNull(AppUpdateHelper.parseLatestReleaseJson(draft, "1.0.0"))
        assertNull(AppUpdateHelper.parseLatestReleaseJson(noApk, "1.0.0"))
        assertNull(AppUpdateHelper.parseLatestReleaseJson("not json", "1.0.0"))
    }
}
