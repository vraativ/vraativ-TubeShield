package com.tubeshield.app.ui

import android.app.Activity
import android.os.Build
import android.view.Display

/**
 * Unlocks the display's highest supported refresh rate (up to 120 Hz) for smooth scrolling
 * and animations across 40/60/90/120 Hz and adaptive LTPO screens without altering resolution.
 */
object DisplayRefreshHelper {

    private const val MAX_PREFERRED_REFRESH_HZ = 120.5f

    fun applyMaxRefreshRate(activity: Activity) {
        try {
            val activeDisplay: Display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                activity.display
            } else {
                @Suppress("DEPRECATION")
                activity.windowManager.defaultDisplay
            } ?: return

            val currentMode = activeDisplay.mode
            val sameSizeModes = activeDisplay.supportedModes.filter {
                it.physicalWidth == currentMode.physicalWidth &&
                    it.physicalHeight == currentMode.physicalHeight
            }
            val candidates = sameSizeModes.ifEmpty { activeDisplay.supportedModes.toList() }
            if (candidates.isEmpty()) return

            // Prefer the highest mode up to 120 Hz; if all modes exceed 120 Hz, fall back gracefully.
            val bestMode = candidates
                .filter { it.refreshRate <= MAX_PREFERRED_REFRESH_HZ }
                .maxByOrNull { it.refreshRate }
                ?: candidates.maxByOrNull { it.refreshRate }
                ?: return

            val attrs = activity.window.attributes
            val modeChanged = attrs.preferredDisplayModeId != bestMode.modeId
            val rateChanged = kotlin.math.abs(attrs.preferredRefreshRate - bestMode.refreshRate) > 0.5f
            if (modeChanged || rateChanged) {
                attrs.preferredDisplayModeId = bestMode.modeId
                @Suppress("DEPRECATION")
                attrs.preferredRefreshRate = bestMode.refreshRate
                activity.window.attributes = attrs
            }
        } catch (_: Exception) {}
    }
}
