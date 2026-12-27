package com.tubeshield.app.data

/**
 * Single persisted entry in TubeShield's local Watch History.
 * Entries stay stored on disk indefinitely until the user deletes them or taps Clear All.
 */
data class WatchHistoryItem(
    val videoId: String,
    val title: String,
    val channel: String,
    val isShort: Boolean,
    val watchedAtMs: Long,
    val positionSeconds: Int = 0,
    val durationSeconds: Int = 0,
    val watchCount: Int = 1
) {
    val watchUrl: String
        get() = WatchHistoryHelper.buildWatchUrl(videoId, isShort, positionSeconds, durationSeconds)

    val thumbnailUrl: String
        get() = WatchHistoryHelper.buildThumbnailUrl(videoId)

    val progressPercent: Int
        get() = if (durationSeconds > 0 && positionSeconds > 0) {
            ((positionSeconds.toDouble() / durationSeconds.toDouble()) * 100.0)
                .toInt()
                .coerceIn(0, 100)
        } else {
            0
        }
}
