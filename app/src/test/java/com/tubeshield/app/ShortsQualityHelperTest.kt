package com.tubeshield.app

import com.tubeshield.app.player.ShortsQualityHelper
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsQualityHelperTest {

    @Test
    fun mapsQualityIdsToReadableLabels() {
        assertEquals("Auto", ShortsQualityHelper.labelFor("auto"))
        assertEquals("1080p", ShortsQualityHelper.labelFor("hd1080"))
        assertEquals("720p", ShortsQualityHelper.labelFor("hd720"))
        assertEquals("480p", ShortsQualityHelper.labelFor("large"))
        assertEquals("360p", ShortsQualityHelper.labelFor("medium"))
        assertEquals("240p", ShortsQualityHelper.labelFor("small"))
        assertEquals("144p", ShortsQualityHelper.labelFor("tiny"))
        assertEquals("auto", ShortsQualityHelper.normalizeId("unknown_mode"))
    }

    @Test
    fun detectsShortsUrlsAccurately() {
        assertTrue(ShortsQualityHelper.isShortsUrl("https://m.youtube.com/shorts/abc123XYZ_-"))
        assertTrue(ShortsQualityHelper.isShortsUrl("https://www.youtube.com/shorts"))
        assertFalse(ShortsQualityHelper.isShortsUrl("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertFalse(ShortsQualityHelper.isShortsUrl("https://m.youtube.com/"))
    }

    @Test
    fun parsesAndSortsAvailablePlayerQualitiesWithAutoFirst() {
        val arr = JSONArray().apply {
            put(JSONObject().put("id", "medium").put("label", "360p"))
            put(JSONObject().put("id", "hd1080").put("label", "1080p"))
            put(JSONObject().put("id", "hd720").put("label", "720p"))
            put(JSONObject().put("id", "hd720").put("label", "720p")) // duplicate
        }

        val options = ShortsQualityHelper.parseAvailableOptions(arr)
        assertEquals(4, options.size)
        assertEquals("auto", options[0].id)
        assertEquals("hd1080", options[1].id)
        assertEquals("hd720", options[2].id)
        assertEquals("medium", options[3].id)

        // Fallback to presets when empty
        assertEquals(ShortsQualityHelper.PRESET_OPTIONS.size, ShortsQualityHelper.parseAvailableOptions(null).size)
        assertEquals(
            ShortsQualityHelper.VIDEO_PRESET_OPTIONS.size,
            ShortsQualityHelper.parseAvailableOptions(null, ShortsQualityHelper.VIDEO_PRESET_OPTIONS).size
        )
    }

    @Test
    fun normalizesAndFormatsPlaybackSpeeds() {
        assertEquals(1.0f, ShortsQualityHelper.normalizeSpeed(Float.NaN), 0.001f)
        assertEquals(1.25f, ShortsQualityHelper.normalizeSpeed(1.23f), 0.001f)
        assertEquals(2.0f, ShortsQualityHelper.normalizeSpeed(5.0f), 0.001f)
        assertEquals("1×", ShortsQualityHelper.formatSpeedLabel(1.0f))
        assertEquals("1.25×", ShortsQualityHelper.formatSpeedLabel(1.25f))
        assertEquals("1.5×", ShortsQualityHelper.formatSpeedLabel(1.5f))
        assertEquals("2×", ShortsQualityHelper.formatSpeedLabel(2.0f))
        assertEquals("0.5×", ShortsQualityHelper.formatSpeedLabel(0.5f))
        assertTrue(ShortsQualityHelper.VIDEO_PRESET_OPTIONS.any { it.id == "hd2160" })
        assertTrue(ShortsQualityHelper.VIDEO_PRESET_OPTIONS.any { it.id == "hd1440" })
    }
}
