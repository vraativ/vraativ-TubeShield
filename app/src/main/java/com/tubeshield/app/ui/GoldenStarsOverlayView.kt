package com.tubeshield.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Lightweight, touch-transparent 120Hz GPU-friendly overlay rendering small glowing
 * golden stars (soft bokeh halos + twinkling 4-point diamond sparkles) with gentle
 * continuous floating motion while Liquid Glass mode is enabled.
 */
class GoldenStarsOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private class Star(
        var x: Float,
        var y: Float,
        val vx: Float,
        val vy: Float,
        val baseRadiusDp: Float,
        val isSparkle: Boolean,
        val phase: Float,
        val twinkleSpeed: Float,
        var angleDeg: Float,
        val rotateSpeed: Float,
        val baseAlpha: Float
    )

    private val density = resources.displayMetrics.density
    private val stars: List<Star>
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val midGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sparklePath = Path()

    private var lightModePalette: Boolean = false
    private var starsEnabled: Boolean = false
    private var animator: ValueAnimator? = null
    private var lastFrameMs: Long = 0L
    private var elapsedSec: Float = 0f

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)

        val rng = Random(20261227)
        val count = 38
        stars = List(count) { idx ->
            val sparkle = idx % 3 == 0 // ~13 crisp miniature 4-point diamond sparkles, ~25 tiny glowing dots
            Star(
                x = rng.nextFloat(),
                y = rng.nextFloat(),
                vx = (rng.nextFloat() - 0.5f) * 0.010f,
                vy = -(0.010f + rng.nextFloat() * 0.018f),
                baseRadiusDp = if (sparkle) 1.5f + rng.nextFloat() * 1.4f else 0.75f + rng.nextFloat() * 0.85f,
                isSparkle = sparkle,
                phase = rng.nextFloat() * 6.28318f,
                twinkleSpeed = 1.6f + rng.nextFloat() * 2.5f,
                angleDeg = rng.nextFloat() * 360f,
                rotateSpeed = if (sparkle) (rng.nextFloat() - 0.5f) * 26f else 0f,
                baseAlpha = if (sparkle) 0.68f + rng.nextFloat() * 0.30f else 0.42f + rng.nextFloat() * 0.38f
            )
        }
        applyPaletteColors()
    }

    private var activeThemeMode: com.tubeshield.app.theme.AppThemeMode = com.tubeshield.app.theme.AppThemeMode.DARK

    fun applyTheme(tokens: com.tubeshield.app.theme.ThemeTokens) {
        if (activeThemeMode != tokens.mode) {
            activeThemeMode = tokens.mode
            lightModePalette = tokens.mode.isLight
            applyPaletteColors()
            invalidate()
        }
    }

    fun setStarsActive(active: Boolean, isLightMode: Boolean = false) {
        val allowMotion = active && !com.tubeshield.app.theme.ThemeEngine.isSystemReducedMotion(context)
        val paletteChanged = lightModePalette != isLightMode
        lightModePalette = isLightMode
        if (paletteChanged) {
            applyPaletteColors()
        }
        starsEnabled = allowMotion
        visibility = if (allowMotion) VISIBLE else GONE
        if (allowMotion && isAttachedToWindow && windowVisibility == VISIBLE) {
            startLoop()
        } else {
            stopLoop()
        }
        invalidate()
    }

    private fun applyPaletteColors() {
        when (activeThemeMode) {
            com.tubeshield.app.theme.AppThemeMode.LIGHT -> {
                haloPaint.color = Color.parseColor("#315F50")
                midGlowPaint.color = Color.parseColor("#737D8B")
                corePaint.color = Color.parseColor("#FFFFFF")
            }
            com.tubeshield.app.theme.AppThemeMode.DARK -> {
                haloPaint.color = Color.parseColor("#668CB9")
                midGlowPaint.color = Color.parseColor("#AAB5C6")
                corePaint.color = Color.parseColor("#F4F6FA")
            }
            com.tubeshield.app.theme.AppThemeMode.GOLD -> {
                haloPaint.color = Color.parseColor("#69542D")
                midGlowPaint.color = Color.parseColor("#D6AD48")
                corePaint.color = Color.parseColor("#F8F0D9")
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (starsEnabled && visibility == VISIBLE && windowVisibility == VISIBLE) {
            startLoop()
        }
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (starsEnabled && this.visibility == VISIBLE && visibility == VISIBLE) {
            startLoop()
        } else {
            stopLoop()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (starsEnabled && isAttachedToWindow && this.visibility == VISIBLE && windowVisibility == VISIBLE) {
            startLoop()
        } else {
            stopLoop()
        }
    }

    private fun startLoop() {
        if (animator?.isRunning == true) return
        lastFrameMs = SystemClock.elapsedRealtime()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 10_000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                val now = SystemClock.elapsedRealtime()
                val dt = ((now - lastFrameMs) / 1000f).coerceIn(0f, 0.05f)
                lastFrameMs = now
                advanceStars(dt)
                invalidate()
            }
            start()
        }
    }

    private fun stopLoop() {
        animator?.cancel()
        animator = null
    }

    private fun advanceStars(dt: Float) {
        elapsedSec += dt
        for (i in stars.indices) {
            val s = stars[i]
            s.x += s.vx * dt
            s.y += s.vy * dt
            if (s.y < -0.04f) {
                s.y = 1.04f
                s.x = (s.x + 0.37f + (i * 0.071f)) % 1f
            }
            if (s.x < -0.04f) s.x = 1.04f
            if (s.x > 1.04f) s.x = -0.04f
            if (s.isSparkle) {
                s.angleDeg = (s.angleDeg + s.rotateSpeed * dt) % 360f
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!starsEnabled) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val t = elapsedSec
        val lightBoost = if (lightModePalette) 0.92f else 1.0f

        for (i in stars.indices) {
            val s = stars[i]
            val swayX = sin((t * 0.9f + s.phase).toDouble()).toFloat() * (4f * density)
            val cx = s.x * w + swayX
            val cy = s.y * h

            val wave = 0.5f + 0.5f * sin((t * s.twinkleSpeed + s.phase).toDouble()).toFloat()
            val twinkle = 0.28f + 0.72f * (wave * wave)
            val alphaFactor = s.baseAlpha * twinkle * lightBoost
            val r = s.baseRadiusDp * density * (0.72f + 0.52f * wave)

            // Outer soft golden halo (tight & delicate)
            haloPaint.alpha = (alphaFactor * (if (s.isSparkle) 40f else 34f)).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * (if (s.isSparkle) 2.1f else 2.2f), haloPaint)

            // Warm mid glow
            midGlowPaint.alpha = (alphaFactor * 105f).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * 1.25f, midGlowPaint)

            if (s.isSparkle) {
                drawDiamondSparkle(canvas, cx, cy, r * 1.75f, r * 0.34f, s.angleDeg, alphaFactor)
            } else {
                corePaint.alpha = (alphaFactor * 235f).toInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, r * 0.58f, corePaint)
            }
        }
    }

    private fun drawDiamondSparkle(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        outerR: Float,
        innerR: Float,
        angleDeg: Float,
        alphaFactor: Float
    ) {
        val rad = Math.toRadians(angleDeg.toDouble())
        val path = sparklePath
        path.reset()
        for (p in 0 until 8) {
            val theta = rad + p * (Math.PI / 4.0)
            val dist = if (p % 2 == 0) outerR else innerR
            val px = cx + (cos(theta) * dist).toFloat()
            val py = cy + (sin(theta) * dist).toFloat()
            if (p == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()

        corePaint.alpha = (alphaFactor * 245f).toInt().coerceIn(0, 255)
        canvas.drawPath(path, corePaint)
    }
}
