package com.tubeshield.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * High-precision 120Hz GPU-rendered 3D Liquid Glass YouTube emblem.
 *
 * Layers real optical depth: extruded glass slab thickness, ambient floor caustic shadow,
 * squircle superellipse geometry, animated internal liquid caustics, curved upper meniscus
 * reflection, rotating Fresnel bevel rim sweep, feathered prismatic specular sheen,
 * sculpted inner 3D play prism, subtle 3D Camera perspective tilt, and pinpoint rim glints.
 */
class LiquidGlassYouTubeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class ThemeStyle { LIGHT_RUBY, DARK_RUBY, GOLD_LIQUID }

    private val density = resources.displayMetrics.density
    private val camera = Camera()
    private val cameraMatrix = Matrix()
    private val shaderMatrix = Matrix()

    private val squirclePath = Path()
    private val squircleExtrudePath = Path()
    private val innerRimPath = Path()
    private val meniscusPath = Path()
    private val playPath = Path()
    private val playShadowPath = Path()
    private val glintPath = Path()
    private val badgeRect = RectF()
    private val extrudeRect = RectF()

    private val ambientPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val extrudePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val causticPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val meniscusPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val playShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val playFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val playBevelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val playSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var themeStyle: ThemeStyle = ThemeStyle.LIGHT_RUBY
    private var animator: ValueAnimator? = null
    private var startElapsedMs: Long = 0L
    private var elapsedSec: Float = 0f
    private var exitProgress: Float = 0f // 0 = active, 1 = exited
    private var cachedW: Int = 0
    private var cachedH: Int = 0

    // Cached static shaders rebuilt only on size/theme change
    private var rimSweepShader: SweepGradient? = null
    private var sheenLinearShader: LinearGradient? = null
    private var badgeW: Float = 0f
    private var badgeH: Float = 0f
    private var centerX: Float = 0f
    private var centerY: Float = 0f

    private val elasticPop = PathInterpolator(0.18f, 1.0f, 0.26f, 1.12f)
    private val smoothOut = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun startSplash(style: ThemeStyle) {
        themeStyle = style
        exitProgress = 0f
        elapsedSec = 0f
        cachedW = 0
        cachedH = 0
        startElapsedMs = SystemClock.elapsedRealtime()
        stopLoop()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 10_000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                elapsedSec = ((SystemClock.elapsedRealtime() - startElapsedMs) / 1000f).coerceAtLeast(0f)
                invalidate()
            }
            start()
        }
        invalidate()
    }

    fun setExitFraction(fraction: Float) {
        exitProgress = fraction.coerceIn(0f, 1f)
        invalidate()
    }

    fun stopAnimation() {
        stopLoop()
    }

    private fun stopLoop() {
        animator?.cancel()
        animator = null
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    private fun ensureGeometryAndShaders(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || (w == cachedW && h == cachedH)) return
        cachedW = w
        cachedH = h
        centerX = w * 0.5f
        centerY = h * 0.48f

        // Proportioned exactly to YouTube's sleek wide emblem inside view bounds
        badgeW = min(w * 0.54f, 118f * density)
        badgeH = badgeW * 0.70f
        val hw = badgeW * 0.5f
        val hh = badgeH * 0.5f
        val extrudeOffset = badgeH * 0.088f

        badgeRect.set(centerX - hw, centerY - hh, centerX + hw, centerY + hh)
        extrudeRect.set(
            badgeRect.left,
            badgeRect.top + extrudeOffset,
            badgeRect.right,
            badgeRect.bottom + extrudeOffset
        )

        buildYouTubeSquircle(squirclePath, badgeRect, inset = 0f)
        buildYouTubeSquircle(squircleExtrudePath, extrudeRect, inset = 0f)
        buildYouTubeSquircle(innerRimPath, badgeRect, inset = badgeH * 0.032f)

        // Curved liquid-glass upper meniscus reflection
        meniscusPath.reset()
        val mInset = badgeH * 0.045f
        val mLeft = badgeRect.left + mInset
        val mRight = badgeRect.right - mInset
        val mTop = badgeRect.top + mInset
        val mMidY = centerY - badgeH * 0.02f
        meniscusPath.moveTo(mLeft, mMidY)
        meniscusPath.cubicTo(
            mLeft, mTop + badgeH * 0.04f,
            mLeft + badgeW * 0.14f, mTop,
            centerX, mTop
        )
        meniscusPath.cubicTo(
            mRight - badgeW * 0.14f, mTop,
            mRight, mTop + badgeH * 0.04f,
            mRight, mMidY
        )
        meniscusPath.cubicTo(
            badgeRect.left + badgeW * 0.70f, centerY - badgeH * 0.14f,
            badgeRect.left + badgeW * 0.30f, centerY + badgeH * 0.04f,
            mLeft, mMidY
        )
        meniscusPath.close()

        // Smooth rounded Play prism centered optically inside squircle
        val pH = badgeH * 0.44f
        val pW = pH * 0.88f
        val pLeft = centerX - pW * 0.40f
        val pRight = centerX + pW * 0.60f
        val pTop = centerY - pH * 0.5f
        val pBottom = centerY + pH * 0.5f
        buildRoundedPlayTriangle(playPath, pLeft, pTop, pRight, pBottom, corner = pH * 0.13f)
        buildRoundedPlayTriangle(
            playShadowPath,
            pLeft + density * 0.5f,
            pTop + badgeH * 0.055f,
            pRight + density * 0.5f,
            pBottom + badgeH * 0.055f,
            corner = pH * 0.13f
        )

        buildThemeShaders()
    }

    private fun buildThemeShaders() {
        val (extTop, extBot, coreColors, corePos, meniscusTop, rimColors, playColors) = when (themeStyle) {
            ThemeStyle.GOLD_LIQUID -> ThemePalette(
                extTop = Color.parseColor("#6E4706"),
                extBot = Color.parseColor("#2B1A02"),
                coreColors = intArrayOf(
                    Color.parseColor("#FFF4B8"),
                    Color.parseColor("#F5C13A"),
                    Color.parseColor("#C9850D"),
                    Color.parseColor("#8A5404")
                ),
                corePos = floatArrayOf(0f, 0.28f, 0.68f, 1f),
                meniscusTop = Color.parseColor("#A8FFFDF0"),
                rimColors = intArrayOf(
                    Color.parseColor("#FFFDF0"),
                    Color.parseColor("#88F5C542"),
                    Color.parseColor("#33FFE58F"),
                    Color.parseColor("#FFFFFF"),
                    Color.parseColor("#66C98A12"),
                    Color.parseColor("#FFFDF0")
                ),
                playColors = intArrayOf(
                    Color.parseColor("#3D2E14"),
                    Color.parseColor("#181207"),
                    Color.parseColor("#0A0703")
                )
            )
            ThemeStyle.DARK_RUBY -> ThemePalette(
                extTop = Color.parseColor("#730016"),
                extBot = Color.parseColor("#2E0009"),
                coreColors = intArrayOf(
                    Color.parseColor("#FF4A63"),
                    Color.parseColor("#E6002E"),
                    Color.parseColor("#B30022"),
                    Color.parseColor("#6B0015")
                ),
                corePos = floatArrayOf(0f, 0.30f, 0.72f, 1f),
                meniscusTop = Color.parseColor("#8CFFFFFF"),
                rimColors = intArrayOf(
                    Color.parseColor("#FFFFFF"),
                    Color.parseColor("#99FF738B"),
                    Color.parseColor("#26FF0033"),
                    Color.parseColor("#FFFFFFFF"),
                    Color.parseColor("#66B80025"),
                    Color.parseColor("#FFFFFF")
                ),
                playColors = intArrayOf(
                    Color.parseColor("#FFFFFF"),
                    Color.parseColor("#F2F4F8"),
                    Color.parseColor("#CBD5E1")
                )
            )
            ThemeStyle.LIGHT_RUBY -> ThemePalette(
                extTop = Color.parseColor("#9E001F"),
                extBot = Color.parseColor("#540010"),
                coreColors = intArrayOf(
                    Color.parseColor("#FF4E68"),
                    Color.parseColor("#F2002F"),
                    Color.parseColor("#C70027"),
                    Color.parseColor("#850019")
                ),
                corePos = floatArrayOf(0f, 0.28f, 0.70f, 1f),
                meniscusTop = Color.parseColor("#99FFFFFF"),
                rimColors = intArrayOf(
                    Color.parseColor("#FFFFFF"),
                    Color.parseColor("#99FFB3C1"),
                    Color.parseColor("#44FF1A43"),
                    Color.parseColor("#FFFFFF"),
                    Color.parseColor("#66D90429"),
                    Color.parseColor("#FFFFFF")
                ),
                playColors = intArrayOf(
                    Color.parseColor("#FFFFFF"),
                    Color.parseColor("#F8FAFC"),
                    Color.parseColor("#DDE4EC")
                )
            )
        }

        extrudePaint.shader = LinearGradient(
            extrudeRect.left, extrudeRect.top,
            extrudeRect.left, extrudeRect.bottom,
            extTop, extBot,
            Shader.TileMode.CLAMP
        )

        corePaint.shader = LinearGradient(
            badgeRect.left, badgeRect.top,
            badgeRect.right, badgeRect.bottom,
            coreColors, corePos,
            Shader.TileMode.CLAMP
        )

        meniscusPaint.shader = LinearGradient(
            centerX, badgeRect.top,
            centerX, centerY,
            meniscusTop, Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )

        rimSweepShader = SweepGradient(
            centerX, centerY,
            rimColors,
            floatArrayOf(0f, 0.18f, 0.42f, 0.56f, 0.80f, 1f)
        )
        rimPaint.shader = rimSweepShader
        rimPaint.strokeWidth = max(1.6f * density, badgeH * 0.032f)

        innerRimPaint.strokeWidth = max(0.8f * density, badgeH * 0.014f)
        innerRimPaint.color = if (themeStyle == ThemeStyle.GOLD_LIQUID) {
            Color.parseColor("#55FFFBE0")
        } else {
            Color.parseColor("#47FFFFFF")
        }

        sheenLinearShader = LinearGradient(
            -badgeW * 0.36f, 0f,
            badgeW * 0.36f, 0f,
            intArrayOf(
                Color.TRANSPARENT,
                Color.parseColor("#22FFFFFF"),
                Color.parseColor("#AAFFFFFF"),
                Color.parseColor("#33E0F2FE"),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.25f, 0.50f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        sheenPaint.shader = sheenLinearShader
        playSheenPaint.shader = sheenLinearShader

        playFillPaint.shader = LinearGradient(
            centerX - badgeW * 0.1f, centerY - badgeH * 0.22f,
            centerX + badgeW * 0.12f, centerY + badgeH * 0.22f,
            playColors,
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        playShadowPaint.color = if (themeStyle == ThemeStyle.GOLD_LIQUID) {
            Color.parseColor("#66FFEFA3")
        } else {
            Color.parseColor("#5C3B000C")
        }
        playBevelPaint.strokeWidth = max(0.9f * density, badgeH * 0.014f)
        playBevelPaint.color = if (themeStyle == ThemeStyle.GOLD_LIQUID) {
            Color.parseColor("#66F5C542")
        } else {
            Color.parseColor("#B3FFFFFF")
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        ensureGeometryAndShaders(w, h)

        val t = elapsedSec
        val introT = (t / 0.78f).coerceIn(0f, 1f)
        val popScale = 0.42f + 0.58f * elasticPop.getInterpolation(introT)
        val fadeAlpha = smoothOut.getInterpolation((t / 0.40f).coerceIn(0f, 1f)) * (1f - exitProgress)
        if (fadeAlpha <= 0.005f) return

        // Gentle studio 3D perspective turn (feels like physical sculpted crystal catching light)
        val introTiltY = (1f - smoothOut.getInterpolation(introT)) * -28f
        val idleTiltY = sin((t * 1.45f).toDouble()).toFloat() * 7.5f
        val idleTiltX = cos((t * 1.1f).toDouble()).toFloat() * 4.5f
        val levitateY = sin((t * 1.9f).toDouble()).toFloat() * (3.2f * density)
        val scale = popScale * (1f + exitProgress * 0.14f)

        // 1. Wide soft ambient floor caustic glow (depth behind logo)
        val glowColor = if (themeStyle == ThemeStyle.GOLD_LIQUID) {
            Color.parseColor("#F5C542")
        } else {
            Color.parseColor("#FF143C")
        }
        val glowRadius = badgeW * (0.98f + 0.08f * sin((t * 2.1f).toDouble()).toFloat())
        ambientPaint.shader = RadialGradient(
            centerX, centerY + badgeH * 0.06f, glowRadius,
            intArrayOf(
                Color.argb((fadeAlpha * (if (themeStyle == ThemeStyle.LIGHT_RUBY) 54 else 88)).toInt(), Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor)),
                Color.argb((fadeAlpha * 18).toInt(), Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(centerX, centerY + badgeH * 0.06f, glowRadius, ambientPaint)

        // 2. Sculpted grounded 3D drop shadow (shrinks subtly as glass levitates higher)
        val shadowFactor = 1f - (levitateY / (28f * density))
        val shW = badgeW * 0.44f * shadowFactor * scale
        val shH = badgeH * 0.105f * shadowFactor * scale
        val shY = centerY + badgeH * 0.62f
        val shadowAlpha = (fadeAlpha * (if (themeStyle == ThemeStyle.DARK_RUBY) 135 else 82)).toInt()
        shadowPaint.shader = RadialGradient(
            centerX, shY, max(shW, 1f),
            intArrayOf(
                Color.argb(shadowAlpha, Color.red(glowColor) / 2, 0, Color.blue(glowColor) / 3),
                Color.TRANSPARENT
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.save()
        canvas.scale(1f, shH / max(shW, 1f), centerX, shY)
        canvas.drawCircle(centerX, shY, max(shW, 1f), shadowPaint)
        canvas.restore()

        // 3. Expanding refractive glass shockwave ring (smooth single pass on entry)
        val ringT = ((t - 0.18f) / 0.85f).coerceIn(0f, 1f)
        if (ringT > 0f && ringT < 1f) {
            val eased = smoothOut.getInterpolation(ringT)
            val rx = badgeW * (0.50f + eased * 0.68f)
            val ry = badgeH * (0.52f + eased * 0.72f)
            ripplePaint.color = glowColor
            ripplePaint.alpha = ((1f - eased).pow(1.6f) * 145f * fadeAlpha).toInt().coerceIn(0, 255)
            ripplePaint.strokeWidth = (2.4f - eased * 1.4f) * density
            canvas.drawRoundRect(
                centerX - rx, centerY - ry,
                centerX + rx, centerY + ry,
                ry * 0.58f, ry * 0.58f,
                ripplePaint
            )
        }

        // Apply smooth 3D Camera perspective transform to the sculpted glass slab
        canvas.save()
        canvas.translate(0f, levitateY)
        camera.save()
        camera.setLocation(0f, 0f, -14f * density)
        camera.rotateY(introTiltY + idleTiltY)
        camera.rotateX(idleTiltX)
        camera.getMatrix(cameraMatrix)
        camera.restore()
        cameraMatrix.preTranslate(-centerX, -centerY)
        cameraMatrix.postTranslate(centerX, centerY)
        canvas.concat(cameraMatrix)
        canvas.scale(scale, scale, centerX, centerY)

        val saveAlpha = (fadeAlpha * 255).toInt().coerceIn(0, 255)

        // 4. Extruded 3D thick glass back slab
        extrudePaint.alpha = saveAlpha
        canvas.drawPath(squircleExtrudePath, extrudePaint)

        // 5. Main refractive Liquid Glass body
        corePaint.alpha = saveAlpha
        canvas.drawPath(squirclePath, corePaint)

        // Clipped internal optical layers
        canvas.save()
        canvas.clipPath(squirclePath)

        // 5b. Flowing internal liquid caustics (soft warm/bright moving subsurface light)
        val c1x = centerX + sin((t * 1.6f).toDouble()).toFloat() * (badgeW * 0.24f)
        val c1y = centerY - badgeH * 0.14f + cos((t * 1.2f).toDouble()).toFloat() * (badgeH * 0.10f)
        val causticColor = if (themeStyle == ThemeStyle.GOLD_LIQUID) {
            Color.parseColor("#FFF8CC")
        } else {
            Color.parseColor("#FF99AA")
        }
        causticPaint.shader = RadialGradient(
            c1x, c1y, badgeW * 0.42f,
            intArrayOf(
                Color.argb((fadeAlpha * 115).toInt(), Color.red(causticColor), Color.green(causticColor), Color.blue(causticColor)),
                Color.TRANSPARENT
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(c1x, c1y, badgeW * 0.42f, causticPaint)

        val c2x = centerX - cos((t * 1.3f).toDouble()).toFloat() * (badgeW * 0.22f)
        val c2y = centerY + badgeH * 0.24f
        causticPaint.shader = RadialGradient(
            c2x, c2y, badgeW * 0.36f,
            intArrayOf(
                Color.argb((fadeAlpha * 68).toInt(), 255, 255, 255),
                Color.TRANSPARENT
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(c2x, c2y, badgeW * 0.36f, causticPaint)

        // 6. Signature curved glossy upper meniscus reflection
        meniscusPaint.alpha = saveAlpha
        canvas.drawPath(meniscusPath, meniscusPaint)

        // 7. Continuous sweeping soft liquid-glass sheen (runs smoothly every ~1.9s)
        val cycleT = ((t + 0.15f) % 1.95f) / 1.95f
        val sheenSweep = smoothOut.getInterpolation((cycleT / 0.58f).coerceIn(0f, 1f))
        if (cycleT < 0.62f) {
            val sx = badgeRect.left - badgeW * 0.55f + sheenSweep * (badgeW * 2.15f)
            canvas.save()
            canvas.translate(sx, centerY)
            canvas.rotate(24f)
            sheenPaint.alpha = (fadeAlpha * (if (themeStyle == ThemeStyle.GOLD_LIQUID) 215 else 185)).toInt()
            canvas.drawRect(-badgeW * 0.36f, -badgeH * 1.15f, badgeW * 0.36f, badgeH * 1.15f, sheenPaint)
            canvas.restore()
        }

        canvas.restore() // end clipPath(squirclePath)

        // 8. Animated rotating Fresnel specular bevel rim (liquid light racing around edge)
        val rimAngle = (t * 125f) % 360f
        shaderMatrix.setRotate(rimAngle, centerX, centerY)
        rimSweepShader?.setLocalMatrix(shaderMatrix)
        rimPaint.alpha = saveAlpha
        canvas.drawPath(squirclePath, rimPaint)

        innerRimPaint.alpha = saveAlpha
        canvas.drawPath(innerRimPath, innerRimPaint)

        // 9. Sculpted 3D inner Play Prism (pops slightly after the outer slab)
        val playT = ((t - 0.14f) / 0.56f).coerceIn(0f, 1f)
        val playScale = 0.25f + 0.75f * elasticPop.getInterpolation(playT)
        if (playT > 0f) {
            canvas.save()
            canvas.scale(playScale, playScale, centerX, centerY)

            playShadowPaint.alpha = (fadeAlpha * playT * 200f).toInt().coerceIn(0, 255)
            canvas.drawPath(playShadowPath, playShadowPaint)

            playFillPaint.alpha = (fadeAlpha * playT * 255f).toInt().coerceIn(0, 255)
            canvas.drawPath(playPath, playFillPaint)

            // Synced subtle sheen across the play prism
            if (cycleT < 0.62f) {
                canvas.save()
                canvas.clipPath(playPath)
                val sx = badgeRect.left - badgeW * 0.55f + sheenSweep * (badgeW * 2.15f)
                canvas.translate(sx, centerY)
                canvas.rotate(24f)
                playSheenPaint.alpha = (fadeAlpha * 140).toInt()
                canvas.drawRect(-badgeW * 0.36f, -badgeH, badgeW * 0.36f, badgeH, playSheenPaint)
                canvas.restore()
            }

            playBevelPaint.alpha = (fadeAlpha * playT * 220f).toInt().coerceIn(0, 255)
            canvas.drawPath(playPath, playBevelPaint)
            canvas.restore()
        }

        // 10. Two tiny optical bezel glint flares (razor sharp, never cartoonish)
        val glintWave1 = max(0f, sin(((t * 2.6f) - 0.7f).toDouble()).toFloat()).pow(4)
        if (glintWave1 > 0.05f) {
            drawOpticalGlint(
                canvas,
                badgeRect.right - badgeW * 0.14f,
                badgeRect.top + badgeH * 0.13f,
                badgeH * 0.15f * glintWave1,
                glintWave1 * fadeAlpha
            )
        }
        val glintWave2 = max(0f, sin(((t * 2.6f) + 1.9f).toDouble()).toFloat()).pow(5)
        if (glintWave2 > 0.05f) {
            drawOpticalGlint(
                canvas,
                badgeRect.left + badgeW * 0.15f,
                badgeRect.bottom - badgeH * 0.14f,
                badgeH * 0.11f * glintWave2,
                glintWave2 * fadeAlpha
            )
        }

        canvas.restore() // end 3D transform
    }

    private fun drawOpticalGlint(canvas: Canvas, cx: Float, cy: Float, radius: Float, alpha: Float) {
        val a = (alpha * 255f).toInt().coerceIn(0, 255)
        // Soft pinpoint bloom
        glintPaint.shader = RadialGradient(
            cx, cy, radius * 1.35f,
            intArrayOf(
                Color.argb((a * 0.75f).toInt(), 255, 255, 255),
                Color.TRANSPARENT
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius * 1.35f, glintPaint)

        // Razor-thin specular crossflare
        val inner = radius * 0.11f
        glintPath.reset()
        glintPath.moveTo(cx, cy - radius)
        glintPath.lineTo(cx + inner, cy - inner)
        glintPath.lineTo(cx + radius, cy)
        glintPath.lineTo(cx + inner, cy + inner)
        glintPath.lineTo(cx, cy + radius)
        glintPath.lineTo(cx - inner, cy + inner)
        glintPath.lineTo(cx - radius, cy)
        glintPath.lineTo(cx - inner, cy - inner)
        glintPath.close()

        glintPaint.shader = null
        glintPaint.color = Color.argb(a, 255, 253, 240)
        canvas.drawPath(glintPath, glintPaint)
    }

    /** Exact smooth YouTube squircle outline using gentle cubic bows along each edge. */
    private fun buildYouTubeSquircle(path: Path, rect: RectF, inset: Float) {
        val l = rect.left + inset
        val t = rect.top + inset
        val r = rect.right - inset
        val b = rect.bottom - inset
        val w = r - l
        val h = b - t
        val cx = (l + r) * 0.5f
        val cy = (t + b) * 0.5f
        val cr = h * 0.285f
        val bowX = w * 0.016f
        val bowY = h * 0.024f

        path.reset()
        path.moveTo(l + cr, t)
        path.quadTo(cx, t - bowY, r - cr, t)
        path.cubicTo(r - cr * 0.30f, t + bowY * 0.2f, r - bowX * 0.2f, t + cr * 0.30f, r, t + cr)
        path.quadTo(r + bowX, cy, r, b - cr)
        path.cubicTo(r - bowX * 0.2f, b - cr * 0.30f, r - cr * 0.30f, b - bowY * 0.2f, r - cr, b)
        path.quadTo(cx, b + bowY, l + cr, b)
        path.cubicTo(l + cr * 0.30f, b - bowY * 0.2f, l + bowX * 0.2f, b - cr * 0.30f, l, b - cr)
        path.quadTo(l - bowX, cy, l, t + cr)
        path.cubicTo(l + bowX * 0.2f, t + cr * 0.30f, l + cr * 0.30f, t + bowY * 0.2f, l + cr, t)
        path.close()
    }

    private fun buildRoundedPlayTriangle(
        path: Path,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        corner: Float
    ) {
        val midY = (top + bottom) * 0.5f
        path.reset()
        path.moveTo(left, top + corner)
        path.quadTo(left, top, left + corner * 1.15f, top + corner * 0.55f)
        path.lineTo(right - corner * 0.9f, midY - corner * 0.55f)
        path.quadTo(right + corner * 0.25f, midY, right - corner * 0.9f, midY + corner * 0.55f)
        path.lineTo(left + corner * 1.15f, bottom - corner * 0.55f)
        path.quadTo(left, bottom, left, bottom - corner)
        path.close()
    }

    private data class ThemePalette(
        val extTop: Int,
        val extBot: Int,
        val coreColors: IntArray,
        val corePos: FloatArray,
        val meniscusTop: Int,
        val rimColors: IntArray,
        val playColors: IntArray
    )
}
