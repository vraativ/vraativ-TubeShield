package com.tubeshield.app

import com.tubeshield.app.download.InnertubeClientResolver
import com.tubeshield.app.download.VideoDownloadHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        assertEquals("Video · 720p MP4 · 20.0 MB", formats[0].displayLabel)
        assertEquals("360p", formats[1].qualityLabel)
    }

    @Test
    fun validatesOnlyHttpAndHttpsDirectUrls() {
        assertTrue(VideoDownloadHelper.isDirectHttpUrl("https://example.com/video.mp4"))
        assertTrue(VideoDownloadHelper.isDirectHttpUrl("http://example.com/video.webm"))
        assertFalse(VideoDownloadHelper.isDirectHttpUrl("blob:https://m.youtube.com/uuid"))
        assertFalse(VideoDownloadHelper.isDirectHttpUrl("data:video/mp4;base64,aaa"))
        assertFalse(VideoDownloadHelper.isDirectHttpUrl("https://user:pass@example.com/video.mp4"))
        assertFalse(VideoDownloadHelper.isDirectHttpUrl("https:///video.mp4"))
        assertFalse(VideoDownloadHelper.isDirectHttpUrl(""))
        assertFalse(VideoDownloadHelper.isDirectHttpUrl(null))
    }

    @Test
    fun sanitizesFileNamesAndFormatsByteSizes() {
        val fileName = VideoDownloadHelper.sanitizeFileName("My: Cool / Video? *2026*", "720p", "mp4")
        assertEquals("My Cool Video 2026_720p.mp4", fileName)

        val audioName = VideoDownloadHelper.sanitizeFileName("Best Song 2026!", "128kbps", "m4a")
        assertEquals("Best Song 2026!_128kbps.m4a", audioName)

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
    fun configuresVisionOsAndIosProducerWithoutAndroidVrOrBrowserHeaders() {
        val names = InnertubeClientResolver.PROFILES.map { it.name }
        assertEquals("VISIONOS", names[0])
        assertEquals("IOS_PRODUCER", names[1])
        assertFalse(names.contains("ANDROID_VR"))
        assertTrue(InnertubeClientResolver.PROFILES.all { !it.sendOriginReferer })
    }

    @Test
    fun parsesInnertubePlayerFormatsAndOmitsOriginRefererForNativeClients() {
        val profile = InnertubeClientResolver.PROFILES.first()
        val responseJson = """
            {
              "streamingData": {
                "formats": [
                  { "itag": 18, "url": "https://rr2.googlevideo.com/videoplayback?itag=18", "mimeType": "video/mp4; codecs=\"avc1.42001E\"", "qualityLabel": "360p", "contentLength": "12345678", "height": 360, "fps": 30 },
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
        assertEquals("VISIONOS", formats[0].clientName)
        assertNull(formats[0].origin)
        assertNull(formats[0].referer)
        assertFalse(formats[0].includeCookies)
    }

    @Test
    fun pairsAdaptiveH264VideoWithBestM4aAudioAndFiltersIncompatibleCodecs() {
        val profile = InnertubeClientResolver.PROFILES.first()
        val responseJson = """
            {
              "streamingData": {
                "formats": [
                  { "itag": 18, "url": "https://rr1.googlevideo.com/videoplayback?itag=18", "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"", "qualityLabel": "360p", "height": 360, "fps": 30, "contentLength": "10485760", "bitrate": 400000 }
                ],
                "adaptiveFormats": [
                  { "itag": 299, "url": "https://rr1.googlevideo.com/videoplayback?itag=299", "mimeType": "video/mp4; codecs=\"avc1.64002a\"", "qualityLabel": "1080p60", "height": 1080, "fps": 60, "contentLength": "52428800", "bitrate": 4500000 },
                  { "itag": 399, "url": "https://rr1.googlevideo.com/videoplayback?itag=399", "mimeType": "video/mp4; codecs=\"av01.0.08M.08\"", "qualityLabel": "1080p", "height": 1080, "fps": 30, "contentLength": "31457280", "bitrate": 2500000 },
                  { "itag": 136, "url": "https://rr1.googlevideo.com/videoplayback?itag=136", "mimeType": "video/mp4; codecs=\"avc1.4d401f\"", "qualityLabel": "720p", "height": 720, "fps": 30, "contentLength": "20971520", "bitrate": 1500000 },
                  { "itag": 134, "url": "https://rr1.googlevideo.com/videoplayback?itag=134", "mimeType": "video/mp4; codecs=\"avc1.4d401e\"", "qualityLabel": "360p", "height": 360, "fps": 30, "contentLength": "8388608", "bitrate": 500000 },
                  { "itag": 160, "url": "https://rr1.googlevideo.com/videoplayback?itag=160", "mimeType": "video/mp4; codecs=\"avc1.4d400c\"", "qualityLabel": "144p", "height": 144, "fps": 30, "contentLength": "2097152", "bitrate": 100000 },
                  { "itag": 140, "url": "https://rr1.googlevideo.com/videoplayback?itag=140", "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "contentLength": "4194304", "bitrate": 129450 },
                  { "itag": 139, "url": "https://rr1.googlevideo.com/videoplayback?itag=139", "mimeType": "audio/mp4; codecs=\"mp4a.40.5\"", "contentLength": "1572864", "bitrate": 48800 },
                  { "itag": 251, "url": "https://rr1.googlevideo.com/videoplayback?itag=251", "mimeType": "audio/webm; codecs=\"opus\"", "contentLength": "4718592", "bitrate": 160000 }
                ]
              }
            }
        """.trimIndent()

        val parsed = InnertubeClientResolver.parsePlayerAllStreamsResponse(responseJson, "dQw4w9WgXcQ", profile)
        val resolved = VideoDownloadHelper.buildResolvedFormats(
            progressiveVideos = parsed.progressiveVideos,
            adaptiveVideos = parsed.adaptiveVideos,
            adaptiveAudios = parsed.adaptiveAudios
        )

        // Videos: 1080p60 (adaptive, AV1 1080p filtered out), 720p (adaptive), 360p (progressive preferred), 144p (adaptive)
        assertEquals(listOf("1080p60", "720p", "360p", "144p"), resolved.videoOptions.map { it.qualityLabel })
        assertTrue(resolved.videoOptions[0].isAdaptiveVideoOnly)
        assertNotNull(resolved.videoOptions[0].pairedAudio)
        assertEquals(140, resolved.videoOptions[0].pairedAudio!!.itag)
        assertEquals(52428800L + 4194304L, resolved.videoOptions[0].estimatedTotalBytes)
        assertEquals("Video · 1080p60 MP4 HD · 54.0 MB", resolved.videoOptions[0].displayLabel)

        // 360p prefers single-step progressive over adaptive video-only
        val v360 = resolved.videoOptions.first { it.qualityLabel == "360p" }
        assertFalse(v360.isAdaptiveVideoOnly)
        assertEquals(18, v360.itag)

        // Audio-only: M4A 129 kbps & 49 kbps (preferred over opus for universal Gallery/Music compatibility)
        assertEquals(2, resolved.audioOptions.size)
        assertEquals(140, resolved.audioOptions[0].itag)
        assertEquals("m4a", resolved.audioOptions[0].fileExtension)
        assertEquals("audio/mp4", resolved.audioOptions[0].cleanMimeType)
        assertEquals("Audio · M4A 129 kbps · 4.0 MB", resolved.audioOptions[0].displayLabel)
        assertEquals(139, resolved.audioOptions[1].itag)
    }
}
