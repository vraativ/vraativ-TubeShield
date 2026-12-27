package com.tubeshield.app

import com.tubeshield.app.data.WatchHistoryHelper
import com.tubeshield.app.data.WatchHistoryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchHistoryHelperTest {

    @Test
    fun validatesVideoIdsAndCleansTitles() {
        assertTrue(WatchHistoryHelper.isValidVideoId("dQw4w9WgXcQ"))
        assertFalse(WatchHistoryHelper.isValidVideoId("short"))
        assertFalse(WatchHistoryHelper.isValidVideoId("bad id!@#$%"))

        assertEquals("My Song", WatchHistoryHelper.cleanTitle("My Song - YouTube"))
        assertEquals("", WatchHistoryHelper.cleanTitle("YouTube"))
        assertEquals("", WatchHistoryHelper.cleanTitle("  - YouTube "))
        assertEquals("Channel Name", WatchHistoryHelper.cleanChannel("  Channel   Name "))
    }

    @Test
    fun upsertsDeduplicatesAndPreservesRealMetadata() {
        val initial = WatchHistoryHelper.upsert(
            existing = emptyList(),
            videoId = "dQw4w9WgXcQ",
            rawTitle = "First Video - YouTube",
            rawChannel = "Rick",
            isShort = false,
            positionSeconds = 35,
            durationSeconds = 212,
            nowMs = 1_000L,
            countAsNewWatch = true
        )
        assertEquals(1, initial.size)
        assertEquals("First Video", initial[0].title)
        assertEquals("Rick", initial[0].channel)
        assertEquals(35, initial[0].positionSeconds)
        assertEquals(1, initial[0].watchCount)

        val second = WatchHistoryHelper.upsert(
            existing = initial,
            videoId = "9bZkp7q19f0",
            rawTitle = "Second Video",
            rawChannel = "Psy",
            isShort = true,
            positionSeconds = 5,
            durationSeconds = 40,
            nowMs = 2_000L,
            countAsNewWatch = true
        )
        assertEquals(2, second.size)
        assertEquals("9bZkp7q19f0", second[0].videoId)

        // Re-watching first video with placeholder title must keep its real title & channel and move it to top
        val rewatched = WatchHistoryHelper.upsert(
            existing = second,
            videoId = "dQw4w9WgXcQ",
            rawTitle = "YouTube",
            rawChannel = "",
            isShort = false,
            positionSeconds = 0,
            durationSeconds = 0,
            nowMs = 3_000L,
            countAsNewWatch = true
        )
        assertEquals(2, rewatched.size)
        assertEquals("dQw4w9WgXcQ", rewatched[0].videoId)
        assertEquals("First Video", rewatched[0].title)
        assertEquals("Rick", rewatched[0].channel)
        assertEquals(212, rewatched[0].durationSeconds)
        assertEquals(2, rewatched[0].watchCount)
    }

    @Test
    fun filtersRemovesAndRoundTripsJsonWithoutDroppingItems() {
        val items = listOf(
            WatchHistoryItem("aaaaaaaaaaa", "Kotlin Tutorial", "JetBrains", false, 5_000L, 45, 300, 1),
            WatchHistoryItem("bbbbbbbbbbb", "Funny Cat", "Cats Daily", true, 3_000L, 0, 15, 2),
            WatchHistoryItem("ccccccccccc", "Lo-fi Beats", "Chillhop", false, 4_000L, 290, 300, 1)
        )

        val json = WatchHistoryHelper.toJsonString(items)
        val parsed = WatchHistoryHelper.parseJsonString(json)
        assertEquals(3, parsed.size)
        // Sorted newest first
        assertEquals("aaaaaaaaaaa", parsed[0].videoId)
        assertEquals("ccccccccccc", parsed[1].videoId)
        assertEquals("bbbbbbbbbbb", parsed[2].videoId)

        assertEquals(1, WatchHistoryHelper.filter(parsed, "jetbrains").size)
        assertEquals(1, WatchHistoryHelper.filter(parsed, "cat").size)
        assertEquals(3, WatchHistoryHelper.filter(parsed, "  ").size)

        val afterRemove = WatchHistoryHelper.removeById(parsed, "bbbbbbbbbbb")
        assertEquals(2, afterRemove.size)
        assertTrue(afterRemove.none { it.videoId == "bbbbbbbbbbb" })
    }

    @Test
    fun buildsResumeUrlsAndDurations() {
        assertEquals(
            "https://m.youtube.com/watch?v=aaaaaaaaaaa&t=65s",
            WatchHistoryHelper.buildWatchUrl("aaaaaaaaaaa", isShort = false, positionSeconds = 65, durationSeconds = 300)
        )
        // Do not append resume timestamp if near the end
        assertEquals(
            "https://m.youtube.com/watch?v=aaaaaaaaaaa",
            WatchHistoryHelper.buildWatchUrl("aaaaaaaaaaa", isShort = false, positionSeconds = 295, durationSeconds = 300)
        )
        // Do not append resume timestamp on Shorts
        assertEquals(
            "https://m.youtube.com/shorts/bbbbbbbbbbb",
            WatchHistoryHelper.buildWatchUrl("bbbbbbbbbbb", isShort = true, positionSeconds = 20, durationSeconds = 40)
        )

        assertEquals("0:45", WatchHistoryHelper.formatVideoDuration(45))
        assertEquals("2:05", WatchHistoryHelper.formatVideoDuration(125))
        assertEquals("1:01:01", WatchHistoryHelper.formatVideoDuration(3661))
        assertEquals("Just now", WatchHistoryHelper.formatRelativeTime(1_000_000L, 1_015_000L))
        assertEquals("5m ago", WatchHistoryHelper.formatRelativeTime(1_000_000L, 1_300_000L))
        assertEquals("2h ago", WatchHistoryHelper.formatRelativeTime(1_000_000L, 8_200_000L))
    }
}
