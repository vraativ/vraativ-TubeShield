package com.tubeshield.app.player

import android.media.audiofx.LoudnessEnhancer

/**
 * Hardware/DSP-level volume booster backed by Android's LoudnessEnhancer on the global output mix.
 *
 * Unlike Web Audio MediaElementAudioSourceNode (which gets suspended without a DOM user gesture,
 * fails on cross-origin streams, and misses preloaded Shorts <video> tags), LoudnessEnhancer works
 * directly on the rendered WebView audio output with a built-in anti-clipping limiter.
 *
 * If a device/ROM blocks session-0 LoudnessEnhancer, [apply] returns false so MainActivity cleanly
 * falls back to the Web Audio booster without double-boosting.
 */
class NativeVolumeBooster {

    private var enhancer: LoudnessEnhancer? = null
    private var permanentlyUnsupported = false
    private var activeBoostPercent = VolumeBoosterHelper.MIN_PERCENT

    @Synchronized
    fun isUsingNativeBoost(): Boolean = enhancer != null && !permanentlyUnsupported

    @Synchronized
    fun apply(percent: Int, active: Boolean): Boolean {
        val clean = VolumeBoosterHelper.normalizePercent(percent)
        val shouldBoost = active && clean > VolumeBoosterHelper.MIN_PERCENT

        if (!shouldBoost) {
            activeBoostPercent = VolumeBoosterHelper.MIN_PERCENT
            try {
                enhancer?.let {
                    it.setTargetGain(0)
                    it.enabled = false
                }
            } catch (_: Exception) {
                releaseInternal()
            }
            // If native enhancer is already known working (or not yet needed), return !permanentlyUnsupported
            return !permanentlyUnsupported && enhancer != null
        }

        if (permanentlyUnsupported) {
            return false
        }

        return try {
            val fx = enhancer ?: LoudnessEnhancer(0).also { enhancer = it }
            val gainMb = VolumeBoosterHelper.targetGainMb(clean)
            fx.setTargetGain(gainMb)
            if (!fx.enabled) {
                fx.enabled = true
            }
            // Confirm effect actually accepted gain & enabled state on this ROM
            val confirmed = fx.enabled
            if (confirmed) {
                activeBoostPercent = clean
                true
            } else {
                releaseInternal()
                permanentlyUnsupported = true
                false
            }
        } catch (_: Throwable) {
            releaseInternal()
            permanentlyUnsupported = true
            false
        }
    }

    @Synchronized
    fun release() {
        activeBoostPercent = VolumeBoosterHelper.MIN_PERCENT
        releaseInternal()
    }

    private fun releaseInternal() {
        val fx = enhancer ?: return
        enhancer = null
        try {
            fx.setTargetGain(0)
            fx.enabled = false
        } catch (_: Exception) {}
        try {
            fx.release()
        } catch (_: Exception) {}
    }
}
