package com.tubeshield.app

import com.tubeshield.app.download.InnertubeClientResolver
import com.tubeshield.app.download.VideoDownloadHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadHelperTest {

    @Test
    fun parsesAndSortsValidDirectFormatsDescendingByResolution() {
        val sampleJson = """
            [
              { "url": "https://rr1.googlevideo.com/videoplayback?itag=18", "qualityLabel": "360p", "mimeType": "video/mp4; codecs=\"avc1\"", "contentLength": 5242880, "itag": 18 },
              { "url": "blob:https://m.youtube.com/1234", "qualityLabel": "1080p", "mimeType": "video/mp4", "contentLength": 99999999, "itag": 137 },
              { "url": "https://rr1.googlevideo.com/videoplayback?itag=22", "qualityLabel": "720p", "mimeType": "video/mp4; codecs=\"avc1\"", "contentLength": 20971520, "itag": 22 },
              { "url": "https://rr1.googlevideo.com/videoplayback?itag=22", "qualityLabel": "720p", "mimeType": "video/mp4", "contentLength": 20971520, "itag": 22 },
              { "url": "data:video/mp4;base64,abc", "qualityLabel": "480p", "mimeType": "video/mp4", "contentLength": 1000, "itag": 0 }
            ]
        """.trimIndent()

        val formats = VideoDownloadHelper.parseFormatsJson(sampleJson, "dQw4w9WgXcQ")
        assertEquals(2, formats.size)
        assertEquals("720p", formats[0].qualityLabel)
        assertEquals("dQw4w9WgXcQ", formats[0].videoId)
        assertEquals("video/mp4", formats[0].cleanMimeType)
        assertEquals("720p MP4 · 20.0 MB", formats[0].displayLabel)
        assertEquals("360p", formats[1].qualityLabel)
    }

    @Test
    fun validatesOnlyHttpAndHttpsDirectUrls() {
        assertTrue(VideoDownloadHelper.isDirectHttpUrl("https://example.com/video.mp4"))
        assertTrue(VideoDownloadHelper.isDirectHttpUrl("http://example.com/video.webm"))
        assertFalse(VideoDownloadHelper.isDirectHttpUrl("blob:https://m.youtube.com/uuid"))
        assertFalse(VideoDownloadHelper.isDirectHttpUrl("data:video/mp4;base64,aaa"))
        assertFalse(VideoDownloadHelper.isDirectHttpUrl(""))
        assertFalse(VideoDownloadHelper.isDirectHttpUrl(null))
    }

    @Test
    fun sanitizesFileNamesAndFormatsByteSizes() {
        val fileName = VideoDownloadHelper.sanitizeFileName("My: Cool / Video? *2026*", "720p", "mp4")
        assertEquals("My Cool Video 2026_720p.mp4", fileName)

        val hindiName = VideoDownloadHelper.sanitizeFileName(
            "गांव में छोले भटूरे वाला | Gaon Me Chhole bhature Wala | hindi Kahani | Cartoon Stories",
            "360p",
            "mp4"
        )
        assertTrue(hindiName.endsWith("_360p.mp4"))
        assertFalse(hindiName.contains("|"))
        assertTrue(hindiName.length <= 74)

        assertEquals("0 B", VideoDownloadHelper.formatBytes(0))
        assertEquals("512 B", VideoDownloadHelper.formatBytes(512))
        assertEquals("10 KB", VideoDownloadHelper.formatBytes(10_240))
        assertEquals("2.5 MB", VideoDownloadHelper.formatBytes((2.5 * 1024 * 1024).toLong()))
        assertEquals("1.50 GB", VideoDownloadHelper.formatBytes((1.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun parsesContentRangeTotalLength() {
        assertEquals(25_600_000L, VideoDownloadHelper.parseContentRangeTotal("bytes 0-2097151/25600000"))
        assertEquals(-1L, VideoDownloadHelper.parseContentRangeTotal("bytes 0-100/*"))
        assertEquals(-1L, VideoDownloadHelper.parseContentRangeTotal(null))
    }

    @Test
    fun parsesInnertubePlayerFormatsAndAttachesClientUserAgent() {
        val profile = InnertubeClientResolver.PROFILES.first()
        val responseJson = """
            {
              "streamingData": {
                "formats": [
                  { "itag": 18, "url": "https://rr2.googlevideo.com/videoplayback?itag=18", "mimeType": "video/mp4; codecs=\"avc1.42001E\"", "qualityLabel": "360p", "contentLength": "12345678" },
                  { "itag": 22, "signatureCipher": "s=encrypted&url=https://rr2.googlevideo.com/videoplayback?itag=22", "mimeType": "video/mp4", "qualityLabel": "720p" }
                ]
              }
            }
        """.trimIndent()

        val formats = InnertubeClientResolver.parsePlayerFormatsResponse(responseJson, "dQw4w9WgXcQ", profile)
        assertEquals(1, formats.size)
        assertEquals(18, formats[0].itag)
        assertEquals(12345678L, formats[0].contentLengthBytes)
        assertEquals(profile.userAgent, formats[0].customUserAgent)
        assertFalse(formats[0].includeCookies)
    }
}
