package com.tubeshield.app.music

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.TrafficStats
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tubeshield.app.R
import com.tubeshield.app.data.AppSettings
import com.tubeshield.app.data.PrefsManager
import com.tubeshield.app.data.WatchHistoryHelper
import com.tubeshield.app.data.WatchHistoryStore
import com.tubeshield.app.databinding.ActivityMusicModeBinding
import com.tubeshield.app.databinding.ItemMusicTrackBinding
import com.tubeshield.app.download.InnertubeClientResolver
import com.tubeshield.app.download.VideoFormatOption
import com.tubeshield.app.player.AudioOnlyPlayer
import com.tubeshield.app.player.DataSaverHelper
import com.tubeshield.app.player.NativeVolumeBooster
import com.tubeshield.app.player.ShortsQualityHelper
import com.tubeshield.app.service.BackgroundAudioService
import com.tubeshield.app.ui.DisplayRefreshHelper
import com.tubeshield.app.ui.LiquidGlassHelper
import com.tubeshield.app.ui.MotionHelper
import com.tubeshield.app.ui.ThumbnailLoader
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.random.Random

/**
 * Dedicated standalone Music Mode screen. Zero WebView / zero video bytes — streams
 * audio-only via Media3 ExoPlayer with online search, categories, favorites, recent
 * history, up-next auto-advance, sleep timer, and live offline TrafficStats data counter.
 */
class MusicModeActivity : AppCompatActivity(), AudioOnlyPlayer.Listener {

    private enum class Tab { DISCOVER, FAVORITES, RECENT, UP_NEXT }

    private lateinit var binding: ActivityMusicModeBinding
    private lateinit var prefsManager: PrefsManager
    private lateinit var libraryStore: MusicLibraryStore
    private lateinit var historyStore: WatchHistoryStore
    private lateinit var audioPlayer: AudioOnlyPlayer
    private val volumeBooster = NativeVolumeBooster()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var settings: AppSettings = AppSettings()
    private var activeTab: Tab = Tab.DISCOVER
    private var activeCategoryQuery: String = CATEGORY_ITEMS.first().second
    private var currentTrack: MusicTrack? = null
    private var discoverTracks: List<MusicTrack> = emptyList()
    private var relatedTracks: List<MusicTrack> = emptyList()
    private val playedHistory = ArrayDeque<MusicTrack>()
    private val playedSessionIds = LinkedHashSet<String>()
    private var categoryRefreshIndex: Int = 0
    private val streamQueue = ArrayDeque<VideoFormatOption>()
    private val triedClients = LinkedHashSet<String>()
    private var startSecondsHint: Int = 0
    private var shuffleEnabled: Boolean = false
    private var userSeeking: Boolean = false
    private var inBackground: Boolean = false
    private var resolveJob: Job? = null
    private var searchJob: Job? = null
    private var relatedJob: Job? = null
    private var sleepTimerRunnable: Runnable? = null
    private var sleepTimerMinutes: Int = 0
    private var lastHistorySaveMs: Long = 0L
    private var unsavedBytesSaved: Long = 0L
    private var lastDataSavedFlushMs: Long = 0L
    private var consecutiveStreamErrors: Int = 0

    private var sessionStartBytes: Long = -1L
    private var trackStartBytes: Long = -1L
    private var prevSampleBytes: Long = -1L
    private var prevSampleMs: Long = 0L
    private var smoothedBps: Double = 0.0

    private lateinit var adapter: TrackListAdapter

    private val dataTickRunnable = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed || inBackground) return
            refreshDataCounters()
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val voiceSearchLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val query = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()?.trim().orEmpty()
            if (query.isNotBlank()) {
                binding.etMusicSearch.setText(query)
                binding.etMusicSearch.setSelection(query.length)
                selectTab(Tab.DISCOVER)
                runOnlineSearch(query)
            }
        }
    }

    private val mediaControlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.getStringExtra(BackgroundAudioService.EXTRA_COMMAND)) {
                BackgroundAudioService.CMD_PLAY -> audioPlayer.play()
                BackgroundAudioService.CMD_PAUSE -> audioPlayer.pause()
                BackgroundAudioService.CMD_STOP -> {
                    audioPlayer.pause()
                    BackgroundAudioService.stop(this@MusicModeActivity)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        prefsManager = PrefsManager(this)
        libraryStore = MusicLibraryStore(this)
        historyStore = WatchHistoryStore(this)
        audioPlayer = AudioOnlyPlayer(this, this)
        settings = prefsManager.getSettings()
        AppCompatDelegate.setDefaultNightMode(
            if (settings.darkModeEnabled) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        )
        super.onCreate(savedInstanceState)

        binding = ActivityMusicModeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        DisplayRefreshHelper.applyMaxRefreshRate(this)
        setupInsets()

        val initialBytes = readUidBytes()
        sessionStartBytes = initialBytes
        prevSampleBytes = initialBytes
        prevSampleMs = SystemClock.elapsedRealtime()

        ContextCompat.registerReceiver(
            this,
            mediaControlReceiver,
            IntentFilter(BackgroundAudioService.ACTION_CONTROL_BROADCAST),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        adapter = TrackListAdapter(
            onPlayClick = { track -> playTrack(track, pushCurrent = true) },
            onLikeClick = { track -> toggleFavorite(track) }
        )
        binding.rvMusicTracks.layoutManager = LinearLayoutManager(this)
        binding.rvMusicTracks.adapter = adapter

        buildCategoryChips()
        setupListeners()
        applyThemeUi()
        updateToggleUi()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                exitToYouTube(returnToVideo = false)
            }
        })

        // Seamless handoff if launched from an active YouTube video
        val initId = intent.getStringExtra(EXTRA_INITIAL_VIDEO_ID).orEmpty().trim()
        val initTitle = intent.getStringExtra(EXTRA_INITIAL_TITLE).orEmpty().trim()
        val initStart = intent.getIntExtra(EXTRA_INITIAL_START_SEC, 0).coerceAtLeast(0)
        if (WatchHistoryHelper.isValidVideoId(initId)) {
            val handedOff = MusicTrack(
                videoId = initId,
                title = initTitle.ifBlank { "Audio" }
            )
            playTrack(handedOff, pushCurrent = false, startSec = initStart)
        } else {
            runOnlineSearch(activeCategoryQuery)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val initId = intent.getStringExtra(EXTRA_INITIAL_VIDEO_ID).orEmpty().trim()
        val initTitle = intent.getStringExtra(EXTRA_INITIAL_TITLE).orEmpty().trim()
        val initStart = intent.getIntExtra(EXTRA_INITIAL_START_SEC, 0).coerceAtLeast(0)
        if (WatchHistoryHelper.isValidVideoId(initId) && initId != currentTrack?.videoId) {
            playTrack(
                MusicTrack(videoId = initId, title = initTitle.ifBlank { "Audio" }),
                pushCurrent = true,
                startSec = initStart
            )
        }
    }

    override fun onResume() {
        super.onResume()
        DisplayRefreshHelper.applyMaxRefreshRate(this)
        inBackground = false
        settings = prefsManager.getSettings()
        volumeBooster.apply(settings.volumeBoostPercent, active = true)
        applyThemeUi()
        updateToggleUi()
        updatePlaybackVisuals(audioPlayer.isPlaying)
        mainHandler.removeCallbacks(dataTickRunnable)
        mainHandler.post(dataTickRunnable)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            DisplayRefreshHelper.applyMaxRefreshRate(this)
        }
    }

    override fun onPause() {
        inBackground = true
        mainHandler.removeCallbacks(dataTickRunnable)
        stopPlayerAnimations()
        flushDataSaved()
        saveHistory(force = true)
        if (audioPlayer.isPlaying && settings.backgroundAudioEnabled) {
            BackgroundAudioService.start(this, currentTrack?.title ?: "Music", true)
        }
        super.onPause()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(dataTickRunnable)
        cancelSleepTimer()
        stopPlayerAnimations()
        resolveJob?.cancel()
        searchJob?.cancel()
        relatedJob?.cancel()
        flushDataSaved()
        saveHistory(force = true)
        audioPlayer.release()
        volumeBooster.release()
        try {
            unregisterReceiver(mediaControlReceiver)
        } catch (_: Exception) {}
        BackgroundAudioService.stop(this)
        super.onDestroy()
    }

    private fun setupInsets() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(binding.musicRoot) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.musicMainColumn.updatePadding(
                left = bars.left,
                top = bars.top,
                right = bars.right,
                bottom = bars.bottom
            )
            insets
        }
    }

    private fun buildCategoryChips() {
        val container = binding.musicCategoriesContainer
        container.removeAllViews()
        val density = resources.displayMetrics.density
        CATEGORY_ITEMS.forEachIndexed { idx, (label, query) ->
            val tv = TextView(this).apply {
                text = label
                textSize = 11.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(
                    (12 * density).toInt(),
                    (6 * density).toInt(),
                    (12 * density).toInt(),
                    (6 * density).toInt()
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) marginStart = (6 * density).toInt()
                }
                tag = query
                setOnClickListener {
                    activeCategoryQuery = query
                    selectTab(Tab.DISCOVER)
                    styleCategoryChips()
                    runOnlineSearch(query)
                }
            }
            container.addView(tv)
        }
        styleCategoryChips()
    }

    private fun styleCategoryChips() {
        val isGold = settings.goldenThemeEnabled
        val isDark = settings.darkModeEnabled
        val activeColor = if (isGold) LiquidGlassHelper.GOLD_ACCENT else ContextCompat.getColor(this, R.color.shield_active)
        val activeText = if (isGold) LiquidGlassHelper.GOLD_DARK_TEXT else Color.WHITE
        val inactiveText = if (isGold) Color.parseColor("#E7D6A0") else ContextCompat.getColor(this, R.color.text_secondary)
        val container = binding.musicCategoriesContainer
        for (i in 0 until container.childCount) {
            val tv = container.getChildAt(i) as? TextView ?: continue
            val selected = tv.tag == activeCategoryQuery
            tv.setBackgroundResource(
                when {
                    selected && isGold -> R.drawable.bg_gold_pill
                    selected -> R.drawable.bg_counter_badge
                    isGold -> R.drawable.bg_gold_card
                    else -> R.drawable.bg_card_rounded
                }
            )
            tv.setTextColor(if (selected) activeText else inactiveText)
            if (selected && !isGold) {
                tv.backgroundTintList = ColorStateList.valueOf(activeColor)
            } else {
                tv.backgroundTintList = null
            }
        }
    }

    private fun setupListeners() {
        val anim = { settings.animationsEnabled }
        val haptics = { settings.hapticsEnabled }
        listOf(
            binding.btnMusicBack,
            binding.btnMusicMic,
            binding.btnMusicTimer,
            binding.btnMusicLike,
            binding.btnMusicShuffle,
            binding.btnMusicPrev,
            binding.btnMusicPlayPause,
            binding.btnMusicNext,
            binding.btnMusicRepeat,
            binding.btnMusicBack10,
            binding.btnMusicFwd10,
            binding.btnMusicBitrate,
            binding.btnMusicSpeed,
            binding.btnMusicBackToVideo
        ).forEach { MotionHelper.attachPressSpring(it, anim, haptics) }

        binding.btnMusicBack.setOnClickListener { exitToYouTube(returnToVideo = false) }
        binding.btnMusicBackToVideo.setOnClickListener { exitToYouTube(returnToVideo = true) }
        binding.btnMusicMic.setOnClickListener { launchVoiceSearch() }
        binding.btnMusicTimer.setOnClickListener { openSleepTimerDialog() }
        binding.btnMusicLike.setOnClickListener { currentTrack?.let { toggleFavorite(it) } }
        binding.btnMusicPlayPause.setOnClickListener { audioPlayer.togglePlayPause() }
        binding.btnMusicPrev.setOnClickListener { playPreviousTrack() }
        binding.btnMusicNext.setOnClickListener { playNextTrack() }
        binding.btnMusicBack10.setOnClickListener { audioPlayer.seekByMs(-10_000) }
        binding.btnMusicFwd10.setOnClickListener { audioPlayer.seekByMs(10_000) }

        binding.btnMusicShuffle.setOnClickListener {
            shuffleEnabled = !shuffleEnabled
            updateToggleUi()
            MotionHelper.popBadge(binding.btnMusicShuffle, settings.animationsEnabled)
            Toast.makeText(
                this,
                if (shuffleEnabled) R.string.music_shuffle_on else R.string.music_shuffle_off,
                Toast.LENGTH_SHORT
            ).show()
        }

        binding.btnMusicRepeat.setOnClickListener {
            val nextLoop = !settings.loopVideoEnabled
            settings = settings.copy(loopVideoEnabled = nextLoop)
            prefsManager.saveSettings(settings)
            audioPlayer.setLooping(nextLoop)
            updateToggleUi()
            MotionHelper.popBadge(binding.btnMusicRepeat, settings.animationsEnabled)
            Toast.makeText(
                this,
                if (nextLoop) R.string.music_repeat_on else R.string.music_repeat_off,
                Toast.LENGTH_SHORT
            ).show()
        }

        binding.btnMusicBitrate.setOnClickListener {
            val nextBitrate = if (settings.dataSaverBitrate == DataSaverHelper.BITRATE_ULTRA) {
                DataSaverHelper.BITRATE_STANDARD
            } else {
                DataSaverHelper.BITRATE_ULTRA
            }
            settings = settings.copy(dataSaverBitrate = nextBitrate)
            prefsManager.saveSettings(settings)
            updateToggleUi()
            currentTrack?.let { t ->
                val posSec = audioPlayer.currentPositionMs() / 1000
                playTrack(t, pushCurrent = false, startSec = posSec)
            }
        }

        binding.btnMusicSpeed.setOnClickListener {
            val speeds = ShortsQualityHelper.SPEED_PRESETS
            val labels = speeds.map { ShortsQualityHelper.formatSpeedLabel(it) }.toTypedArray()
            val idx = speeds.indexOfFirst { abs(it - settings.defaultPlaybackSpeed) < 0.01f }.coerceAtLeast(0)
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.playback_speed_title)
                .setSingleChoiceItems(labels, idx) { d, which ->
                    val chosen = ShortsQualityHelper.normalizeSpeed(speeds[which])
                    settings = settings.copy(defaultPlaybackSpeed = chosen)
                    prefsManager.saveSettings(settings)
                    audioPlayer.setSpeed(chosen)
                    updateToggleUi()
                    d.dismiss()
                }
                .show()
        }

        binding.tabDiscover.setOnClickListener { selectTab(Tab.DISCOVER) }
        binding.tabFavorites.setOnClickListener { selectTab(Tab.FAVORITES) }
        binding.tabRecent.setOnClickListener { selectTab(Tab.RECENT) }
        binding.tabUpNext.setOnClickListener { selectTab(Tab.UP_NEXT) }

        binding.etMusicSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                binding.btnMusicSearchClear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        binding.etMusicSearch.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                val q = v.text?.toString()?.trim().orEmpty()
                if (q.isNotBlank()) {
                    hideKeyboard(v)
                    selectTab(Tab.DISCOVER)
                    runOnlineSearch(q)
                }
                true
            } else false
        }
        binding.btnMusicSearchClear.setOnClickListener {
            binding.etMusicSearch.text?.clear()
        }

        binding.seekMusicProgress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = audioPlayer.currentDurationMs()
                    if (dur > 0) {
                        val ms = (dur.toLong() * progress.toLong() / 1000L).toInt()
                        binding.tvMusicElapsed.text = WatchHistoryHelper.formatVideoDuration(ms / 1000)
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) { userSeeking = true }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                userSeeking = false
                val dur = audioPlayer.currentDurationMs()
                if (dur > 0) {
                    val ms = (dur.toLong() * (seekBar?.progress ?: 0).toLong() / 1000L).toInt()
                    audioPlayer.seekToMs(ms)
                }
            }
        })
    }

    private fun selectTab(tab: Tab) {
        activeTab = tab
        binding.musicCategoriesScroll.visibility = if (tab == Tab.DISCOVER) View.VISIBLE else View.GONE
        styleTabs()
        renderCurrentTabList()
    }

    private fun styleTabs() {
        val isGold = settings.goldenThemeEnabled
        val activeText = if (isGold) LiquidGlassHelper.GOLD_DARK_TEXT else Color.WHITE
        val inactiveText = if (isGold) Color.parseColor("#E7D6A0") else ContextCompat.getColor(this, R.color.text_secondary)
        val activeColor = if (isGold) LiquidGlassHelper.GOLD_ACCENT else ContextCompat.getColor(this, R.color.shield_active)
        val map = listOf(
            Tab.DISCOVER to binding.tabDiscover,
            Tab.FAVORITES to binding.tabFavorites,
            Tab.RECENT to binding.tabRecent,
            Tab.UP_NEXT to binding.tabUpNext
        )
        map.forEach { (tab, tv) ->
            val sel = tab == activeTab
            tv.setBackgroundResource(
                when {
                    sel && isGold -> R.drawable.bg_gold_pill
                    sel -> R.drawable.bg_counter_badge
                    isGold -> R.drawable.bg_gold_card
                    else -> R.drawable.bg_card_rounded
                }
            )
            tv.setTextColor(if (sel) activeText else inactiveText)
            if (sel && !isGold) {
                tv.backgroundTintList = ColorStateList.valueOf(activeColor)
            } else {
                tv.backgroundTintList = null
            }
        }
    }

    private fun renderCurrentTabList() {
        val list: List<MusicTrack>
        val emptyMsgRes: Int
        when (activeTab) {
            Tab.DISCOVER -> {
                list = discoverTracks
                emptyMsgRes = R.string.music_empty_discover
            }
            Tab.FAVORITES -> {
                list = libraryStore.getFavorites()
                emptyMsgRes = R.string.music_empty_favorites
            }
            Tab.RECENT -> {
                list = historyStore.getAll().map {
                    MusicTrack(
                        videoId = it.videoId,
                        title = it.title,
                        channel = it.channel,
                        durationText = WatchHistoryHelper.formatVideoDuration(it.durationSeconds)
                    )
                }
                emptyMsgRes = R.string.music_empty_recent
            }
            Tab.UP_NEXT -> {
                list = relatedTracks
                emptyMsgRes = R.string.music_empty_upnext
            }
        }
        adapter.submit(
            tracks = list,
            activeVideoId = currentTrack?.videoId.orEmpty(),
            isFav = { libraryStore.isFavorite(it) },
            blockImages = settings.dataSaverBlockImages,
            goldTheme = settings.goldenThemeEnabled,
            isDark = settings.darkModeEnabled
        )
        if (list.isEmpty()) {
            binding.tvMusicEmpty.setText(emptyMsgRes)
            binding.tvMusicEmpty.visibility = View.VISIBLE
        } else {
            binding.tvMusicEmpty.visibility = View.GONE
        }
    }

    private fun runOnlineSearch(query: String) {
        searchJob?.cancel()
        binding.musicProgressBar.visibility = View.VISIBLE
        searchJob = lifecycleScope.launch {
            val found = InnertubeClientResolver.searchMusicTracks(query, limit = 24)
            if (isFinishing || isDestroyed) return@launch
            binding.musicProgressBar.visibility = View.GONE
            discoverTracks = found
            if (activeTab == Tab.DISCOVER) {
                renderCurrentTabList()
            }
        }
    }

    private fun fetchRelatedForTrack(videoId: String) {
        relatedJob?.cancel()
        relatedJob = lifecycleScope.launch {
            val items = InnertubeClientResolver.fetchRelatedMusicTracks(videoId, limit = 24)
            if (isFinishing || isDestroyed || currentTrack?.videoId != videoId) return@launch
            // Prefer fresh unplayed songs so Up Next keeps discovering new tracks instead of repeating
            val fresh = items.filter { it.videoId != videoId && it.videoId !in playedSessionIds }
            relatedTracks = if (fresh.isNotEmpty()) fresh else items.filter { it.videoId != videoId }
            if (activeTab == Tab.UP_NEXT) {
                renderCurrentTabList()
            }
        }
    }

    private fun playTrack(track: MusicTrack, pushCurrent: Boolean, startSec: Int = 0) {
        if (!WatchHistoryHelper.isValidVideoId(track.videoId)) return
        if (pushCurrent && currentTrack != null && currentTrack?.videoId != track.videoId) {
            if (playedHistory.size >= 50) playedHistory.removeFirst()
            playedHistory.addLast(currentTrack!!)
        }
        saveHistory(force = true)
        currentTrack = track
        if (playedSessionIds.size > 120) {
            val keepRecent = playedSessionIds.toList().takeLast(30)
            playedSessionIds.clear()
            playedSessionIds.addAll(keepRecent)
        }
        playedSessionIds.add(track.videoId)
        relatedTracks = relatedTracks.filter { it.videoId != track.videoId && it.videoId !in playedSessionIds }
        trackStartBytes = readUidBytes()
        startSecondsHint = startSec.coerceAtLeast(0)
        resolveJob?.cancel()
        streamQueue.clear()
        triedClients.clear()

        binding.tvMusicTitle.text = track.title
        binding.tvMusicSubtitle.text = getString(R.string.data_saver_loading)
        binding.tvMusicElapsed.text = WatchHistoryHelper.formatVideoDuration(startSecondsHint)
        binding.tvMusicDuration.text = track.durationText.ifBlank { "0:00" }
        binding.seekMusicProgress.progress = 0
        binding.ivMusicArt.setImageResource(R.drawable.ic_music_note)
        if (!settings.dataSaverBlockImages) {
            ThumbnailLoader.load(binding.ivMusicArt, track.thumbnailUrl, R.drawable.ic_music_note)
        }
        updateFavoriteIcon()
        renderCurrentTabList()
        refreshDataCounters()

        binding.musicProgressBar.visibility = View.VISIBLE
        resolveJob = lifecycleScope.launch {
            val raw = InnertubeClientResolver.fetchAudioOnlyStreams(track.videoId)
            if (isFinishing || isDestroyed || currentTrack?.videoId != track.videoId) return@launch
            val ranked = DataSaverHelper.rankAudioStreams(raw, settings.dataSaverBitrate)
            if (ranked.isEmpty()) {
                handleStreamUnavailable(track.videoId)
                return@launch
            }
            ranked.forEach { if (it.clientName.isNotBlank()) triedClients.add(it.clientName) }
            streamQueue.clear()
            streamQueue.addAll(ranked)
            tryNextAudioStream(track)
        }

        fetchRelatedForTrack(track.videoId)
    }

    private fun handleStreamUnavailable(failedVideoId: String) {
        if (isFinishing || isDestroyed || currentTrack?.videoId != failedVideoId) return
        binding.musicProgressBar.visibility = View.GONE
        if (consecutiveStreamErrors < 2) {
            consecutiveStreamErrors++
            binding.tvMusicSubtitle.text = "Stream unavailable — skipping…"
            Toast.makeText(this, "Stream unavailable — skipping to next song", Toast.LENGTH_SHORT).show()
            mainHandler.postDelayed({
                if (!isFinishing && !isDestroyed && currentTrack?.videoId == failedVideoId) {
                    playNextTrack()
                }
            }, 600L)
        } else {
            consecutiveStreamErrors = 0
            binding.tvMusicSubtitle.text = "Stream unavailable — check internet"
            Toast.makeText(this, "Could not load stream", Toast.LENGTH_SHORT).show()
        }
    }

    private fun tryNextAudioStream(track: MusicTrack) {
        if (isFinishing || isDestroyed || currentTrack?.videoId != track.videoId) return
        val next = streamQueue.removeFirstOrNull()
        if (next != null) {
            audioPlayer.playStream(
                option = next,
                videoId = track.videoId,
                title = track.title,
                channel = track.channel,
                startSeconds = startSecondsHint,
                loop = settings.loopVideoEnabled,
                speed = settings.defaultPlaybackSpeed
            )
            val kbps = if (next.audioKbps > 0) next.audioKbps else 48
            binding.tvMusicSubtitle.text = "Connecting ${kbps} kbps…"
            return
        }
        val hasMoreClients = InnertubeClientResolver.PROFILES.any { it.name !in triedClients }
        if (hasMoreClients) {
            val excluded = triedClients.toSet()
            resolveJob?.cancel()
            resolveJob = lifecycleScope.launch {
                val more = InnertubeClientResolver.fetchAudioOnlyStreams(track.videoId, excludedClients = excluded)
                if (isFinishing || isDestroyed || currentTrack?.videoId != track.videoId) return@launch
                val ranked = DataSaverHelper.rankAudioStreams(more, settings.dataSaverBitrate)
                if (ranked.isEmpty()) {
                    handleStreamUnavailable(track.videoId)
                    return@launch
                }
                ranked.forEach { if (it.clientName.isNotBlank()) triedClients.add(it.clientName) }
                streamQueue.addAll(ranked)
                tryNextAudioStream(track)
            }
        } else {
            handleStreamUnavailable(track.videoId)
        }
    }

    private fun playNextTrack() {
        val activeId = currentTrack?.videoId.orEmpty()
        val unplayedRelated = relatedTracks.filter { it.videoId != activeId && it.videoId !in playedSessionIds }
        val unplayedDiscover = discoverTracks.filter { it.videoId != activeId && it.videoId !in playedSessionIds }
        val unplayedFavs = libraryStore.getFavorites().filter { it.videoId != activeId && it.videoId !in playedSessionIds }

        val pool = when {
            unplayedRelated.isNotEmpty() -> unplayedRelated
            unplayedDiscover.isNotEmpty() -> unplayedDiscover
            unplayedFavs.isNotEmpty() -> unplayedFavs
            else -> emptyList()
        }

        if (pool.isNotEmpty()) {
            val next = if (shuffleEnabled && pool.size > 1) {
                pool[Random.nextInt(pool.size)]
            } else {
                pool.first()
            }
            playTrack(next, pushCurrent = true)
            return
        }

        // All local tracks already played — refresh online with a brand-new song list!
        refreshAndPlayFreshTrack(activeId)
    }

    private fun refreshAndPlayFreshTrack(activeId: String) {
        relatedJob?.cancel()
        binding.musicProgressBar.visibility = View.VISIBLE
        binding.tvMusicSubtitle.text = "Finding new song…"
        relatedJob = lifecycleScope.launch {
            // 1) Try fresh related songs from Innertube
            var fresh = if (activeId.isNotBlank()) {
                InnertubeClientResolver.fetchRelatedMusicTracks(activeId, limit = 24)
                    .filter { it.videoId != activeId && it.videoId !in playedSessionIds }
            } else {
                emptyList()
            }

            // 2) If related songs are also exhausted, fetch a fresh rotating music query online
            if (fresh.isEmpty()) {
                val pair = CATEGORY_ITEMS[categoryRefreshIndex % CATEGORY_ITEMS.size]
                categoryRefreshIndex++
                val searchFresh = InnertubeClientResolver.searchMusicTracks(pair.second, limit = 24)
                val unplayedSearch = searchFresh.filter { it.videoId != activeId && it.videoId !in playedSessionIds }
                fresh = if (unplayedSearch.isNotEmpty()) {
                    unplayedSearch
                } else {
                    // Only reset older history after exhausting everything
                    playedSessionIds.clear()
                    if (activeId.isNotBlank()) playedSessionIds.add(activeId)
                    searchFresh.filter { it.videoId != activeId }
                }
                if (fresh.isNotEmpty()) {
                    discoverTracks = fresh
                    activeCategoryQuery = pair.second
                    styleCategoryChips()
                }
            }

            if (isFinishing || isDestroyed) return@launch
            binding.musicProgressBar.visibility = View.GONE
            if (fresh.isEmpty()) {
                Toast.makeText(this@MusicModeActivity, R.string.music_queue_empty, Toast.LENGTH_SHORT).show()
                return@launch
            }
            relatedTracks = fresh
            renderCurrentTabList()
            val pick = if (fresh.size > 1) fresh[Random.nextInt(fresh.size.coerceAtMost(6))] else fresh.first()
            playTrack(pick, pushCurrent = true)
        }
    }

    private fun playPreviousTrack() {
        if (audioPlayer.currentPositionMs() > 4_000) {
            audioPlayer.seekToMs(0)
            return
        }
        val prev = if (playedHistory.isNotEmpty()) playedHistory.removeLast() else null
        if (prev != null) {
            playTrack(prev, pushCurrent = false)
        } else {
            Toast.makeText(this, R.string.music_no_prev, Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleFavorite(track: MusicTrack) {
        val added = libraryStore.toggleFavorite(track)
        Toast.makeText(
            this,
            if (added) R.string.music_favorite_added else R.string.music_favorite_removed,
            Toast.LENGTH_SHORT
        ).show()
        updateFavoriteIcon()
        renderCurrentTabList()
    }

    private fun updateFavoriteIcon() {
        val fav = currentTrack?.let { libraryStore.isFavorite(it.videoId) } ?: false
        binding.btnMusicLike.setImageResource(
            if (fav) R.drawable.ic_favorite_filled else R.drawable.ic_favorite_border
        )
        val tint = if (fav) {
            if (settings.goldenThemeEnabled) LiquidGlassHelper.GOLD_ACCENT else Color.parseColor("#FF4E45")
        } else {
            ContextCompat.getColor(this, R.color.text_secondary)
        }
        binding.btnMusicLike.imageTintList = ColorStateList.valueOf(tint)
    }

    private fun updateToggleUi() {
        val activeColor = if (settings.goldenThemeEnabled) LiquidGlassHelper.GOLD_ACCENT else ContextCompat.getColor(this, R.color.shield_active)
        val inactiveColor = ContextCompat.getColor(this, R.color.text_secondary)
        binding.btnMusicShuffle.imageTintList = ColorStateList.valueOf(if (shuffleEnabled) activeColor else inactiveColor)
        binding.btnMusicShuffle.alpha = if (shuffleEnabled) 1f else 0.6f
        binding.btnMusicRepeat.imageTintList = ColorStateList.valueOf(if (settings.loopVideoEnabled) activeColor else inactiveColor)
        binding.btnMusicRepeat.alpha = if (settings.loopVideoEnabled) 1f else 0.6f
        binding.btnMusicBitrate.text = if (settings.dataSaverBitrate == DataSaverHelper.BITRATE_STANDARD) "128k" else "48k"
        binding.btnMusicSpeed.text = ShortsQualityHelper.formatSpeedLabel(settings.defaultPlaybackSpeed)
        binding.btnMusicTimer.imageTintList = ColorStateList.valueOf(if (sleepTimerMinutes > 0) activeColor else inactiveColor)
        updateFavoriteIcon()
    }

    private fun updatePlaybackVisuals(playing: Boolean) {
        binding.btnMusicPlayPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        val bars = listOf(binding.musicEq1, binding.musicEq2, binding.musicEq3, binding.musicEq4, binding.musicEq5)
        if (playing) {
            binding.musicEqBars.visibility = View.VISIBLE
            MotionHelper.startEqualizerMotion(bars, settings.animationsEnabled)
            MotionHelper.startGlowPulse(binding.musicPlayGlowRing, settings.animationsEnabled)
        } else {
            stopPlayerAnimations()
        }
    }

    private fun stopPlayerAnimations() {
        val bars = listOf(binding.musicEq1, binding.musicEq2, binding.musicEq3, binding.musicEq4, binding.musicEq5)
        MotionHelper.stopEqualizerMotion(bars)
        MotionHelper.stopGlowPulse(binding.musicPlayGlowRing)
        binding.musicEqBars.visibility = View.GONE
    }

    private fun applyThemeUi() {
        val isGold = settings.goldenThemeEnabled
        val isDark = settings.darkModeEnabled
        val bgColor = if (isGold) Color.parseColor("#0A0803") else ContextCompat.getColor(this, R.color.bg_primary)
        window.decorView.setBackgroundColor(bgColor)
        binding.musicRoot.setBackgroundColor(bgColor)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isDark && !isGold
            isAppearanceLightNavigationBars = !isDark && !isGold
        }

        val cardBg = when {
            isGold -> R.drawable.bg_music_deck_gold
            isDark -> R.drawable.bg_music_deck_dark
            else -> R.drawable.bg_music_deck_light
        }
        val pillBg = when {
            isGold -> R.drawable.bg_data_meters_pill_gold
            isDark -> R.drawable.bg_data_meters_pill_dark
            else -> R.drawable.bg_data_meters_pill_light
        }
        val accent = if (isGold) LiquidGlassHelper.GOLD_ACCENT else ContextCompat.getColor(this, R.color.shield_active)
        val highlight = if (isGold) LiquidGlassHelper.GOLD_HIGHLIGHT else accent
        val accentList = ColorStateList.valueOf(accent)

        binding.musicSearchCard.setBackgroundResource(cardBg)
        binding.musicPlayerCard.setBackgroundResource(cardBg)
        binding.tvMusicTopData.setBackgroundResource(pillBg)
        binding.tvMusicTopData.setTextColor(highlight)
        binding.tvMusicModeTitle.setTextColor(if (isGold) LiquidGlassHelper.GOLD_HIGHLIGHT else ContextCompat.getColor(this, R.color.text_primary))
        binding.tvMusicTitle.setTextColor(if (isGold) LiquidGlassHelper.GOLD_HIGHLIGHT else ContextCompat.getColor(this, R.color.text_primary))
        val primaryTint = ColorStateList.valueOf(
            if (isGold) LiquidGlassHelper.GOLD_HIGHLIGHT else ContextCompat.getColor(this, R.color.text_primary)
        )
        val secondaryTint = ColorStateList.valueOf(
            if (isGold) Color.parseColor("#E7D6A0") else ContextCompat.getColor(this, R.color.text_secondary)
        )
        val mutedColor = if (isGold) Color.parseColor("#C9B57C") else ContextCompat.getColor(this, R.color.text_muted)
        val toolStroke = ColorStateList.valueOf(
            if (isGold) LiquidGlassHelper.GOLD_STROKE else ContextCompat.getColor(this, R.color.stroke_subtle)
        )
        binding.btnMusicBack.imageTintList = primaryTint
        binding.btnMusicMic.imageTintList = secondaryTint
        binding.btnMusicPrev.imageTintList = primaryTint
        binding.btnMusicNext.imageTintList = primaryTint
        binding.tvMusicElapsed.setTextColor(mutedColor)
        binding.tvMusicDuration.setTextColor(mutedColor)
        binding.etMusicSearch.setTextColor(if (isGold) LiquidGlassHelper.GOLD_HIGHLIGHT else ContextCompat.getColor(this, R.color.text_primary))
        binding.etMusicSearch.setHintTextColor(mutedColor)
        listOf(binding.btnMusicBack10, binding.btnMusicFwd10, binding.btnMusicSpeed, binding.btnMusicBackToVideo).forEach { btn ->
            btn.setTextColor(if (isGold) LiquidGlassHelper.GOLD_HIGHLIGHT else ContextCompat.getColor(this, R.color.text_primary))
            btn.strokeColor = toolStroke
        }
        binding.btnMusicBitrate.strokeColor = ColorStateList.valueOf(
            if (isGold) LiquidGlassHelper.GOLD_STROKE else ContextCompat.getColor(this, R.color.shield_active_stroke)
        )
        binding.musicPlayGlowRing.setBackgroundResource(
            if (isGold) R.drawable.bg_music_glow_circle_gold else R.drawable.bg_music_glow_circle
        )
        binding.btnMusicPlayPause.imageTintList = ColorStateList.valueOf(
            if (isGold) LiquidGlassHelper.GOLD_DARK_TEXT else Color.WHITE
        )
        binding.tvMusicSubtitle.setTextColor(accent)
        binding.tvMusicDataStrip.setTextColor(highlight)
        binding.seekMusicProgress.progressTintList = accentList
        binding.seekMusicProgress.thumbTintList = ColorStateList.valueOf(highlight)
        binding.btnMusicBitrate.setTextColor(highlight)
        listOf(binding.musicEq1, binding.musicEq2, binding.musicEq3, binding.musicEq4, binding.musicEq5)
            .forEach { it.backgroundTintList = accentList }
        styleTabs()
        styleCategoryChips()
    }

    private fun openSleepTimerDialog() {
        val options = arrayOf("Off", "15 minutes", "30 minutes", "45 minutes", "60 minutes")
        val mins = intArrayOf(0, 15, 30, 45, 60)
        val currentIdx = mins.indexOf(sleepTimerMinutes).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.music_sleep_timer)
            .setSingleChoiceItems(options, currentIdx) { d, which ->
                setSleepTimer(mins[which])
                d.dismiss()
            }
            .show()
    }

    private fun setSleepTimer(minutes: Int) {
        cancelSleepTimer()
        sleepTimerMinutes = minutes
        updateToggleUi()
        if (minutes <= 0) {
            Toast.makeText(this, R.string.music_timer_off, Toast.LENGTH_SHORT).show()
            return
        }
        val r = Runnable {
            sleepTimerMinutes = 0
            audioPlayer.pause()
            updateToggleUi()
            Toast.makeText(this, R.string.music_timer_done, Toast.LENGTH_LONG).show()
        }
        sleepTimerRunnable = r
        mainHandler.postDelayed(r, minutes * 60_000L)
        Toast.makeText(this, getString(R.string.music_timer_set, minutes), Toast.LENGTH_SHORT).show()
    }

    private fun cancelSleepTimer() {
        sleepTimerRunnable?.let { mainHandler.removeCallbacks(it) }
        sleepTimerRunnable = null
    }

    private fun launchVoiceSearch() {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.voice_search_prompt))
            }
            voiceSearchLauncher.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.voice_search_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun hideKeyboard(v: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(v.windowToken, 0)
    }

    private fun readUidBytes(): Long {
        return try {
            val uid = Process.myUid()
            val rx = TrafficStats.getUidRxBytes(uid)
            val tx = TrafficStats.getUidTxBytes(uid)
            if (rx < 0L || tx < 0L) -1L else (rx + tx)
        } catch (_: Exception) {
            -1L
        }
    }

    private fun refreshDataCounters(): Long {
        val nowMs = SystemClock.elapsedRealtime()
        val nowBytes = readUidBytes()
        if (nowBytes >= 0L) {
            if (sessionStartBytes < 0L) {
                sessionStartBytes = nowBytes
                prevSampleBytes = nowBytes
                prevSampleMs = nowMs
            }
            if (trackStartBytes < 0L && currentTrack != null) {
                trackStartBytes = nowBytes
            }
            val dtSec = ((nowMs - prevSampleMs) / 1000.0).coerceAtLeast(0.25)
            val instBps = (nowBytes - prevSampleBytes).coerceAtLeast(0L) / dtSec
            smoothedBps = if (instBps <= 10.0 && smoothedBps < 200.0) 0.0 else (smoothedBps * 0.45 + instBps * 0.55)
            prevSampleBytes = nowBytes
            prevSampleMs = nowMs
        }
        val sessionUsed = if (sessionStartBytes >= 0L && nowBytes >= 0L) (nowBytes - sessionStartBytes).coerceAtLeast(0L) else 0L
        val trackUsed = if (trackStartBytes >= 0L && nowBytes >= 0L) (nowBytes - trackStartBytes).coerceAtLeast(0L) else 0L
        val sessionTxt = formatBytes(sessionUsed)
        val trackTxt = formatBytes(trackUsed)
        val speedTxt = formatSpeed(smoothedBps.toLong())
        binding.tvMusicTopData.text = sessionTxt
        binding.tvMusicDataStrip.text = getString(R.string.music_data_used_strip, trackTxt, speedTxt, sessionTxt)
        return trackUsed
    }

    private fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
            bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }

    private fun formatSpeed(bps: Long): String {
        return when {
            bps < 1024L -> "0 KB/s"
            bps < 1024L * 1024L -> "${bps / 1024L} KB/s"
            else -> String.format(Locale.US, "%.1f MB/s", bps / (1024.0 * 1024.0))
        }
    }

    private fun saveHistory(force: Boolean) {
        val t = currentTrack ?: return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastHistorySaveMs < 10_000L) return
        lastHistorySaveMs = now
        historyStore.recordOrUpdate(
            videoId = t.videoId,
            title = t.title,
            channel = t.channel,
            isShort = false,
            positionSeconds = audioPlayer.currentPositionMs() / 1000,
            durationSeconds = audioPlayer.currentDurationMs() / 1000
        )
    }

    private fun flushDataSaved() {
        if (unsavedBytesSaved > 0L) {
            val d = unsavedBytesSaved
            unsavedBytesSaved = 0L
            prefsManager.addDataBytesSaved(d)
        }
    }

    private fun exitToYouTube(returnToVideo: Boolean) {
        val vid = currentTrack?.videoId.orEmpty()
        val posSec = audioPlayer.currentPositionMs() / 1000
        saveHistory(force = true)
        flushDataSaved()
        audioPlayer.stop()
        BackgroundAudioService.stop(this)

        settings = settings.copy(audioOnlyMode = false)
        prefsManager.saveSettings(settings)

        val data = Intent().apply {
            if (returnToVideo && vid.isNotBlank()) {
                putExtra(EXTRA_RESUME_VIDEO_ID, vid)
                putExtra(EXTRA_RESUME_POS_SEC, posSec)
            }
        }
        setResult(Activity.RESULT_OK, data)
        finish()
    }

    // ---- AudioOnlyPlayer.Listener ----

    override fun onAudioStateChanged(isPlaying: Boolean, videoId: String, title: String) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (isPlaying) consecutiveStreamErrors = 0
            binding.musicProgressBar.visibility = View.GONE
            updatePlaybackVisuals(isPlaying)
            if (inBackground && settings.backgroundAudioEnabled) {
                BackgroundAudioService.update(this, currentTrack?.title ?: title, isPlaying)
            }
        }
    }

    override fun onAudioProgress(
        videoId: String,
        positionMs: Int,
        durationMs: Int,
        kbps: Int,
        isBuffering: Boolean
    ) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            binding.musicProgressBar.visibility = if (isBuffering) View.VISIBLE else View.GONE
            if (!userSeeking && durationMs > 0) {
                val pct = ((positionMs.toLong() * 1000L) / durationMs.toLong()).toInt().coerceIn(0, 1000)
                binding.seekMusicProgress.progress = pct
            }
            binding.tvMusicElapsed.text = WatchHistoryHelper.formatVideoDuration(positionMs / 1000)
            if (durationMs > 0) {
                binding.tvMusicDuration.text = WatchHistoryHelper.formatVideoDuration(durationMs / 1000)
            }
            val usedBytes = refreshDataCounters()
            val savePct = DataSaverHelper.estimateSavingsPercent(kbps)
            binding.tvMusicSubtitle.text = if (isBuffering) {
                "Data: ${formatBytes(usedBytes)} · ${getString(R.string.data_saver_loading)}"
            } else {
                "Data: ${formatBytes(usedBytes)} · ${kbps}k · ~${savePct}% saved"
            }
            saveHistory(force = false)
        }
    }

    override fun onAudioDataSavedTick(elapsedSeconds: Double, kbps: Int) {
        unsavedBytesSaved += DataSaverHelper.estimateBytesSaved(elapsedSeconds, kbps)
        val now = SystemClock.elapsedRealtime()
        if (now - lastDataSavedFlushMs >= 5_000L) {
            lastDataSavedFlushMs = now
            flushDataSaved()
        }
    }

    override fun onAudioCompleted(videoId: String) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            flushDataSaved()
            saveHistory(force = true)
            updatePlaybackVisuals(false)
            if (!settings.loopVideoEnabled) {
                playNextTrack()
            }
        }
    }

    override fun onAudioError(videoId: String) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            val t = currentTrack
            if (t != null && t.videoId == videoId) {
                tryNextAudioStream(t)
            }
        }
    }

    private class TrackListAdapter(
        private val onPlayClick: (MusicTrack) -> Unit,
        private val onLikeClick: (MusicTrack) -> Unit
    ) : RecyclerView.Adapter<TrackListAdapter.VH>() {

        private var items: List<MusicTrack> = emptyList()
        private var activeId: String = ""
        private var favCheck: (String) -> Boolean = { false }
        private var blockImages: Boolean = false
        private var goldTheme: Boolean = false
        private var isDark: Boolean = false

        fun submit(
            tracks: List<MusicTrack>,
            activeVideoId: String,
            isFav: (String) -> Boolean,
            blockImages: Boolean,
            goldTheme: Boolean,
            isDark: Boolean
        ) {
            this.items = tracks
            this.activeId = activeVideoId
            this.favCheck = isFav
            this.blockImages = blockImages
            this.goldTheme = goldTheme
            this.isDark = isDark
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemMusicTrackBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            val b = holder.binding
            val ctx = b.root.context
            val isCurrent = item.videoId == activeId
            val accent = if (goldTheme) LiquidGlassHelper.GOLD_ACCENT else ContextCompat.getColor(ctx, R.color.shield_active)
            val titleColor = when {
                isCurrent && goldTheme -> LiquidGlassHelper.GOLD_HIGHLIGHT
                goldTheme -> Color.parseColor("#FFF4C2")
                isCurrent && isDark -> Color.parseColor("#A7F3D0")
                isCurrent -> Color.parseColor("#065F46")
                else -> ContextCompat.getColor(ctx, R.color.text_primary)
            }
            val metaColor = when {
                goldTheme -> Color.parseColor("#C9B57C")
                isCurrent && !isDark -> Color.parseColor("#047857")
                else -> ContextCompat.getColor(ctx, R.color.text_secondary)
            }

            b.tvTrackTitle.text = item.title
            b.tvTrackTitle.setTextColor(titleColor)
            b.tvTrackMeta.text = listOf(item.channel, item.durationText)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { "Audio" }
            b.tvTrackMeta.setTextColor(metaColor)

            b.viewActiveBar.visibility = if (isCurrent) View.VISIBLE else View.GONE
            b.viewActiveBar.backgroundTintList = ColorStateList.valueOf(accent)

            b.trackItemRoot.setBackgroundResource(
                when {
                    isCurrent && goldTheme -> R.drawable.bg_music_track_active_gold
                    isCurrent && isDark -> R.drawable.bg_music_track_active_dark
                    isCurrent -> R.drawable.bg_music_track_active_light
                    goldTheme -> R.drawable.bg_gold_card
                    else -> R.drawable.bg_card_rounded
                }
            )
            b.ivTrackThumb.setImageResource(R.drawable.ic_music_note)
            if (!blockImages) {
                ThumbnailLoader.load(b.ivTrackThumb, item.thumbnailUrl, R.drawable.ic_music_note)
            }
            val fav = favCheck(item.videoId)
            b.btnTrackFavorite.setImageResource(
                if (fav) R.drawable.ic_favorite_filled else R.drawable.ic_favorite_border
            )
            val tint = if (fav) {
                if (goldTheme) LiquidGlassHelper.GOLD_ACCENT else Color.parseColor("#FF4E45")
            } else {
                ContextCompat.getColor(ctx, R.color.text_secondary)
            }
            b.btnTrackFavorite.imageTintList = ColorStateList.valueOf(tint)
            b.trackItemRoot.setOnClickListener { onPlayClick(item) }
            b.btnTrackFavorite.setOnClickListener { onLikeClick(item) }
        }

        override fun getItemCount(): Int = items.size

        class VH(val binding: ItemMusicTrackBinding) : RecyclerView.ViewHolder(binding.root)
    }

    companion object {
        const val EXTRA_INITIAL_VIDEO_ID = "extra_initial_video_id"
        const val EXTRA_INITIAL_TITLE = "extra_initial_title"
        const val EXTRA_INITIAL_START_SEC = "extra_initial_start_sec"
        const val EXTRA_RESUME_VIDEO_ID = "extra_resume_video_id"
        const val EXTRA_RESUME_POS_SEC = "extra_resume_pos_sec"

        private val CATEGORY_ITEMS = listOf(
            "Trending" to "trending new song official audio",
            "Hindi" to "latest hindi song official",
            "Bollywood" to "new bollywood single song",
            "Punjabi" to "latest punjabi song official",
            "Lo-Fi" to "lofi chill single track",
            "Workout" to "energetic workout song",
            "Devotional" to "bhajan devotional song",
            "English" to "new english pop single"
        )
    }
}
