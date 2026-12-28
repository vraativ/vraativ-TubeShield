package com.tubeshield.app

import com.tubeshield.app.download.VideoFormatOption
import com.tubeshield.app.player.DataSaverHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataSaverHelperTest {

    @Test
    fun normalizesBitrateAndEstimatesSavings() {
        assertEquals(DataSaverHelper.BITRATE_ULTRA, DataSaverHelper.normalizeBitrateMode(null))
        assertEquals(DataSaverHelper.BITRATE_ULTRA, DataSaverHelper.normalizeBitrateMode("unknown"))
        assertEquals(DataSaverHelper.BITRATE_STANDARD, DataSaverHelper.normalizeBitrateMode("STANDARD"))
        assertEquals("48 kbps", DataSaverHelper.targetKbpsLabel("ultra"))
        assertEquals("128 kbps", DataSaverHelper.targetKbpsLabel("standard"))

        assertTrue(DataSaverHelper.estimateSavingsPercent(48) >= 90)
        assertTrue(DataSaverHelper.estimateSavingsPercent(128) >= 80)

        val bytes60s = DataSaverHelper.estimateBytesSaved(60.0, 48)
        assertTrue("Expected >6 MB saved per minute at 48kbps, got $bytes60s", bytes60s > 6_000_000L)
        assertEquals("0 KB", DataSaverHelper.formatDataSaved(0L))
        assertEquals("1.5 MB", DataSaverHelper.formatDataSaved((1.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun picksLowestBitrateMp4ForUltraAnd128kForStandard() {
        val streams = listOf(
            VideoFormatOption(
                url = "https://example.com/140",
                qualityLabel = "128kbps",
                mimeType = "audio/mp4; codecs=\"mp4a.40.2\"",
                itag = 140,
                isAudioOnly = true,
                bitrate = 129_000,
                contentLengthBytes = 5_000_000L
            ),
            VideoFormatOption(
                url = "https://example.com/139",
                qualityLabel = "48kbps",
                mimeType = "audio/mp4; codecs=\"mp4a.40.5\"",
                itag = 139,
                isAudioOnly = true,
                bitrate = 48_000,
                contentLengthBytes = 1_900_000L
            ),
            VideoFormatOption(
                url = "https://example.com/249",
                qualityLabel = "50kbps",
                mimeType = "audio/webm; codecs=\"opus\"",
                itag = 249,
                isAudioOnly = true,
                bitrate = 50_000,
                contentLengthBytes = 2_000_000L
            )
        )

        val ultra = DataSaverHelper.pickBestAudioStream(streams, DataSaverHelper.BITRATE_ULTRA)
        assertNotNull(ultra)
        assertEquals(139, ultra?.itag)

        val std = DataSaverHelper.pickBestAudioStream(streams, DataSaverHelper.BITRATE_STANDARD)
        assertNotNull(std)
        assertEquals(140, std?.itag)
    }

    @Test
    fun blocksVideoStreamsStoryboardsAndOptionalImages() {
        assertTrue(
            DataSaverHelper.shouldBlockForDataSaver(
                rawUrl = "https://rr3---sn-abcd.googlevideo.com/videoplayback?itag=18&mime=video%2Fmp4",
                audioOnlyEnabled = true,
                blockMediaStreams = true,
                blockImages = false
            )
        )
        assertFalse(
            DataSaverHelper.shouldBlockForDataSaver(
                rawUrl = "https://rr3---sn-abcd.googlevideo.com/videoplayback?itag=18&mime=video%2Fmp4",
                audioOnlyEnabled = true,
                blockMediaStreams = false,
                blockImages = false
            )
        )
        assertTrue(
            DataSaverHelper.shouldBlockForDataSaver(
                rawUrl = "https://i.ytimg.com/sb/dQw4w9WgXcQ/storyboard3_L2/M0.jpg",
                audioOnlyEnabled = true,
                blockMediaStreams = false,
                blockImages = false
            )
        )
        assertFalse(
            DataSaverHelper.shouldBlockForDataSaver(
                rawUrl = "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg",
                audioOnlyEnabled = true,
                blockMediaStreams = true,
                blockImages = false
            )
        )
        assertTrue(
            DataSaverHelper.shouldBlockForDataSaver(
                rawUrl = "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg",
                audioOnlyEnabled = true,
                blockMediaStreams = true,
                blockImages = true
            )
        )
    }

    @Test
    fun parsesResumeTimestampsAndBuildsSeekUrls() {
        assertEquals(65, DataSaverHelper.parseStartSecondsFromUrl("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=65s"))
        assertEquals(90, DataSaverHelper.parseStartSecondsFromUrl("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=1m30s"))
        assertEquals(3665, DataSaverHelper.parseStartSecondsFromUrl("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=1h1m5s"))
        assertEquals(0, DataSaverHelper.parseStartSecondsFromUrl("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals(
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=42s",
            DataSaverHelper.buildSeekUrl("dQw4w9WgXcQ", 42)
        )
        assertEquals(
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            DataSaverHelper.buildSeekUrl("dQw4w9WgXcQ", 2)
        )
    }

    @Test
    fun ranksAudioStreamsAndStrictlyBlocksVideoOnly() {
        val streams = listOf(
            VideoFormatOption(
                url = "https://example.com/249",
                qualityLabel = "50kbps",
                mimeType = "audio/webm; codecs=\"opus\"",
                itag = 249,
                isAudioOnly = true,
                bitrate = 50_000
            ),
            VideoFormatOption(
                url = "https://example.com/140",
                qualityLabel = "128kbps",
                mimeType = "audio/mp4; codecs=\"mp4a.40.2\"",
                itag = 140,
                isAudioOnly = true,
                bitrate = 129_000
            ),
            VideoFormatOption(
                url = "https://example.com/139",
                qualityLabel = "48kbps",
                mimeType = "audio/mp4; codecs=\"mp4a.40.5\"",
                itag = 139,
                isAudioOnly = true,
                bitrate = 48_000
            )
        )
        val rankedUltra = DataSaverHelper.rankAudioStreams(streams, DataSaverHelper.BITRATE_ULTRA)
        assertEquals(listOf(139, 140, 249), rankedUltra.map { it.itag })

        assertTrue(
            DataSaverHelper.shouldBlockForDataSaver(
                rawUrl = "https://rr3---sn-abcd.googlevideo.com/videoplayback?itag=134&mime=video%2Fmp4",
                audioOnlyEnabled = true,
                blockMediaStreams = false,
                blockImages = false,
                blockVideoOnly = true
            )
        )
        assertTrue(
            DataSaverHelper.shouldBlockForDataSaver(
                rawUrl = "https://rr3---sn-abcd.googlevideo.com/videoplayback?itag=18",
                audioOnlyEnabled = true,
                blockMediaStreams = false,
                blockImages = false,
                blockVideoOnly = true
            )
        )
        assertFalse(
            DataSaverHelper.shouldBlockForDataSaver(
                rawUrl = "https://rr3---sn-abcd.googlevideo.com/videoplayback?itag=139&mime=audio%2Fmp4",
                audioOnlyEnabled = true,
                blockMediaStreams = false,
                blockImages = false,
                blockVideoOnly = true
            )
        )
        assertFalse(
            DataSaverHelper.shouldBlockForDataSaver(
                rawUrl = "https://evilytimg.com/sb/dQw4w9WgXcQ/storyboard.jpg",
                audioOnlyEnabled = true,
                blockMediaStreams = false,
                blockImages = true
            )
        )
        assertEquals(
            "https://m.youtube.com",
            DataSaverHelper.buildSeekUrl("bad&evil=1", 42)
        )
    }
}
