package com.tubeshield.app.ui

import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ProgressBar

/**
 * Lightweight 120Hz GPU-only motion & haptic feedback helpers.
 * Only animates alpha, scaleX/Y, and translationX/Y so layout/measure never thrashes.
 */
object MotionHelper {

    private val decelerate = DecelerateInterpolator(1.6f)
    private val overshoot = OvershootInterpolator(1.7f)

    fun tickHaptic(view: View, enabled: Boolean) {
        if (!enabled) return
        try {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } catch (_: Exception) {}
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attachPressSpring(
        view: View,
        animationsEnabled: () -> Boolean,
        hapticsEnabled: () -> Boolean,
        pressedScale: Float = 0.92f
    ) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (animationsEnabled()) {
                        v.animate().cancel()
                        v.animate()
                            .scaleX(pressedScale)
                            .scaleY(pressedScale)
                            .setDuration(75L)
                            .setInterpolator(decelerate)
                            .start()
                    }
                    tickHaptic(v, hapticsEnabled())
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (animationsEnabled()) {
                        v.animate().cancel()
                        v.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(170L)
                            .setInterpolator(overshoot)
                            .start()
                    } else {
                        v.scaleX = 1f
                        v.scaleY = 1f
                    }
                }
            }
            false // Preserve click & ripple handling
        }
    }

    fun popBadge(view: View, enabled: Boolean) {
        if (!enabled) return
        view.animate().cancel()
        view.animate()
            .scaleX(1.16f)
            .scaleY(1.16f)
            .setDuration(90L)
            .setInterpolator(decelerate)
            .withEndAction {
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(180L)
                    .setInterpolator(overshoot)
                    .start()
            }
            .start()
    }

    fun animatePillVisibility(view: View, show: Boolean, enabled: Boolean) {
        val density = view.resources.displayMetrics.density
        view.animate().cancel()
        if (!enabled) {
            view.alpha = if (show) 1f else 0f
            view.translationY = 0f
            view.scaleX = 1f
            view.scaleY = 1f
            view.visibility = if (show) View.VISIBLE else View.GONE
            return
        }

        if (show) {
            if (view.visibility != View.VISIBLE) {
                view.alpha = 0f
                view.translationY = -8f * density
                view.scaleX = 0.92f
                view.scaleY = 0.92f
                view.visibility = View.VISIBLE
            }
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(190L)
                .setInterpolator(overshoot)
                .start()
        } else if (view.visibility == View.VISIBLE) {
            view.animate()
                .alpha(0f)
                .translationY(-6f * density)
                .scaleX(0.92f)
                .scaleY(0.92f)
                .setDuration(130L)
                .setInterpolator(decelerate)
                .withEndAction { view.visibility = View.GONE }
                .start()
        }
    }

    fun animateProgress(bar: ProgressBar, targetProgress: Int, enabled: Boolean) {
        val clamped = targetProgress.coerceIn(0, 100)
        if (!enabled) {
            bar.animate().cancel()
            bar.alpha = 1f
            bar.progress = clamped
            bar.visibility = if (clamped in 1..99) View.VISIBLE else View.GONE
            return
        }

        if (clamped < 100) {
            bar.animate().cancel()
            if (bar.visibility != View.VISIBLE) {
                bar.alpha = 1f
                bar.progress = 0
                bar.visibility = View.VISIBLE
            }
            val current = bar.progress
            if (clamped > current) {
                ObjectAnimator.ofInt(bar, "progress", current, clamped).apply {
                    duration = 120L
                    interpolator = decelerate
                    start()
                }
            } else {
                bar.progress = clamped
            }
        } else {
            bar.progress = 100
            bar.animate().cancel()
            bar.animate()
                .alpha(0f)
                .setDuration(220L)
                .setStartDelay(80L)
                .setInterpolator(decelerate)
                .withEndAction {
                    bar.visibility = View.GONE
                    bar.alpha = 1f
                    bar.progress = 0
                }
                .start()
        }
    }

    fun animateSheetEntrance(views: List<View>, enabled: Boolean) {
        if (!enabled) return
        val density = views.firstOrNull()?.resources?.displayMetrics?.density ?: 2f
        views.forEachIndexed { idx, v ->
            v.animate().cancel()
            v.alpha = 0f
            v.translationY = 12f * density
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay((idx * 24L).coerceAtMost(140L))
                .setDuration(200L)
                .setInterpolator(decelerate)
                .start()
        }
    }

    fun pulseStatViews(views: List<View>, enabled: Boolean) {
        if (!enabled) return
        views.forEach { v ->
            v.animate().cancel()
            v.scaleX = 0.94f
            v.scaleY = 0.94f
            v.alpha = 0.72f
            v.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(180L)
                .setInterpolator(overshoot)
                .start()
        }
    }
}
