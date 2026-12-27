package com.tubeshield.app.data

data class AppSettings(
    val masterEnabled: Boolean = true,
    val blockAdRequestsAndBanners: Boolean = true,
    val autoSkipVideoAds: Boolean = true,
    val deepJsonAdStripping: Boolean = true,
    val sponsorBlockEnabled: Boolean = true,
    val backgroundAudioEnabled: Boolean = true,
    val hideShorts: Boolean = false,
    val lockShortsFullscreen: Boolean = true,
    val darkModeEnabled: Boolean = false,
    val goldenThemeEnabled: Boolean = false,
    val liquidGlassEnabled: Boolean = false,
    val goldenStarsEnabled: Boolean = true,
    val showDataMetersEnabled: Boolean = true,
    val preferredVideoQuality: String = "auto",
    val preferredShortsQuality: String = "auto",
    val defaultPlaybackSpeed: Float = 1.0f,
    val volumeBoostPercent: Int = 100,
    val audioOnlyMode: Boolean = false,
    val dataSaverBitrate: String = "ultra",
    val dataSaverBlockImages: Boolean = false,
    val loopVideoEnabled: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val animationsEnabled: Boolean = true,
    val sponsorCategories: Set<String> = DEFAULT_SPONSOR_CATEGORIES
) {
    companion object {
        val ALL_SPONSOR_CATEGORIES = listOf(
            "sponsor" to "Sponsor",
            "selfpromo" to "Self-Promo",
            "interaction" to "Interaction",
            "intro" to "Intro",
            "outro" to "Outro",
            "preview" to "Preview",
            "filler" to "Filler"
        )

        val DEFAULT_SPONSOR_CATEGORIES = setOf("sponsor", "selfpromo")
    }
}
