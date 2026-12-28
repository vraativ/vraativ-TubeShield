package com.tubeshield.app.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tubeshield.app.R
import com.tubeshield.app.data.PrefsManager
import com.tubeshield.app.data.WatchHistoryHelper
import com.tubeshield.app.data.WatchHistoryItem
import com.tubeshield.app.data.WatchHistoryStore
import com.tubeshield.app.databinding.BottomSheetWatchHistoryBinding
import com.tubeshield.app.databinding.ItemWatchHistoryBinding

/**
 * Full-featured local Watch History bottom sheet.
 * Displays every watched video and Short until the user removes it or taps Clear All.
 */
class WatchHistoryBottomSheet : BottomSheetDialogFragment() {

    interface Callback {
        fun onHistoryVideoSelected(item: WatchHistoryItem)
        fun onHistoryChanged()
    }

    private var _binding: BottomSheetWatchHistoryBinding? = null
    private val binding get() = _binding!!

    private lateinit var historyStore: WatchHistoryStore
    private lateinit var prefsManager: PrefsManager
    private var callback: Callback? = null
    private var originalSheetBg: Drawable? = null
    private var currentQuery: String = ""
    private var liquidGlassEnabled: Boolean = false
    private var darkModeEnabled: Boolean = false
    private var goldenThemeEnabled: Boolean = false

    private val adapter = HistoryAdapter(
        onItemClick = { item ->
            callback?.onHistoryVideoSelected(item)
            dismiss()
        },
        onRemoveClick = { item ->
            historyStore.remove(item.videoId)
            callback?.onHistoryChanged()
            refreshList()
        }
    )

    fun attach(
        historyStore: WatchHistoryStore,
        prefsManager: PrefsManager,
        callback: Callback
    ) {
        this.historyStore = historyStore
        this.prefsManager = prefsManager
        this.callback = callback
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetWatchHistoryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (!::prefsManager.isInitialized) {
            prefsManager = PrefsManager(requireContext())
        }
        if (!::historyStore.isInitialized) {
            historyStore = WatchHistoryStore(requireContext())
        }
        if (callback == null && activity is Callback) {
            callback = activity as Callback
        }

        (dialog as? BottomSheetDialog)?.behavior?.apply {
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }

        val settings = prefsManager.getSettings()
        liquidGlassEnabled = settings.liquidGlassEnabled
        darkModeEnabled = settings.darkModeEnabled
        goldenThemeEnabled = settings.goldenThemeEnabled

        binding.rvWatchHistory.apply {
            layoutManager = LinearLayoutManager(requireContext())
            setHasFixedSize(true)
            setItemViewCacheSize(16)
            adapter = this@WatchHistoryBottomSheet.adapter
        }

        binding.etHistorySearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                currentQuery = s?.toString().orEmpty()
                refreshList()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnClearHistory.setOnClickListener { v ->
            MotionHelper.tickHaptic(v, prefsManager.getSettings().hapticsEnabled)
            if (::historyStore.isInitialized && historyStore.getCount() == 0) return@setOnClickListener
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.history_clear_confirm_title)
                .setMessage(R.string.history_clear_confirm_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.history_clear_all) { _, _ ->
                    if (::historyStore.isInitialized) {
                        historyStore.clearAll()
                    }
                    callback?.onHistoryChanged()
                    refreshList()
                }
                .show()
        }

        applyThemeStyling()
        refreshList()
    }

    override fun onStart() {
        super.onStart()
        val sheetContainer = (dialog as? BottomSheetDialog)
            ?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
        if (originalSheetBg == null && sheetContainer?.background != null) {
            originalSheetBg = sheetContainer.background
        }
        applyThemeStyling()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    fun refreshList() {
        val b = _binding ?: return
        if (!::historyStore.isInitialized) return
        val all = historyStore.getAll()
        val filtered = WatchHistoryHelper.filter(all, currentQuery)

        b.tvHistorySubtitle.text = if (all.isEmpty()) {
            getString(R.string.watch_history_subtitle_empty)
        } else {
            val word = if (all.size == 1) "video" else "videos"
            getString(R.string.watch_history_subtitle_count, all.size, word)
        }
        b.btnClearHistory.isEnabled = all.isNotEmpty()
        b.btnClearHistory.alpha = if (all.isNotEmpty()) 1f else 0.45f

        adapter.setStyle(liquidGlassEnabled, darkModeEnabled, goldenThemeEnabled)
        adapter.submit(filtered)

        if (filtered.isEmpty()) {
            b.rvWatchHistory.visibility = View.GONE
            b.emptyHistoryState.visibility = View.VISIBLE
            if (currentQuery.isNotBlank() && all.isNotEmpty()) {
                b.tvEmptyHistoryTitle.setText(R.string.history_no_matches_title)
                b.tvEmptyHistoryDesc.setText(R.string.history_no_matches_desc)
            } else {
                b.tvEmptyHistoryTitle.setText(R.string.history_empty_title)
                b.tvEmptyHistoryDesc.setText(R.string.history_empty_desc)
            }
        } else {
            b.rvWatchHistory.visibility = View.VISIBLE
            b.emptyHistoryState.visibility = View.GONE
        }
    }

    private fun applyThemeStyling() {
        val b = _binding ?: return
        val ctx = requireContext()
        val sheetContainer = (dialog as? BottomSheetDialog)
            ?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)

        when {
            goldenThemeEnabled -> {
                b.historySheetRoot.setBackgroundResource(R.drawable.bg_gold_sheet)
                b.historySheetHandle.setBackgroundResource(R.drawable.bg_gold_handle)
                sheetContainer?.setBackgroundColor(Color.TRANSPARENT)
                dialog?.window?.apply {
                    setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                    setDimAmount(0.55f)
                }
                b.btnClearHistory.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#18F5C542"))
            }
            liquidGlassEnabled -> {
                val sheetBg = if (darkModeEnabled) R.drawable.bg_glass_sheet_dark else R.drawable.bg_glass_sheet_light
                val handleBg = if (darkModeEnabled) R.drawable.bg_glass_handle_dark else R.drawable.bg_glass_handle_light
                b.historySheetRoot.setBackgroundResource(sheetBg)
                b.historySheetHandle.setBackgroundResource(handleBg)
                sheetContainer?.setBackgroundColor(Color.TRANSPARENT)
                dialog?.window?.apply {
                    setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                        attributes = attributes.apply { blurBehindRadius = 32 }
                        setDimAmount(if (darkModeEnabled) 0.32f else 0.18f)
                    } else {
                        setDimAmount(if (darkModeEnabled) 0.45f else 0.28f)
                    }
                }
                val glassBtnBg = if (darkModeEnabled) Color.parseColor("#24FFFFFF") else Color.parseColor("#88FFFFFF")
                b.btnClearHistory.backgroundTintList = ColorStateList.valueOf(glassBtnBg)
            }
            else -> {
                b.historySheetRoot.setBackgroundColor(ContextCompat.getColor(ctx, R.color.bg_sheet))
                b.historySheetHandle.setBackgroundResource(R.drawable.bg_sheet_handle)
                if (originalSheetBg != null) {
                    sheetContainer?.background = originalSheetBg
                }
            }
        }
        LiquidGlassHelper.attachStarsToDialog(
            dialog = dialog,
            active = liquidGlassEnabled && prefsManager.getSettings().goldenStarsEnabled,
            isDark = darkModeEnabled,
            goldTheme = goldenThemeEnabled
        )
    }

    private class HistoryAdapter(
        private val onItemClick: (WatchHistoryItem) -> Unit,
        private val onRemoveClick: (WatchHistoryItem) -> Unit
    ) : RecyclerView.Adapter<HistoryAdapter.ViewHolder>() {

        private var data: List<WatchHistoryItem> = emptyList()
        private var liquidGlass = false
        private var isDark = false
        private var goldTheme = false

        fun setStyle(liquidGlass: Boolean, isDark: Boolean, goldTheme: Boolean) {
            if (this.liquidGlass != liquidGlass || this.isDark != isDark || this.goldTheme != goldTheme) {
                this.liquidGlass = liquidGlass
                this.isDark = isDark
                this.goldTheme = goldTheme
                notifyDataSetChanged()
            }
        }

        fun submit(items: List<WatchHistoryItem>) {
            data = items
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemWatchHistoryBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return ViewHolder(binding)
        }

        override fun getItemCount(): Int = data.size

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(data[position], liquidGlass, isDark, goldTheme, onItemClick, onRemoveClick)
        }

        class ViewHolder(
            private val b: ItemWatchHistoryBinding
        ) : RecyclerView.ViewHolder(b.root) {

            fun bind(
                item: WatchHistoryItem,
                liquidGlass: Boolean,
                isDark: Boolean,
                goldTheme: Boolean,
                onItemClick: (WatchHistoryItem) -> Unit,
                onRemoveClick: (WatchHistoryItem) -> Unit
            ) {
                val cardBg = when {
                    goldTheme -> R.drawable.bg_gold_card
                    liquidGlass && isDark -> R.drawable.bg_glass_card_dark
                    liquidGlass && !isDark -> R.drawable.bg_glass_card_light
                    else -> R.drawable.bg_card_rounded
                }
                b.historyItemRoot.setBackgroundResource(cardBg)
                b.thumbContainer.clipToOutline = true
                b.tvHistoryTitle.text = item.title
                b.tvResumeHint.setTextColor(
                    if (goldTheme) LiquidGlassHelper.GOLD_ACCENT
                    else ContextCompat.getColor(b.root.context, R.color.shield_active)
                )

                val relTime = WatchHistoryHelper.formatRelativeTime(item.watchedAtMs)
                val metaParts = ArrayList<String>(2)
                if (item.channel.isNotBlank()) metaParts.add(item.channel)
                if (relTime.isNotBlank()) metaParts.add(relTime)
                b.tvHistoryMeta.text = metaParts.joinToString(" · ")

                b.tvShortBadge.visibility = if (item.isShort) View.VISIBLE else View.GONE

                if (!item.isShort && item.durationSeconds > 0) {
                    b.tvDurationBadge.text = WatchHistoryHelper.formatVideoDuration(item.durationSeconds)
                    b.tvDurationBadge.visibility = View.VISIBLE
                } else {
                    b.tvDurationBadge.visibility = View.GONE
                }

                val pct = item.progressPercent
                if (!item.isShort && pct > 0) {
                    b.pbWatchProgress.progress = pct
                    b.pbWatchProgress.visibility = View.VISIBLE
                } else {
                    b.pbWatchProgress.visibility = View.GONE
                }

                val canResume = !item.isShort &&
                    item.positionSeconds >= 10 &&
                    (item.durationSeconds <= 0 || item.positionSeconds < item.durationSeconds - 15)
                if (canResume) {
                    b.tvResumeHint.text = "Resume at ${WatchHistoryHelper.formatVideoDuration(item.positionSeconds)}"
                    b.tvResumeHint.visibility = View.VISIBLE
                } else {
                    b.tvResumeHint.visibility = View.GONE
                }

                ThumbnailLoader.load(b.ivThumbnail, item.thumbnailUrl)

                b.historyItemRoot.setOnClickListener { onItemClick(item) }
                b.btnRemoveItem.setOnClickListener { onRemoveClick(item) }
            }
        }
    }

    companion object {
        const val TAG = "TubeShieldWatchHistory"
    }
}
