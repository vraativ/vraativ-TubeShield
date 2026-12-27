package com.tubeshield.app.player

import kotlin.math.roundToInt

/**
 * Pure Kotlin helpers for TubeShield's clean anti-distortion Volume Booster (100%–200%).
 */
object VolumeBoosterHelper {

    const val MIN_PERCENT = 100
    const val MAX_PERCENT = 200
    const val STEP_PERCENT = 5

    val PRESETS = listOf(100, 125, 150, 175, 200)

    fun normalizePercent(raw: Int): Int {
        val clamped = raw.coerceIn(MIN_PERCENT, MAX_PERCENT)
        val steps = ((clamped - MIN_PERCENT).toFloat() / STEP_PERCENT).roundToInt()
        return (MIN_PERCENT + steps * STEP_PERCENT).coerceIn(MIN_PERCENT, MAX_PERCENT)
    }

    fun gainMultiplier(percent: Int): Float {
        return normalizePercent(percent) / 100f
    }

    /**
     * Converts boost percent (100%–200%) to millibels for Android's native LoudnessEnhancer.
     * 100% -> 0 mB (bypass), 125% -> +300 mB (+3 dB), 150% -> +600 mB (+6 dB),
     * 175% -> +900 mB (+9 dB), 200% -> +1200 mB (+12 dB).
     */
    fun targetGainMb(percent: Int): Int {
        val clean = normalizePercent(percent)
        return (clean - MIN_PERCENT) * 12
    }

    /**
     * Perceptual linear multiplier for the Web Audio fallback when native LoudnessEnhancer
     * is unavailable on a device. Maps 100% -> 1.0x (0 dB) up to 200% -> 3.0x (~+9.5 dB)
     * so loudness increase is clearly audible without severe clipping.
     */
    fun webAudioGainMultiplier(percent: Int): Float {
        val clean = normalizePercent(percent)
        if (clean <= MIN_PERCENT) return 1.0f
        return 1.0f + ((clean - MIN_PERCENT) / 100f) * 2.0f
    }

    fun formatBadgeLabel(percent: Int): String {
        val clean = normalizePercent(percent)
        return when {
            clean <= MIN_PERCENT -> "Off (100%)"
            clean >= MAX_PERCENT -> "200% (Max)"
            else -> "$clean%"
        }
    }

    fun formatToastLabel(percent: Int): String {
        val clean = normalizePercent(percent)
        return if (clean <= MIN_PERCENT) "Normal (100%)" else "$clean% (+${clean - 100}%)"
    }
}
