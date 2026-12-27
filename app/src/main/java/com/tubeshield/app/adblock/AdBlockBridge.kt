package com.tubeshield.app.adblock

import android.webkit.JavascriptInterface

interface AdBlockBridgeListener {
    fun onBannersHidden(count: Int, sampleLabel: String)
    fun onVideoAdSkipped(secondsSaved: Double, label: String)
    fun onSponsorSkipped(category: String, secondsSaved: Double)
    fun onVideoIdChanged(videoId: String)
    fun onPlaybackStateChanged(isPlaying: Boolean, title: String)
    fun onShortsModeChanged(isShorts: Boolean)
    fun onOpenQualityPicker(isShorts: Boolean)
    fun onWatchHistoryUpdate(
        videoId: String,
        title: String,
        channel: String,
        isShort: Boolean,
        positionSeconds: Int,
        durationSeconds: Int
    )
    fun onVoiceSearchRequested()
}

/**
 * Bridge exposed to the WebView JavaScript layer as window.TubeShieldBridge.
 */
class AdBlockBridge(
    private val listener: AdBlockBridgeListener
) {

    @JavascriptInterface
    fun onBannersHidden(count: Int, sampleLabel: String?) {
        if (count > 0) {
            listener.onBannersHidden(
                count.coerceAtMost(200),
                sampleLabel?.take(MAX_LABEL_LEN) ?: "Ad banner hidden"
            )
        }
    }

    @JavascriptInterface
    fun onVideoAdSkipped(secondsSaved: Double, label: String?) {
        val safe = if (secondsSaved.isFinite() && secondsSaved >= 0.0) secondsSaved else 0.0
        listener.onVideoAdSkipped(safe, label?.take(MAX_LABEL_LEN) ?: "Video ad skipped")
    }

    @JavascriptInterface
    fun onSponsorSkipped(category: String?, secondsSaved: Double) {
        val safe = if (secondsSaved.isFinite() && secondsSaved >= 0.0) secondsSaved else 0.0
        listener.onSponsorSkipped(
            category?.trim()?.take(MAX_CATEGORY_LEN)?.ifBlank { "sponsor" } ?: "sponsor",
            safe
        )
    }

    @JavascriptInterface
    fun onVideoIdChanged(videoId: String?) {
        val cleanId = videoId?.trim().orEmpty()
        if (cleanId.isNotEmpty() && !VIDEO_ID_REGEX.matches(cleanId)) return
        listener.onVideoIdChanged(cleanId)
    }

    @JavascriptInterface
    fun onPlaybackStateChanged(isPlaying: Boolean, title: String?) {
        listener.onPlaybackStateChanged(isPlaying, title?.trim()?.take(MAX_TITLE_LEN).orEmpty())
    }

    @JavascriptInterface
    fun onShortsModeChanged(isShorts: Boolean) {
        listener.onShortsModeChanged(isShorts)
    }

    @JavascriptInterface
    fun onOpenQualityPicker(isShorts: Boolean) {
        listener.onOpenQualityPicker(isShorts)
    }

    @JavascriptInterface
    fun onWatchHistoryUpdate(
        videoId: String?,
        title: String?,
        channel: String?,
        isShort: Boolean,
        positionSeconds: Int,
        durationSeconds: Int
    ) {
        val cleanId = videoId?.trim().orEmpty()
        if (!VIDEO_ID_REGEX.matches(cleanId)) return
        listener.onWatchHistoryUpdate(
            videoId = cleanId,
            title = title?.trim()?.take(MAX_TITLE_LEN).orEmpty(),
            channel = channel?.trim()?.take(MAX_CHANNEL_LEN).orEmpty(),
            isShort = isShort,
            positionSeconds = positionSeconds.coerceIn(0, MAX_DURATION_SEC),
            durationSeconds = durationSeconds.coerceIn(0, MAX_DURATION_SEC)
        )
    }

    @JavascriptInterface
    fun openVoiceSearch() {
        listener.onVoiceSearchRequested()
    }

    companion object {
        private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
        private const val MAX_TITLE_LEN = 300
        private const val MAX_CHANNEL_LEN = 120
        private const val MAX_LABEL_LEN = 120
        private const val MAX_CATEGORY_LEN = 40
        private const val MAX_DURATION_SEC = 7 * 24 * 3600
    }
}
