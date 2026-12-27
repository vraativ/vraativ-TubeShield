package com.tubeshield.app

import com.tubeshield.app.sponsorblock.SponsorBlockClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SponsorBlockClientTest {

    @Test
    fun sha256PrefixProducesFourLowercaseHexChars() {
        val prefix = SponsorBlockClient.sha256Prefix("dQw4w9WgXcQ", 4)
        assertEquals(4, prefix.length)
        assertTrue(prefix.matches(Regex("^[0-9a-f]{4}$")))
    }

    @Test
    fun buildRequestUrlUsesHashPrefixAndEncodedCategories() {
        val url = SponsorBlockClient.buildRequestUrl("dQw4w9WgXcQ", listOf("sponsor", "selfpromo"))
        val expectedPrefix = SponsorBlockClient.sha256Prefix("dQw4w9WgXcQ", 4)
        assertTrue(url.startsWith("https://sponsor.ajay.app/api/skipSegments/$expectedPrefix?categories="))
        assertTrue(!url.contains("dQw4w9WgXcQ"))
    }

    @Test
    fun parsesMatchingVideoSegmentsAndFiltersDisallowedOrNonSkip() {
        val sampleJson = """
            [
              {
                "videoID": "OTHER_VIDEO",
                "segments": [
                  { "category": "sponsor", "actionType": "skip", "segment": [10.0, 40.0], "UUID": "u0" }
                ]
              },
              {
                "videoID": "dQw4w9WgXcQ",
                "segments": [
                  { "category": "intro", "actionType": "skip", "segment": [0.0, 12.0], "UUID": "u1" },
                  { "category": "sponsor", "actionType": "skip", "segment": [45.5, 90.0], "UUID": "u2" },
                  { "category": "sponsor", "actionType": "full", "segment": [0.0, 200.0], "UUID": "u3" },
                  { "category": "selfpromo", "actionType": "skip", "segment": [15.0, 15.2], "UUID": "u4" },
                  { "category": "selfpromo", "actionType": "skip", "segment": [120.0, 140.0], "UUID": "u5" }
                ]
              }
            ]
        """.trimIndent()

        val parsed = SponsorBlockClient.parseHashPrefixResponse(
            jsonBody = sampleJson,
            targetVideoId = "dQw4w9WgXcQ",
            allowedCategories = setOf("sponsor", "selfpromo")
        )

        assertEquals(2, parsed.size)
        assertEquals("u2", parsed[0].uuid)
        assertEquals(44.5, parsed[0].duration, 0.01)
        assertEquals("u5", parsed[1].uuid)
        assertEquals(20.0, parsed[1].duration, 0.01)
    }
}
