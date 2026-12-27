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
            listener.onBannersHidden(count.coerceAtMost(200), sampleLabel ?: "Ad banner hidden")
        }
    }

    @JavascriptInterface
    fun onVideoAdSkipped(secondsSaved: Double, label: String?) {
        val safe = if (secondsSaved.isFinite() && secondsSaved >= 0.0) secondsSaved else 0.0
        listener.onVideoAdSkipped(safe, label ?: "Video ad skipped")
    }

    @JavascriptInterface
    fun onSponsorSkipped(category: String?, secondsSaved: Double) {
        val safe = if (secondsSaved.isFinite() && secondsSaved >= 0.0) secondsSaved else 0.0
        listener.onSponsorSkipped(category?.ifBlank { "sponsor" } ?: "sponsor", safe)
    }

    @JavascriptInterface
    fun onVideoIdChanged(videoId: String?) {
        listener.onVideoIdChanged(videoId?.trim() ?: "")
    }

    @JavascriptInterface
    fun onPlaybackStateChanged(isPlaying: Boolean, title: String?) {
        listener.onPlaybackStateChanged(isPlaying, title?.trim().orEmpty())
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
        if (cleanId.isEmpty()) return
        listener.onWatchHistoryUpdate(
            videoId = cleanId,
            title = title?.trim().orEmpty(),
            channel = channel?.trim().orEmpty(),
            isShort = isShort,
            positionSeconds = positionSeconds.coerceAtLeast(0),
            durationSeconds = durationSeconds.coerceAtLeast(0)
        )
    }

    @JavascriptInterface
    fun openVoiceSearch() {
        listener.onVoiceSearchRequested()
    }
}
