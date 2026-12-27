package com.tubeshield.app.ui

import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.ProgressBar

/**
 * Lightweight 120Hz GPU-only motion & haptic feedback helpers.
 * Uses modern cubic-bezier curves + hardware layer promotion (.withLayer())
 * and only animates alpha, scaleX/Y, and translationX/Y so layout never thrashes.
 */
object MotionHelper {

    // Smooth iOS/Material-3-inspired spring-deceleration curves
    private val smoothOut = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val crispSpring = PathInterpolator(0.18f, 0.9f, 0.28f, 1.18f)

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
        pressedScale: Float = 0.93f
    ) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (animationsEnabled()) {
                        v.animate().cancel()
                        v.animate()
                            .scaleX(pressedScale)
                            .scaleY(pressedScale)
                            .setDuration(65L)
                            .setInterpolator(smoothOut)
                            .withLayer()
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
                            .setDuration(155L)
                            .setInterpolator(crispSpring)
                            .withLayer()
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
            .scaleX(1.14f)
            .scaleY(1.14f)
            .setDuration(75L)
            .setInterpolator(smoothOut)
            .withLayer()
            .withEndAction {
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(155L)
                    .setInterpolator(crispSpring)
                    .withLayer()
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
                view.translationY = -6f * density
                view.scaleX = 0.94f
                view.scaleY = 0.94f
                view.visibility = View.VISIBLE
            }
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(165L)
                .setInterpolator(crispSpring)
                .withLayer()
                .start()
        } else if (view.visibility == View.VISIBLE) {
            view.animate()
                .alpha(0f)
                .translationY(-5f * density)
                .scaleX(0.94f)
                .scaleY(0.94f)
                .setDuration(115L)
                .setInterpolator(smoothOut)
                .withLayer()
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
                    duration = 100L
                    interpolator = smoothOut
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
                .setDuration(180L)
                .setStartDelay(60L)
                .setInterpolator(smoothOut)
                .withEndAction {
                    bar.visibility = View.GONE
                    bar.alpha = 1f
                    bar.progress = 0
                }
                .start()
        }
    }

    fun animateSheetEntrance(views: List<View>, enabled: Boolean) {
        if (!enabled) {
            views.forEach { v ->
                v.animate().cancel()
                v.alpha = 1f
                v.translationX = 0f
                v.translationY = 0f
                v.scaleX = 1f
                v.scaleY = 1f
            }
            return
        }
        val density = views.firstOrNull()?.resources?.displayMetrics?.density ?: 2f
        views.forEachIndexed { idx, v ->
            v.animate().cancel()
            val xOffset = if (idx % 2 == 0) -7f * density else 7f * density
            v.alpha = 0f
            v.translationX = xOffset
            v.translationY = 16f * density
            v.scaleX = 0.94f
            v.scaleY = 0.94f
            v.animate()
                .alpha(1f)
                .translationX(0f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay((idx * 22L).coerceAtMost(198L))
                .setDuration(255L)
                .setInterpolator(crispSpring)
                .withLayer()
                .start()
        }
    }

    fun startGlowPulse(view: View, enabled: Boolean) {
        stopGlowPulse(view)
        if (!enabled) return
        val scaleX = android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 0.94f, 1.09f)
        val scaleY = android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.94f, 1.09f)
        val alpha = android.animation.PropertyValuesHolder.ofFloat(View.ALPHA, 0.72f, 1.0f)
        val animator = ObjectAnimator.ofPropertyValuesHolder(view, scaleX, scaleY, alpha).apply {
            duration = 1750L
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
        }
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        view.tag = animator
        animator.start()
    }

    fun stopGlowPulse(view: View) {
        val existing = view.tag as? ObjectAnimator
        existing?.cancel()
        view.tag = null
        view.scaleX = 1f
        view.scaleY = 1f
        view.alpha = 1f
        view.setLayerType(View.LAYER_TYPE_NONE, null)
    }

    fun startLogoFloatMotion(view: View, enabled: Boolean) {
        stopLogoFloatMotion(view)
        if (!enabled) return
        val density = view.resources.displayMetrics.density
        val ty = android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, -1.8f * density, 1.8f * density)
        val rot = android.animation.PropertyValuesHolder.ofFloat(View.ROTATION, -6f, 6f)
        val sx = android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 0.95f, 1.08f)
        val sy = android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.95f, 1.08f)
        val animator = ObjectAnimator.ofPropertyValuesHolder(view, ty, rot, sx, sy).apply {
            duration = 2100L
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
        }
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        view.tag = animator
        animator.start()
    }

    fun stopLogoFloatMotion(view: View) {
        val existing = view.tag as? ObjectAnimator
        existing?.cancel()
        view.tag = null
        view.translationY = 0f
        view.rotation = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        view.setLayerType(View.LAYER_TYPE_NONE, null)
    }

    fun startEqualizerMotion(bars: List<View>, enabled: Boolean) {
        stopEqualizerMotion(bars)
        if (!enabled) return
        val durations = longArrayOf(420L, 310L, 480L, 360L, 520L)
        val delays = longArrayOf(0L, 90L, 180L, 60L, 240L)
        bars.forEachIndexed { idx, bar ->
            bar.pivotY = bar.height.takeIf { it > 0 }?.toFloat() ?: (20f * bar.resources.displayMetrics.density)
            val anim = ObjectAnimator.ofFloat(bar, View.SCALE_Y, 0.22f, 1.0f).apply {
                duration = durations[idx % durations.size]
                startDelay = delays[idx % delays.size]
                repeatCount = ObjectAnimator.INFINITE
                repeatMode = ObjectAnimator.REVERSE
                interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            }
            bar.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            bar.tag = anim
            anim.start()
        }
    }

    fun stopEqualizerMotion(bars: List<View>) {
        bars.forEach { bar ->
            (bar.tag as? ObjectAnimator)?.cancel()
            bar.tag = null
            bar.scaleY = 0.35f
            bar.setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }

    fun startDiscSpin(view: View, enabled: Boolean) {
        stopDiscSpin(view)
        if (!enabled) return
        val anim = ObjectAnimator.ofFloat(view, View.ROTATION, 0f, 360f).apply {
            duration = 6500L
            repeatCount = ObjectAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
        }
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        view.tag = anim
        anim.start()
    }

    fun stopDiscSpin(view: View) {
        (view.tag as? ObjectAnimator)?.cancel()
        view.tag = null
        view.setLayerType(View.LAYER_TYPE_NONE, null)
    }

    fun animateFloatingCard(view: View, show: Boolean, enabled: Boolean) {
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
                view.translationY = 24f * density
                view.scaleX = 0.92f
                view.scaleY = 0.92f
                view.visibility = View.VISIBLE
            }
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(260L)
                .setInterpolator(crispSpring)
                .withLayer()
                .start()
        } else if (view.visibility == View.VISIBLE) {
            view.animate()
                .alpha(0f)
                .translationY(18f * density)
                .scaleX(0.92f)
                .scaleY(0.92f)
                .setDuration(150L)
                .setInterpolator(smoothOut)
                .withLayer()
                .withEndAction { view.visibility = View.GONE }
                .start()
        }
    }

    fun animateCounterRoll(tv: android.widget.TextView, targetValue: Long, formatter: (Long) -> String, enabled: Boolean) {
        (tv.tag as? android.animation.ValueAnimator)?.cancel()
        if (!enabled || targetValue <= 0L) {
            tv.text = formatter(targetValue)
            return
        }
        val anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 460L
            interpolator = smoothOut
            addUpdateListener { a ->
                val frac = a.animatedValue as Float
                val current = (targetValue * frac).toLong()
                tv.text = formatter(current)
            }
        }
        tv.tag = anim
        anim.start()
    }

    fun animateChipPop(view: View, enabled: Boolean) {
        if (!enabled) return
        view.animate().cancel()
        view.scaleX = 0.89f
        view.scaleY = 0.89f
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(210L)
            .setInterpolator(crispSpring)
            .withLayer()
            .start()
    }

    fun pulseStatViews(views: List<View>, enabled: Boolean) {
        if (!enabled) return
        views.forEach { v ->
            v.animate().cancel()
            v.scaleX = 0.92f
            v.scaleY = 0.92f
            v.alpha = 0.68f
            v.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(210L)
                .setInterpolator(crispSpring)
                .withLayer()
                .start()
        }
    }
}
