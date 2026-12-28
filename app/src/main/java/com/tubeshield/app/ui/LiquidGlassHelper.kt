package com.tubeshield.app.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.materialswitch.MaterialSwitch
import com.tubeshield.app.databinding.ActivityMainBinding
import com.tubeshield.app.databinding.BottomSheetDashboardBinding
import com.tubeshield.app.theme.DesignSystem
import com.tubeshield.app.theme.ThemeEngine
import com.tubeshield.app.theme.ThemeTokens

/**
 * Adaptive 3D glass & theme adapter backed exclusively by [ThemeEngine] tokens.
 * Ensures Light, Dark, and Gold share the exact same TubeShield structure while
 * adapting surfaces, text, borders, reflections, switches, sliders, and shadows cleanly.
 */
object LiquidGlassHelper {

    val GOLD_ACCENT: Int get() = ThemeEngine.GOLD_TOKENS.accent
    val GOLD_HIGHLIGHT: Int get() = ThemeEngine.GOLD_TOKENS.textPrimary
    val GOLD_BG_TINT: Int get() = ThemeEngine.GOLD_TOKENS.accentSoft
    val GOLD_STROKE: Int get() = ThemeEngine.GOLD_TOKENS.accentBorder
    val GOLD_DARK_TEXT: Int get() = ThemeEngine.GOLD_TOKENS.onAccent

    fun applyToMainChrome(
        ctx: Context,
        binding: ActivityMainBinding,
        liquidGlass: Boolean,
        isDark: Boolean,
        masterEnabled: Boolean,
        inFullscreen: Boolean,
        goldTheme: Boolean = false,
        showGoldenStars: Boolean = liquidGlass
    ) {
        val tokens = ThemeEngine.tokens(darkModeEnabled = isDark, goldenThemeEnabled = goldTheme)

        if (!inFullscreen) {
            binding.rootContainer.background = ThemeEngine.buildBackdropDrawable(tokens, liquidGlass)
            binding.mainContent.setBackgroundColor(Color.TRANSPARENT)
            binding.topBar.background = ThemeEngine.buildTopBarDrawable(tokens, liquidGlass)
            binding.dividerBar.setBackgroundColor(if (liquidGlass) tokens.glassStrokeOuter else tokens.divider)
        }

        // Top shield pill
        binding.btnShieldDashboard.background = ThemeEngine.buildPillDrawable(
            ctx,
            tokens,
            glassMode = liquidGlass,
            accentTinted = masterEnabled
        )

        // Floating video/shorts/zoom pills (stay legible over dark video content)
        val overlayPill = ThemeEngine.buildOverlayPillDrawable(ctx, tokens)
        binding.btnShortsQuality.background = overlayPill.constantState?.newDrawable()?.mutate() ?: overlayPill
        binding.btnShortsQuality.setTextColor(tokens.overlayPillText)
        binding.btnShortsFullscreen.background = ThemeEngine.buildOverlayPillDrawable(ctx, tokens)
        binding.btnShortsFullscreen.imageTintList = ColorStateList.valueOf(tokens.overlayPillText)
        binding.tvZoomPill.background = ThemeEngine.buildOverlayPillDrawable(ctx, tokens)
        binding.tvZoomPill.setTextColor(tokens.overlayPillText)

        // Data Saver floating pill
        binding.btnDataSaverPill.background = ThemeEngine.buildPillDrawable(
            ctx,
            tokens,
            glassMode = liquidGlass,
            accentTinted = true
        )
        binding.btnDataSaverPill.setTextColor(if (tokens.mode.isGold) tokens.textPrimary else tokens.accent)

        // Floating Audio-Only Music Player Deck & Mini Bubble
        binding.audioOnlyBar.background = ThemeEngine.buildCardDrawable(
            ctx,
            tokens,
            glassMode = liquidGlass,
            elevated = true,
            accented = tokens.mode.isGold,
            cornerRadiusDp = DesignSystem.RADIUS_HERO_CARD_DP
        )
        binding.floatingMusicBubble.background = ThemeEngine.buildPillDrawable(
            ctx,
            tokens,
            glassMode = liquidGlass,
            accentTinted = tokens.mode.isGold
        )
        binding.audioPlayGlowRing.background = ThemeEngine.buildGlowCircleDrawable(ctx, tokens, active = true)
        binding.ivMiniMusicDisc.background = ThemeEngine.buildGlowCircleDrawable(ctx, tokens, active = true)
        binding.ivMiniMusicDisc.imageTintList = ColorStateList.valueOf(tokens.onAccent)
        binding.btnAudioPlayPause.imageTintList = ColorStateList.valueOf(tokens.onAccent)

        val accentList = ColorStateList.valueOf(tokens.accent)
        val primaryList = ColorStateList.valueOf(tokens.textPrimary)
        val secondaryList = ColorStateList.valueOf(tokens.textSecondary)

        binding.tvAudioTitle.setTextColor(tokens.textPrimary)
        binding.tvAudioSubtitle.setTextColor(tokens.accent)
        binding.tvAudioElapsed.setTextColor(tokens.textMuted)
        binding.tvAudioDuration.setTextColor(tokens.textMuted)
        binding.tvAudioDataUsed.setTextColor(if (tokens.mode.isGold) tokens.textSecondary else tokens.accent)
        binding.tvMiniMusicTitle.setTextColor(tokens.textPrimary)
        binding.btnMiniPlayPause.imageTintList = accentList
        binding.btnMiniNext.imageTintList = primaryList
        binding.btnAudioMinimize.imageTintList = secondaryList
        binding.btnAudioPrev.imageTintList = primaryList
        binding.btnAudioNext.imageTintList = primaryList

        binding.seekAudioProgress.progressTintList = accentList
        binding.seekAudioProgress.thumbTintList = accentList
        binding.seekAudioProgress.progressBackgroundTintList = ColorStateList.valueOf(tokens.sliderTrackInactive)

        listOf(binding.btnAudioBack10, binding.btnAudioFwd10, binding.btnAudioSpeed, binding.btnAudioSwitchVideo).forEach {
            ThemeEngine.styleOutlinedButton(it, tokens, liquidGlass, accent = false)
        }
        listOf(binding.btnAudioBitrate, binding.btnAudioQueue).forEach {
            ThemeEngine.styleOutlinedButton(it, tokens, liquidGlass, accent = true)
        }

        listOf(binding.eqBar1, binding.eqBar2, binding.eqBar3, binding.eqBar4, binding.eqBar5)
            .forEach { it.backgroundTintList = accentList }

        // Golden Stars ambient layer (only visible when enabled)
        binding.goldenStarsOverlay.applyTheme(tokens)
        binding.goldenStarsOverlay.setStarsActive(
            active = showGoldenStars,
            isLightMode = tokens.mode.isLight
        )

        // Embedded Dual Data Speedometers pill
        binding.dataMetersOverlay.background = ThemeEngine.buildPillDrawable(
            ctx,
            tokens,
            glassMode = liquidGlass,
            accentTinted = false
        )
        binding.dividerDataMeters.setBackgroundColor(tokens.divider)
        binding.gaugeDataTotal.applyTheme(tokens)
        binding.gaugeDataSpeed.applyTheme(tokens)
    }

    fun applyToBottomSheet(
        ctx: Context,
        dialog: Dialog?,
        b: BottomSheetDashboardBinding,
        liquidGlass: Boolean,
        isDark: Boolean,
        originalSheetBg: Drawable? = null,
        goldTheme: Boolean = false,
        goldenStarsEnabled: Boolean = true
    ) {
        val tokens = ThemeEngine.tokens(darkModeEnabled = isDark, goldenThemeEnabled = goldTheme)

        val sheetContainer = (dialog as? BottomSheetDialog)
            ?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
        b.sheetRoot.background = ThemeEngine.buildSheetDrawable(ctx, tokens, liquidGlass)
        sheetContainer?.setBackgroundColor(Color.TRANSPARENT)
        ThemeEngine.applyDialogWindowEffects(dialog, tokens, liquidGlass)

        // Handle & layered 3D cards
        b.sheetHandle.background = ThemeEngine.buildHandleDrawable(ctx, tokens)
        b.cardMasterStatus.background = ThemeEngine.buildCardDrawable(
            ctx, tokens, liquidGlass, elevated = true, accented = true,
            cornerRadiusDp = DesignSystem.RADIUS_HERO_CARD_DP
        )
        b.cardWatchHistory.background = ThemeEngine.buildCardDrawable(ctx, tokens, liquidGlass)
        b.cardDataSaver.background = ThemeEngine.buildCardDrawable(ctx, tokens, liquidGlass)
        b.cardStatAds.background = ThemeEngine.buildCardDrawable(ctx, tokens, liquidGlass)
        b.cardStatVideoAds.background = ThemeEngine.buildCardDrawable(ctx, tokens, liquidGlass)
        b.cardStatSponsors.background = ThemeEngine.buildCardDrawable(ctx, tokens, liquidGlass)
        b.cardStatTime.background = ThemeEngine.buildCardDrawable(ctx, tokens, liquidGlass)
        b.cardToggles.background = ThemeEngine.buildCardDrawable(
            ctx, tokens, liquidGlass, elevated = false, accented = tokens.mode.isGold,
            cornerRadiusDp = DesignSystem.RADIUS_HERO_CARD_DP
        )
        b.containerRecentEvents.background = ThemeEngine.buildCardDrawable(ctx, tokens, liquidGlass)

        // Recursively synchronize typography, dividers, switches, and static icons inside the sheet
        applyTokensRecursively(b.sheetRoot, tokens)

        // Re-apply semantic stat colors so they remain crisp & distinct
        b.tvStatAdsBlocked.setTextColor(tokens.accent)
        b.tvStatVideoAds.setTextColor(tokens.danger)
        b.tvStatSponsors.setTextColor(tokens.info)
        b.tvStatTimeSaved.setTextColor(tokens.warning)

        // Section labels use subtle secondary color
        listOf(b.tvCategoriesLabel, b.tvAppVersion, b.tvWatermark).forEach {
            it.setTextColor(tokens.textSecondary)
        }

        // Toggle group buttons (Light / Dark / Gold, Bitrate, Scope)
        listOf(
            b.btnThemeLight,
            b.btnThemeDark,
            b.btnThemeGold,
            b.btnBitrateUltra,
            b.btnBitrateStandard,
            b.btnScopeSession,
            b.btnScopeAllTime
        ).forEach { btn ->
            ThemeEngine.styleToggleButton(btn, tokens, liquidGlass)
        }

        // Dropdowns & utility actions
        listOf(
            b.btnSelectVideoQuality,
            b.btnSelectShortsQuality,
            b.btnSelectPlaybackSpeed,
            b.btnActionReload,
            b.btnActionClearCache
        ).forEach { btn ->
            ThemeEngine.styleOutlinedButton(btn, tokens, liquidGlass)
        }
        ThemeEngine.styleOutlinedButton(b.btnActionResetStats, tokens, liquidGlass, danger = true)
        ThemeEngine.styleOutlinedButton(b.btnOpenWatchHistory, tokens, liquidGlass, accent = true)
        ThemeEngine.styleOutlinedButton(b.btnCheckUpdates, tokens, liquidGlass, accent = true)

        // Slider
        ThemeEngine.styleSlider(b.sliderVolumeBoost, tokens)

        // Card leading icons (watch history, audio-only)
        tintCardIcons(b.cardWatchHistory, tokens.accent)
        tintCardIcons(b.cardDataSaver, tokens.accent)

        attachStarsToDialog(dialog, liquidGlass && goldenStarsEnabled, isDark, goldTheme)
    }

    /**
     * Walks a settings container and adapts every TextView, divider View, and MaterialSwitch
     * to the active [ThemeTokens] so NO element stays stuck on stale Light/Dark colors when
     * switching themes live without re-inflating the layout.
     */
    fun applyTokensRecursively(root: View, tokens: ThemeTokens) {
        when (root) {
            is MaterialSwitch -> ThemeEngine.styleMaterialSwitch(root, tokens)
            is TextView -> {
                // Skip MaterialButton & Chip (styled separately)
                if (root !is com.google.android.material.button.MaterialButton &&
                    root !is com.google.android.material.chip.Chip
                ) {
                    val sizeSp = root.textSize / root.resources.displayMetrics.scaledDensity
                    when {
                        root.typeface?.isBold == true || sizeSp >= 13.5f -> root.setTextColor(tokens.textPrimary)
                        sizeSp >= 11.8f -> root.setTextColor(tokens.textSecondary)
                        else -> root.setTextColor(tokens.textMuted)
                    }
                }
            }
            is ViewGroup -> {
                for (i in 0 until root.childCount) {
                    val child = root.getChildAt(i)
                    // 1dp hairline dividers inside cards
                    if (child::class.java == View::class.java && child.layoutParams?.height in 1..4 &&
                        child.id == View.NO_ID
                    ) {
                        child.setBackgroundColor(tokens.divider)
                    } else if (child.id != com.tubeshield.app.R.id.shieldCircle &&
                        child.id != com.tubeshield.app.R.id.sheetHandle &&
                        child.id != com.tubeshield.app.R.id.chipGroupCategories &&
                        child.id != com.tubeshield.app.R.id.containerRecentEvents &&
                        child.id != com.tubeshield.app.R.id.toggleThemeMode &&
                        child.id != com.tubeshield.app.R.id.toggleDataSaverBitrate &&
                        child.id != com.tubeshield.app.R.id.toggleStatsScope
                    ) {
                        applyTokensRecursively(child, tokens)
                    }
                }
            }
        }
    }

    private fun tintCardIcons(root: ViewGroup, color: Int) {
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child is ImageView) {
                child.imageTintList = ColorStateList.valueOf(color)
            } else if (child is ViewGroup) {
                tintCardIcons(child, color)
            }
        }
    }

    fun attachStarsToDialog(dialog: Dialog?, active: Boolean, isDark: Boolean, goldTheme: Boolean) {
        val decor = dialog?.window?.decorView as? android.widget.FrameLayout ?: return
        val tag = "ts_golden_stars_dialog_overlay"
        var overlay = decor.findViewWithTag<GoldenStarsOverlayView>(tag)
        if (active && overlay == null) {
            val density = decor.resources.displayMetrics.density
            overlay = GoldenStarsOverlayView(decor.context).apply {
                this.tag = tag
                elevation = 100f * density
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            decor.addView(overlay)
        }
        val tokens = ThemeEngine.tokens(darkModeEnabled = isDark, goldenThemeEnabled = goldTheme)
        overlay?.applyTheme(tokens)
        overlay?.setStarsActive(active = active, isLightMode = tokens.mode.isLight)
    }
}
