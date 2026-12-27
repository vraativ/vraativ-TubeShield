package com.tubeshield.app.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.tubeshield.app.R
import com.tubeshield.app.databinding.ActivityMainBinding
import com.tubeshield.app.databinding.BottomSheetDashboardBinding

/**
 * Applies either the translucent frosted Liquid Glass theme (Light Glass / Dark Glass)
 * or the classic opaque Material 3 look to TubeShield's native chrome and bottom sheet.
 */
object LiquidGlassHelper {

    val GOLD_ACCENT: Int = Color.parseColor("#F5C542")
    val GOLD_HIGHLIGHT: Int = Color.parseColor("#FFE58F")
    val GOLD_BG_TINT: Int = Color.parseColor("#33F5C542")
    val GOLD_STROKE: Int = Color.parseColor("#73F5C542")
    val GOLD_DARK_TEXT: Int = Color.parseColor("#141006")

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
        if (!inFullscreen) {
            when {
                goldTheme -> {
                    binding.rootContainer.setBackgroundResource(R.drawable.bg_gold_backdrop)
                    binding.mainContent.setBackgroundColor(Color.TRANSPARENT)
                    binding.topBar.setBackgroundResource(R.drawable.bg_gold_topbar)
                    binding.dividerBar.setBackgroundColor(Color.parseColor("#59F5C542"))
                }
                liquidGlass -> {
                    binding.rootContainer.setBackgroundResource(
                        if (isDark) R.drawable.bg_glass_backdrop_dark else R.drawable.bg_glass_backdrop_light
                    )
                    binding.mainContent.setBackgroundColor(Color.TRANSPARENT)
                    binding.topBar.setBackgroundResource(
                        if (isDark) R.drawable.bg_glass_topbar_dark else R.drawable.bg_glass_topbar_light
                    )
                    binding.dividerBar.setBackgroundColor(
                        if (isDark) Color.parseColor("#33FFFFFF") else Color.parseColor("#B3FFFFFF")
                    )
                }
                else -> {
                    val bgPrimary = ContextCompat.getColor(ctx, R.color.bg_primary)
                    val bgTopbar = ContextCompat.getColor(ctx, R.color.bg_topbar)
                    val strokeSubtle = ContextCompat.getColor(ctx, R.color.stroke_subtle)
                    binding.rootContainer.setBackgroundColor(bgPrimary)
                    binding.mainContent.setBackgroundColor(bgPrimary)
                    binding.topBar.setBackgroundColor(bgTopbar)
                    binding.dividerBar.setBackgroundColor(strokeSubtle)
                }
            }
        }

        when {
            goldTheme -> {
                binding.btnShieldDashboard.setBackgroundResource(R.drawable.bg_gold_pill)
                binding.btnShortsQuality.setBackgroundResource(R.drawable.bg_gold_pill)
                binding.btnShortsQuality.setTextColor(GOLD_HIGHLIGHT)
                binding.btnShortsFullscreen.setBackgroundResource(R.drawable.bg_gold_pill)
                binding.btnShortsFullscreen.imageTintList = ColorStateList.valueOf(GOLD_HIGHLIGHT)
                binding.btnDataSaverPill.setBackgroundResource(R.drawable.bg_gold_pill)
                binding.audioOnlyBar.setBackgroundResource(R.drawable.bg_gold_card)
                binding.floatingMusicBubble.setBackgroundResource(R.drawable.bg_music_mini_bubble_gold)
                binding.audioPlayGlowRing.setBackgroundResource(R.drawable.bg_music_glow_circle_gold)
                binding.ivMiniMusicDisc.setBackgroundResource(R.drawable.bg_music_glow_circle_gold)
                binding.ivMiniMusicDisc.imageTintList = ColorStateList.valueOf(GOLD_DARK_TEXT)
                binding.btnAudioPlayPause.imageTintList = ColorStateList.valueOf(GOLD_DARK_TEXT)
                binding.btnMiniPlayPause.imageTintList = ColorStateList.valueOf(GOLD_ACCENT)
                binding.btnMiniNext.imageTintList = ColorStateList.valueOf(GOLD_HIGHLIGHT)
                binding.tvMiniMusicTitle.setTextColor(GOLD_HIGHLIGHT)
                binding.tvZoomPill.setBackgroundResource(R.drawable.bg_gold_pill)
                binding.btnAudioBitrate.setTextColor(GOLD_HIGHLIGHT)
                binding.btnAudioBitrate.strokeColor = ColorStateList.valueOf(GOLD_STROKE)
                binding.btnAudioQueue.setTextColor(GOLD_HIGHLIGHT)
                binding.btnAudioQueue.strokeColor = ColorStateList.valueOf(GOLD_STROKE)
                binding.tvAudioSubtitle.setTextColor(GOLD_ACCENT)
                binding.tvAudioDataUsed.setTextColor(GOLD_HIGHLIGHT)
                binding.seekAudioProgress.progressTintList = ColorStateList.valueOf(GOLD_ACCENT)
                binding.seekAudioProgress.thumbTintList = ColorStateList.valueOf(GOLD_HIGHLIGHT)
                binding.btnDataSaverPill.setTextColor(GOLD_HIGHLIGHT)
                val goldEq = ColorStateList.valueOf(GOLD_ACCENT)
                listOf(binding.eqBar1, binding.eqBar2, binding.eqBar3, binding.eqBar4, binding.eqBar5)
                    .forEach { it.backgroundTintList = goldEq }
            }
            liquidGlass -> {
                binding.btnShieldDashboard.setBackgroundResource(
                    if (isDark) R.drawable.bg_glass_pill_dark else R.drawable.bg_glass_pill_light
                )
                binding.btnShortsQuality.setBackgroundResource(R.drawable.bg_glass_float_pill)
                binding.btnShortsQuality.setTextColor(Color.parseColor("#F4F4F5"))
                binding.btnShortsFullscreen.setBackgroundResource(R.drawable.bg_glass_float_pill)
                binding.btnShortsFullscreen.imageTintList = ColorStateList.valueOf(Color.parseColor("#F4F4F5"))
                binding.btnDataSaverPill.setBackgroundResource(R.drawable.bg_glass_float_pill)
                binding.audioOnlyBar.setBackgroundResource(
                    if (isDark) R.drawable.bg_modern_card_glow_dark else R.drawable.bg_modern_card_glow_light
                )
                binding.floatingMusicBubble.setBackgroundResource(
                    if (isDark) R.drawable.bg_music_mini_bubble_dark else R.drawable.bg_music_mini_bubble_light
                )
                binding.tvZoomPill.setBackgroundResource(R.drawable.bg_glass_float_pill)
                restoreAudioBarAccent(ctx, binding)
            }
            else -> {
                val pillDrawable = ContextCompat.getDrawable(
                    ctx,
                    if (masterEnabled) R.drawable.bg_shield_pill_active else R.drawable.bg_shield_pill_paused
                )
                binding.btnShieldDashboard.background = pillDrawable
                binding.btnShortsQuality.setBackgroundResource(R.drawable.bg_zoom_pill)
                binding.btnShortsQuality.setTextColor(Color.parseColor("#F4F4F5"))
                binding.btnShortsFullscreen.setBackgroundResource(R.drawable.bg_zoom_pill)
                binding.btnShortsFullscreen.imageTintList = ColorStateList.valueOf(Color.parseColor("#F4F4F5"))
                binding.btnDataSaverPill.setBackgroundResource(R.drawable.bg_zoom_pill)
                binding.audioOnlyBar.setBackgroundResource(
                    if (isDark) R.drawable.bg_modern_card_glow_dark else R.drawable.bg_modern_card_glow_light
                )
                binding.floatingMusicBubble.setBackgroundResource(
                    if (isDark) R.drawable.bg_music_mini_bubble_dark else R.drawable.bg_music_mini_bubble_light
                )
                binding.tvZoomPill.setBackgroundResource(R.drawable.bg_zoom_pill)
                restoreAudioBarAccent(ctx, binding)
            }
        }
        binding.goldenStarsOverlay.setStarsActive(
            active = showGoldenStars,
            isLightMode = !isDark && !goldTheme
        )
        binding.dataMetersOverlay.setBackgroundResource(
            when {
                goldTheme -> R.drawable.bg_data_meters_pill_gold
                isDark -> R.drawable.bg_data_meters_pill_dark
                else -> R.drawable.bg_data_meters_pill_light
            }
        )
        binding.dividerDataMeters.setBackgroundColor(
            when {
                goldTheme -> Color.parseColor("#59F5C542")
                isDark -> Color.parseColor("#33FFFFFF")
                else -> Color.parseColor("#240F172A")
            }
        )
        binding.gaugeDataTotal.applyTheme(goldTheme = goldTheme, isDark = isDark)
        binding.gaugeDataSpeed.applyTheme(goldTheme = goldTheme, isDark = isDark)
    }

    private fun restoreAudioBarAccent(ctx: Context, binding: ActivityMainBinding) {
        val activeColor = ContextCompat.getColor(ctx, R.color.shield_active)
        val activeStroke = ContextCompat.getColor(ctx, R.color.shield_active_stroke)
        val primaryText = ContextCompat.getColor(ctx, R.color.text_primary)
        val activeList = ColorStateList.valueOf(activeColor)
        binding.audioPlayGlowRing.setBackgroundResource(R.drawable.bg_music_glow_circle)
        binding.ivMiniMusicDisc.setBackgroundResource(R.drawable.bg_music_glow_circle)
        binding.ivMiniMusicDisc.imageTintList = ColorStateList.valueOf(Color.WHITE)
        binding.btnAudioPlayPause.imageTintList = ColorStateList.valueOf(Color.WHITE)
        binding.btnMiniPlayPause.imageTintList = activeList
        binding.btnMiniNext.imageTintList = ColorStateList.valueOf(primaryText)
        binding.tvMiniMusicTitle.setTextColor(primaryText)
        binding.btnAudioBitrate.setTextColor(activeColor)
        binding.btnAudioBitrate.strokeColor = ColorStateList.valueOf(activeStroke)
        binding.btnAudioQueue.setTextColor(activeColor)
        binding.btnAudioQueue.strokeColor = ColorStateList.valueOf(activeStroke)
        binding.tvAudioSubtitle.setTextColor(activeColor)
        binding.tvAudioDataUsed.setTextColor(activeColor)
        binding.seekAudioProgress.progressTintList = activeList
        binding.seekAudioProgress.thumbTintList = activeList
        binding.btnDataSaverPill.setTextColor(Color.parseColor("#34D399"))
        listOf(binding.eqBar1, binding.eqBar2, binding.eqBar3, binding.eqBar4, binding.eqBar5)
            .forEach { it.backgroundTintList = activeList }
    }

    fun applyToBottomSheet(
        ctx: Context,
        dialog: Dialog?,
        b: BottomSheetDashboardBinding,
        liquidGlass: Boolean,
        isDark: Boolean,
        originalSheetBg: android.graphics.drawable.Drawable? = null,
        goldTheme: Boolean = false,
        goldenStarsEnabled: Boolean = true
    ) {
        val sheetBg = when {
            goldTheme -> R.drawable.bg_gold_sheet
            liquidGlass && isDark -> R.drawable.bg_glass_sheet_dark
            liquidGlass && !isDark -> R.drawable.bg_glass_sheet_light
            else -> 0
        }
        val cardBg = when {
            goldTheme -> R.drawable.bg_gold_card
            liquidGlass && isDark -> R.drawable.bg_glass_card_dark
            liquidGlass && !isDark -> R.drawable.bg_glass_card_light
            else -> R.drawable.bg_card_rounded
        }
        val handleBg = when {
            goldTheme -> R.drawable.bg_gold_handle
            liquidGlass && isDark -> R.drawable.bg_glass_handle_dark
            liquidGlass && !isDark -> R.drawable.bg_glass_handle_light
            else -> R.drawable.bg_sheet_handle
        }

        val sheetContainer = (dialog as? BottomSheetDialog)
            ?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
        when {
            goldTheme -> {
                b.sheetRoot.setBackgroundResource(sheetBg)
                sheetContainer?.setBackgroundColor(Color.TRANSPARENT)
                dialog?.window?.apply {
                    setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                    setDimAmount(0.55f)
                }
            }
            liquidGlass -> {
                b.sheetRoot.setBackgroundResource(sheetBg)
                sheetContainer?.setBackgroundColor(Color.TRANSPARENT)
                dialog?.window?.apply {
                    setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                        attributes = attributes.apply {
                            blurBehindRadius = 32
                        }
                        setDimAmount(if (isDark) 0.32f else 0.18f)
                    } else {
                        setDimAmount(if (isDark) 0.45f else 0.28f)
                    }
                }
            }
            else -> {
                b.sheetRoot.setBackgroundColor(ContextCompat.getColor(ctx, R.color.bg_sheet))
                if (originalSheetBg != null) {
                    sheetContainer?.background = originalSheetBg
                }
                dialog?.window?.apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                        attributes = attributes.apply {
                            blurBehindRadius = 0
                        }
                    }
                    setDimAmount(0.5f)
                }
            }
        }

        val glowHeroCardBg = when {
            goldTheme -> R.drawable.bg_gold_card
            isDark -> R.drawable.bg_modern_card_glow_dark
            else -> R.drawable.bg_modern_card_glow_light
        }
        b.sheetHandle.setBackgroundResource(handleBg)
        b.cardMasterStatus.setBackgroundResource(glowHeroCardBg)
        b.cardWatchHistory.setBackgroundResource(cardBg)
        b.cardDataSaver.setBackgroundResource(cardBg)
        b.cardStatAds.setBackgroundResource(cardBg)
        b.cardStatVideoAds.setBackgroundResource(cardBg)
        b.cardStatSponsors.setBackgroundResource(cardBg)
        b.cardStatTime.setBackgroundResource(cardBg)
        b.cardToggles.setBackgroundResource(glowHeroCardBg)
        b.containerRecentEvents.setBackgroundResource(glowHeroCardBg)

        val subtleStroke = when {
            goldTheme -> Color.parseColor("#4DF5C542")
            liquidGlass -> if (isDark) Color.parseColor("#40FFFFFF") else Color.parseColor("#CCFFFFFF")
            else -> ContextCompat.getColor(ctx, R.color.stroke_subtle)
        }
        val activeColor = if (goldTheme) GOLD_ACCENT else ContextCompat.getColor(ctx, R.color.shield_active)
        val glassBtnBg = when {
            goldTheme -> Color.parseColor("#18F5C542")
            liquidGlass -> if (isDark) Color.parseColor("#24FFFFFF") else Color.parseColor("#88FFFFFF")
            else -> Color.TRANSPARENT
        }
        val activeBtnBg = when {
            goldTheme -> GOLD_BG_TINT
            liquidGlass -> if (isDark) Color.parseColor("#4010B981") else Color.parseColor("#26059669")
            else -> ContextCompat.getColor(ctx, R.color.shield_active_bg)
        }
        val btnStates = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        val toggleFill = ColorStateList(btnStates, intArrayOf(activeBtnBg, glassBtnBg))
        val toggleStroke = ColorStateList(btnStates, intArrayOf(activeColor, subtleStroke))

        val primaryText = ContextCompat.getColor(ctx, R.color.text_primary)
        val secondaryText = ContextCompat.getColor(ctx, R.color.text_secondary)
        val defaultToggleText = ColorStateList(btnStates, intArrayOf(activeColor, secondaryText))

        listOf(
            b.btnThemeLight,
            b.btnThemeDark,
            b.btnThemeGold,
            b.btnBitrateUltra,
            b.btnBitrateStandard,
            b.btnScopeSession,
            b.btnScopeAllTime
        ).forEach { btn ->
            btn.backgroundTintList = toggleFill
            btn.strokeColor = toggleStroke
            btn.setTextColor(
                if (goldTheme) {
                    ColorStateList(btnStates, intArrayOf(GOLD_HIGHLIGHT, Color.parseColor("#E7D6A0")))
                } else {
                    defaultToggleText
                }
            )
        }

        listOf(
            b.btnSelectVideoQuality,
            b.btnSelectShortsQuality,
            b.btnSelectPlaybackSpeed,
            b.btnActionReload,
            b.btnActionClearCache
        ).forEach { btn ->
            styleOutlinedButton(btn, glassBtnBg, subtleStroke)
            btn.setTextColor(if (goldTheme) GOLD_HIGHLIGHT else primaryText)
        }
        b.btnActionResetStats.backgroundTintList = ColorStateList.valueOf(glassBtnBg)
        b.btnActionResetStats.strokeColor = ColorStateList.valueOf(
            if (liquidGlass) Color.parseColor("#66FF4E45") else Color.parseColor("#4DFF4E45")
        )
        b.btnOpenWatchHistory.backgroundTintList = ColorStateList.valueOf(activeBtnBg)
        b.btnOpenWatchHistory.strokeColor = ColorStateList.valueOf(activeColor)
        b.btnOpenWatchHistory.setTextColor(activeColor)
        b.btnCheckUpdates.backgroundTintList = ColorStateList.valueOf(activeBtnBg)
        b.btnCheckUpdates.strokeColor = ColorStateList.valueOf(activeColor)
        b.btnCheckUpdates.setTextColor(activeColor)

        if (goldTheme) {
            val goldList = ColorStateList.valueOf(GOLD_ACCENT)
            b.sliderVolumeBoost.thumbTintList = ColorStateList.valueOf(GOLD_HIGHLIGHT)
            b.sliderVolumeBoost.trackActiveTintList = goldList
            b.tvStatAdsBlocked.setTextColor(GOLD_ACCENT)
            b.ivMasterShield.imageTintList = goldList
            b.shieldCircle.setBackgroundResource(R.drawable.bg_gold_pill)
            b.tvWatermark.setTextColor(Color.parseColor("#99FFE58F"))
        } else {
            val accentList = ColorStateList.valueOf(activeColor)
            b.sliderVolumeBoost.thumbTintList = accentList
            b.sliderVolumeBoost.trackActiveTintList = accentList
            b.tvStatAdsBlocked.setTextColor(activeColor)
            b.tvWatermark.setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
        }
        attachStarsToDialog(dialog, liquidGlass && goldenStarsEnabled, isDark, goldTheme)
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
        overlay?.setStarsActive(active = active, isLightMode = !isDark && !goldTheme)
    }

    private fun styleOutlinedButton(btn: MaterialButton, bgColor: Int, strokeColor: Int) {
        btn.backgroundTintList = ColorStateList.valueOf(bgColor)
        btn.strokeColor = ColorStateList.valueOf(strokeColor)
    }
}
