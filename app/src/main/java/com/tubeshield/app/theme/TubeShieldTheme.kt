package com.tubeshield.app.theme

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputLayout
import com.tubeshield.app.data.AppSettings

/**
 * The three supported visual personalities of TubeShield.
 * Persisted via existing [AppSettings.darkModeEnabled] and [AppSettings.goldenThemeEnabled]
 * flags so existing saved preferences remain 100% compatible across updates.
 */
enum class AppThemeMode(val id: String, val displayName: String) {
    LIGHT("light", "Light"),
    DARK("dark", "Dark"),
    GOLD("gold", "Gold");

    val isLight: Boolean get() = this == LIGHT
    val isDark: Boolean get() = this == DARK
    val isGold: Boolean get() = this == GOLD

    companion object {
        fun fromSettings(settings: AppSettings): AppThemeMode =
            fromFlags(settings.darkModeEnabled, settings.goldenThemeEnabled)

        fun fromFlags(darkModeEnabled: Boolean, goldenThemeEnabled: Boolean): AppThemeMode = when {
            goldenThemeEnabled -> GOLD
            darkModeEnabled -> DARK
            else -> LIGHT
        }
    }
}

/**
 * Single source of truth for all colors, 3D glass depth layers, shadows, and surface states
 * across Light, Dark, and Gold themes.
 *
 * Uses pure ARGB integer literals so tokens can be verified in plain JVM unit tests.
 */
data class ThemeTokens(
    val mode: AppThemeMode,
    // Core required palette tokens
    val background: Int,
    val surface: Int,
    val surfaceSecondary: Int,
    val surfaceTopBar: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val textMuted: Int,
    val accent: Int,
    val accentSoft: Int,
    val accentBorder: Int,
    val onAccent: Int,
    val border: Int,
    val borderStrong: Int,
    val divider: Int,
    // Semantic status colors (harmonized per theme)
    val danger: Int,
    val dangerSoft: Int,
    val dangerBorder: Int,
    val warning: Int,
    val warningSoft: Int,
    val info: Int,
    val infoSoft: Int,
    val paused: Int,
    val pausedSoft: Int,
    val pausedBorder: Int,
    // 3D Glass surfaces & reflections (adaptive per theme)
    val backdropTop: Int,
    val backdropMid: Int,
    val backdropBottom: Int,
    val glassSurfaceTop: Int,
    val glassSurfaceBottom: Int,
    val glassElevatedTop: Int,
    val glassElevatedBottom: Int,
    val glassStrokeOuter: Int,
    val glassHighlightTop: Int,
    val glassSheenSoft: Int,
    val sheetGlassTop: Int,
    val sheetGlassBottom: Int,
    val topBarGlassTop: Int,
    val topBarGlassBottom: Int,
    val shadowOuter: Int,
    val shadowAmbient: Int,
    val overlayPillBg: Int,
    val overlayPillBorder: Int,
    val overlayPillText: Int,
    val handleColor: Int,
    // Controls
    val switchThumbChecked: Int,
    val switchThumbUnchecked: Int,
    val switchTrackChecked: Int,
    val switchTrackUnchecked: Int,
    val switchTrackOutline: Int,
    val sliderTrackInactive: Int,
    val ripple: Int,
    val sheetDimAmount: Float,
    val glassSheetDimAmount: Float,
    val glassBlurRadiusPx: Int
)

/**
 * Shared geometric, typographic, spacing, and motion tokens so every screen, card, dialog,
 * bottom sheet, and control in TubeShield shares one cohesive visual language.
 */
object DesignSystem {
    // Corner radius scale (dp)
    const val RADIUS_SHEET_DP = 26f
    const val RADIUS_DIALOG_DP = 22f
    const val RADIUS_HERO_CARD_DP = 20f
    const val RADIUS_CARD_DP = 16f
    const val RADIUS_BUTTON_DP = 14f
    const val RADIUS_INPUT_DP = 14f
    const val RADIUS_THUMB_DP = 12f
    const val RADIUS_TAG_DP = 8f
    const val RADIUS_PILL_DP = 999f

    // Spacing scale (dp)
    const val SPACE_XS_DP = 4f
    const val SPACE_SM_DP = 8f
    const val SPACE_MD_DP = 12f
    const val SPACE_LG_DP = 16f
    const val SPACE_XL_DP = 20f
    const val SPACE_XXL_DP = 26f

    // Typography scale (sp)
    const val TEXT_DISPLAY_SP = 24f
    const val TEXT_TITLE_SP = 17f
    const val TEXT_SECTION_SP = 12f
    const val TEXT_BODY_SP = 14f
    const val TEXT_BODY_COMPACT_SP = 13f
    const val TEXT_SUBTITLE_SP = 11.5f
    const val TEXT_CAPTION_SP = 11f
    const val TEXT_MICRO_SP = 9.5f

    // Motion timings (ms)
    const val ANIM_THEME_SWAP_MS = 240L
    const val ANIM_PRESS_DOWN_MS = 70L
    const val ANIM_PRESS_UP_MS = 170L
    const val ANIM_CARD_ENTRANCE_MS = 270L
    const val ANIM_MODAL_ENTRANCE_MS = 260L
    const val ANIM_PILL_IN_MS = 180L
    const val ANIM_PILL_OUT_MS = 120L

    fun dp(ctx: Context, value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, ctx.resources.displayMetrics)

    fun dpInt(ctx: Context, value: Float): Int = dp(ctx, value).toInt()
}

/**
 * Centralized Adaptive 3D Multi-Theme Engine.
 *
 * Every TubeShield screen, bottom sheet, popup, dialog, button, switch, slider,
 * chip, and custom view resolves its styling from this single engine so theme switching
 * across Light, Dark, and Gold is instant, consistent, accessible, and free of hardcoded colors.
 */
object ThemeEngine {

    private val smoothOut = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val argbEvaluator = ArgbEvaluator()

    val LIGHT_TOKENS = ThemeTokens(
        mode = AppThemeMode.LIGHT,
        background = 0xFFF4F5F7.toInt(),       // Soft White
        surface = 0xFFFFFFFF.toInt(),          // Pure White
        surfaceSecondary = 0xFFEEF0F3.toInt(), // Light Grey
        surfaceTopBar = 0xFFF9FAFC.toInt(),
        textPrimary = 0xFF202938.toInt(),      // Deep Charcoal
        textSecondary = 0xFF737D8B.toInt(),    // Muted Grey
        textMuted = 0xFF737D8B.toInt(),
        accent = 0xFF315F50.toInt(),           // Deep Emerald
        accentSoft = 0x1A315F50.toInt(),
        accentBorder = 0x52315F50.toInt(),
        onAccent = 0xFFFFFFFF.toInt(),
        border = 0xFFD9DEE8.toInt(),           // Soft Grey
        borderStrong = 0xFFC5CDD9.toInt(),
        divider = 0xFFE3E7EE.toInt(),
        danger = 0xFFB83232.toInt(),
        dangerSoft = 0x14B83232.toInt(),
        dangerBorder = 0x47B83232.toInt(),
        warning = 0xFF9A6712.toInt(),
        warningSoft = 0x169A6712.toInt(),
        info = 0xFF2D5B88.toInt(),
        infoSoft = 0x162D5B88.toInt(),
        paused = 0xFF737D8B.toInt(),
        pausedSoft = 0x1A737D8B.toInt(),
        pausedBorder = 0x47737D8B.toInt(),
        // Bright translucent frosted glass with very subtle neutral depth
        backdropTop = 0xFFF8F9FB.toInt(),
        backdropMid = 0xFFF4F5F7.toInt(),
        backdropBottom = 0xFFEBEEF3.toInt(),
        glassSurfaceTop = 0xEBFFFFFF.toInt(),
        glassSurfaceBottom = 0xD1F4F5F7.toInt(),
        glassElevatedTop = 0xF5FFFFFF.toInt(),
        glassElevatedBottom = 0xE0F0F2F6.toInt(),
        glassStrokeOuter = 0xFFD9DEE8.toInt(),
        glassHighlightTop = 0xF5FFFFFF.toInt(),
        glassSheenSoft = 0x26FFFFFF.toInt(),
        sheetGlassTop = 0xF0FFFFFF.toInt(),
        sheetGlassBottom = 0xEBF2F4F7.toInt(),
        topBarGlassTop = 0xEDFFFFFF.toInt(),
        topBarGlassBottom = 0xE0F4F5F7.toInt(),
        shadowOuter = 0x12202938.toInt(),
        shadowAmbient = 0x0A202938.toInt(),
        overlayPillBg = 0xD9202938.toInt(),
        overlayPillBorder = 0x33FFFFFF.toInt(),
        overlayPillText = 0xFFF4F6FA.toInt(),
        handleColor = 0xFFCBD2DE.toInt(),
        switchThumbChecked = 0xFFFFFFFF.toInt(),
        switchThumbUnchecked = 0xFFFFFFFF.toInt(),
        switchTrackChecked = 0xFF315F50.toInt(),
        switchTrackUnchecked = 0xFFDDE2EB.toInt(),
        switchTrackOutline = 0xFFC5CDD9.toInt(),
        sliderTrackInactive = 0xFFD9DEE8.toInt(),
        ripple = 0x1A315F50.toInt(),
        sheetDimAmount = 0.34f,
        glassSheetDimAmount = 0.18f,
        glassBlurRadiusPx = 28
    )

    val DARK_TOKENS = ThemeTokens(
        mode = AppThemeMode.DARK,
        background = 0xFF11151E.toInt(),       // Midnight Navy
        surface = 0xFF1D2430.toInt(),          // Dark Slate
        surfaceSecondary = 0xFF283345.toInt(), // Elevated Slate
        surfaceTopBar = 0xFF151B26.toInt(),
        textPrimary = 0xFFF4F6FA.toInt(),      // Soft White
        textSecondary = 0xFFAAB5C6.toInt(),    // Cool Muted Slate
        textMuted = 0xFF8C99AE.toInt(),
        accent = 0xFF668CB9.toInt(),           // Premium Steel Blue
        accentSoft = 0x29668CB9.toInt(),
        accentBorder = 0x6B668CB9.toInt(),
        onAccent = 0xFF0C1119.toInt(),
        border = 0xFF354257.toInt(),           // Slate Border
        borderStrong = 0xFF45556E.toInt(),
        divider = 0xFF293446.toInt(),
        danger = 0xFFE06C75.toInt(),
        dangerSoft = 0x22E06C75.toInt(),
        dangerBorder = 0x55E06C75.toInt(),
        warning = 0xFFD9A45B.toInt(),
        warningSoft = 0x22D9A45B.toInt(),
        info = 0xFF7CA3D1.toInt(),
        infoSoft = 0x227CA3D1.toInt(),
        paused = 0xFF8C99AE.toInt(),
        pausedSoft = 0x248C99AE.toInt(),
        pausedBorder = 0x528C99AE.toInt(),
        // Subtle cool frosted glass with soft dark depth
        backdropTop = 0xFF151B26.toInt(),
        backdropMid = 0xFF11151E.toInt(),
        backdropBottom = 0xFF0D1119.toInt(),
        glassSurfaceTop = 0xD9242E3E.toInt(),
        glassSurfaceBottom = 0xCC1A212E.toInt(),
        glassElevatedTop = 0xE62B3649.toInt(),
        glassElevatedBottom = 0xD91F2735.toInt(),
        glassStrokeOuter = 0xFF354257.toInt(),
        glassHighlightTop = 0x2EFFFFFF.toInt(),
        glassSheenSoft = 0x16FFFFFF.toInt(),
        sheetGlassTop = 0xEC1B2230.toInt(),
        sheetGlassBottom = 0xF2121722.toInt(),
        topBarGlassTop = 0xE818202D.toInt(),
        topBarGlassBottom = 0xDF121722.toInt(),
        shadowOuter = 0x5906090E.toInt(),
        shadowAmbient = 0x2404070B.toInt(),
        overlayPillBg = 0xD91D2430.toInt(),
        overlayPillBorder = 0x59354257.toInt(),
        overlayPillText = 0xFFF4F6FA.toInt(),
        handleColor = 0xFF3E4C63.toInt(),
        switchThumbChecked = 0xFF0C1119.toInt(),
        switchThumbUnchecked = 0xFFAAB5C6.toInt(),
        switchTrackChecked = 0xFF668CB9.toInt(),
        switchTrackUnchecked = 0xFF283345.toInt(),
        switchTrackOutline = 0xFF3E4D64.toInt(),
        sliderTrackInactive = 0xFF354257.toInt(),
        ripple = 0x26668CB9.toInt(),
        sheetDimAmount = 0.50f,
        glassSheetDimAmount = 0.34f,
        glassBlurRadiusPx = 30
    )

    val GOLD_TOKENS = ThemeTokens(
        mode = AppThemeMode.GOLD,
        background = 0xFF100F0B.toInt(),       // Deep Obsidian
        surface = 0xFF1C1911.toInt(),          // Warm Black
        surfaceSecondary = 0xFF302719.toInt(), // Deep Warm Bronze Surface
        surfaceTopBar = 0xFF15130D.toInt(),
        textPrimary = 0xFFF8F0D9.toInt(),      // Warm Ivory
        textSecondary = 0xFFC9B77D.toInt(),    // Restrained Champagne Secondary
        textMuted = 0xFFA79563.toInt(),
        accent = 0xFFD6AD48.toInt(),           // Champagne Gold
        accentSoft = 0x24D6AD48.toInt(),
        accentBorder = 0x66D6AD48.toInt(),
        onAccent = 0xFF100F0B.toInt(),
        border = 0xFF69542D.toInt(),           // Warm Antique Border
        borderStrong = 0xFF8A6F3B.toInt(),
        divider = 0xFF3B301E.toInt(),
        danger = 0xFFD97268.toInt(),
        dangerSoft = 0x22D97268.toInt(),
        dangerBorder = 0x52D97268.toInt(),
        warning = 0xFFD6AD48.toInt(),
        warningSoft = 0x22D6AD48.toInt(),
        info = 0xFFC9B77D.toInt(),
        infoSoft = 0x22C9B77D.toInt(),
        paused = 0xFF9C8D69.toInt(),
        pausedSoft = 0x229C8D69.toInt(),
        pausedBorder = 0x5269542D.toInt(),
        // Warm champagne-tinted dark obsidian glass (restrained, luxurious, never garish)
        backdropTop = 0xFF17140E.toInt(),
        backdropMid = 0xFF100F0B.toInt(),
        backdropBottom = 0xFF0C0B08.toInt(),
        glassSurfaceTop = 0xDF262015.toInt(),
        glassSurfaceBottom = 0xD419160F.toInt(),
        glassElevatedTop = 0xEB302719.toInt(),
        glassElevatedBottom = 0xDE1E1A12.toInt(),
        glassStrokeOuter = 0xB869542D.toInt(),
        glassHighlightTop = 0x33F8F0D9.toInt(),
        glassSheenSoft = 0x1AD6AD48.toInt(),
        sheetGlassTop = 0xF01C1810.toInt(),
        sheetGlassBottom = 0xF511100C.toInt(),
        topBarGlassTop = 0xEA18150F.toInt(),
        topBarGlassBottom = 0xE212100C.toInt(),
        shadowOuter = 0x66060503.toInt(),
        shadowAmbient = 0x22D6AD48.toInt(),
        overlayPillBg = 0xE01C1911.toInt(),
        overlayPillBorder = 0x8069542D.toInt(),
        overlayPillText = 0xFFF8F0D9.toInt(),
        handleColor = 0xFF69542D.toInt(),
        switchThumbChecked = 0xFF100F0B.toInt(),
        switchThumbUnchecked = 0xFFC9B77D.toInt(),
        switchTrackChecked = 0xFFD6AD48.toInt(),
        switchTrackUnchecked = 0xFF302719.toInt(),
        switchTrackOutline = 0xFF69542D.toInt(),
        sliderTrackInactive = 0xFF3E3320.toInt(),
        ripple = 0x24D6AD48.toInt(),
        sheetDimAmount = 0.56f,
        glassSheetDimAmount = 0.40f,
        glassBlurRadiusPx = 30
    )

    fun tokens(mode: AppThemeMode): ThemeTokens = when (mode) {
        AppThemeMode.LIGHT -> LIGHT_TOKENS
        AppThemeMode.DARK -> DARK_TOKENS
        AppThemeMode.GOLD -> GOLD_TOKENS
    }

    fun tokens(settings: AppSettings): ThemeTokens =
        tokens(AppThemeMode.fromSettings(settings))

    fun tokens(darkModeEnabled: Boolean, goldenThemeEnabled: Boolean): ThemeTokens =
        tokens(AppThemeMode.fromFlags(darkModeEnabled, goldenThemeEnabled))

    /**
     * Checks both TubeShield's animation toggle and the system reduced-motion setting.
     */
    fun shouldAnimate(context: Context, settings: AppSettings): Boolean {
        if (!settings.animationsEnabled) return false
        return !isSystemReducedMotion(context)
    }

    fun isSystemReducedMotion(context: Context): Boolean = try {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
        scale <= 0.01f
    } catch (_: Exception) {
        false
    }

    // =====================================================================
    // Programmatic 3D Adaptive Glass Drawable Factories
    // =====================================================================

    fun buildBackdropDrawable(tokens: ThemeTokens, glassMode: Boolean): Drawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (glassMode) {
                intArrayOf(tokens.backdropTop, tokens.backdropMid, tokens.backdropBottom)
            } else {
                intArrayOf(tokens.background, tokens.background, tokens.backdropBottom)
            }
        )
    }

    fun buildTopBarDrawable(tokens: ThemeTokens, glassMode: Boolean): Drawable {
        val fill = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (glassMode) {
                intArrayOf(tokens.topBarGlassTop, tokens.topBarGlassBottom)
            } else {
                intArrayOf(tokens.surfaceTopBar, tokens.surfaceTopBar)
            }
        )
        val bottomEdge = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(if (glassMode) tokens.glassStrokeOuter else tokens.divider)
        }
        return LayerDrawable(arrayOf(fill, bottomEdge)).apply {
            setLayerInset(1, 0, 0, 0, 0)
            // Keep hairline strictly at bottom via explicit gravity on API 23+
            setLayerGravity(1, android.view.Gravity.BOTTOM or android.view.Gravity.FILL_HORIZONTAL)
            setLayerHeight(1, 1)
        }
    }

    fun buildSheetDrawable(ctx: Context, tokens: ThemeTokens, glassMode: Boolean): Drawable {
        val r = DesignSystem.dp(ctx, DesignSystem.RADIUS_SHEET_DP)
        val radii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        val borderW = DesignSystem.dpInt(ctx, 1f).coerceAtLeast(1)

        // Subtle outer border rim for layered 3D separation
        val outerBorder = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = radii
            setColor(if (glassMode) tokens.glassStrokeOuter else tokens.border)
        }

        // Main frosted / matte sheet body
        val body = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (glassMode) {
                intArrayOf(tokens.sheetGlassTop, tokens.sheetGlassBottom)
            } else {
                intArrayOf(tokens.surface, tokens.background)
            }
        ).apply {
            cornerRadii = radii
        }

        // Soft upper specular reflection sheen along top edge of sheet
        val topSheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(tokens.glassHighlightTop, Color.TRANSPARENT)
        ).apply {
            cornerRadii = radii
        }

        return LayerDrawable(arrayOf(outerBorder, body, topSheen)).apply {
            setLayerInset(1, 0, borderW, 0, 0)
            setLayerInset(2, borderW, borderW, borderW, 0)
            setLayerGravity(2, android.view.Gravity.TOP or android.view.Gravity.FILL_HORIZONTAL)
            setLayerHeight(2, DesignSystem.dpInt(ctx, if (glassMode) 2f else 1f).coerceAtLeast(1))
        }
    }

    /**
     * Reusable 3D layered card with restrained outer depth shadow, translucent/clean body,
     * adaptive border hairline, and crisp upper inner specular reflection.
     */
    fun buildCardDrawable(
        ctx: Context,
        tokens: ThemeTokens,
        glassMode: Boolean,
        elevated: Boolean = false,
        accented: Boolean = false,
        cornerRadiusDp: Float = DesignSystem.RADIUS_CARD_DP
    ): Drawable {
        val r = DesignSystem.dp(ctx, cornerRadiusDp)
        val shadowOffset = DesignSystem.dpInt(ctx, if (elevated) 2f else 1.5f).coerceAtLeast(1)
        val sideShadow = DesignSystem.dpInt(ctx, 1f).coerceAtLeast(1)
        val strokeW = DesignSystem.dpInt(ctx, 1f).coerceAtLeast(1)
        val highlightInset = DesignSystem.dpInt(ctx, 2f).coerceAtLeast(2)

        val outerShadow = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r + sideShadow
            setColor(if (accented && tokens.mode.isGold) tokens.shadowAmbient else tokens.shadowOuter)
        }

        val bodyColors = when {
            glassMode && elevated -> intArrayOf(tokens.glassElevatedTop, tokens.glassElevatedBottom)
            glassMode -> intArrayOf(tokens.glassSurfaceTop, tokens.glassSurfaceBottom)
            elevated -> intArrayOf(tokens.surface, tokens.surfaceSecondary)
            else -> intArrayOf(tokens.surface, tokens.surface)
        }

        val strokeColor = when {
            accented -> tokens.accentBorder
            glassMode -> tokens.glassStrokeOuter
            else -> tokens.border
        }

        val body = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            bodyColors
        ).apply {
            cornerRadius = r
            setStroke(strokeW, strokeColor)
        }

        val innerHighlight = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Color.TRANSPARENT,
                if (glassMode) tokens.glassHighlightTop else tokens.glassSheenSoft,
                Color.TRANSPARENT
            )
        ).apply {
            cornerRadius = r
        }

        return LayerDrawable(arrayOf(outerShadow, body, innerHighlight)).apply {
            setLayerInset(1, sideShadow, 0, sideShadow, shadowOffset)
            setLayerInset(2, sideShadow + highlightInset, strokeW, sideShadow + highlightInset, 0)
            setLayerGravity(2, android.view.Gravity.TOP or android.view.Gravity.FILL_HORIZONTAL)
            setLayerHeight(2, DesignSystem.dpInt(ctx, 1f).coerceAtLeast(1))
        }
    }

    fun buildActiveRowDrawable(
        ctx: Context,
        tokens: ThemeTokens,
        glassMode: Boolean,
        cornerRadiusDp: Float = DesignSystem.RADIUS_CARD_DP
    ): Drawable {
        val r = DesignSystem.dp(ctx, cornerRadiusDp)
        val strokeW = DesignSystem.dpInt(ctx, 1f).coerceAtLeast(1)
        val bg = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(tokens.accentSoft, if (glassMode) tokens.glassSurfaceBottom else tokens.surface)
        ).apply {
            cornerRadius = r
            setStroke(strokeW, tokens.accentBorder)
        }
        return bg
    }

    fun buildPillDrawable(
        ctx: Context,
        tokens: ThemeTokens,
        glassMode: Boolean,
        accentTinted: Boolean = false,
        solidAccent: Boolean = false
    ): Drawable {
        val r = DesignSystem.dp(ctx, DesignSystem.RADIUS_PILL_DP)
        val strokeW = DesignSystem.dpInt(ctx, 1f).coerceAtLeast(1)

        val bg = when {
            solidAccent -> GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(blendColors(tokens.accent, Color.WHITE, 0.10f), tokens.accent)
            ).apply {
                cornerRadius = r
                setStroke(strokeW, tokens.accentBorder)
            }
            accentTinted -> GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(tokens.accentSoft, if (glassMode) tokens.glassSurfaceBottom else tokens.surfaceSecondary)
            ).apply {
                cornerRadius = r
                setStroke(strokeW, tokens.accentBorder)
            }
            glassMode -> GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(tokens.glassElevatedTop, tokens.glassSurfaceBottom)
            ).apply {
                cornerRadius = r
                setStroke(strokeW, tokens.glassStrokeOuter)
            }
            else -> GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = r
                setColor(tokens.surfaceSecondary)
                setStroke(strokeW, tokens.border)
            }
        }
        return bg
    }

    fun buildOverlayPillDrawable(ctx: Context, tokens: ThemeTokens): Drawable {
        val r = DesignSystem.dp(ctx, DesignSystem.RADIUS_PILL_DP)
        val strokeW = DesignSystem.dpInt(ctx, 1f).coerceAtLeast(1)
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r
            setColor(tokens.overlayPillBg)
            setStroke(strokeW, tokens.overlayPillBorder)
        }
    }

    fun buildHandleDrawable(ctx: Context, tokens: ThemeTokens): Drawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = DesignSystem.dp(ctx, DesignSystem.RADIUS_PILL_DP)
            setColor(tokens.handleColor)
        }
    }

    fun buildGlowCircleDrawable(ctx: Context, tokens: ThemeTokens, active: Boolean = true): Drawable {
        val color = if (active) tokens.accent else tokens.paused
        val soft = if (active) tokens.accentSoft else tokens.pausedSoft
        val border = if (active) tokens.accentBorder else tokens.pausedBorder
        val strokeW = DesignSystem.dpInt(ctx, 1f).coerceAtLeast(1)

        val outerHalo = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(soft)
            setStroke(strokeW, border)
        }
        val inner = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(blendColors(color, Color.WHITE, 0.14f), color)
        ).apply {
            shape = GradientDrawable.OVAL
        }
        val inset = DesignSystem.dpInt(ctx, 3f).coerceAtLeast(2)
        return LayerDrawable(arrayOf(outerHalo, inner)).apply {
            setLayerInset(1, inset, inset, inset, inset)
        }
    }

    fun buildTagBadgeDrawable(ctx: Context, fgColor: Int, bgColor: Int): Drawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = DesignSystem.dp(ctx, DesignSystem.RADIUS_TAG_DP)
            setColor(bgColor)
            setStroke(
                DesignSystem.dpInt(ctx, 0.75f).coerceAtLeast(1),
                withAlpha(fgColor, 64)
            )
        }
    }

    fun buildDialogBackground(ctx: Context, tokens: ThemeTokens, glassMode: Boolean): Drawable {
        val r = DesignSystem.dp(ctx, DesignSystem.RADIUS_DIALOG_DP)
        val strokeW = DesignSystem.dpInt(ctx, 1f).coerceAtLeast(1)
        val body = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (glassMode) {
                intArrayOf(tokens.sheetGlassTop, tokens.sheetGlassBottom)
            } else {
                intArrayOf(tokens.surface, tokens.surface)
            }
        ).apply {
            cornerRadius = r
            setStroke(strokeW, if (glassMode) tokens.glassStrokeOuter else tokens.border)
        }
        val sheen = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.TRANSPARENT, tokens.glassHighlightTop, Color.TRANSPARENT)
        ).apply {
            cornerRadius = r
        }
        return LayerDrawable(arrayOf(body, sheen)).apply {
            setLayerInset(1, DesignSystem.dpInt(ctx, 8f), strokeW, DesignSystem.dpInt(ctx, 8f), 0)
            setLayerGravity(1, android.view.Gravity.TOP or android.view.Gravity.FILL_HORIZONTAL)
            setLayerHeight(1, DesignSystem.dpInt(ctx, 1f).coerceAtLeast(1))
        }
    }

    fun buildIconContainerDrawable(ctx: Context, tokens: ThemeTokens, active: Boolean): Drawable {
        val strokeW = DesignSystem.dpInt(ctx, 1f).coerceAtLeast(1)
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            if (active) {
                intArrayOf(tokens.accentSoft, withAlpha(tokens.accent, if (tokens.mode.isLight) 16 else 26))
            } else {
                intArrayOf(tokens.pausedSoft, tokens.pausedSoft)
            }
        ).apply {
            shape = GradientDrawable.OVAL
            setStroke(strokeW, if (active) tokens.accentBorder else tokens.pausedBorder)
        }
    }

    // =====================================================================
    // Component Styling Helpers
    // =====================================================================

    fun styleMaterialSwitch(sw: MaterialSwitch, tokens: ThemeTokens) {
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )
        sw.thumbTintList = ColorStateList(
            states,
            intArrayOf(tokens.switchThumbChecked, tokens.switchThumbUnchecked)
        )
        sw.trackTintList = ColorStateList(
            states,
            intArrayOf(tokens.switchTrackChecked, tokens.switchTrackUnchecked)
        )
        sw.trackDecorationTintList = ColorStateList(
            states,
            intArrayOf(Color.TRANSPARENT, tokens.switchTrackOutline)
        )
    }

    fun styleSlider(slider: Slider, tokens: ThemeTokens) {
        slider.thumbTintList = ColorStateList.valueOf(tokens.accent)
        slider.trackActiveTintList = ColorStateList.valueOf(tokens.accent)
        slider.trackInactiveTintList = ColorStateList.valueOf(tokens.sliderTrackInactive)
        slider.haloTintList = ColorStateList.valueOf(withAlpha(tokens.accent, 42))
    }

    fun styleToggleButton(
        btn: MaterialButton,
        tokens: ThemeTokens,
        glassMode: Boolean
    ) {
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        val uncheckedBg = if (glassMode) withAlpha(tokens.surfaceSecondary, 145) else tokens.surfaceSecondary
        btn.backgroundTintList = ColorStateList(
            states,
            intArrayOf(tokens.accentSoft, uncheckedBg)
        )
        btn.strokeColor = ColorStateList(
            states,
            intArrayOf(tokens.accent, if (glassMode) tokens.glassStrokeOuter else tokens.border)
        )
        btn.setTextColor(
            ColorStateList(
                states,
                intArrayOf(
                    if (tokens.mode.isGold) tokens.textPrimary else tokens.accent,
                    tokens.textSecondary
                )
            )
        )
        btn.rippleColor = ColorStateList.valueOf(tokens.ripple)
    }

    fun styleOutlinedButton(
        btn: MaterialButton,
        tokens: ThemeTokens,
        glassMode: Boolean,
        accent: Boolean = false,
        danger: Boolean = false
    ) {
        val fill = when {
            accent -> tokens.accentSoft
            danger -> tokens.dangerSoft
            glassMode -> withAlpha(tokens.surfaceSecondary, 150)
            else -> tokens.surfaceSecondary
        }
        val stroke = when {
            accent -> tokens.accentBorder
            danger -> tokens.dangerBorder
            glassMode -> tokens.glassStrokeOuter
            else -> tokens.border
        }
        val textColor = when {
            accent -> if (tokens.mode.isGold) tokens.textPrimary else tokens.accent
            danger -> tokens.danger
            else -> tokens.textPrimary
        }
        btn.backgroundTintList = ColorStateList.valueOf(fill)
        btn.strokeColor = ColorStateList.valueOf(stroke)
        btn.setTextColor(textColor)
        btn.rippleColor = ColorStateList.valueOf(if (danger) withAlpha(tokens.danger, 36) else tokens.ripple)
    }

    fun stylePrimaryButton(btn: MaterialButton, tokens: ThemeTokens) {
        btn.backgroundTintList = ColorStateList.valueOf(tokens.accent)
        btn.setTextColor(tokens.onAccent)
        btn.strokeWidth = 0
        btn.rippleColor = ColorStateList.valueOf(withAlpha(tokens.onAccent, 40))
    }

    fun styleChip(chip: Chip, tokens: ThemeTokens, glassMode: Boolean) {
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        val inactiveBg = if (glassMode) withAlpha(tokens.surfaceSecondary, 145) else tokens.surfaceSecondary
        chip.chipBackgroundColor = ColorStateList(states, intArrayOf(tokens.accentSoft, inactiveBg))
        chip.chipStrokeColor = ColorStateList(
            states,
            intArrayOf(tokens.accent, if (glassMode) tokens.glassStrokeOuter else tokens.border)
        )
        chip.setTextColor(
            ColorStateList(states, intArrayOf(tokens.textPrimary, tokens.textSecondary))
        )
        chip.rippleColor = ColorStateList.valueOf(tokens.ripple)
    }

    fun styleTextInput(til: TextInputLayout, tokens: ThemeTokens) {
        val states = arrayOf(
            intArrayOf(android.R.attr.state_focused),
            intArrayOf()
        )
        val strokeList = ColorStateList(states, intArrayOf(tokens.accent, tokens.border))
        til.setBoxStrokeColorStateList(strokeList)
        til.boxBackgroundColor = tokens.surfaceSecondary
        til.defaultHintTextColor = ColorStateList.valueOf(tokens.textSecondary)
        til.hintTextColor = ColorStateList.valueOf(tokens.accent)
        til.setEndIconTintList(ColorStateList.valueOf(tokens.textSecondary))
        til.editText?.apply {
            setTextColor(tokens.textPrimary)
            setHintTextColor(tokens.textMuted)
        }
    }

    /**
     * Styles window dim and optional blur on BottomSheetDialog / Dialog consistently across all themes.
     */
    fun applyDialogWindowEffects(dialog: Dialog?, tokens: ThemeTokens, glassMode: Boolean) {
        val win = dialog?.window ?: return
        win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (glassMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            win.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            win.attributes = win.attributes.apply {
                blurBehindRadius = tokens.glassBlurRadiusPx
            }
            win.setDimAmount(tokens.glassSheetDimAmount)
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                win.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                win.attributes = win.attributes.apply { blurBehindRadius = 0 }
            }
            win.setDimAmount(tokens.sheetDimAmount)
        }
    }

    /**
     * Shows a [MaterialAlertDialogBuilder] styled completely with the active theme tokens,
     * adaptive 3D glass surface, accessible button contrast, and optional spring modal entrance.
     */
    fun showThemedDialog(
        builder: MaterialAlertDialogBuilder,
        settings: AppSettings,
        customize: ((AlertDialog, ThemeTokens) -> Unit)? = null
    ): AlertDialog {
        val tokens = tokens(settings)
        val glassMode = settings.liquidGlassEnabled
        val dialog = builder.create()
        dialog.show()
        applyAlertDialogTheme(dialog, tokens, glassMode, shouldAnimate(dialog.context, settings))
        customize?.invoke(dialog, tokens)
        return dialog
    }

    fun applyAlertDialogTheme(
        dialog: AlertDialog,
        tokens: ThemeTokens,
        glassMode: Boolean,
        animate: Boolean
    ) {
        val ctx = dialog.context
        val win = dialog.window ?: return
        win.setBackgroundDrawable(buildDialogBackground(ctx, tokens, glassMode))
        win.setDimAmount(if (glassMode) tokens.glassSheetDimAmount else tokens.sheetDimAmount)
        if (glassMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            win.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            win.attributes = win.attributes.apply { blurBehindRadius = tokens.glassBlurRadiusPx }
        }

        // Title & message text colors
        dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.setTextColor(tokens.textPrimary)
        dialog.findViewById<TextView>(android.R.id.message)?.setTextColor(tokens.textSecondary)

        // List / single-choice rows
        dialog.listView?.let { lv ->
            lv.divider = ColorDrawable(tokens.divider)
            lv.dividerHeight = DesignSystem.dpInt(ctx, 0.75f).coerceAtLeast(1)
        }

        // Action buttons
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(tokens.accent)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(tokens.textSecondary)
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(tokens.accent)

        // Subtle spring entrance animation
        if (animate) {
            val decor = win.decorView
            decor.alpha = 0f
            decor.scaleX = 0.94f
            decor.scaleY = 0.94f
            decor.translationY = DesignSystem.dp(ctx, 10f)
            decor.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(DesignSystem.ANIM_MODAL_ENTRANCE_MS)
                .setInterpolator(smoothOut)
                .withLayer()
                .start()
        }
    }

    // =====================================================================
    // Smooth Theme Interpolation Helpers
    // =====================================================================

    fun animateBackgroundColor(view: View, targetColor: Int, animate: Boolean) {
        val currentColor = (view.background as? ColorDrawable)?.color
        if (!animate || currentColor == null || currentColor == targetColor) {
            view.setBackgroundColor(targetColor)
            return
        }
        ValueAnimator.ofObject(argbEvaluator, currentColor, targetColor).apply {
            duration = DesignSystem.ANIM_THEME_SWAP_MS
            interpolator = smoothOut
            addUpdateListener { a ->
                view.setBackgroundColor(a.animatedValue as Int)
            }
            start()
        }
    }

    fun animateTextColor(tv: TextView, targetColor: Int, animate: Boolean) {
        val currentColor = tv.currentTextColor
        if (!animate || currentColor == targetColor) {
            tv.setTextColor(targetColor)
            return
        }
        ValueAnimator.ofObject(argbEvaluator, currentColor, targetColor).apply {
            duration = DesignSystem.ANIM_THEME_SWAP_MS
            interpolator = smoothOut
            addUpdateListener { a ->
                tv.setTextColor(a.animatedValue as Int)
            }
            start()
        }
    }

    fun animateIconTint(iv: ImageView, targetColor: Int, animate: Boolean) {
        val currentColor = iv.imageTintList?.defaultColor
        if (!animate || currentColor == null || currentColor == targetColor) {
            iv.imageTintList = ColorStateList.valueOf(targetColor)
            return
        }
        ValueAnimator.ofObject(argbEvaluator, currentColor, targetColor).apply {
            duration = DesignSystem.ANIM_THEME_SWAP_MS
            interpolator = smoothOut
            addUpdateListener { a ->
                iv.imageTintList = ColorStateList.valueOf(a.animatedValue as Int)
            }
            start()
        }
    }

    // =====================================================================
    // Pure JVM Color Math Utilities (Contrast & Blending)
    // =====================================================================

    fun withAlpha(color: Int, alpha: Int): Int {
        val a = alpha.coerceIn(0, 255)
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    fun blendColors(c1: Int, c2: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val inv = 1f - t
        val a = (((c1 ushr 24) and 0xFF) * inv + ((c2 ushr 24) and 0xFF) * t).toInt()
        val r = (((c1 ushr 16) and 0xFF) * inv + ((c2 ushr 16) and 0xFF) * t).toInt()
        val g = (((c1 ushr 8) and 0xFF) * inv + ((c2 ushr 8) and 0xFF) * t).toInt()
        val b = ((c1 and 0xFF) * inv + (c2 and 0xFF) * t).toInt()
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun relativeLuminance(color: Int): Double {
        fun channel(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        val r = channel((color ushr 16) and 0xFF)
        val g = channel((color ushr 8) and 0xFF)
        val b = channel(color and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    fun contrastRatio(fg: Int, bg: Int): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }
}
