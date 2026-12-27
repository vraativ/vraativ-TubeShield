package com.tubeshield.app.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * Pure math helpers for fullscreen pinch-to-zoom, aspect-fill snapping, and pan clamping.
 */
object ZoomMath {
    const val MIN_SCALE = 1.0f
    const val MAX_SCALE = 3.0f

    fun clampScale(scale: Float): Float {
        if (!scale.isFinite()) return MIN_SCALE
        return scale.coerceIn(MIN_SCALE, MAX_SCALE)
    }

    /**
     * Computes the scale required for a video of [videoAspect] (width/height)
     * to completely fill a container of [containerWidth] x [containerHeight].
     */
    fun computeFillScale(
        containerWidth: Float,
        containerHeight: Float,
        videoAspect: Float = 16f / 9f
    ): Float {
        if (containerWidth <= 0f || containerHeight <= 0f || !videoAspect.isFinite() || videoAspect <= 0f) {
            return 1.25f
        }
        val containerAspect = containerWidth / containerHeight
        val rawFill = if (containerAspect > videoAspect) {
            containerAspect / videoAspect
        } else {
            videoAspect / containerAspect
        }
        return clampScale(rawFill)
    }

    /**
     * Snaps smoothly to Fit (1.0x) or Fill when the user releases near either target.
     */
    fun snapScale(scale: Float, fillScale: Float, threshold: Float = 0.06f): Float {
        val clamped = clampScale(scale)
        if (clamped <= MIN_SCALE + threshold) return MIN_SCALE
        if (fillScale > MIN_SCALE + 0.08f && abs(clamped - fillScale) <= threshold) return fillScale
        return clamped
    }

    /**
     * Clamps normalized pan offset (fraction of container dimension) so the video
     * never pulls past the screen edge.
     */
    fun clampPanRatio(panRatio: Float, scale: Float): Float {
        if (!panRatio.isFinite() || scale <= MIN_SCALE) return 0f
        val maxPan = ((scale - 1f) / (2f * scale)).coerceAtLeast(0f)
        return panRatio.coerceIn(-maxPan, maxPan)
    }

    fun formatZoomLabel(scale: Float, fillScale: Float): String {
        val clamped = clampScale(scale)
        return when {
            clamped <= MIN_SCALE + 0.03f -> "Fit to screen"
            fillScale > MIN_SCALE + 0.08f && abs(clamped - fillScale) <= 0.04f -> "Zoomed to fill"
            else -> String.format(java.util.Locale.US, "%.2f×", clamped)
        }
    }
}

/**
 * Fullscreen container that reliably detects 2-finger pinch-to-zoom even when Chromium
 * WebView calls requestDisallowInterceptTouchEvent(true) on finger-1 down.
 *
 * Uses dispatchTouchEvent so multi-touch gestures are never swallowed by the child WebView,
 * span-ratio scaling to avoid frame-to-frame jitter, 2-finger focal-point panning,
 * and postOnAnimation throttling so JS IPC never backs up.
 */
class ZoomableFullscreenLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    var onZoomChanged: ((scale: Float, panXRatio: Float, panYRatio: Float, fillScale: Float, showBadge: Boolean) -> Unit)? = null

    /**
     * Fullscreen customView passed by WebChromeClient.onShowCustomView.
     * Scaling this view directly on the Android GPU works reliably across SurfaceView,
     * TextureView, and Chromium fullscreen hardware overlays (unlike DOM CSS transforms).
     */
    var nativeFallbackView: View? = null
    var useNativeFallback: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (!value) {
                clearNativeTransform()
            } else {
                applyNativeTransform()
            }
        }

    init {
        clipChildren = true
        clipToPadding = true
    }

    var videoAspectRatio: Float = 16f / 9f
        set(value) {
            if (value.isFinite() && value > 0.2f && value < 5.0f) {
                field = value
            }
        }

    private var currentScale = ZoomMath.MIN_SCALE
    private var panXRatio = 0f
    private var panYRatio = 0f

    // Span-ratio baseline for jitter-free pinching
    private var pinchStartSpan = 0f
    private var pinchStartScale = ZoomMath.MIN_SCALE
    private var lastFocusX = 0f
    private var lastFocusY = 0f

    private var isScaling = false
    private var childCancelledForPinch = false
    private var isPanning = false
    private var downX = 0f
    private var downY = 0f
    private var lastPanX = 0f
    private var lastPanY = 0f
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var snapAnimator: ValueAnimator? = null

    // Frame throttling so evaluateJavascript never floods Chromium IPC
    private var pendingDispatch = false
    private var pendingShowBadge = false
    private val dispatchRunnable = Runnable {
        pendingDispatch = false
        val show = pendingShowBadge
        pendingShowBadge = false
        onZoomChanged?.invoke(currentScale, panXRatio, panYRatio, getCurrentFillScale(), show)
    }

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val doubleTapDetector = android.view.GestureDetector(
        context,
        object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                // Only toggle Fit/Fill in the center band so YouTube's left/right ±10s double-tap seek
                // and top/bottom control bars keep working naturally.
                if (width <= 0 || height <= 0) return false
                val nx = e.x / width
                val ny = e.y / height
                if (nx in 0.28f..0.72f && ny in 0.16f..0.76f) {
                    toggleFitFill()
                    performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    return true
                }
                return false
            }
        }
    )

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                cancelSnapAnimation()
                isScaling = true
                pinchStartSpan = detector.currentSpan.coerceAtLeast(1f)
                pinchStartScale = currentScale
                lastFocusX = detector.focusX
                lastFocusY = detector.focusY
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val span = detector.currentSpan
                if (!span.isFinite() || span <= 1f || pinchStartSpan <= 1f) return false

                // Smooth span-ratio scaling relative to gesture start (avoids multiplicative drift/jitter)
                val targetScale = ZoomMath.clampScale(pinchStartScale * (span / pinchStartSpan))
                currentScale = targetScale

                // Smooth 2-finger pan following focal point movement
                val fx = detector.focusX
                val fy = detector.focusY
                val dfx = fx - lastFocusX
                val dfy = fy - lastFocusY
                lastFocusX = fx
                lastFocusY = fy

                if (width > 0 && height > 0 && currentScale > ZoomMath.MIN_SCALE + 0.01f) {
                    panXRatio = ZoomMath.clampPanRatio(
                        panXRatio + (dfx / (width * currentScale)),
                        currentScale
                    )
                    panYRatio = ZoomMath.clampPanRatio(
                        panYRatio + (dfy / (height * currentScale)),
                        currentScale
                    )
                } else if (currentScale <= ZoomMath.MIN_SCALE + 0.01f) {
                    panXRatio = 0f
                    panYRatio = 0f
                }

                scheduleZoomDispatch(showBadge = true, immediate = false)
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                isScaling = false
                pinchStartSpan = 0f
                val fillScale = getCurrentFillScale()
                val target = ZoomMath.snapScale(currentScale, fillScale)
                if (abs(target - currentScale) > 0.005f) {
                    animateTo(
                        target,
                        ZoomMath.clampPanRatio(panXRatio, target),
                        ZoomMath.clampPanRatio(panYRatio, target)
                    )
                } else {
                    scheduleZoomDispatch(showBadge = true, immediate = true)
                }
            }
        }
    ).apply {
        // Keep responsiveness crisp for 2-finger pinches; disable single-finger quick-scale double-tap conflict
        isQuickScaleEnabled = false
    }

    fun getCurrentFillScale(): Float {
        return ZoomMath.computeFillScale(width.toFloat(), height.toFloat(), videoAspectRatio)
    }

    fun getScale(): Float = currentScale

    fun resetZoom(animated: Boolean = false) {
        cancelSnapAnimation()
        removeCallbacks(dispatchRunnable)
        pendingDispatch = false
        pendingShowBadge = false
        if (animated && (currentScale > ZoomMath.MIN_SCALE + 0.01f || abs(panXRatio) > 0.001f || abs(panYRatio) > 0.001f)) {
            animateTo(ZoomMath.MIN_SCALE, 0f, 0f)
        } else {
            currentScale = ZoomMath.MIN_SCALE
            panXRatio = 0f
            panYRatio = 0f
            clearNativeTransform()
            scheduleZoomDispatch(showBadge = false, immediate = true)
        }
    }

    fun toggleFitFill() {
        val fill = getCurrentFillScale()
        val target = if (currentScale <= ZoomMath.MIN_SCALE + 0.08f && fill > ZoomMath.MIN_SCALE + 0.06f) {
            fill
        } else {
            ZoomMath.MIN_SCALE
        }
        animateTo(target, 0f, 0f)
    }

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        // Allow children to claim single-finger interactions, while dispatchTouchEvent
        // still observes every multi-touch event for pinch-to-zoom.
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val action = ev.actionMasked

        // Feed every touch event directly to ScaleGestureDetector BEFORE WebView can swallow it.
        scaleDetector.onTouchEvent(ev)
        if (!isScaling && ev.pointerCount == 1 && doubleTapDetector.onTouchEvent(ev)) {
            cancelChildrenTouch(ev)
            return true
        }

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                childCancelledForPinch = false
                isPanning = false
                downX = ev.x
                downY = ev.y
                lastPanX = ev.x
                lastPanY = ev.y
                activePointerId = ev.getPointerId(0)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // Second finger touched down: cancel the child's in-progress touch so it doesn't
                // register a stray tap/seek, then own the pinch gesture completely.
                if (!childCancelledForPinch) {
                    childCancelledForPinch = true
                    cancelChildrenTouch(ev)
                }
                isPanning = false
                lastFocusX = scaleDetector.focusX
                lastFocusY = scaleDetector.focusY
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (childCancelledForPinch || isScaling || ev.pointerCount >= 2) {
                    return true
                }
                // Allow single-finger panning only when zoomed well past Fit and NOT in control bars.
                if (currentScale > ZoomMath.MIN_SCALE + 0.08f && !isInControlBarZone(downY)) {
                    val idx = ev.findPointerIndex(activePointerId)
                    if (idx >= 0) {
                        val x = ev.getX(idx)
                        val y = ev.getY(idx)
                        if (!isPanning) {
                            if (abs(x - downX) > touchSlop || abs(y - downY) > touchSlop) {
                                isPanning = true
                                lastPanX = x
                                lastPanY = y
                                cancelChildrenTouch(ev)
                            }
                        } else {
                            val dx = x - lastPanX
                            val dy = y - lastPanY
                            lastPanX = x
                            lastPanY = y
                            if (width > 0 && height > 0) {
                                panXRatio = ZoomMath.clampPanRatio(
                                    panXRatio + (dx / (width * currentScale)),
                                    currentScale
                                )
                                panYRatio = ZoomMath.clampPanRatio(
                                    panYRatio + (dy / (height * currentScale)),
                                    currentScale
                                )
                                scheduleZoomDispatch(showBadge = false, immediate = false)
                            }
                            return true
                        }
                    }
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (childCancelledForPinch) {
                    // Hand off cleanly to remaining finger without any pan jump.
                    val liftingIndex = ev.actionIndex
                    val newIndex = if (liftingIndex == 0) 1 else 0
                    if (newIndex < ev.pointerCount) {
                        activePointerId = ev.getPointerId(newIndex)
                        lastPanX = ev.getX(newIndex)
                        lastPanY = ev.getY(newIndex)
                    }
                    return true
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val consumedByZoom = childCancelledForPinch || isPanning
                childCancelledForPinch = false
                isPanning = false
                isScaling = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
                if (consumedByZoom) {
                    return true
                }
            }
        }

        return super.dispatchTouchEvent(ev)
    }

    private fun cancelChildrenTouch(source: MotionEvent) {
        val cancelEvent = MotionEvent.obtain(
            source.downTime,
            source.eventTime,
            MotionEvent.ACTION_CANCEL,
            source.x,
            source.y,
            0
        )
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.VISIBLE && child.id != com.tubeshield.app.R.id.tvZoomPill) {
                child.dispatchTouchEvent(cancelEvent)
            }
        }
        cancelEvent.recycle()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (currentScale > ZoomMath.MIN_SCALE) {
            panXRatio = ZoomMath.clampPanRatio(panXRatio, currentScale)
            panYRatio = ZoomMath.clampPanRatio(panYRatio, currentScale)
            scheduleZoomDispatch(showBadge = false, immediate = true)
        } else if (useNativeFallback) {
            applyNativeTransform()
        }
    }

    override fun onDetachedFromWindow() {
        cancelSnapAnimation()
        removeCallbacks(dispatchRunnable)
        pendingDispatch = false
        super.onDetachedFromWindow()
    }

    private fun isInControlBarZone(y: Float): Boolean {
        if (height <= 0) return false
        val normalized = y / height
        // Keep top 16% (title/settings) and bottom 24% (seekbar/play controls) free for YouTube touch handling.
        return normalized < 0.16f || normalized > 0.76f
    }

    private fun animateTo(targetScale: Float, targetPanX: Float, targetPanY: Float) {
        cancelSnapAnimation()
        val startScale = currentScale
        val startX = panXRatio
        val startY = panYRatio

        snapAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 190L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                currentScale = startScale + (targetScale - startScale) * f
                panXRatio = startX + (targetPanX - startX) * f
                panYRatio = startY + (targetPanY - startY) * f
                scheduleZoomDispatch(showBadge = true, immediate = false)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    currentScale = targetScale
                    panXRatio = targetPanX
                    panYRatio = targetPanY
                    scheduleZoomDispatch(showBadge = true, immediate = true)
                }
            })
            start()
        }
    }

    private fun cancelSnapAnimation() {
        snapAnimator?.cancel()
        snapAnimator = null
    }

    private fun scheduleZoomDispatch(showBadge: Boolean, immediate: Boolean) {
        if (useNativeFallback) {
            applyNativeTransform()
        }
        if (immediate) {
            removeCallbacks(dispatchRunnable)
            pendingDispatch = false
            pendingShowBadge = false
            onZoomChanged?.invoke(currentScale, panXRatio, panYRatio, getCurrentFillScale(), showBadge)
            return
        }
        pendingShowBadge = pendingShowBadge || showBadge
        if (!pendingDispatch) {
            pendingDispatch = true
            postOnAnimation(dispatchRunnable)
        }
    }

    private fun applyNativeTransform() {
        val target = nativeFallbackView ?: return
        val w = if (target.width > 0) target.width else width
        val h = if (target.height > 0) target.height else height
        if (w <= 0 || h <= 0) return

        target.pivotX = w / 2f
        target.pivotY = h / 2f
        target.scaleX = currentScale
        target.scaleY = currentScale
        target.translationX = panXRatio * w * currentScale
        target.translationY = panYRatio * h * currentScale
        target.invalidate()
        invalidate()
    }

    private fun clearNativeTransform() {
        val target = nativeFallbackView ?: return
        target.scaleX = 1f
        target.scaleY = 1f
        target.translationX = 0f
        target.translationY = 0f
    }
}
