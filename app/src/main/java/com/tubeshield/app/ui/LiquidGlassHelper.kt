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

    fun applyToMainChrome(
        ctx: Context,
        binding: ActivityMainBinding,
        liquidGlass: Boolean,
        isDark: Boolean,
        masterEnabled: Boolean,
        inFullscreen: Boolean
    ) {
        if (!inFullscreen) {
            if (liquidGlass) {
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
            } else {
                val bgPrimary = ContextCompat.getColor(ctx, R.color.bg_primary)
                val bgTopbar = ContextCompat.getColor(ctx, R.color.bg_topbar)
                val strokeSubtle = ContextCompat.getColor(ctx, R.color.stroke_subtle)
                binding.rootContainer.setBackgroundColor(bgPrimary)
                binding.mainContent.setBackgroundColor(bgPrimary)
                binding.topBar.setBackgroundColor(bgTopbar)
                binding.dividerBar.setBackgroundColor(strokeSubtle)
            }
        }

        if (liquidGlass) {
            binding.btnShieldDashboard.setBackgroundResource(
                if (isDark) R.drawable.bg_glass_pill_dark else R.drawable.bg_glass_pill_light
            )
            binding.btnShortsQuality.setBackgroundResource(R.drawable.bg_glass_float_pill)
            binding.btnDataSaverPill.setBackgroundResource(R.drawable.bg_glass_float_pill)
            binding.audioOnlyBar.setBackgroundResource(
                if (isDark) R.drawable.bg_glass_card_dark else R.drawable.bg_glass_card_light
            )
            binding.tvZoomPill.setBackgroundResource(R.drawable.bg_glass_float_pill)
        } else {
            val pillDrawable = ContextCompat.getDrawable(
                ctx,
                if (masterEnabled) R.drawable.bg_shield_pill_active else R.drawable.bg_shield_pill_paused
            )
            binding.btnShieldDashboard.background = pillDrawable
            binding.btnShortsQuality.setBackgroundResource(R.drawable.bg_zoom_pill)
            binding.btnDataSaverPill.setBackgroundResource(R.drawable.bg_zoom_pill)
            binding.audioOnlyBar.setBackgroundResource(R.drawable.bg_card_rounded)
            binding.tvZoomPill.setBackgroundResource(R.drawable.bg_zoom_pill)
        }
    }

    fun applyToBottomSheet(
        ctx: Context,
        dialog: Dialog?,
        b: BottomSheetDashboardBinding,
        liquidGlass: Boolean,
        isDark: Boolean,
        originalSheetBg: android.graphics.drawable.Drawable? = null
    ) {
        val sheetBg = when {
            liquidGlass && isDark -> R.drawable.bg_glass_sheet_dark
            liquidGlass && !isDark -> R.drawable.bg_glass_sheet_light
            else -> 0
        }
        val cardBg = when {
            liquidGlass && isDark -> R.drawable.bg_glass_card_dark
            liquidGlass && !isDark -> R.drawable.bg_glass_card_light
            else -> R.drawable.bg_card_rounded
        }
        val handleBg = when {
            liquidGlass && isDark -> R.drawable.bg_glass_handle_dark
            liquidGlass && !isDark -> R.drawable.bg_glass_handle_light
            else -> R.drawable.bg_sheet_handle
        }

        // Remove the opaque Material sheet surface background so our rounded glass drawable shows cleanly.
        val sheetContainer = (dialog as? BottomSheetDialog)
            ?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
        if (liquidGlass) {
            b.sheetRoot.setBackgroundResource(sheetBg)
            sheetContainer?.setBackgroundColor(Color.TRANSPARENT)
            dialog?.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    attributes = attributes.apply {
                        blurBehindRadius = 42
                    }
                    setDimAmount(if (isDark) 0.32f else 0.18f)
                } else {
                    setDimAmount(if (isDark) 0.45f else 0.28f)
                }
            }
        } else {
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

        b.sheetHandle.setBackgroundResource(handleBg)
        b.cardMasterStatus.setBackgroundResource(cardBg)
        b.cardWatchHistory.setBackgroundResource(cardBg)
        b.cardDataSaver.setBackgroundResource(cardBg)
        b.cardStatAds.setBackgroundResource(cardBg)
        b.cardStatVideoAds.setBackgroundResource(cardBg)
        b.cardStatSponsors.setBackgroundResource(cardBg)
        b.cardStatTime.setBackgroundResource(cardBg)
        b.cardToggles.setBackgroundResource(cardBg)
        b.containerRecentEvents.setBackgroundResource(cardBg)

        // Subtle glass stroke & translucent fill for action buttons / segmented toggles
        val subtleStroke = if (liquidGlass) {
            if (isDark) Color.parseColor("#40FFFFFF") else Color.parseColor("#CCFFFFFF")
        } else {
            ContextCompat.getColor(ctx, R.color.stroke_subtle)
        }
        val activeColor = ContextCompat.getColor(ctx, R.color.shield_active)
        val glassBtnBg = if (liquidGlass) {
            if (isDark) Color.parseColor("#24FFFFFF") else Color.parseColor("#88FFFFFF")
        } else {
            Color.TRANSPARENT
        }
        val activeBtnBg = if (liquidGlass) {
            if (isDark) Color.parseColor("#4010B981") else Color.parseColor("#26059669")
        } else {
            ContextCompat.getColor(ctx, R.color.shield_active_bg)
        }
        val btnStates = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        val toggleFill = ColorStateList(btnStates, intArrayOf(activeBtnBg, glassBtnBg))
        val toggleStroke = ColorStateList(btnStates, intArrayOf(activeColor, subtleStroke))

        listOf(
            b.btnThemeLight,
            b.btnThemeDark,
            b.btnBitrateUltra,
            b.btnBitrateStandard,
            b.btnScopeSession,
            b.btnScopeAllTime
        ).forEach { btn ->
            btn.backgroundTintList = toggleFill
            btn.strokeColor = toggleStroke
        }

        listOf(
            b.btnSelectVideoQuality,
            b.btnSelectShortsQuality,
            b.btnSelectPlaybackSpeed,
            b.btnActionReload,
            b.btnActionClearCache
        ).forEach { btn ->
            styleOutlinedButton(btn, glassBtnBg, subtleStroke)
        }
        b.btnActionResetStats.backgroundTintList = ColorStateList.valueOf(glassBtnBg)
        b.btnActionResetStats.strokeColor = ColorStateList.valueOf(
            if (liquidGlass) Color.parseColor("#66FF4E45") else Color.parseColor("#4DFF4E45")
        )
        b.btnOpenWatchHistory.backgroundTintList = ColorStateList.valueOf(activeBtnBg)
        b.btnOpenWatchHistory.strokeColor = ColorStateList.valueOf(activeColor)
        b.btnCheckUpdates.backgroundTintList = ColorStateList.valueOf(activeBtnBg)
        b.btnCheckUpdates.strokeColor = ColorStateList.valueOf(activeColor)
    }

    private fun styleOutlinedButton(btn: MaterialButton, bgColor: Int, strokeColor: Int) {
        btn.backgroundTintList = ColorStateList.valueOf(bgColor)
        btn.strokeColor = ColorStateList.valueOf(strokeColor)
    }
}
