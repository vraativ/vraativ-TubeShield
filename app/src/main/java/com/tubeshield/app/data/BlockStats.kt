package com.tubeshield.app.data

data class BlockedEvent(
    val type: String, // "request", "banner", "video_ad", "sponsor"
    val label: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class BlockStats(
    val networkRequestsBlocked: Long = 0L,
    val bannersHidden: Long = 0L,
    val videoAdsSkipped: Long = 0L,
    val sponsorsSkipped: Long = 0L,
    val secondsSaved: Double = 0.0
) {
    val totalAdsBlocked: Long
        get() = networkRequestsBlocked + bannersHidden + videoAdsSkipped
}
