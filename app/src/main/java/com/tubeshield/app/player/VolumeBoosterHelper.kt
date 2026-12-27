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
