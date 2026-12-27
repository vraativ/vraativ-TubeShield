package com.tubeshield.app.util

import java.util.Locale
import kotlin.math.roundToLong

object Formatters {

    fun formatCount(value: Long): String {
        return when {
            value >= 1_000_000L -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
            value >= 10_000L -> String.format(Locale.US, "%.1fK", value / 1_000.0)
            value >= 1_000L -> String.format(Locale.US, "%,d", value)
            else -> value.toString()
        }
    }

    fun formatDuration(totalSeconds: Double): String {
        val secs = totalSeconds.coerceAtLeast(0.0).roundToLong()
        val hours = secs / 3600
        val minutes = (secs % 3600) / 60
        val remaining = secs % 60
        return when {
            hours > 0 -> String.format(Locale.US, "%dh %02dm", hours, minutes)
            minutes > 0 -> String.format(Locale.US, "%dm %02ds", minutes, remaining)
            else -> "${remaining}s"
        }
    }

    fun formatDurationShort(totalSeconds: Double): String {
        val secs = totalSeconds.coerceAtLeast(0.0).roundToLong()
        val minutes = secs / 60
        val remaining = secs % 60
        return if (minutes > 0) {
            String.format(Locale.US, "%d:%02d", minutes, remaining)
        } else {
            "${remaining}s"
        }
    }
}
