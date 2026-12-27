package com.tubeshield.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.PathInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Compact miniature speedometer dial (240° sweep) with smooth spring-animated needle,
 * delicate tick marks, glowing active arc, center value, unit, and label.
 * Zero allocations during onDraw() for crisp 120Hz performance.
 */
class SpeedometerGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val arcRect = RectF()
    private val easeOut = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val pivotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val pivotGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private var currentProgress: Float = 0f
    private var targetProgress: Float = 0f
    private var valueText: String = "0"
    private var unitText: String = "KB"
    private var labelText: String = "DATA"
    private var isSpeedMode: Boolean = false
    private var isGoldTheme: Boolean = false
    private var isDarkMode: Boolean = true
    private var needleAnimator: ValueAnimator? = null

    private var colorLow: Int = Color.parseColor("#10B981")
    private var colorMid: Int = Color.parseColor("#F5C542")
    private var colorHigh: Int = Color.parseColor("#FF4E45")

    init {
        applyPalette()
    }

    fun configure(label: String, speedMode: Boolean) {
        labelText = label
        isSpeedMode = speedMode
        applyPalette()
        invalidate()
    }

    fun applyTheme(goldTheme: Boolean, isDark: Boolean) {
        if (isGoldTheme == goldTheme && isDarkMode == isDark) return
        isGoldTheme = goldTheme
        isDarkMode = isDark
        applyPalette()
        invalidate()
    }

    private fun applyPalette() {
        when {
            isGoldTheme -> {
                trackPaint.color = Color.parseColor("#38F5C542")
                tickPaint.color = Color.parseColor("#66FFE58F")
                valuePaint.color = Color.parseColor("#FFF4C2")
                unitPaint.color = Color.parseColor("#E5C76B")
                labelPaint.color = Color.parseColor("#B3FFE58F")
                colorLow = Color.parseColor("#F5C542")
                colorMid = Color.parseColor("#FFE58F")
                colorHigh = Color.parseColor("#FF7A45")
            }
            isDarkMode -> {
                trackPaint.color = Color.parseColor("#33FFFFFF")
                tickPaint.color = Color.parseColor("#55FFFFFF")
                valuePaint.color = Color.parseColor("#F4F4F5")
                unitPaint.color = Color.parseColor("#34D399")
                labelPaint.color = Color.parseColor("#A1A1AA")
                colorLow = Color.parseColor("#10B981")
                colorMid = Color.parseColor("#38BDF8")
                colorHigh = Color.parseColor("#FF4E45")
            }
            else -> {
                trackPaint.color = Color.parseColor("#240F172A")
                tickPaint.color = Color.parseColor("#440F172A")
                valuePaint.color = Color.parseColor("#0F172A")
                unitPaint.color = Color.parseColor("#059669")
                labelPaint.color = Color.parseColor("#475569")
                colorLow = Color.parseColor("#059669")
                colorMid = Color.parseColor("#0284C7")
                colorHigh = Color.parseColor("#DC2626")
            }
        }
        updateDynamicColors(currentProgress)
    }

    fun setReading(progress0to1: Float, value: String, unit: String) {
        val clamped = progress0to1.coerceIn(0f, 1f)
        val textChanged = valueText != value || unitText != unit
        valueText = value
        unitText = unit
        if (kotlin.math.abs(clamped - targetProgress) < 0.008f) {
            if (textChanged) invalidate()
            return
        }
        targetProgress = clamped
        needleAnimator?.cancel()
        needleAnimator = ValueAnimator.ofFloat(currentProgress, clamped).apply {
            duration = 420L
            interpolator = easeOut
            addUpdateListener { a ->
                currentProgress = a.animatedValue as Float
                updateDynamicColors(currentProgress)
                invalidate()
            }
            start()
        }
    }

    private fun updateDynamicColors(p: Float) {
        val activeColor = if (isSpeedMode) {
            when {
                p < 0.55f -> blendColor(colorLow, colorMid, p / 0.55f)
                else -> blendColor(colorMid, colorHigh, (p - 0.55f) / 0.45f)
            }
        } else {
            blendColor(colorLow, colorMid, p)
        }
        progressPaint.color = activeColor
        glowPaint.color = Color.argb(72, Color.red(activeColor), Color.green(activeColor), Color.blue(activeColor))
        needlePaint.color = if (isGoldTheme) Color.parseColor("#FFF8D6") else activeColor
        pivotPaint.color = activeColor
        pivotGlowPaint.color = Color.argb(90, Color.red(activeColor), Color.green(activeColor), Color.blue(activeColor))
    }

    private fun blendColor(c1: Int, c2: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val inv = 1f - t
        val r = (Color.red(c1) * inv + Color.red(c2) * t).toInt()
        val g = (Color.green(c1) * inv + Color.green(c2) * t).toInt()
        val b = (Color.blue(c1) * inv + Color.blue(c2) * t).toInt()
        return Color.rgb(r, g, b)
    }

    override fun onDetachedFromWindow() {
        needleAnimator?.cancel()
        needleAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val dim = min(w, h)
        val isMicro = dim < 40f * density
        val strokeW = (dim * 0.088f).coerceIn(1.7f * density, 3.2f * density)
        val radius = (dim * 0.45f) - strokeW
        if (radius <= 2f) return
        val cx = w * 0.5f
        val cy = h * (if (isMicro) 0.55f else 0.54f)

        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
        trackPaint.strokeWidth = strokeW
        glowPaint.strokeWidth = strokeW * 1.9f
        progressPaint.strokeWidth = strokeW
        tickPaint.strokeWidth = (strokeW * 0.34f).coerceAtLeast(0.7f * density)
        needlePaint.strokeWidth = (strokeW * 0.52f).coerceAtLeast(1.0f * density)

        val startAngle = 150f
        val maxSweep = 240f
        val sweep = maxSweep * currentProgress.coerceIn(0f, 1f)

        // Track arc
        canvas.drawArc(arcRect, startAngle, maxSweep, false, trackPaint)

        // Subtle glowing active arc
        if (sweep > 0.5f) {
            canvas.drawArc(arcRect, startAngle, sweep, false, glowPaint)
            canvas.drawArc(arcRect, startAngle, sweep, false, progressPaint)
        }

        // 5 delicate radial ticks around the dial
        val tickOuter = radius - strokeW * 0.85f
        val tickInner = tickOuter - (if (isMicro) 1.6f else 2.6f) * density
        for (i in 0..4) {
            val deg = startAngle + (maxSweep * i / 4f)
            val rad = Math.toRadians(deg.toDouble())
            val cosA = cos(rad).toFloat()
            val sinA = sin(rad).toFloat()
            canvas.drawLine(
                cx + cosA * tickInner,
                cy + sinA * tickInner,
                cx + cosA * tickOuter,
                cy + sinA * tickOuter,
                tickPaint
            )
        }

        // Animated speedometer needle
        val needleDeg = startAngle + sweep
        val needleRad = Math.toRadians(needleDeg.toDouble())
        val needleLen = radius * 0.72f
        val nx = cx + (cos(needleRad) * needleLen).toFloat()
        val ny = cy + (sin(needleRad) * needleLen).toFloat()
        canvas.drawLine(cx, cy, nx, ny, needlePaint)

        // Glowing pivot dot
        canvas.drawCircle(cx, cy, strokeW * 0.88f, pivotGlowPaint)
        canvas.drawCircle(cx, cy, strokeW * 0.50f, pivotPaint)

        if (isMicro) {
            // Crisp compact reading: bold number above pivot, short unit below
            valuePaint.textSize = (dim * 0.27f).coerceAtLeast(6.5f * density)
            unitPaint.textSize = (dim * 0.19f).coerceAtLeast(4.8f * density)
            canvas.drawText(valueText, cx, cy - radius * 0.22f, valuePaint)
            canvas.drawText(unitText, cx, cy + radius * 0.68f, unitPaint)
        } else {
            valuePaint.textSize = (dim * 0.21f).coerceAtLeast(8.5f * density)
            unitPaint.textSize = (dim * 0.135f).coerceAtLeast(5.8f * density)
            labelPaint.textSize = (dim * 0.115f).coerceAtLeast(5.2f * density)
            canvas.drawText(valueText, cx, cy - radius * 0.22f, valuePaint)
            canvas.drawText(unitText, cx, cy + radius * 0.44f, unitPaint)
            canvas.drawText(labelText, cx, cy + radius * 0.78f, labelPaint)
        }
    }
}
