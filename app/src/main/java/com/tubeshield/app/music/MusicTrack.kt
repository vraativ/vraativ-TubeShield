package com.tubeshield.app.music

import com.tubeshield.app.data.WatchHistoryHelper

data class MusicTrack(
    val videoId: String,
    val title: String,
    val channel: String = "",
    val durationText: String = "",
    val addedAtMs: Long = System.currentTimeMillis()
) {
    val thumbnailUrl: String
        get() = WatchHistoryHelper.buildThumbnailUrl(videoId)
}
