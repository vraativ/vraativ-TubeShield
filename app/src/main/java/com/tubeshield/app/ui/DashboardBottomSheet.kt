package com.tubeshield.app.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tubeshield.app.R
import com.tubeshield.app.data.AppSettings
import com.tubeshield.app.data.BlockedEvent
import com.tubeshield.app.data.PrefsManager
import com.tubeshield.app.databinding.BottomSheetDashboardBinding
import com.tubeshield.app.player.ShortsQualityHelper
import com.tubeshield.app.player.VolumeBoosterHelper
import com.tubeshield.app.util.Formatters

class DashboardBottomSheet : BottomSheetDialogFragment() {

    interface Callback {
        fun onSettingsUpdated(settings: AppSettings)
        fun onStatsReset()
        fun onReloadRequested()
        fun onClearCacheRequested()
        fun onVideoQualitySelected(qualityId: String)
        fun onShortsQualitySelected(qualityId: String)
        fun onPlaybackSpeedSelected(speed: Float)
        fun onVolumeBoostChanged(percent: Int, showToast: Boolean)
        fun onCheckUpdatesRequested()
        fun onWatchHistoryRequested()
        fun getWatchHistoryCount(): Int
        fun onCopyDiagnosticsRequested()
    }

    private var _binding: BottomSheetDashboardBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefsManager: PrefsManager
    private var callback: Callback? = null
    private var showAllTime = false
    private var lastRolledScope: Boolean? = null
    private var updatingUi = false
    private var selectedVideoQuality = "auto"
    private var selectedShortsQuality = "auto"
    private var selectedSpeed = 1.0f
    private var selectedVolumeBoost = 100
    private var originalSheetBg: Drawable? = null

    fun attach(prefsManager: PrefsManager, callback: Callback) {
        this.prefsManager = prefsManager
        this.callback = callback
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetDashboardBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Fallback if recreated after configuration change
        if (!::prefsManager.isInitialized) {
            prefsManager = PrefsManager(requireContext())
        }
        if (callback == null && activity is Callback) {
            callback = activity as Callback
        }

        (dialog as? BottomSheetDialog)?.behavior?.apply {
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }

        buildCategoryChips()
        setupListeners()
        refreshContent()

        val settings = prefsManager.getSettings()
        MotionHelper.animateSheetEntrance(
            listOf(
                binding.cardMasterStatus,
                binding.cardWatchHistory,
                binding.cardDataSaver,
                binding.rowVideoQuality,
                binding.rowShortsQuality,
                binding.rowPlaybackSpeed,
                binding.rowVolumeBoost,
                binding.toggleStatsScope,
                binding.cardStatAds,
                binding.cardStatVideoAds,
                binding.cardStatSponsors,
                binding.cardStatTime,
                binding.cardToggles,
                binding.chipGroupCategories,
                binding.containerRecentEvents,
                binding.btnActionReload,
                binding.btnActionClearCache,
                binding.btnActionResetStats,
                binding.btnCheckUpdates,
                binding.tvWatermark
            ),
            settings.animationsEnabled
        )
        if (settings.masterEnabled && settings.animationsEnabled) {
            MotionHelper.startGlowPulse(binding.shieldCircle, true)
            MotionHelper.startLogoFloatMotion(binding.ivMasterShield, true)
        }
    }

    override fun onStart() {
        super.onStart()
        val sheetContainer = (dialog as? BottomSheetDialog)
            ?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
        if (originalSheetBg == null && sheetContainer?.background != null) {
            originalSheetBg = sheetContainer.background
        }
        val b = _binding ?: return
        val settings = prefsManager.getSettings()
        LiquidGlassHelper.applyToBottomSheet(
            requireContext(),
            dialog,
            b,
            settings.liquidGlassEnabled,
            settings.darkModeEnabled,
            originalSheetBg,
            goldTheme = settings.goldenThemeEnabled,
            goldenStarsEnabled = settings.goldenStarsEnabled
        )
    }

    override fun onDestroyView() {
        _binding?.let {
            MotionHelper.stopGlowPulse(it.shieldCircle)
            MotionHelper.stopLogoFloatMotion(it.ivMasterShield)
        }
        super.onDestroyView()
        _binding = null
    }

    fun refreshContent() {
        val b = _binding ?: return
        val settings = prefsManager.getSettings()
        updatingUi = true

        // Apply Liquid Glass, Gold Premium, or Classic look live
        val sheetContainer = (dialog as? BottomSheetDialog)
            ?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
        if (originalSheetBg == null && sheetContainer?.background != null) {
            originalSheetBg = sheetContainer.background
        }
        LiquidGlassHelper.applyToBottomSheet(
            requireContext(),
            dialog,
            b,
            settings.liquidGlassEnabled,
            settings.darkModeEnabled,
            originalSheetBg,
            goldTheme = settings.goldenThemeEnabled,
            goldenStarsEnabled = settings.goldenStarsEnabled
        )
        styleCategoryChips(settings.liquidGlassEnabled, settings.darkModeEnabled, settings.goldenThemeEnabled)

        // Master status header
        val activeColor = if (settings.goldenThemeEnabled) {
            LiquidGlassHelper.GOLD_ACCENT
        } else {
            ContextCompat.getColor(
                requireContext(),
                if (settings.masterEnabled) R.color.shield_active else R.color.shield_paused
            )
        }
        b.switchMaster.isChecked = settings.masterEnabled
        b.shieldCircle.setBackgroundResource(
            when {
                settings.goldenThemeEnabled -> R.drawable.bg_gold_pill
                settings.masterEnabled -> R.drawable.bg_shield_pill_active
                else -> R.drawable.bg_shield_pill_paused
            }
        )
        b.ivMasterShield.imageTintList = ColorStateList.valueOf(activeColor)
        b.tvMasterStatusTitle.setText(
            if (settings.masterEnabled) R.string.protection_active else R.string.protection_paused
        )
        b.tvMasterStatusDesc.setText(
            if (settings.masterEnabled) R.string.protection_active_desc else R.string.protection_paused_desc
        )

        val historyCount = callback?.getWatchHistoryCount() ?: 0
        b.tvWatchHistorySummary.text = if (historyCount <= 0) {
            getString(R.string.watch_history_card_desc)
        } else {
            val word = if (historyCount == 1) "video" else "videos"
            "${getString(R.string.watch_history_card_count, historyCount, word)} · Kept until cleared"
        }

        // Audio-Only Full Data Saver
        b.switchAudioOnly.isChecked = settings.audioOnlyMode
        b.switchBlockImages.isChecked = settings.dataSaverBlockImages
        b.containerDataSaverOptions.visibility = if (settings.audioOnlyMode) View.VISIBLE else View.GONE
        val isStd = settings.dataSaverBitrate == com.tubeshield.app.player.DataSaverHelper.BITRATE_STANDARD
        b.toggleDataSaverBitrate.check(if (isStd) R.id.btnBitrateStandard else R.id.btnBitrateUltra)
        val savedBytes = prefsManager.getDataBytesSaved()
        b.tvDataSaverSummary.text = if (savedBytes > 0L) {
            getString(
                R.string.data_saver_saved_summary,
                com.tubeshield.app.player.DataSaverHelper.formatDataSaved(savedBytes)
            )
        } else {
            getString(R.string.data_saver_desc)
        }

        // Appearance, Quality & Speed
        b.toggleThemeMode.check(
            when {
                settings.goldenThemeEnabled -> R.id.btnThemeGold
                settings.darkModeEnabled -> R.id.btnThemeDark
                else -> R.id.btnThemeLight
            }
        )
        b.switchLiquidGlass.isChecked = settings.liquidGlassEnabled
        b.switchGoldenStars.isChecked = settings.goldenStarsEnabled
        b.rowGoldenStars.alpha = if (settings.liquidGlassEnabled) 1f else 0.55f
        b.switchDataMeters.isChecked = settings.showDataMetersEnabled
        selectedVideoQuality = ShortsQualityHelper.normalizeId(settings.preferredVideoQuality)
        b.btnSelectVideoQuality.text = "${ShortsQualityHelper.shortBadgeLabel(selectedVideoQuality)} ▾"
        selectedShortsQuality = ShortsQualityHelper.normalizeId(settings.preferredShortsQuality)
        b.btnSelectShortsQuality.text = "${ShortsQualityHelper.shortBadgeLabel(selectedShortsQuality)} ▾"
        selectedSpeed = ShortsQualityHelper.normalizeSpeed(settings.defaultPlaybackSpeed)
        b.btnSelectPlaybackSpeed.text = "${ShortsQualityHelper.formatSpeedLabel(selectedSpeed)} ▾"
        selectedVolumeBoost = VolumeBoosterHelper.normalizePercent(settings.volumeBoostPercent)
        if (b.sliderVolumeBoost.value.toInt() != selectedVolumeBoost) {
            b.sliderVolumeBoost.value = selectedVolumeBoost.toFloat()
        }
        b.tvVolumeBoostValue.text = VolumeBoosterHelper.formatBadgeLabel(selectedVolumeBoost)
        b.tvVolumeBoostValue.setTextColor(
            ContextCompat.getColor(
                requireContext(),
                if (selectedVolumeBoost > VolumeBoosterHelper.MIN_PERCENT) R.color.shield_active else R.color.text_muted
            )
        )

        // Feature toggles
        b.switchRequestsBanners.isChecked = settings.blockAdRequestsAndBanners
        b.switchAutoSkipAds.isChecked = settings.autoSkipVideoAds
        b.switchDeepJson.isChecked = settings.deepJsonAdStripping
        b.switchSponsorBlock.isChecked = settings.sponsorBlockEnabled
        b.switchBackgroundAudio.isChecked = settings.backgroundAudioEnabled
        b.switchHideShorts.isChecked = settings.hideShorts
        b.switchLockShortsFullscreen.isChecked = settings.lockShortsFullscreen
        b.switchLoopVideo.isChecked = settings.loopVideoEnabled
        b.switchAnimations.isChecked = settings.animationsEnabled
        b.switchHaptics.isChecked = settings.hapticsEnabled

        val masterOn = settings.masterEnabled
        b.switchRequestsBanners.isEnabled = masterOn
        b.switchAutoSkipAds.isEnabled = masterOn
        b.switchDeepJson.isEnabled = masterOn
        b.switchSponsorBlock.isEnabled = masterOn
        b.switchBackgroundAudio.isEnabled = true
        b.switchHideShorts.isEnabled = true
        b.switchLockShortsFullscreen.isEnabled = true
        b.switchLoopVideo.isEnabled = true
        b.switchAnimations.isEnabled = true
        b.switchHaptics.isEnabled = true

        // SponsorBlock chips enabled state + checked state
        val catsEnabled = masterOn && settings.sponsorBlockEnabled
        b.tvCategoriesLabel.alpha = if (catsEnabled) 1f else 0.45f
        for (i in 0 until b.chipGroupCategories.childCount) {
            val chip = b.chipGroupCategories.getChildAt(i) as? Chip ?: continue
            val key = chip.tag as? String ?: continue
            chip.isChecked = key in settings.sponsorCategories
            chip.isEnabled = catsEnabled
        }

        // Stats
        val stats = if (showAllTime) prefsManager.getAllTimeStats() else prefsManager.getSessionStats()
        val shouldRoll = settings.animationsEnabled && lastRolledScope != showAllTime
        if (shouldRoll) {
            lastRolledScope = showAllTime
            MotionHelper.animateCounterRoll(b.tvStatAdsBlocked, stats.totalAdsBlocked, Formatters::formatCount, true)
            MotionHelper.animateCounterRoll(b.tvStatVideoAds, stats.videoAdsSkipped, Formatters::formatCount, true)
            MotionHelper.animateCounterRoll(b.tvStatSponsors, stats.sponsorsSkipped, Formatters::formatCount, true)
            MotionHelper.animateCounterRoll(b.tvStatTimeSaved, stats.secondsSaved.toLong(), { Formatters.formatDuration(it.toDouble()) }, true)
        } else {
            b.tvStatAdsBlocked.text = Formatters.formatCount(stats.totalAdsBlocked)
            b.tvStatVideoAds.text = Formatters.formatCount(stats.videoAdsSkipped)
            b.tvStatSponsors.text = Formatters.formatCount(stats.sponsorsSkipped)
            b.tvStatTimeSaved.text = Formatters.formatDuration(stats.secondsSaved)
        }

        // Recent activity (latest 8 entries)
        renderRecentEvents(prefsManager.getRecentEvents().take(8))

        val shouldGlow = settings.masterEnabled && settings.animationsEnabled
        val isGlowing = b.shieldCircle.tag != null
        if (shouldGlow && !isGlowing) {
            MotionHelper.startGlowPulse(b.shieldCircle, true)
            MotionHelper.startLogoFloatMotion(b.ivMasterShield, true)
        } else if (!shouldGlow && isGlowing) {
            MotionHelper.stopGlowPulse(b.shieldCircle)
            MotionHelper.stopLogoFloatMotion(b.ivMasterShield)
        }

        updatingUi = false
    }

    private fun buildCategoryChips() {
        val group = binding.chipGroupCategories
        group.removeAllViews()
        val ctx = requireContext()

        for ((key, label) in AppSettings.ALL_SPONSOR_CATEGORIES) {
            val chip = Chip(ctx).apply {
                text = label
                tag = key
                isCheckable = true
                isCheckedIconVisible = false
                chipStrokeWidth = resources.displayMetrics.density * 1f
                textSize = 12f
                setOnCheckedChangeListener { v, _ ->
                    if (!updatingUi) {
                        val s = prefsManager.getSettings()
                        MotionHelper.tickHaptic(v, s.hapticsEnabled)
                        MotionHelper.animateChipPop(v, s.animationsEnabled)
                        persistCurrentSettings()
                    }
                }
            }
            group.addView(chip)
        }
        val settings = prefsManager.getSettings()
        styleCategoryChips(settings.liquidGlassEnabled, settings.darkModeEnabled, settings.goldenThemeEnabled)
    }

    private fun styleCategoryChips(liquidGlass: Boolean, isDark: Boolean, goldTheme: Boolean = false) {
        val ctx = requireContext()
        val activeBg = when {
            goldTheme -> LiquidGlassHelper.GOLD_BG_TINT
            liquidGlass -> if (isDark) Color.parseColor("#4710B981") else Color.parseColor("#2B059669")
            else -> ContextCompat.getColor(ctx, R.color.shield_active_bg)
        }
        val inactiveBg = when {
            goldTheme -> Color.parseColor("#18F5C542")
            liquidGlass -> if (isDark) Color.parseColor("#24FFFFFF") else Color.parseColor("#88FFFFFF")
            else -> ContextCompat.getColor(ctx, R.color.bg_card)
        }
        val activeStroke = if (goldTheme) LiquidGlassHelper.GOLD_ACCENT else ContextCompat.getColor(ctx, R.color.shield_active)
        val inactiveStroke = when {
            goldTheme -> Color.parseColor("#4DF5C542")
            liquidGlass -> if (isDark) Color.parseColor("#3DFFFFFF") else Color.parseColor("#CCFFFFFF")
            else -> ContextCompat.getColor(ctx, R.color.stroke_subtle)
        }
        val textPrimary = ContextCompat.getColor(ctx, R.color.text_primary)
        val textSecondary = ContextCompat.getColor(ctx, R.color.text_secondary)

        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        val bgList = ColorStateList(states, intArrayOf(activeBg, inactiveBg))
        val strokeList = ColorStateList(states, intArrayOf(activeStroke, inactiveStroke))
        val textList = ColorStateList(states, intArrayOf(textPrimary, textSecondary))

        for (i in 0 until binding.chipGroupCategories.childCount) {
            val chip = binding.chipGroupCategories.getChildAt(i) as? Chip ?: continue
            chip.chipBackgroundColor = bgList
            chip.chipStrokeColor = strokeList
            chip.setTextColor(textList)
        }
    }

    private fun setupListeners() {
        val b = binding

        val hapticTick = { v: View ->
            MotionHelper.tickHaptic(v, prefsManager.getSettings().hapticsEnabled)
        }

        val animEnabled = { prefsManager.getSettings().animationsEnabled }
        val hapticsEnabled = { prefsManager.getSettings().hapticsEnabled }
        listOf(
            b.btnOpenWatchHistory,
            b.btnActionReload,
            b.btnActionClearCache,
            b.btnActionResetStats,
            b.btnCheckUpdates,
            b.btnSelectVideoQuality,
            b.btnSelectShortsQuality,
            b.btnSelectPlaybackSpeed
        ).forEach { v ->
            MotionHelper.attachPressSpring(v, animEnabled, hapticsEnabled, pressedScale = 0.94f)
        }
        MotionHelper.attachPressSpring(b.cardWatchHistory, animEnabled, hapticsEnabled, pressedScale = 0.985f)

        val openHistory = { v: View ->
            hapticTick(v)
            callback?.onWatchHistoryRequested()
            dismiss()
        }
        b.cardWatchHistory.setOnClickListener(openHistory)
        b.btnOpenWatchHistory.setOnClickListener(openHistory)

        b.switchAudioOnly.setOnCheckedChangeListener { v, _ ->
            if (!updatingUi) {
                hapticTick(v)
                persistCurrentSettings()
            }
        }
        b.switchBlockImages.setOnCheckedChangeListener { v, _ ->
            if (!updatingUi) {
                hapticTick(v)
                persistCurrentSettings()
            }
        }
        b.toggleDataSaverBitrate.addOnButtonCheckedListener { view, _, isChecked ->
            if (isChecked && !updatingUi) {
                hapticTick(view)
                persistCurrentSettings()
            }
        }

        b.toggleThemeMode.addOnButtonCheckedListener { view, _, isChecked ->
            if (isChecked && !updatingUi) {
                hapticTick(view)
                persistCurrentSettings()
            }
        }

        b.switchLiquidGlass.setOnCheckedChangeListener { v, isChecked ->
            if (!updatingUi) {
                hapticTick(v)
                b.rowGoldenStars.alpha = if (isChecked) 1f else 0.55f
                persistCurrentSettings()
            }
        }

        b.switchGoldenStars.setOnCheckedChangeListener { v, _ ->
            if (!updatingUi) {
                hapticTick(v)
                persistCurrentSettings()
            }
        }

        b.switchDataMeters.setOnCheckedChangeListener { v, _ ->
            if (!updatingUi) {
                hapticTick(v)
                persistCurrentSettings()
            }
        }

        b.btnSelectVideoQuality.setOnClickListener { v ->
            hapticTick(v)
            val options = ShortsQualityHelper.VIDEO_PRESET_OPTIONS
            val currentIdx = options.indexOfFirst { it.id == selectedVideoQuality }.coerceAtLeast(0)
            val labels = options.map { it.label }.toTypedArray()
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.video_quality_title)
                .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                    val chosen = options[which]
                    selectedVideoQuality = chosen.id
                    persistCurrentSettings()
                    callback?.onVideoQualitySelected(chosen.id)
                    dialog.dismiss()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }

        b.btnSelectShortsQuality.setOnClickListener { v ->
            hapticTick(v)
            val options = ShortsQualityHelper.PRESET_OPTIONS
            val currentIdx = options.indexOfFirst { it.id == selectedShortsQuality }.coerceAtLeast(0)
            val labels = options.map { it.label }.toTypedArray()
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.shorts_quality_title)
                .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                    val chosen = options[which]
                    selectedShortsQuality = chosen.id
                    persistCurrentSettings()
                    callback?.onShortsQualitySelected(chosen.id)
                    dialog.dismiss()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }

        b.btnSelectPlaybackSpeed.setOnClickListener { v ->
            hapticTick(v)
            val speeds = ShortsQualityHelper.SPEED_PRESETS
            val currentIdx = speeds.indexOfFirst { it == selectedSpeed }.coerceAtLeast(2)
            val labels = speeds.map { ShortsQualityHelper.formatSpeedLabel(it) }.toTypedArray()
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.playback_speed_title)
                .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                    selectedSpeed = speeds[which]
                    persistCurrentSettings()
                    callback?.onPlaybackSpeedSelected(selectedSpeed)
                    dialog.dismiss()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }

        b.sliderVolumeBoost.addOnChangeListener { _, value, fromUser ->
            if (!updatingUi && fromUser) {
                val pct = VolumeBoosterHelper.normalizePercent(value.toInt())
                selectedVolumeBoost = pct
                b.tvVolumeBoostValue.text = VolumeBoosterHelper.formatBadgeLabel(pct)
                b.tvVolumeBoostValue.setTextColor(
                    ContextCompat.getColor(
                        requireContext(),
                        if (pct > VolumeBoosterHelper.MIN_PERCENT) R.color.shield_active else R.color.text_muted
                    )
                )
                // Live audio boost preview while dragging the slider!
                callback?.onVolumeBoostChanged(pct, showToast = false)
            }
        }
        b.sliderVolumeBoost.addOnSliderTouchListener(object : com.google.android.material.slider.Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: com.google.android.material.slider.Slider) {}
            override fun onStopTrackingTouch(slider: com.google.android.material.slider.Slider) {
                val pct = VolumeBoosterHelper.normalizePercent(slider.value.toInt())
                selectedVolumeBoost = pct
                hapticTick(slider)
                persistCurrentSettings()
                callback?.onVolumeBoostChanged(pct, showToast = true)
            }
        })

        b.toggleStatsScope.addOnButtonCheckedListener { view, checkedId, isChecked ->
            if (isChecked) {
                showAllTime = (checkedId == R.id.btnScopeAllTime)
                hapticTick(view)
                refreshContent()
                MotionHelper.pulseStatViews(
                    listOf(b.tvStatAdsBlocked, b.tvStatVideoAds, b.tvStatSponsors, b.tvStatTimeSaved),
                    prefsManager.getSettings().animationsEnabled
                )
            }
        }

        listOf(
            b.switchMaster,
            b.switchRequestsBanners,
            b.switchAutoSkipAds,
            b.switchDeepJson,
            b.switchSponsorBlock,
            b.switchBackgroundAudio,
            b.switchHideShorts,
            b.switchLockShortsFullscreen,
            b.switchLoopVideo,
            b.switchAnimations,
            b.switchHaptics
        ).forEach { sw ->
            sw.setOnCheckedChangeListener { v, _ ->
                if (!updatingUi) {
                    hapticTick(v)
                    persistCurrentSettings()
                }
            }
        }

        b.btnActionReload.setOnClickListener { v ->
            hapticTick(v)
            callback?.onReloadRequested()
            dismiss()
        }

        b.btnActionClearCache.setOnClickListener { v ->
            hapticTick(v)
            callback?.onClearCacheRequested()
            dismiss()
        }

        b.btnActionResetStats.setOnClickListener { v ->
            hapticTick(v)
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.reset_confirm_title)
                .setMessage(R.string.reset_confirm_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.reset_confirm_action) { _, _ ->
                    prefsManager.resetStats()
                    callback?.onStatsReset()
                    refreshContent()
                }
                .show()
        }

        val currentVersion = com.tubeshield.app.update.AppUpdater.getCurrentVersionName(requireContext())
        b.tvAppVersion.text = getString(R.string.version_label, currentVersion)
        b.tvAppVersion.setOnClickListener { v ->
            hapticTick(v)
            callback?.onCopyDiagnosticsRequested()
        }
        b.btnCheckUpdates.setOnClickListener { v ->
            hapticTick(v)
            callback?.onCheckUpdatesRequested()
            dismiss()
        }
    }

    private fun persistCurrentSettings() {
        val b = _binding ?: return
        val selectedCategories = mutableSetOf<String>()
        for (i in 0 until b.chipGroupCategories.childCount) {
            val chip = b.chipGroupCategories.getChildAt(i) as? Chip ?: continue
            val key = chip.tag as? String ?: continue
            if (chip.isChecked) selectedCategories.add(key)
        }

        val updated = AppSettings(
            masterEnabled = b.switchMaster.isChecked,
            blockAdRequestsAndBanners = b.switchRequestsBanners.isChecked,
            autoSkipVideoAds = b.switchAutoSkipAds.isChecked,
            deepJsonAdStripping = b.switchDeepJson.isChecked,
            sponsorBlockEnabled = b.switchSponsorBlock.isChecked,
            backgroundAudioEnabled = b.switchBackgroundAudio.isChecked,
            hideShorts = b.switchHideShorts.isChecked,
            lockShortsFullscreen = b.switchLockShortsFullscreen.isChecked,
            darkModeEnabled = b.toggleThemeMode.checkedButtonId != R.id.btnThemeLight,
            goldenThemeEnabled = b.toggleThemeMode.checkedButtonId == R.id.btnThemeGold,
            liquidGlassEnabled = b.switchLiquidGlass.isChecked,
            goldenStarsEnabled = b.switchGoldenStars.isChecked,
            showDataMetersEnabled = b.switchDataMeters.isChecked,
            preferredVideoQuality = selectedVideoQuality,
            preferredShortsQuality = selectedShortsQuality,
            defaultPlaybackSpeed = selectedSpeed,
            volumeBoostPercent = selectedVolumeBoost,
            audioOnlyMode = b.switchAudioOnly.isChecked,
            dataSaverBitrate = if (b.toggleDataSaverBitrate.checkedButtonId == R.id.btnBitrateStandard) {
                com.tubeshield.app.player.DataSaverHelper.BITRATE_STANDARD
            } else {
                com.tubeshield.app.player.DataSaverHelper.BITRATE_ULTRA
            },
            dataSaverBlockImages = b.switchBlockImages.isChecked,
            loopVideoEnabled = b.switchLoopVideo.isChecked,
            hapticsEnabled = b.switchHaptics.isChecked,
            animationsEnabled = b.switchAnimations.isChecked,
            sponsorCategories = selectedCategories
        )
        prefsManager.saveSettings(updated)
        callback?.onSettingsUpdated(updated)
        refreshContent()
    }

    private fun renderRecentEvents(events: List<BlockedEvent>) {
        val container = binding.containerRecentEvents
        container.removeAllViews()

        if (events.isEmpty()) {
            val emptyTv = TextView(requireContext()).apply {
                setText(R.string.no_activity_yet)
                setTextColor(ContextCompat.getColor(context, R.color.text_muted))
                textSize = 12f
            }
            container.addView(emptyTv)
            return
        }

        val density = resources.displayMetrics.density
        val goldTheme = prefsManager.getSettings().goldenThemeEnabled
        events.forEachIndexed { index, event ->
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (index > 0) topMargin = (8 * density).toInt()
                }
            }

            val badgeColor = when {
                goldTheme && event.type != "video_ad" -> LiquidGlassHelper.GOLD_HIGHLIGHT
                event.type == "video_ad" -> ContextCompat.getColor(requireContext(), R.color.accent_red)
                event.type == "sponsor" -> ContextCompat.getColor(requireContext(), R.color.accent_blue)
                event.type == "banner" -> ContextCompat.getColor(requireContext(), R.color.accent_amber)
                else -> ContextCompat.getColor(requireContext(), R.color.shield_active)
            }
            val badgeBg = when {
                goldTheme && event.type != "video_ad" -> R.drawable.bg_event_tag_gold
                event.type == "video_ad" -> R.drawable.bg_event_tag_red
                event.type == "sponsor" -> R.drawable.bg_event_tag_blue
                event.type == "banner" -> R.drawable.bg_event_tag_amber
                else -> R.drawable.bg_event_tag_emerald
            }
            val badgeText = when (event.type) {
                "video_ad" -> "VIDEO AD"
                "sponsor" -> "SPONSOR"
                "banner" -> "BANNER"
                else -> "BLOCKED"
            }

            val tagView = TextView(requireContext()).apply {
                text = badgeText
                textSize = 9f
                gravity = android.view.Gravity.CENTER
                setTextColor(badgeColor)
                setBackgroundResource(badgeBg)
                setPadding((7 * density).toInt(), (3 * density).toInt(), (7 * density).toInt(), (3 * density).toInt())
                paint.isFakeBoldText = true
                minWidth = (64 * density).toInt()
                letterSpacing = 0.04f
            }

            val labelView = TextView(requireContext()).apply {
                text = event.label
                textSize = 11.5f
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    marginStart = (10 * density).toInt()
                }
            }

            row.addView(tagView)
            row.addView(labelView)
            container.addView(row)
        }
    }

    companion object {
        const val TAG = "TubeShieldDashboard"
    }
}
