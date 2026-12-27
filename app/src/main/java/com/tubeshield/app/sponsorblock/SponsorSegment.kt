package com.tubeshield.app.sponsorblock

data class SponsorSegment(
    val uuid: String,
    val category: String,
    val startTime: Double,
    val endTime: Double,
    val actionType: String = "skip"
) {
    val duration: Double
        get() = (endTime - startTime).coerceAtLeast(0.0)
}
