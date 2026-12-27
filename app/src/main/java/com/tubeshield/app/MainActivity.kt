package com.tubeshield.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.PictureInPictureParams
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.util.Rational
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.Locale
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tubeshield.app.adblock.AdBlockBridge
import com.tubeshield.app.adblock.AdBlockBridgeListener
import com.tubeshield.app.adblock.AdBlockEngine
import com.tubeshield.app.data.AppSettings
import com.tubeshield.app.data.PrefsManager
import com.tubeshield.app.data.WatchHistoryItem
import com.tubeshield.app.data.WatchHistoryStore
import com.tubeshield.app.databinding.ActivityMainBinding
import com.tubeshield.app.download.DownloadResult
import com.tubeshield.app.download.GalleryDownloader
import com.tubeshield.app.download.InnertubeClientResolver
import com.tubeshield.app.download.VideoDownloadHelper
import com.tubeshield.app.download.VideoFormatOption
import com.tubeshield.app.player.AudioOnlyPlayer
import com.tubeshield.app.player.DataSaverHelper
import com.tubeshield.app.player.NativeVolumeBooster
import com.tubeshield.app.player.ShortsQualityHelper
import com.tubeshield.app.service.BackgroundAudioService
import com.tubeshield.app.sponsorblock.SponsorBlockClient
import com.tubeshield.app.ui.DashboardBottomSheet
import com.tubeshield.app.ui.LiquidGlassHelper
import com.tubeshield.app.ui.MotionHelper
import com.tubeshield.app.ui.ThumbnailLoader
import com.tubeshield.app.ui.WatchHistoryBottomSheet
import com.tubeshield.app.ui.ZoomMath
import com.tubeshield.app.util.Formatters
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class MainActivity :
    AppCompatActivity(),
    AdBlockBridgeListener,
    DashboardBottomSheet.Callback,
    WatchHistoryBottomSheet.Callback,
    AudioOnlyPlayer.Listener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefsManager: PrefsManager
    private lateinit var watchHistoryStore: WatchHistoryStore
    private lateinit var audioOnlyPlayer: AudioOnlyPlayer
    private val nativeVolumeBooster = NativeVolumeBooster()
    private val sponsorBlockClient = SponsorBlockClient()

    @Volatile
    private var currentSettings: AppSettings = AppSettings()

    private lateinit var adBlockCssText: String
    private lateinit var hideShortsCssText: String
    private lateinit var liquidGlassLightCssText: String
    private lateinit var liquidGlassDarkCssText: String
    private lateinit var goldenPremiumCssText: String
    private lateinit var motionCssText: String
    private lateinit var adBlockScriptText: String
    private lateinit var bgDocStartScriptText: String

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    @Volatile
    private var isVideoPlaying: Boolean = false
    @Volatile
    private var currentVideoTitle: String = "YouTube"
    @Volatile
    private var isInBackground: Boolean = false
    @Volatile
    private var bgSessionActive: Boolean = false
    @Volatile
    private var audioOnlyWebFallbackVideoId: String = ""
    private val audioCandidateQueue = ArrayDeque<VideoFormatOption>()
    private val audioTriedClients = LinkedHashSet<String>()
    private var audioStartSecHint: Int = 0
    private var audioTitleHint: String = ""
    private var audioChannelHint: String = ""
    private data class MusicTrack(val videoId: String, val title: String, val channel: String = "")
    private val musicQueue = mutableListOf<MusicTrack>()
    private val musicPlayedStack = ArrayDeque<MusicTrack>()
    private var musicShuffleEnabled: Boolean = false
    private var musicPlayerMinimized: Boolean = false
    @Volatile
    private var currentVideoId: String = ""
    @Volatile
    private var isShortsPage: Boolean = false
    @Volatile
    private var shortsFullscreenActive: Boolean = false
    private var lastBadgeCountShown: Long = -1L
    private var sponsorFetchJob: Job? = null
    private var audioResolveJob: Job? = null
    private var pendingDownload: PendingDownload? = null
    private var userSeekingAudio: Boolean = false
    private var pendingStartSecondsForVideoId: Pair<String, Int>? = null
    private var unsavedDataBytesBuffer: Long = 0L
    private var lastDataFlushMs: Long = 0L
    private var lastAudioHistorySaveMs: Long = 0L

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val badgeUpdatePending = java.util.concurrent.atomic.AtomicBoolean(false)
    private var baseTopBarHeightPx: Int = 0
    private val viewportResetRunnable = Runnable {
        resetWebViewportAfterFullscreen()
    }
    private val hideZoomPillRunnable = Runnable {
        binding.tvZoomPill.animate()
            .alpha(0f)
            .setDuration(220L)
            .withEndAction {
                binding.tvZoomPill.visibility = View.GONE
            }
            .start()
    }
    private val splashDismissRunnable = Runnable {
        dismissSplashOverlay()
    }
    private var activeUpdateBannerInfo: com.tubeshield.app.update.UpdateInfo? = null
    private var pendingUpdateBannerInfo: com.tubeshield.app.update.UpdateInfo? = null
    private var updateBannerCountdownAnim: android.animation.ObjectAnimator? = null
    private val dismissUpdateBannerRunnable = Runnable {
        hideUpdatePopupBanner()
    }
    private var dataMeterBaselineBytes: Long = -1L
    private var dataMeterPrevBytes: Long = -1L
    private var dataMeterPrevSampleMs: Long = 0L
    private var dataMeterSmoothedBps: Double = 0.0
    private var dataMeterLastTotalBytes: Long = 0L
    private var audioTrackStartBytes: Long = -1L
    private val dataMeterRunnable = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed || isInBackground || !currentSettings.showDataMetersEnabled) return
            sampleAndRenderDataMeters()
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

    private var pendingOpenMusicModeOnSplashEnd: Boolean = false

    private val musicModeLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            currentSettings = prefsManager.getSettings()
            applyWebViewImageBlocking()
            updateDataSaverPillUi()
            binding.webView.evaluateJavascript(
                "if (window.__tubeShieldSetAudioOnly) { window.__tubeShieldSetAudioOnly(false, false); }",
                null
            )
            val resumeId = result.data
                ?.getStringExtra(com.tubeshield.app.music.MusicModeActivity.EXTRA_RESUME_VIDEO_ID)
                .orEmpty()
                .trim()
            val resumePos = result.data
                ?.getIntExtra(com.tubeshield.app.music.MusicModeActivity.EXTRA_RESUME_POS_SEC, 0)
                ?: 0
            if (com.tubeshield.app.data.WatchHistoryHelper.isValidVideoId(resumeId)) {
                binding.webView.loadUrl(DataSaverHelper.buildSeekUrl(resumeId, resumePos))
            } else if (binding.webView.url.isNullOrBlank()) {
                binding.webView.loadUrl(HOME_URL)
            }
        }

    private val storagePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val pending = pendingDownload
            pendingDownload = null
            if (granted && pending != null) {
                executeGalleryDownload(pending.format, pending.title)
            } else if (!granted) {
                Toast.makeText(this, R.string.download_storage_denied, Toast.LENGTH_LONG).show()
            }
        }

    private var pendingAudioPermissionRequest: PermissionRequest? = null

    private val micPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val request = pendingAudioPermissionRequest
            pendingAudioPermissionRequest = null
            if (granted) {
                request?.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
            } else {
                request?.deny()
                Toast.makeText(this, R.string.voice_search_mic_denied, Toast.LENGTH_SHORT).show()
            }
        }

    private val voiceSearchLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isEmpty()) {
                Toast.makeText(this, R.string.voice_search_no_match, Toast.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            if (customView != null) {
                exitFullscreenVideo()
            }
            val searchUrl = "https://m.youtube.com/results?search_query=${Uri.encode(spoken)}"
            binding.webView.loadUrl(searchUrl)
        }

    private data class PendingDownload(
        val format: VideoFormatOption,
        val title: String
    )

    private val playbackControlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val command = intent?.getStringExtra(BackgroundAudioService.EXTRA_COMMAND) ?: return
            when (command) {
                BackgroundAudioService.CMD_PLAY -> {
                    bgSessionActive = true
                    if (currentSettings.audioOnlyMode && audioOnlyPlayer.isActiveFor(currentVideoId)) {
                        audioOnlyPlayer.play()
                    } else {
                        updateWebViewKeepAlive()
                        binding.webView.evaluateJavascript(
                            "if (window.__tubeShieldSetPlaying) { window.__tubeShieldSetPlaying(true); }",
                            null
                        )
                    }
                }
                BackgroundAudioService.CMD_PAUSE -> {
                    if (currentSettings.audioOnlyMode && audioOnlyPlayer.isActiveFor(currentVideoId)) {
                        audioOnlyPlayer.pause()
                    } else {
                        binding.webView.evaluateJavascript(
                            "if (window.__tubeShieldSetPlaying) { window.__tubeShieldSetPlaying(false); }",
                            null
                        )
                    }
                }
                BackgroundAudioService.CMD_STOP -> {
                    bgSessionActive = false
                    isVideoPlaying = false
                    if (audioOnlyPlayer.isActiveFor(currentVideoId)) {
                        audioOnlyPlayer.pause()
                    }
                    updateWebViewKeepAlive()
                    binding.webView.evaluateJavascript(
                        "if (window.__tubeShieldSetPlaying) { window.__tubeShieldSetPlaying(false); }",
                        null
                    )
                    if (isInBackground) {
                        nativeVolumeBooster.apply(currentSettings.volumeBoostPercent, active = false)
                        binding.webView.onPause()
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        prefsManager = PrefsManager(this)
        watchHistoryStore = WatchHistoryStore(this)
        audioOnlyPlayer = AudioOnlyPlayer(this, this)
        currentSettings = prefsManager.getSettings()
        nativeVolumeBooster.apply(currentSettings.volumeBoostPercent, active = true)
        AppCompatDelegate.setDefaultNightMode(
            if (currentSettings.darkModeEnabled) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        )

        super.onCreate(savedInstanceState)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupEdgeToEdgeInsets()
        enableHighRefreshRate()

        adBlockCssText = readRawResource(R.raw.adblock_styles)
        hideShortsCssText = readRawResource(R.raw.hide_shorts_styles)
        liquidGlassLightCssText = readRawResource(R.raw.liquid_glass_light)
        liquidGlassDarkCssText = readRawResource(R.raw.liquid_glass_dark)
        goldenPremiumCssText = readRawResource(R.raw.golden_premium)
        motionCssText = readRawResource(R.raw.motion_enhancements)
        adBlockScriptText = readRawResource(R.raw.adblock_script)
        bgDocStartScriptText = readRawResource(R.raw.background_play_doc_start)

        ContextCompat.registerReceiver(
            this,
            playbackControlReceiver,
            IntentFilter(BackgroundAudioService.ACTION_CONTROL_BROADCAST),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        setupTopBar()
        setupUpdatePopupBanner()
        setupAudioOnlyBar()
        setupWebView()
        setupFullscreenZoom()
        setupBackNavigation()
        applyAppTheme(currentSettings.darkModeEnabled)
        if (savedInstanceState == null) {
            playSplashScreenAnimation()
        } else {
            binding.splashOverlay.visibility = View.GONE
        }
        applyWebViewImageBlocking()
        updateDataSaverPillUi()
        setupDataMeters()
        updateWebViewKeepAlive()

        if (currentSettings.backgroundAudioEnabled) {
            requestNotificationPermissionIfNeeded()
        }

        val intentUrl = extractSupportedIntentUrl(intent)
        if (currentSettings.audioOnlyMode && intentUrl == null) {
            if (savedInstanceState == null) {
                pendingOpenMusicModeOnSplashEnd = true
            } else {
                openStandaloneMusicMode()
            }
        } else {
            binding.webView.loadUrl(intentUrl ?: HOME_URL)
        }

        mainHandler.postDelayed({
            if (!isFinishing && !isDestroyed) {
                maybeCheckForUpdatesOnLaunch()
            }
        }, 3250L)
    }

    private fun playSplashScreenAnimation() {
        val ctx = themedContext()
        val isGold = currentSettings.goldenThemeEnabled
        val bgColor = if (isGold) Color.parseColor("#0A0803") else ContextCompat.getColor(ctx, R.color.bg_primary)
        val titleColor = if (isGold) LiquidGlassHelper.GOLD_ACCENT else ContextCompat.getColor(ctx, R.color.text_primary)
        val subtitleColor = if (isGold) Color.parseColor("#C9B57C") else ContextCompat.getColor(ctx, R.color.text_secondary)
        val accentColor = if (isGold) LiquidGlassHelper.GOLD_ACCENT else Color.parseColor("#FF1A3A")
        val playTint = if (isGold) LiquidGlassHelper.GOLD_DARK_TEXT else Color.WHITE

        val overlay = binding.splashOverlay
        val content = binding.splashContent
        val halo = binding.splashGlowHalo
        val ripple = binding.splashRippleRing
        val logoCard = binding.splashLogoCard
        val playIcon = binding.splashLogoPlay
        val shimmer = binding.splashLogoShimmer
        val sparkleTop = binding.splashSparkleTopRight
        val sparkleBot = binding.splashSparkleBottomLeft
        val title = binding.tvSplashTitle
        val accentLine = binding.splashAccentLine
        val subtitle = binding.tvSplashSubtitle

        val density = resources.displayMetrics.density
        val easeOut = android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f)
        val elasticPop = android.view.animation.PathInterpolator(0.16f, 1f, 0.26f, 1.18f)
        val shimmerEase = android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f)

        overlay.setBackgroundColor(bgColor)
        overlay.alpha = 1f
        overlay.visibility = View.VISIBLE
        content.alpha = 1f
        content.scaleX = 1f
        content.scaleY = 1f

        halo.setBackgroundResource(
            if (isGold) R.drawable.bg_splash_glow_gold else R.drawable.bg_splash_glow_red
        )
        halo.alpha = 0f
        halo.scaleX = 0.4f
        halo.scaleY = 0.4f

        ripple.backgroundTintList = ColorStateList.valueOf(accentColor)
        ripple.alpha = 0f
        ripple.scaleX = 0.55f
        ripple.scaleY = 0.55f

        logoCard.setBackgroundResource(
            if (isGold) R.drawable.bg_splash_youtube_gold else R.drawable.bg_splash_youtube_red
        )
        logoCard.alpha = 0f
        logoCard.scaleX = 0.28f
        logoCard.scaleY = 0.28f
        logoCard.rotation = -16f

        playIcon.imageTintList = ColorStateList.valueOf(playTint)
        playIcon.alpha = 0f
        playIcon.scaleX = 0.2f
        playIcon.scaleY = 0.2f
        playIcon.translationX = -10f * density

        shimmer.translationX = -86f * density
        shimmer.alpha = if (isGold) 0.92f else 0.72f

        val sparkleColor = if (isGold) LiquidGlassHelper.GOLD_HIGHLIGHT else Color.parseColor("#FFD6DC")
        sparkleTop.imageTintList = ColorStateList.valueOf(sparkleColor)
        sparkleTop.alpha = 0f
        sparkleTop.scaleX = 0.1f
        sparkleTop.scaleY = 0.1f
        sparkleTop.rotation = -35f

        sparkleBot.imageTintList = ColorStateList.valueOf(sparkleColor)
        sparkleBot.alpha = 0f
        sparkleBot.scaleX = 0.1f
        sparkleBot.scaleY = 0.1f
        sparkleBot.rotation = 25f

        title.setTextColor(titleColor)
        title.alpha = 0f
        title.scaleX = 0.86f
        title.scaleY = 0.86f
        title.translationY = 16f * density

        accentLine.setBackgroundColor(accentColor)
        accentLine.alpha = 0f
        accentLine.scaleX = 0f

        subtitle.setTextColor(subtitleColor)
        subtitle.alpha = 0f
        subtitle.translationY = 12f * density

        // 1. Soft radial halo blooms behind the YouTube logo
        halo.animate()
            .alpha(0.95f)
            .scaleX(1.18f)
            .scaleY(1.18f)
            .setStartDelay(80L)
            .setDuration(620L)
            .setInterpolator(easeOut)
            .withLayer()
            .withEndAction {
                if (!isFinishing && !isDestroyed && overlay.visibility == View.VISIBLE) {
                    halo.animate()
                        .alpha(0.62f)
                        .scaleX(1.0f)
                        .scaleY(1.0f)
                        .setDuration(900L)
                        .setInterpolator(easeOut)
                        .start()
                }
            }
            .start()

        // 2. YouTube badge spins & springs in
        logoCard.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .rotation(0f)
            .setStartDelay(100L)
            .setDuration(640L)
            .setInterpolator(elasticPop)
            .withLayer()
            .start()

        // 3. Expanding shockwave ripple ring
        ripple.animate()
            .alpha(0.85f)
            .scaleX(0.95f)
            .scaleY(0.95f)
            .setStartDelay(240L)
            .setDuration(120L)
            .withEndAction {
                if (!isFinishing && !isDestroyed && overlay.visibility == View.VISIBLE) {
                    ripple.animate()
                        .alpha(0f)
                        .scaleX(2.15f)
                        .scaleY(2.15f)
                        .setDuration(680L)
                        .setInterpolator(easeOut)
                        .withLayer()
                        .start()
                }
            }
            .start()

        // 4. Inner Play triangle snaps in independently
        playIcon.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationX(0f)
            .setStartDelay(290L)
            .setDuration(480L)
            .setInterpolator(elasticPop)
            .withLayer()
            .start()

        // 5. Diagonal glossy shimmer sweep across the YouTube badge
        shimmer.animate()
            .translationX(92f * density)
            .setStartDelay(680L)
            .setDuration(680L)
            .setInterpolator(shimmerEase)
            .withLayer()
            .start()

        // 6. Twinkling corner sparkles
        sparkleTop.animate()
            .alpha(0.95f)
            .scaleX(1.0f)
            .scaleY(1.0f)
            .rotation(18f)
            .setStartDelay(620L)
            .setDuration(520L)
            .setInterpolator(elasticPop)
            .withEndAction {
                if (!isFinishing && !isDestroyed && overlay.visibility == View.VISIBLE) {
                    sparkleTop.animate()
                        .alpha(0.55f)
                        .scaleX(0.82f)
                        .scaleY(0.82f)
                        .rotation(48f)
                        .setDuration(1100L)
                        .setInterpolator(easeOut)
                        .start()
                }
            }
            .start()

        sparkleBot.animate()
            .alpha(0.88f)
            .scaleX(1.0f)
            .scaleY(1.0f)
            .rotation(-15f)
            .setStartDelay(780L)
            .setDuration(480L)
            .setInterpolator(elasticPop)
            .withEndAction {
                if (!isFinishing && !isDestroyed && overlay.visibility == View.VISIBLE) {
                    sparkleBot.animate()
                        .alpha(0.45f)
                        .scaleX(0.78f)
                        .scaleY(0.78f)
                        .rotation(-45f)
                        .setDuration(1050L)
                        .setInterpolator(easeOut)
                        .start()
                }
            }
            .start()

        // 7. "YouTube" wordmark glides up with smooth zoom
        title.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setStartDelay(520L)
            .setDuration(660L)
            .setInterpolator(easeOut)
            .withLayer()
            .start()

        // 8. Center-expanding glowing accent divider
        accentLine.animate()
            .alpha(0.88f)
            .scaleX(1f)
            .setStartDelay(880L)
            .setDuration(500L)
            .setInterpolator(easeOut)
            .withLayer()
            .start()

        // 9. "Developed by Pratik" graceful fade + drift
        subtitle.animate()
            .alpha(0.86f)
            .translationY(0f)
            .setStartDelay(1060L)
            .setDuration(600L)
            .setInterpolator(easeOut)
            .withLayer()
            .start()

        // Subtle living float pulse on the YouTube badge once landed
        mainHandler.postDelayed({
            if (!isFinishing && !isDestroyed && overlay.visibility == View.VISIBLE) {
                MotionHelper.startLogoFloatMotion(logoCard, true)
            }
        }, 760L)

        mainHandler.removeCallbacks(splashDismissRunnable)
        mainHandler.postDelayed(splashDismissRunnable, 2650L)
    }

    private fun dismissSplashOverlay() {
        if (isFinishing || isDestroyed) return
        val overlay = binding.splashOverlay
        if (overlay.visibility != View.VISIBLE) return
        val easeOutExit = android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f)

        MotionHelper.stopLogoFloatMotion(binding.splashLogoCard)
        binding.splashLogoCard.animate()
            .scaleX(1.14f)
            .scaleY(1.14f)
            .setDuration(400L)
            .setInterpolator(easeOutExit)
            .start()

        binding.splashContent.animate()
            .alpha(0f)
            .scaleX(1.05f)
            .scaleY(1.05f)
            .setDuration(420L)
            .setInterpolator(easeOutExit)
            .withLayer()
            .start()

        overlay.animate()
            .alpha(0f)
            .setDuration(460L)
            .setInterpolator(easeOutExit)
            .withLayer()
            .withEndAction {
                overlay.visibility = View.GONE
                if (pendingOpenMusicModeOnSplashEnd) {
                    pendingOpenMusicModeOnSplashEnd = false
                    openStandaloneMusicMode()
                } else {
                    val info = pendingUpdateBannerInfo
                    if (info != null) {
                        pendingUpdateBannerInfo = null
                        showUpdatePopupBanner(info)
                    }
                }
            }
            .start()
    }

    private fun openStandaloneMusicMode(videoId: String = "", title: String = "", startSec: Int = 0) {
        if (isFinishing || isDestroyed) return
        val intent = Intent(this, com.tubeshield.app.music.MusicModeActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            if (videoId.isNotBlank()) {
                putExtra(com.tubeshield.app.music.MusicModeActivity.EXTRA_INITIAL_VIDEO_ID, videoId)
                putExtra(com.tubeshield.app.music.MusicModeActivity.EXTRA_INITIAL_TITLE, title)
                putExtra(com.tubeshield.app.music.MusicModeActivity.EXTRA_INITIAL_START_SEC, startSec)
            }
        }
        musicModeLauncher.launch(intent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableHighRefreshRate()
        ViewCompat.requestApplyInsets(binding.rootContainer)
        binding.rootContainer.post {
            if (!isFinishing && !isDestroyed) {
                ViewCompat.requestApplyInsets(binding.rootContainer)
                if (customView == null) {
                    resetWebViewportAfterFullscreen()
                }
            }
        }
        if (customView == null) {
            mainHandler.removeCallbacks(viewportResetRunnable)
            mainHandler.postDelayed(viewportResetRunnable, 200L)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val deepLinkUrl = extractSupportedIntentUrl(intent)
        if (deepLinkUrl != null) {
            binding.webView.loadUrl(deepLinkUrl)
        } else if (prefsManager.getSettings().audioOnlyMode) {
            openStandaloneMusicMode()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val activePlaying = isVideoPlaying || audioOnlyPlayer.isPlaying
        if (!activePlaying) return

        if (currentSettings.backgroundAudioEnabled) {
            enterBackgroundAudioMode()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isInPictureInPictureMode && !currentSettings.audioOnlyMode) {
            try {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
                enterPictureInPictureMode(params)
            } catch (_: Exception) {
                // Device may not allow PiP in current state
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        binding.topBar.visibility = if (isInPictureInPictureMode || customView != null) {
            View.GONE
        } else {
            View.VISIBLE
        }
    }

    override fun onResume() {
        super.onResume()
        isInBackground = false
        bgSessionActive = false
        currentSettings = prefsManager.getSettings()
        val nativeActive = nativeVolumeBooster.apply(currentSettings.volumeBoostPercent, active = true)
        updateWebViewKeepAlive()
        if (!currentSettings.audioOnlyMode) {
            BackgroundAudioService.stop(this)
        }
        binding.webView.onResume()
        binding.webView.evaluateJavascript(
            "if (window.__tubeShieldOnAppBackgrounded) { window.__tubeShieldOnAppBackgrounded(false); } " +
                "if (window.__tubeShieldSetNativeBoostActive) { window.__tubeShieldSetNativeBoostActive($nativeActive); } " +
                "if (window.__tubeShieldSetShortsFullscreen) { window.__tubeShieldSetShortsFullscreen($shortsFullscreenActive); }",
            null
        )
        if (shortsFullscreenActive && isShortsPage && customView == null) {
            enterFullscreenSystemUi()
        }
        if (currentSettings.audioOnlyMode && audioOnlyPlayer.isActiveFor(currentVideoId)) {
            val iconRes = if (audioOnlyPlayer.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
            binding.btnAudioPlayPause.setImageResource(iconRes)
            binding.btnMiniPlayPause.setImageResource(iconRes)
            updateMusicToggleTints()
            updateAudioEqualizerUi(audioOnlyPlayer.isPlaying)
        }
        MotionHelper.startLogoFloatMotion(
            binding.ivShieldIcon,
            currentSettings.masterEnabled && currentSettings.animationsEnabled
        )
        updateDataMetersUi()
    }

    override fun onPause() {
        MotionHelper.stopLogoFloatMotion(binding.ivShieldIcon)
        stopAllMusicAnimations()
        mainHandler.removeCallbacks(dataMeterRunnable)
        isInBackground = true
        prefsManager.flushPendingStats()
        flushDataSavedBuffer()
        if (audioOnlyPlayer.isActiveFor(currentVideoId)) {
            saveAudioOnlyWatchHistory(force = true)
        } else {
            binding.webView.evaluateJavascript(
                "if (window.__tubeShieldFlushHistory) { window.__tubeShieldFlushHistory(); }",
                null
            )
        }
        val audioPlaying = audioOnlyPlayer.isPlaying || isVideoPlaying
        val keepAliveForBgAudio = currentSettings.backgroundAudioEnabled && (audioPlaying || bgSessionActive)
        if (keepAliveForBgAudio) {
            nativeVolumeBooster.apply(currentSettings.volumeBoostPercent, active = true)
            enterBackgroundAudioMode()
        } else {
            if (audioOnlyPlayer.isPlaying) {
                audioOnlyPlayer.pause()
            }
            nativeVolumeBooster.apply(currentSettings.volumeBoostPercent, active = false)
            updateWebViewKeepAlive()
            if (!isInPictureInPictureModeCompat()) {
                binding.webView.onPause()
            }
        }
        super.onPause()
    }

    override fun onDestroy() {
        MotionHelper.stopLogoFloatMotion(binding.ivShieldIcon)
        stopAllMusicAnimations()
        mainHandler.removeCallbacks(dataMeterRunnable)
        pendingAudioPermissionRequest?.deny()
        pendingAudioPermissionRequest = null
        sponsorFetchJob?.cancel()
        audioResolveJob?.cancel()
        mainHandler.removeCallbacks(hideZoomPillRunnable)
        mainHandler.removeCallbacks(viewportResetRunnable)
        mainHandler.removeCallbacks(splashDismissRunnable)
        mainHandler.removeCallbacks(dismissUpdateBannerRunnable)
        updateBannerCountdownAnim?.cancel()
        updateBannerCountdownAnim = null
        MotionHelper.stopLogoFloatMotion(binding.ivUpdateBannerIcon)
        binding.updatePopupBanner.animate().cancel()
        binding.tvUpdateBannerTitle.animate().cancel()
        binding.tvUpdateBannerSubtitle.animate().cancel()
        binding.btnUpdateBannerNow.animate().cancel()
        MotionHelper.stopLogoFloatMotion(binding.splashLogoCard)
        binding.splashOverlay.animate().cancel()
        binding.splashContent.animate().cancel()
        binding.splashGlowHalo.animate().cancel()
        binding.splashRippleRing.animate().cancel()
        binding.splashLogoCard.animate().cancel()
        binding.splashLogoPlay.animate().cancel()
        binding.splashLogoShimmer.animate().cancel()
        binding.splashSparkleTopRight.animate().cancel()
        binding.splashSparkleBottomLeft.animate().cancel()
        binding.splashAccentLine.animate().cancel()
        binding.tvSplashTitle.animate().cancel()
        binding.tvSplashSubtitle.animate().cancel()
        if (audioOnlyPlayer.isActiveFor(currentVideoId)) {
            saveAudioOnlyWatchHistory(force = true)
        }
        flushDataSavedBuffer()
        audioOnlyPlayer.release()
        prefsManager.flushPendingStats()
        watchHistoryStore.flushBlocking()
        nativeVolumeBooster.release()
        bgSessionActive = false
        updateWebViewKeepAlive()
        if (!currentSettings.audioOnlyMode) {
            BackgroundAudioService.stop(this)
        }
        try {
            unregisterReceiver(playbackControlReceiver)
        } catch (_: Exception) {}
        binding.webView.apply {
            stopLoading()
            removeJavascriptInterface(JS_BRIDGE_NAME)
            destroy()
        }
        super.onDestroy()
    }

    private fun enterBackgroundAudioMode() {
        bgSessionActive = true
        updateWebViewKeepAlive()
        binding.webView.evaluateJavascript(
            "if (window.__tubeShieldOnAppBackgrounded) { window.__tubeShieldOnAppBackgrounded(true); }",
            null
        )
        // Always start foreground service (even if user muted notifications) so Android keeps playback alive.
        BackgroundAudioService.start(this, currentVideoTitle, isVideoPlaying || audioOnlyPlayer.isPlaying)
    }

    private fun updateWebViewKeepAlive() {
        binding.webView.keepAliveInBackground =
            currentSettings.backgroundAudioEnabled && (isVideoPlaying || (isInBackground && bgSessionActive))
    }

    private fun setupTopBar() {
        val animEnabled = { currentSettings.animationsEnabled }
        val hapticsEnabled = { currentSettings.hapticsEnabled }
        listOf(
            binding.btnShieldDashboard,
            binding.btnHistory,
            binding.btnMic,
            binding.btnDownload,
            binding.btnBack,
            binding.btnForward,
            binding.btnReload,
            binding.btnHome,
            binding.btnShortsQuality,
            binding.btnShortsFullscreen,
            binding.tvZoomPill
        ).forEach { v ->
            MotionHelper.attachPressSpring(v, animEnabled, hapticsEnabled)
        }

        binding.btnShieldDashboard.setOnClickListener {
            openDashboard()
        }
        binding.btnMic.setOnClickListener {
            launchVoiceSearch()
        }
        binding.btnHistory.setOnClickListener {
            openWatchHistory()
        }
        binding.btnDownload.setOnClickListener {
            onDownloadButtonClicked()
        }
        binding.btnBack.setOnClickListener {
            if (binding.webView.canGoBack()) {
                binding.webView.goBack()
            }
        }
        binding.btnForward.setOnClickListener {
            if (binding.webView.canGoForward()) {
                binding.webView.goForward()
            }
        }
        binding.btnReload.setOnClickListener {
            binding.webView.reload()
        }
        binding.btnHome.setOnClickListener {
            binding.webView.loadUrl(HOME_URL)
        }
        binding.btnShortsQuality.setOnClickListener {
            openQualityPicker(isShorts = true)
        }
        binding.btnShortsFullscreen.setOnClickListener {
            setShortsFullscreen(!shortsFullscreenActive)
        }
        updateDownloadButtonTint()
        updateShortsQualityPill(isShortsPage)
    }

    private fun updateShortsQualityPill(isShorts: Boolean) {
        isShortsPage = isShorts
        if (!isShorts && shortsFullscreenActive) {
            setShortsFullscreen(false)
        }
        val label = ShortsQualityHelper.shortBadgeLabel(currentSettings.preferredShortsQuality)
        binding.btnShortsQuality.text = "$label ▾"
        MotionHelper.animatePillVisibility(
            binding.shortsControlsRow,
            show = isShorts && customView == null,
            enabled = currentSettings.animationsEnabled
        )
    }

    private fun setShortsFullscreen(active: Boolean) {
        if (shortsFullscreenActive == active) return
        shortsFullscreenActive = active
        if (active) {
            binding.topBar.visibility = View.GONE
            binding.dividerBar.visibility = View.GONE
            binding.btnShortsFullscreen.setImageResource(R.drawable.ic_fullscreen_exit)
            binding.btnShortsFullscreen.contentDescription = getString(R.string.shorts_exit_fullscreen)
            enterFullscreenSystemUi()
        } else {
            binding.topBar.visibility = View.VISIBLE
            binding.dividerBar.visibility = View.VISIBLE
            binding.btnShortsFullscreen.setImageResource(R.drawable.ic_fullscreen)
            binding.btnShortsFullscreen.contentDescription = getString(R.string.shorts_fullscreen)
            if (customView == null) {
                exitFullscreenSystemUi()
            }
        }
        binding.webView.evaluateJavascript(
            "if (window.__tubeShieldSetShortsFullscreen) { window.__tubeShieldSetShortsFullscreen($active); }",
            null
        )
        updateGoldenStarsUi()
        updateDataMetersUi()
        ViewCompat.requestApplyInsets(binding.rootContainer)
    }

    private fun shouldShowGoldenStars(): Boolean {
        return currentSettings.liquidGlassEnabled &&
            currentSettings.goldenStarsEnabled &&
            currentVideoId.isBlank() &&
            !isShortsPage &&
            customView == null &&
            !shortsFullscreenActive
    }

    private fun updateGoldenStarsUi() {
        binding.goldenStarsOverlay.setStarsActive(
            active = shouldShowGoldenStars(),
            isLightMode = !currentSettings.darkModeEnabled && !currentSettings.goldenThemeEnabled
        )
    }

    private fun setupDataMeters() {
        binding.gaugeDataTotal.configure(label = "DATA", speedMode = false)
        binding.gaugeDataSpeed.configure(label = "SPEED", speedMode = true)
        binding.gaugeDataTotal.applyTheme(
            goldTheme = currentSettings.goldenThemeEnabled,
            isDark = currentSettings.darkModeEnabled
        )
        binding.gaugeDataSpeed.applyTheme(
            goldTheme = currentSettings.goldenThemeEnabled,
            isDark = currentSettings.darkModeEnabled
        )

        val initialBytes = readUidTotalBytes()
        if (initialBytes >= 0L) {
            dataMeterBaselineBytes = initialBytes
            dataMeterPrevBytes = initialBytes
        }
        dataMeterPrevSampleMs = android.os.SystemClock.elapsedRealtime()

        MotionHelper.attachPressSpring(
            binding.dataMetersOverlay,
            { currentSettings.animationsEnabled },
            { currentSettings.hapticsEnabled }
        )
        binding.dataMetersOverlay.setOnClickListener {
            val totalTxt = formatHumanBytes(dataMeterLastTotalBytes)
            val speedTxt = formatHumanSpeed(dataMeterSmoothedBps.toLong())
            Toast.makeText(
                this,
                getString(R.string.data_meters_toast, totalTxt, speedTxt),
                Toast.LENGTH_SHORT
            ).show()
        }
        updateDataMetersUi()
    }

    private fun readUidTotalBytes(): Long {
        return try {
            val uid = android.os.Process.myUid()
            val rx = android.net.TrafficStats.getUidRxBytes(uid)
            val tx = android.net.TrafficStats.getUidTxBytes(uid)
            if (rx < 0L || tx < 0L) -1L else (rx + tx)
        } catch (_: Exception) {
            -1L
        }
    }

    private fun updateDataMetersUi() {
        val show = currentSettings.showDataMetersEnabled && customView == null && !shortsFullscreenActive
        binding.dataMetersOverlay.visibility = if (show) View.VISIBLE else View.GONE
        mainHandler.removeCallbacks(dataMeterRunnable)
        if (show && !isInBackground && !isFinishing && !isDestroyed) {
            sampleAndRenderDataMeters()
            mainHandler.postDelayed(dataMeterRunnable, 1000L)
        }
    }

    private fun sampleAndRenderDataMeters() {
        val nowMs = android.os.SystemClock.elapsedRealtime()
        val nowBytes = readUidTotalBytes()
        if (nowBytes >= 0L) {
            if (dataMeterBaselineBytes < 0L) {
                dataMeterBaselineBytes = nowBytes
                dataMeterPrevBytes = nowBytes
                dataMeterPrevSampleMs = nowMs
            }
            val totalUsed = (nowBytes - dataMeterBaselineBytes).coerceAtLeast(0L)
            dataMeterLastTotalBytes = totalUsed

            val dtSec = ((nowMs - dataMeterPrevSampleMs) / 1000.0).coerceAtLeast(0.25)
            val deltaBytes = (nowBytes - dataMeterPrevBytes).coerceAtLeast(0L)
            val instantBps = deltaBytes / dtSec
            dataMeterSmoothedBps = if (instantBps <= 10.0 && dataMeterSmoothedBps < 200.0) {
                0.0
            } else {
                dataMeterSmoothedBps * 0.45 + instantBps * 0.55
            }
            dataMeterPrevBytes = nowBytes
            dataMeterPrevSampleMs = nowMs

            // Log-scaled arcs so both light Audio-Only (48k) and heavy HD video move smoothly
            val mbUsed = totalUsed / (1024.0 * 1024.0)
            val totalProgress = (kotlin.math.log10(1.0 + mbUsed) / kotlin.math.log10(1.0 + 1024.0)).toFloat()
            val (tVal, tUnit) = formatCompactData(totalUsed)
            binding.gaugeDataTotal.setReading(totalProgress, tVal, tUnit)

            val kbpsSpeed = dataMeterSmoothedBps / 1024.0
            val speedProgress = (kotlin.math.log10(1.0 + kbpsSpeed) / kotlin.math.log10(1.0 + 20480.0)).toFloat()
            val (sVal, sUnit) = formatCompactSpeed(dataMeterSmoothedBps.toLong())
            binding.gaugeDataSpeed.setReading(speedProgress, sVal, sUnit)
            if (currentSettings.audioOnlyMode && binding.audioOnlyBar.visibility == View.VISIBLE) {
                updateMusicDataUsedUi(nowBytes)
            }
        }
    }

    private fun formatCompactData(bytes: Long): Pair<String, String> {
        return when {
            bytes < 1024L -> bytes.toString() to "B"
            bytes < 1024L * 1024L -> (bytes / 1024L).toString() to "KB"
            bytes < 10L * 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f", bytes / (1024.0 * 1024.0)) to "MB"
            bytes < 1024L * 1024L * 1024L -> (bytes / (1024L * 1024L)).toString() to "MB"
            else -> String.format(java.util.Locale.US, "%.1f", bytes / (1024.0 * 1024.0 * 1024.0)) to "GB"
        }
    }

    private fun formatCompactSpeed(bps: Long): Pair<String, String> {
        return when {
            bps < 1024L -> "0" to "K/s"
            bps < 1024L * 1024L -> (bps / 1024L).toString() to "K/s"
            bps < 10L * 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f", bps / (1024.0 * 1024.0)) to "M/s"
            else -> (bps / (1024L * 1024L)).toString() to "M/s"
        }
    }

    private fun formatHumanBytes(bytes: Long): String {
        val (v, u) = formatCompactData(bytes)
        return "$v $u"
    }

    private fun formatHumanSpeed(bps: Long): String {
        return when {
            bps < 1024L -> "0 KB/s"
            bps < 1024L * 1024L -> "${bps / 1024L} KB/s"
            else -> String.format(java.util.Locale.US, "%.1f MB/s", bps / (1024.0 * 1024.0))
        }
    }

    private fun openQualityPicker(isShorts: Boolean) {
        val jsCall = if (isShorts) {
            "window.__tubeShieldGetQualityInfo ? window.__tubeShieldGetQualityInfo(true) : ''"
        } else {
            "window.__tubeShieldGetQualityInfo ? window.__tubeShieldGetQualityInfo(false) : ''"
        }
        binding.webView.evaluateJavascript(jsCall) { raw ->
            if (isFinishing || isDestroyed) return@evaluateJavascript
            val jsonText = decodeJsStringResult(raw)
            val info = try {
                if (jsonText.isNotBlank()) JSONObject(jsonText) else null
            } catch (_: Exception) {
                null
            }
            val fallback = if (isShorts) ShortsQualityHelper.PRESET_OPTIONS else ShortsQualityHelper.VIDEO_PRESET_OPTIONS
            val options = ShortsQualityHelper.parseAvailableOptions(info?.optJSONArray("available"), fallback)
            val currentPref = ShortsQualityHelper.normalizeId(
                if (isShorts) currentSettings.preferredShortsQuality else currentSettings.preferredVideoQuality
            )
            val currentPlaying = info?.optString("current", "")?.trim().orEmpty()
            val selectedId = if (currentPref != "auto") currentPref else ShortsQualityHelper.normalizeId(currentPlaying)
            val checkedIndex = options.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
            val labels = options.map { it.label }.toTypedArray()

            MaterialAlertDialogBuilder(this)
                .setTitle(if (isShorts) R.string.shorts_quality_title else R.string.video_quality_title)
                .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                    val chosen = options[which]
                    if (isShorts) {
                        applyAndSaveShortsQuality(chosen.id, chosen.label)
                    } else {
                        applyAndSaveVideoQuality(chosen.id, chosen.label)
                    }
                    dialog.dismiss()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun applyAndSaveVideoQuality(qualityId: String, displayLabel: String? = null) {
        val normalized = ShortsQualityHelper.normalizeId(qualityId)
        val updated = currentSettings.copy(preferredVideoQuality = normalized)
        currentSettings = updated
        prefsManager.saveSettings(updated)

        val safeId = JSONObject.quote(normalized)
        binding.webView.evaluateJavascript(
            "if (window.__tubeShieldApplyVideoQuality) { window.__tubeShieldApplyVideoQuality($safeId); }",
            null
        )
        val label = displayLabel ?: ShortsQualityHelper.labelFor(normalized)
        Toast.makeText(this, getString(R.string.video_quality_applied, label), Toast.LENGTH_SHORT).show()
    }

    private fun applyAndSaveShortsQuality(qualityId: String, displayLabel: String? = null) {
        val normalized = ShortsQualityHelper.normalizeId(qualityId)
        val updated = currentSettings.copy(preferredShortsQuality = normalized)
        currentSettings = updated
        prefsManager.saveSettings(updated)
        updateShortsQualityPill(isShortsPage)

        val safeId = JSONObject.quote(normalized)
        binding.webView.evaluateJavascript(
            "if (window.__tubeShieldApplyShortsQuality) { window.__tubeShieldApplyShortsQuality($safeId); }",
            null
        )
        val label = displayLabel ?: ShortsQualityHelper.labelFor(normalized)
        Toast.makeText(this, getString(R.string.shorts_quality_applied, label), Toast.LENGTH_SHORT).show()
    }

    private fun applyAndSavePlaybackSpeed(speed: Float) {
        val normalized = ShortsQualityHelper.normalizeSpeed(speed)
        val updated = currentSettings.copy(defaultPlaybackSpeed = normalized)
        currentSettings = updated
        prefsManager.saveSettings(updated)
        binding.webView.evaluateJavascript(
            "if (window.__tubeShieldSetPlaybackSpeed) { window.__tubeShieldSetPlaybackSpeed($normalized); }",
            null
        )
        Toast.makeText(
            this,
            getString(R.string.playback_speed_applied, ShortsQualityHelper.formatSpeedLabel(normalized)),
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun updateDownloadButtonTint() {
        val ctx = themedContext()
        val color = when {
            currentSettings.goldenThemeEnabled && currentVideoId.isNotBlank() -> LiquidGlassHelper.GOLD_ACCENT
            currentSettings.goldenThemeEnabled -> Color.parseColor("#E5C76B")
            currentVideoId.isNotBlank() -> ContextCompat.getColor(ctx, R.color.shield_active)
            else -> ContextCompat.getColor(ctx, R.color.text_secondary)
        }
        binding.btnDownload.imageTintList = ColorStateList.valueOf(color)
        binding.btnDownload.alpha = if (currentVideoId.isNotBlank()) 1f else 0.7f
    }

    private fun onDownloadButtonClicked() {
        binding.webView.evaluateJavascript(
            "window.__tubeShieldGetDownloadInfo ? window.__tubeShieldGetDownloadInfo() : ''",
            { rawResult ->
                if (isFinishing || isDestroyed) return@evaluateJavascript
                val jsonText = decodeJsStringResult(rawResult)
                if (jsonText.isBlank()) {
                    Toast.makeText(this, R.string.download_open_video_first, Toast.LENGTH_SHORT).show()
                    return@evaluateJavascript
                }

                val info = try {
                    JSONObject(jsonText)
                } catch (_: Exception) {
                    null
                }
                if (info == null) {
                    Toast.makeText(this, R.string.download_open_video_first, Toast.LENGTH_SHORT).show()
                    return@evaluateJavascript
                }

                val videoId = info.optString("videoId", "").trim()
                val title = info.optString("title", currentVideoTitle).trim().ifBlank { "YouTube Video" }
                val pageUrl = info.optString("pageUrl", binding.webView.url ?: HOME_URL)
                val formatsJson = info.optJSONArray("formats")?.toString()
                val rawWebFormats = VideoDownloadHelper.parseFormatsJson(formatsJson, videoId)
                val webResolved = VideoDownloadHelper.buildResolvedFormats(
                    progressiveVideos = rawWebFormats.filter { !it.isAudioOnly && !it.isAdaptiveVideoOnly },
                    adaptiveVideos = rawWebFormats.filter { !it.isAudioOnly && it.isAdaptiveVideoOnly },
                    adaptiveAudios = rawWebFormats.filter { it.isAudioOnly }
                )
                val webFallback = if (!webResolved.isEmpty) {
                    webResolved.allOptions
                } else {
                    rawWebFormats.filter { !it.isAdaptiveVideoOnly }
                }

                if (videoId.isBlank() && webFallback.isEmpty()) {
                    Toast.makeText(this, R.string.download_open_video_first, Toast.LENGTH_SHORT).show()
                    return@evaluateJavascript
                }

                if (videoId.isBlank()) {
                    showQualityPickerDialog(title, webFallback, pageUrl)
                    return@evaluateJavascript
                }

                binding.btnDownload.isEnabled = false
                Toast.makeText(this, "Finding Video & Audio qualities…", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val resolved = InnertubeClientResolver.fetchAllFormats(
                        videoId = videoId,
                        stopOnFirstRichSuccess = true
                    )
                    binding.btnDownload.isEnabled = true
                    if (isFinishing || isDestroyed) return@launch

                    val chosen = when {
                        !resolved.isEmpty -> resolved.allOptions
                        webFallback.isNotEmpty() -> webFallback
                        else -> emptyList()
                    }

                    if (chosen.isEmpty()) {
                        showDownloadUnavailableDialog(title, pageUrl)
                    } else {
                        showQualityPickerDialog(title, chosen, pageUrl)
                    }
                }
            }
        )
    }

    private fun showQualityPickerDialog(
        title: String,
        formats: List<VideoFormatOption>,
        pageUrl: String
    ) {
        // Order Videos best-first, then Audio-only best-first so the picker is easy to scan.
        val ordered = formats.filter { !it.isAudioOnly } + formats.filter { it.isAudioOnly }
        val labels = ordered.map { it.displayLabel }.toTypedArray()
        val hasAudio = ordered.any { it.isAudioOnly }
        val dialogTitle = if (hasAudio) {
            getString(R.string.download_picker_title)
        } else {
            getString(R.string.download_video)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(dialogTitle)
            .setItems(labels) { _, which ->
                val selected = ordered.getOrNull(which) ?: return@setItems
                requestStorageAndDownload(selected, title)
            }
            .setNeutralButton(R.string.download_share_link) { _, _ ->
                shareVideoLink(title, pageUrl)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showDownloadUnavailableDialog(title: String, pageUrl: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.download_unavailable_title)
            .setMessage(R.string.download_unavailable_message)
            .setPositiveButton(R.string.download_share_link) { _, _ ->
                shareVideoLink(title, pageUrl)
            }
            .setNeutralButton(R.string.download_copy_link) { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("YouTube Link", pageUrl))
                Toast.makeText(this, R.string.download_link_copied, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun shareVideoLink(title: String, pageUrl: String) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, pageUrl)
        }
        try {
            startActivity(Intent.createChooser(shareIntent, title))
        } catch (_: Exception) {}
    }

    private fun requestStorageAndDownload(format: VideoFormatOption, title: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingDownload = PendingDownload(format, title)
                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                return
            }
        }
        requestNotificationPermissionIfNeeded()
        executeGalleryDownload(format, title)
    }

    private fun executeGalleryDownload(format: VideoFormatOption, title: String) {
        val startMsg = if (format.isAudioOnly) {
            getString(R.string.download_started_audio)
        } else {
            getString(R.string.download_started)
        }
        Toast.makeText(this, startMsg, Toast.LENGTH_SHORT).show()
        val ua = binding.webView.settings.userAgentString ?: "Mozilla/5.0"
        lifecycleScope.launch {
            when (val result = GalleryDownloader.downloadToGallery(this@MainActivity, format, title, ua)) {
                is DownloadResult.Success -> {
                    val savedRes = if (result.isAudio) R.string.download_saved_audio else R.string.download_saved
                    Toast.makeText(this@MainActivity, savedRes, Toast.LENGTH_LONG).show()
                }
                is DownloadResult.Failure -> {
                    Toast.makeText(
                        this@MainActivity,
                        result.message.ifBlank { getString(R.string.download_failed) },
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun decodeJsStringResult(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return try {
            // evaluateJavascript wraps returned strings in JSON quotes
            org.json.JSONTokener(raw).nextValue() as? String ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val wv = binding.webView
        wv.setBackgroundColor(ContextCompat.getColor(this, R.color.bg_primary))
        wv.overScrollMode = View.OVER_SCROLL_NEVER
        wv.isNestedScrollingEnabled = true

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = true
            }
            cacheMode = WebSettings.LOAD_DEFAULT
            // Standard mobile Chrome user-agent without "wv" marker for full YouTube features
            userAgentString = buildCleanMobileUserAgent(userAgentString)
        }

        // Keep renderer process alive/unthrottled for background audio playback
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
            } catch (_: Exception) {}
        }

        // Prevent Android OS dark mode from force-darkening YouTube when TubeShield is in Light Mode
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                wv.isForceDarkAllowed = false
            } catch (_: Exception) {}
        }

        // Match WebView algorithmic darkening / legacy force-dark to TubeShield's Light/Dark setting
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            try {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(wv.settings, currentSettings.darkModeEnabled)
            } catch (_: Exception) {}
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
            WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)
        ) {
            try {
                @Suppress("DEPRECATION")
                WebSettingsCompat.setForceDark(
                    wv.settings,
                    if (currentSettings.darkModeEnabled) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF
                )
            } catch (_: Exception) {}
        }

        // Inject Page Visibility API spoof + matchMedia theme override synchronously before YouTube loads
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                val initFlags =
                    "window.__tubeShieldBgEnabled = ${currentSettings.backgroundAudioEnabled};\n" +
                        "window.__tubeShieldDarkMode = ${currentSettings.darkModeEnabled};\n"
                WebViewCompat.addDocumentStartJavaScript(
                    wv,
                    initFlags + bgDocStartScriptText,
                    setOf("https://m.youtube.com", "https://www.youtube.com", "https://youtube.com", "https://*.youtube.com")
                )
            } catch (_: Exception) {}
        }

        wv.addJavascriptInterface(AdBlockBridge(this), JS_BRIDGE_NAME)

        wv.webViewClient = object : WebViewClient() {

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val settings = currentSettings
                val url = request?.url?.toString()
                if (settings.audioOnlyMode && url != null) {
                    val blockMedia = audioOnlyWebFallbackVideoId != currentVideoId || currentVideoId.isBlank()
                    if (DataSaverHelper.shouldBlockForDataSaver(
                            rawUrl = url,
                            audioOnlyEnabled = true,
                            blockMediaStreams = blockMedia,
                            blockImages = settings.dataSaverBlockImages,
                            blockVideoOnly = true
                        )
                    ) {
                        return AdBlockEngine.createEmptyResponse(isJson = false)
                    }
                }
                if (settings.masterEnabled && settings.blockAdRequestsAndBanners) {
                    val decision = AdBlockEngine.evaluateUrl(url)
                    if (decision.blocked) {
                        prefsManager.recordNetworkBlock(decision.reason)
                        scheduleBadgeUpdate()
                        return AdBlockEngine.createEmptyResponse(decision.isJsonResponse)
                    }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase() ?: ""
                if (scheme != "http" && scheme != "https") {
                    // Block javascript:, file:, content:, data:, intent: hijacks from embedded web content.
                    return true
                }

                val host = uri.host?.lowercase() ?: ""
                val stayInApp = scheme == "https" && (
                    AdBlockEngine.isYouTubeHost(host) ||
                        host == "youtu.be" ||
                        host == "accounts.google.com" ||
                        host == "accounts.youtube.com" ||
                        host == "myaccount.google.com" ||
                        host.endsWith(".googleusercontent.com") ||
                        host.endsWith(".gstatic.com") ||
                        host == "consent.youtube.com" ||
                        host == "consent.google.com"
                    )

                return if (stayInApp) {
                    false
                } else {
                    try {
                        startActivity(
                            Intent(Intent.ACTION_VIEW, uri).apply {
                                addCategory(Intent.CATEGORY_BROWSABLE)
                            }
                        )
                    } catch (_: Exception) {}
                    true
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                binding.progressBar.visibility = View.VISIBLE
                updateNavButtons()
                if (AdBlockEngine.isYouTubeOrRelatedUrl(url)) {
                    injectAdBlockEngine(view)
                }
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view, url)
                if (AdBlockEngine.isYouTubeOrRelatedUrl(url)) {
                    ensureAdBlockEngineInjected(view)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                MotionHelper.animateProgress(binding.progressBar, 100, currentSettings.animationsEnabled)
                updateNavButtons()
                if (AdBlockEngine.isYouTubeOrRelatedUrl(url)) {
                    ensureAdBlockEngineInjected(view)
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                MotionHelper.animateProgress(binding.progressBar, newProgress, currentSettings.animationsEnabled)
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback

                if (shortsFullscreenActive) {
                    setShortsFullscreen(false)
                }
                binding.mainContent.visibility = View.GONE
                binding.shortsControlsRow.visibility = View.GONE
                updateGoldenStarsUi()
                updateDataMetersUi()
                window.decorView.setBackgroundColor(Color.BLACK)
                binding.rootContainer.setBackgroundColor(Color.BLACK)
                binding.fullscreenContainer.apply {
                    visibility = View.VISIBLE
                    // Insert at index 0 so tvZoomPill stays floating above the video surface
                    addView(
                        view,
                        0,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                    nativeFallbackView = view
                    // Always scale the native fullscreen view directly on the GPU so SurfaceView/hardware
                    // video overlays zoom reliably with zero WebView IPC lag or unscaled black bars.
                    useNativeFallback = true
                    resetZoom(animated = false)
                }
                binding.tvZoomPill.bringToFront()
                enterFullscreenSystemUi()
                ViewCompat.requestApplyInsets(binding.rootContainer)
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                fetchFullscreenVideoAspect()
                // Clear any prior DOM transform so we never double-scale
                binding.webView.evaluateJavascript(
                    "if (window.__tubeShieldSetVideoZoom) { window.__tubeShieldSetVideoZoom(1.0, 0, 0); }",
                    null
                )
                showZoomPill("Pinch to zoom · Fit", 2400L)
            }

            override fun onHideCustomView() {
                exitFullscreenVideo()
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val origin = request.origin
                val host = origin?.host?.lowercase(Locale.ROOT).orEmpty()
                val isTrustedYouTube = origin?.scheme.equals("https", ignoreCase = true) &&
                    (host == "youtube.com" || host.endsWith(".youtube.com"))
                val wantsAudio = request.resources?.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE) == true

                if (!isTrustedYouTube || !wantsAudio) {
                    request.deny()
                    return
                }

                runOnUiThread {
                    if (isFinishing || isDestroyed) {
                        request.deny()
                        return@runOnUiThread
                    }
                    val granted = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                    } else {
                        pendingAudioPermissionRequest?.deny()
                        pendingAudioPermissionRequest = request
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest?) {
                if (request != null && pendingAudioPermissionRequest == request) {
                    pendingAudioPermissionRequest = null
                }
            }
        }
    }

    private fun setupFullscreenZoom() {
        binding.fullscreenContainer.onZoomChanged = { scale, _, _, fillScale, showBadge ->
            if (showBadge) {
                showZoomPill(ZoomMath.formatZoomLabel(scale, fillScale), 2400L)
            }
        }

        binding.tvZoomPill.setOnClickListener {
            binding.fullscreenContainer.toggleFitFill()
        }
    }

    private fun fetchFullscreenVideoAspect() {
        binding.webView.evaluateJavascript(
            "window.__tubeShieldGetVideoAspect ? window.__tubeShieldGetVideoAspect() : ''"
        ) { raw ->
            val aspect = decodeJsStringResult(raw).toFloatOrNull()
            if (aspect != null && aspect > 0.2f && aspect < 5.0f) {
                binding.fullscreenContainer.videoAspectRatio = aspect
            }
        }
    }

    private fun showZoomPill(label: String, hideDelayMs: Long = 1700L) {
        mainHandler.removeCallbacks(hideZoomPillRunnable)
        binding.tvZoomPill.animate().cancel()
        binding.tvZoomPill.text = label
        binding.tvZoomPill.alpha = 1f
        binding.tvZoomPill.visibility = View.VISIBLE
        binding.tvZoomPill.bringToFront()
        mainHandler.postDelayed(hideZoomPillRunnable, hideDelayMs)
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> exitFullscreenVideo()
                    shortsFullscreenActive -> setShortsFullscreen(false)
                    binding.webView.canGoBack() -> binding.webView.goBack()
                    else -> finish()
                }
            }
        })
    }

    private fun setupEdgeToEdgeInsets() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                window.isNavigationBarContrastEnforced = false
            } catch (_: Exception) {}
        }

        baseTopBarHeightPx = binding.topBar.layoutParams.height.takeIf { it > 0 } ?: dpToPx(48)

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())

            val desiredTopBarHeight = baseTopBarHeightPx + bars.top
            if (binding.topBar.paddingTop != bars.top ||
                binding.topBar.layoutParams.height != desiredTopBarHeight
            ) {
                binding.topBar.updatePadding(top = bars.top)
                binding.topBar.updateLayoutParams<ViewGroup.LayoutParams> {
                    height = desiredTopBarHeight
                }
            }

            val bottomPad = if (shortsFullscreenActive) {
                maxOf(ime.bottom, 0)
            } else {
                maxOf(bars.bottom, ime.bottom)
            }
            if (binding.mainContent.paddingLeft != bars.left ||
                binding.mainContent.paddingRight != bars.right ||
                binding.mainContent.paddingBottom != bottomPad
            ) {
                binding.mainContent.updatePadding(
                    left = bars.left,
                    top = 0,
                    right = bars.right,
                    bottom = bottomPad
                )
            }

            val shortsTop = if (shortsFullscreenActive) {
                maxOf(dpToPx(20), cutout.top + dpToPx(10))
            } else {
                bars.top + dpToPx(60)
            }
            val shortsEnd = bars.right + dpToPx(12)
            val shortsLp = binding.shortsControlsRow.layoutParams as? ViewGroup.MarginLayoutParams
            if (shortsLp != null && (shortsLp.topMargin != shortsTop || shortsLp.marginEnd != shortsEnd)) {
                shortsLp.topMargin = shortsTop
                shortsLp.marginEnd = shortsEnd
                binding.shortsControlsRow.layoutParams = shortsLp
            }

            val updateTop = bars.top + dpToPx(54)
            val updateLp = binding.updatePopupBanner.layoutParams as? ViewGroup.MarginLayoutParams
            if (updateLp != null && updateLp.topMargin != updateTop) {
                updateLp.topMargin = updateTop
                binding.updatePopupBanner.layoutParams = updateLp
            }

            val dsBottom = maxOf(bars.bottom, ime.bottom) + dpToPx(64)
            val dsLp = binding.btnDataSaverPill.layoutParams as? ViewGroup.MarginLayoutParams
            if (dsLp != null && dsLp.bottomMargin != dsBottom) {
                dsLp.bottomMargin = dsBottom
                binding.btnDataSaverPill.layoutParams = dsLp
            }

            val musicBottom = maxOf(bars.bottom, ime.bottom) + dpToPx(10)
            val musicLp = binding.audioOnlyBar.layoutParams as? ViewGroup.MarginLayoutParams
            if (musicLp != null && musicLp.bottomMargin != musicBottom) {
                musicLp.bottomMargin = musicBottom
                binding.audioOnlyBar.layoutParams = musicLp
            }

            val bubbleBottom = maxOf(bars.bottom, ime.bottom) + dpToPx(64)
            val bubbleLp = binding.floatingMusicBubble.layoutParams as? ViewGroup.MarginLayoutParams
            if (bubbleLp != null && bubbleLp.bottomMargin != bubbleBottom) {
                bubbleLp.bottomMargin = bubbleBottom
                binding.floatingMusicBubble.layoutParams = bubbleLp
            }

            val zoomTop = maxOf(dpToPx(20), cutout.top + dpToPx(8))
            val zoomLp = binding.tvZoomPill.layoutParams as? ViewGroup.MarginLayoutParams
            if (zoomLp != null && zoomLp.topMargin != zoomTop) {
                zoomLp.topMargin = zoomTop
                binding.tvZoomPill.layoutParams = zoomLp
            }

            insets
        }

        // Prevent Chromium WebView from caching stale landscape displayCutout insets
        // (which otherwise leave a white left strip after exiting fullscreen video).
        ViewCompat.setOnApplyWindowInsetsListener(binding.webView) { _, _ ->
            WindowInsetsCompat.CONSUMED
        }

        ViewCompat.requestApplyInsets(binding.rootContainer)
    }

    private fun resetWebViewportAfterFullscreen() {
        binding.webView.setPadding(0, 0, 0, 0)
        binding.webView.translationX = 0f
        if (binding.webView.scrollX != 0) {
            binding.webView.scrollX = 0
        }
        binding.webView.requestLayout()
        binding.webView.evaluateJavascript(
            "if (window.__tubeShieldSetVideoZoom) { window.__tubeShieldSetVideoZoom(1.0, 0, 0); } " +
                "if (window.__tubeShieldResetViewport) { window.__tubeShieldResetViewport(); }",
            null
        )
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    private fun exitFullscreenVideo() {
        val view = customView ?: return
        mainHandler.removeCallbacks(hideZoomPillRunnable)
        mainHandler.removeCallbacks(viewportResetRunnable)
        binding.tvZoomPill.visibility = View.GONE
        binding.fullscreenContainer.resetZoom(animated = false)
        binding.fullscreenContainer.nativeFallbackView = null
        binding.fullscreenContainer.removeView(view)
        binding.fullscreenContainer.visibility = View.GONE
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null

        val bgPrimary = if (currentSettings.goldenThemeEnabled) {
            Color.parseColor("#0A0803")
        } else {
            ContextCompat.getColor(themedContext(), R.color.bg_primary)
        }
        window.decorView.setBackgroundColor(bgPrimary)
        LiquidGlassHelper.applyToMainChrome(
            ctx = themedContext(),
            binding = binding,
            liquidGlass = currentSettings.liquidGlassEnabled,
            isDark = currentSettings.darkModeEnabled,
            masterEnabled = currentSettings.masterEnabled,
            inFullscreen = false,
            goldTheme = currentSettings.goldenThemeEnabled,
            showGoldenStars = shouldShowGoldenStars()
        )
        binding.mainContent.visibility = View.VISIBLE
        updateShortsQualityPill(isShortsPage)
        updateDataSaverPillUi()
        updateDataMetersUi()
        exitFullscreenSystemUi()
        resetWebViewportAfterFullscreen()
        ViewCompat.requestApplyInsets(binding.rootContainer)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        // Re-apply insets and reflow viewport after orientation transition settles
        mainHandler.postDelayed({
            if (!isFinishing && !isDestroyed && customView == null) {
                ViewCompat.requestApplyInsets(binding.rootContainer)
                resetWebViewportAfterFullscreen()
            }
        }, 180L)
        mainHandler.postDelayed(viewportResetRunnable, 420L)
    }

    private fun enterFullscreenSystemUi() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowInsetsControllerCompat(window, binding.rootContainer).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun exitFullscreenSystemUi() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowInsetsControllerCompat(window, binding.rootContainer).apply {
            show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun buildConfigJson(includeCss: Boolean): String {
        val s = currentSettings
        return JSONObject().apply {
            put("masterEnabled", s.masterEnabled)
            put("blockBanners", s.blockAdRequestsAndBanners)
            put("autoSkipAds", s.autoSkipVideoAds)
            put("deepJsonStrip", s.deepJsonAdStripping)
            put("sponsorBlockEnabled", s.sponsorBlockEnabled)
            put("backgroundAudio", s.backgroundAudioEnabled)
            put("hideShorts", s.hideShorts)
            put("shortsFullscreen", shortsFullscreenActive)
            put("darkMode", s.darkModeEnabled)
            put("goldTheme", s.goldenThemeEnabled)
            put("liquidGlass", s.liquidGlassEnabled)
            put("preferredVideoQuality", s.preferredVideoQuality)
            put("preferredShortsQuality", s.preferredShortsQuality)
            put("defaultPlaybackSpeed", s.defaultPlaybackSpeed.toDouble())
            put("volumeBoostPercent", s.volumeBoostPercent)
            put("nativeBoostActive", nativeVolumeBooster.isUsingNativeBoost())
            put("audioOnlyMode", s.audioOnlyMode)
            put("audioOnlyWebFallback", audioOnlyWebFallbackVideoId == currentVideoId && currentVideoId.isNotBlank())
            put("loopVideo", s.loopVideoEnabled)
            put("animationsEnabled", s.animationsEnabled)
            if (includeCss) {
                put("cssText", adBlockCssText)
                put("shortsCssText", hideShortsCssText)
                put("liquidGlassLightCss", liquidGlassLightCssText)
                put("liquidGlassDarkCss", liquidGlassDarkCssText)
                put("goldenPremiumCss", goldenPremiumCssText)
                put("motionCssText", motionCssText)
            }
        }.toString()
    }

    private fun themedContext(): Context {
        val cfg = Configuration(resources.configuration)
        val nightBit = if (currentSettings.darkModeEnabled) {
            Configuration.UI_MODE_NIGHT_YES
        } else {
            Configuration.UI_MODE_NIGHT_NO
        }
        cfg.uiMode = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightBit
        return createConfigurationContext(cfg)
    }

    private fun applyAppTheme(isDark: Boolean) {
        val isGold = currentSettings.goldenThemeEnabled
        AppCompatDelegate.setDefaultNightMode(
            if (isDark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        )

        val ctx = themedContext()
        val bgPrimary = if (isGold) Color.parseColor("#0A0803") else ContextCompat.getColor(ctx, R.color.bg_primary)
        val textPrimary = if (isGold) LiquidGlassHelper.GOLD_HIGHLIGHT else ContextCompat.getColor(ctx, R.color.text_primary)
        val textSecondary = if (isGold) Color.parseColor("#E5C76B") else ContextCompat.getColor(ctx, R.color.text_secondary)
        val shieldActive = if (isGold) LiquidGlassHelper.GOLD_ACCENT else ContextCompat.getColor(ctx, R.color.shield_active)
        val badgeText = if (isGold) LiquidGlassHelper.GOLD_DARK_TEXT else ContextCompat.getColor(ctx, R.color.counter_badge_text)

        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isDark && !isGold
            isAppearanceLightNavigationBars = !isDark && !isGold
        }

        val rootColor = if (customView != null) Color.BLACK else bgPrimary
        window.decorView.setBackgroundColor(rootColor)
        LiquidGlassHelper.applyToMainChrome(
            ctx = ctx,
            binding = binding,
            liquidGlass = currentSettings.liquidGlassEnabled,
            isDark = isDark,
            masterEnabled = currentSettings.masterEnabled,
            inFullscreen = customView != null,
            goldTheme = isGold,
            showGoldenStars = shouldShowGoldenStars()
        )
        binding.progressBar.progressTintList = ColorStateList.valueOf(shieldActive)
        binding.tvShieldTitle.setTextColor(textPrimary)
        binding.tvBlockedBadge.setTextColor(badgeText)
        binding.webView.setBackgroundColor(bgPrimary)

        val navTint = ColorStateList.valueOf(textSecondary)
        binding.btnMic.imageTintList = navTint
        binding.btnHistory.imageTintList = navTint
        binding.btnBack.imageTintList = navTint
        binding.btnForward.imageTintList = navTint
        binding.btnReload.imageTintList = navTint
        binding.btnHome.imageTintList = navTint

        updateShieldBadgeUi()
        updateDownloadButtonTint()

        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            try {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(binding.webView.settings, isDark)
            } catch (_: Exception) {}
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
            WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)
        ) {
            try {
                @Suppress("DEPRECATION")
                WebSettingsCompat.setForceDark(
                    binding.webView.settings,
                    if (isDark) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF
                )
            } catch (_: Exception) {}
        }

        syncYouTubePrefThemeCookie(isDark)
        binding.webView.evaluateJavascript(
            "if (window.__tubeShieldSetTheme) { window.__tubeShieldSetTheme($isDark); }",
            null
        )
    }

    private fun enableHighRefreshRate() {
        try {
            val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            } ?: return

            val currentMode = activeDisplay.mode
            val bestMode = activeDisplay.supportedModes
                .filter {
                    it.physicalWidth == currentMode.physicalWidth &&
                        it.physicalHeight == currentMode.physicalHeight
                }
                .maxByOrNull { it.refreshRate }
                ?: return

            if (window.attributes.preferredDisplayModeId != bestMode.modeId) {
                window.attributes = window.attributes.apply {
                    preferredDisplayModeId = bestMode.modeId
                }
            }
        } catch (_: Exception) {}
    }

    private fun syncYouTubePrefThemeCookie(isDark: Boolean) {
        try {
            val cm = CookieManager.getInstance()
            val desiredF6 = if (isDark) "400" else "80000"
            val domains = listOf("https://m.youtube.com", "https://www.youtube.com")

            // Fast-path: skip clearing/rewriting/flushing cookies if already synced cleanly
            val mobileCookies = cm.getCookie("https://m.youtube.com").orEmpty()
            val mobilePrefPairs = mobileCookies
                .split(';')
                .map { it.trim() }
                .filter { it.startsWith("PREF=") }
            if (mobilePrefPairs.size == 1 &&
                mobilePrefPairs[0].removePrefix("PREF=")
                    .split('&')
                    .any { it == "f6=$desiredF6" }
            ) {
                return
            }

            // Read existing PREF params before clearing potential duplicate host-only cookies
            val prefParams = LinkedHashMap<String, String>()
            for (domain in domains) {
                val existingCookies = cm.getCookie(domain).orEmpty()
                val prefPair = existingCookies
                    .split(';')
                    .map { it.trim() }
                    .firstOrNull { it.startsWith("PREF=") }
                if (prefPair != null) {
                    val rawVal = prefPair.removePrefix("PREF=")
                    for (part in rawVal.split('&')) {
                        val eq = part.indexOf('=')
                        if (eq > 0 && part.substring(0, eq) != "f6") {
                            prefParams[part.substring(0, eq)] = part.substring(eq + 1)
                        }
                    }
                    break
                }
            }
            // Clear any stale host-only PREF cookie so Chromium doesn't send two conflicting PREF values
            for (domain in domains) {
                cm.setCookie(domain, "PREF=; Max-Age=0; Path=/")
                cm.setCookie(domain, "PREF=; Max-Age=0; Domain=.youtube.com; Path=/")
            }

            // f6=400 => Dark theme SSR CSS, f6=80000 => Light theme SSR CSS (verified against m.youtube.com)
            prefParams["f6"] = desiredF6
            val newPrefValue = prefParams.entries.joinToString("&") { "${it.key}=${it.value}" }
            cm.setCookie(
                "https://m.youtube.com",
                "PREF=$newPrefValue; Domain=.youtube.com; Path=/; Max-Age=31536000; Secure"
            )
            cm.flush()
        } catch (_: Exception) {}
    }

    private fun injectAdBlockEngine(webView: WebView?) {
        val wv = webView ?: return
        val initJs = "window.__TUBESHIELD_INIT__ = ${buildConfigJson(includeCss = true)};\n$adBlockScriptText"
        wv.evaluateJavascript(initJs, null)
    }

    private fun ensureAdBlockEngineInjected(webView: WebView?) {
        val wv = webView ?: return
        wv.evaluateJavascript("!!window.__tubeShieldBooted") { result ->
            if (!isFinishing && !isDestroyed && result != "true") {
                injectAdBlockEngine(wv)
            }
        }
    }

    private fun pushConfigToWebView() {
        val configJson = buildConfigJson(includeCss = false)
        val js = "if (window.__tubeShieldUpdateConfig) { window.__tubeShieldUpdateConfig($configJson); }"
        binding.webView.evaluateJavascript(js, null)
    }

    private fun fetchAndPushSponsorSegments(videoId: String) {
        sponsorFetchJob?.cancel()
        val settings = currentSettings
        if (videoId.isBlank() ||
            !settings.masterEnabled ||
            !settings.sponsorBlockEnabled ||
            settings.sponsorCategories.isEmpty()
        ) {
            pushSegmentsToWebView(videoId, "[]")
            return
        }

        sponsorFetchJob = lifecycleScope.launch {
            val segments = sponsorBlockClient.fetchSegments(videoId, settings.sponsorCategories)
            if (videoId == currentVideoId) {
                pushSegmentsToWebView(videoId, SponsorBlockClient.segmentsToJson(segments))
            }
        }
    }

    private fun pushSegmentsToWebView(videoId: String, segmentsJson: String) {
        val safeVideoId = JSONObject.quote(videoId)
        val safeJson = JSONObject.quote(segmentsJson)
        val js = "if (window.__tubeShieldSetSegments) { window.__tubeShieldSetSegments($safeVideoId, $safeJson); }"
        binding.webView.evaluateJavascript(js, null)
    }

    private fun updateNavButtons() {
        val canBack = binding.webView.canGoBack()
        val canForward = binding.webView.canGoForward()
        binding.btnBack.isEnabled = canBack
        binding.btnBack.alpha = if (canBack) 1f else 0.35f
        binding.btnForward.isEnabled = canForward
        binding.btnForward.alpha = if (canForward) 1f else 0.35f
    }

    private fun scheduleBadgeUpdate() {
        if (!badgeUpdatePending.compareAndSet(false, true)) return
        mainHandler.postDelayed({
            badgeUpdatePending.set(false)
            if (!isFinishing && !isDestroyed) {
                updateShieldBadgeUi()
                val sheet = supportFragmentManager.findFragmentByTag(DashboardBottomSheet.TAG) as? DashboardBottomSheet
                sheet?.refreshContent()
            }
        }, 450L)
    }

    private fun updateShieldBadgeUi() {
        val ctx = themedContext()
        val enabled = currentSettings.masterEnabled
        val isGold = currentSettings.goldenThemeEnabled
        val session = prefsManager.getSessionStats()
        val totalBlocked = session.totalAdsBlocked + session.sponsorsSkipped

        when {
            isGold -> {
                binding.btnShieldDashboard.setBackgroundResource(R.drawable.bg_gold_pill)
            }
            currentSettings.liquidGlassEnabled -> {
                binding.btnShieldDashboard.setBackgroundResource(
                    if (currentSettings.darkModeEnabled) R.drawable.bg_glass_pill_dark else R.drawable.bg_glass_pill_light
                )
            }
            else -> {
                val pillDrawable = ContextCompat.getDrawable(
                    ctx,
                    if (enabled) R.drawable.bg_shield_pill_active else R.drawable.bg_shield_pill_paused
                )
                binding.btnShieldDashboard.background = pillDrawable
            }
        }
        val tintColor = when {
            isGold && enabled -> LiquidGlassHelper.GOLD_ACCENT
            enabled -> ContextCompat.getColor(ctx, R.color.shield_active)
            else -> ContextCompat.getColor(ctx, R.color.shield_paused)
        }
        val badgeTextColor = if (isGold && enabled) {
            LiquidGlassHelper.GOLD_DARK_TEXT
        } else {
            ContextCompat.getColor(ctx, R.color.counter_badge_text)
        }
        binding.ivShieldIcon.imageTintList = ColorStateList.valueOf(tintColor)
        binding.tvBlockedBadge.backgroundTintList = ColorStateList.valueOf(tintColor)
        binding.tvBlockedBadge.setTextColor(badgeTextColor)
        binding.tvBlockedBadge.text = if (enabled) {
            Formatters.formatCount(totalBlocked)
        } else {
            "OFF"
        }
        if (enabled && lastBadgeCountShown >= 0L && totalBlocked > lastBadgeCountShown) {
            MotionHelper.popBadge(binding.tvBlockedBadge, currentSettings.animationsEnabled)
        }
        lastBadgeCountShown = totalBlocked
    }

    private fun openDashboard() {
        val existing = supportFragmentManager.findFragmentByTag(DashboardBottomSheet.TAG)
        if (existing != null) return

        val sheet = DashboardBottomSheet().apply {
            attach(prefsManager, this@MainActivity)
        }
        sheet.show(supportFragmentManager, DashboardBottomSheet.TAG)
    }

    private fun openWatchHistory() {
        val existing = supportFragmentManager.findFragmentByTag(WatchHistoryBottomSheet.TAG)
        if (existing != null) return

        binding.webView.evaluateJavascript(
            "if (window.__tubeShieldFlushHistory) { window.__tubeShieldFlushHistory(); }",
            null
        )
        val sheet = WatchHistoryBottomSheet().apply {
            attach(watchHistoryStore, prefsManager, this@MainActivity)
        }
        sheet.show(supportFragmentManager, WatchHistoryBottomSheet.TAG)
    }

    // ---- AdBlockBridgeListener callbacks (called on WebView background thread) ----

    override fun onBannersHidden(count: Int, sampleLabel: String) {
        prefsManager.recordBannersHidden(count, sampleLabel)
        scheduleBadgeUpdate()
    }

    override fun onVideoAdSkipped(secondsSaved: Double, label: String) {
        prefsManager.recordVideoAdSkipped(secondsSaved, label)
        scheduleBadgeUpdate()
    }

    override fun onSponsorSkipped(category: String, secondsSaved: Double) {
        prefsManager.recordSponsorSkipped(category, secondsSaved)
        scheduleBadgeUpdate()
    }

    override fun onVideoIdChanged(videoId: String) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (videoId != currentVideoId) {
                val prevVideoId = currentVideoId
                if (audioOnlyPlayer.isActiveFor(prevVideoId)) {
                    saveAudioOnlyWatchHistory(force = true)
                }
                if (shortsFullscreenActive &&
                    isShortsPage &&
                    !currentSettings.lockShortsFullscreen &&
                    prevVideoId.isNotBlank() &&
                    videoId.isNotBlank()
                ) {
                    setShortsFullscreen(false)
                }
                currentVideoId = videoId
                audioOnlyWebFallbackVideoId = ""
                if (videoId.isBlank()) {
                    watchHistoryStore.markLeftPlayer()
                    audioResolveJob?.cancel()
                    audioOnlyPlayer.stop()
                    stopAllMusicAnimations()
                    binding.audioOnlyBar.visibility = View.GONE
                    binding.floatingMusicBubble.visibility = View.GONE
                } else if (currentSettings.audioOnlyMode) {
                    val startHint = pendingStartSecondsForVideoId
                        ?.takeIf { it.first == videoId }
                        ?.second ?: 0
                    pendingStartSecondsForVideoId = null
                    startAudioOnlyForVideo(videoId, startHint)
                }
                updateDownloadButtonTint()
                updateDataSaverPillUi()
                updateGoldenStarsUi()
                fetchAndPushSponsorSegments(videoId)
            }
        }
    }

    override fun onPlaybackStateChanged(isPlaying: Boolean, title: String) {
        isVideoPlaying = isPlaying
        if (title.isNotBlank()) {
            currentVideoTitle = title
        }
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            updateWebViewKeepAlive()
            if (isInBackground && bgSessionActive && currentSettings.backgroundAudioEnabled && !audioOnlyPlayer.isPlaying) {
                BackgroundAudioService.update(this, currentVideoTitle, isPlaying)
            }
        }
    }

    override fun onShortsModeChanged(isShorts: Boolean) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            updateShortsQualityPill(isShorts)
            updateGoldenStarsUi()
        }
    }

    override fun onOpenQualityPicker(isShorts: Boolean) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                openQualityPicker(isShorts)
            }
        }
    }

    override fun onVoiceSearchRequested() {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                launchVoiceSearch()
            }
        }
    }

    private fun launchVoiceSearch() {
        val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        speechIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        speechIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
        speechIntent.putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.voice_search_prompt))
        speechIntent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        try {
            voiceSearchLauncher.launch(speechIntent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.voice_search_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onWatchHistoryUpdate(
        videoId: String,
        title: String,
        channel: String,
        isShort: Boolean,
        positionSeconds: Int,
        durationSeconds: Int
    ) {
        val nativeActive = audioOnlyPlayer.isActiveFor(videoId)
        val effectivePos = if (nativeActive) (audioOnlyPlayer.currentPositionMs() / 1000) else positionSeconds
        val effectiveDur = if (nativeActive && audioOnlyPlayer.currentDurationMs() > 0) {
            audioOnlyPlayer.currentDurationMs() / 1000
        } else {
            durationSeconds
        }
        if (nativeActive) {
            audioOnlyPlayer.updateMetadata(title, channel)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (audioOnlyPlayer.currentTitle.isNotBlank()) {
                    currentVideoTitle = audioOnlyPlayer.currentTitle
                    binding.tvAudioTitle.text = audioOnlyPlayer.currentTitle
                }
            }
        }
        val changed = watchHistoryStore.recordOrUpdate(
            videoId = videoId,
            title = title,
            channel = channel,
            isShort = isShort,
            positionSeconds = effectivePos,
            durationSeconds = effectiveDur
        )
        if (changed) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val historySheet = supportFragmentManager
                    .findFragmentByTag(WatchHistoryBottomSheet.TAG) as? WatchHistoryBottomSheet
                historySheet?.refreshList()
                val dashboardSheet = supportFragmentManager
                    .findFragmentByTag(DashboardBottomSheet.TAG) as? DashboardBottomSheet
                dashboardSheet?.refreshContent()
            }
        }
    }

    // ---- DashboardBottomSheet.Callback & WatchHistoryBottomSheet.Callback ----

    override fun onVideoQualitySelected(qualityId: String) {
        applyAndSaveVideoQuality(qualityId)
    }

    override fun onShortsQualitySelected(qualityId: String) {
        applyAndSaveShortsQuality(qualityId)
    }

    override fun onPlaybackSpeedSelected(speed: Float) {
        applyAndSavePlaybackSpeed(speed)
        if (::audioOnlyPlayer.isInitialized) {
            audioOnlyPlayer.setSpeed(speed)
        }
    }

    override fun onVolumeBoostChanged(percent: Int, showToast: Boolean) {
        val clean = com.tubeshield.app.player.VolumeBoosterHelper.normalizePercent(percent)
        val updated = currentSettings.copy(volumeBoostPercent = clean)
        currentSettings = updated
        prefsManager.saveSettings(updated)
        val nativeActive = nativeVolumeBooster.apply(clean, active = true)
        binding.webView.evaluateJavascript(
            "if (window.__tubeShieldSetNativeBoostActive) { window.__tubeShieldSetNativeBoostActive($nativeActive); } " +
                "if (window.__tubeShieldSetVolumeBoost) { window.__tubeShieldSetVolumeBoost($clean); }",
            null
        )
        if (showToast) {
            Toast.makeText(
                this,
                getString(
                    R.string.volume_boost_applied,
                    com.tubeshield.app.player.VolumeBoosterHelper.formatToastLabel(clean)
                ),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onWatchHistoryRequested() {
        mainHandler.postDelayed({
            if (!isFinishing && !isDestroyed) {
                openWatchHistory()
            }
        }, 120L)
    }

    override fun getWatchHistoryCount(): Int {
        return if (::watchHistoryStore.isInitialized) watchHistoryStore.getCount() else 0
    }

    override fun onHistoryVideoSelected(item: WatchHistoryItem) {
        val startSec = DataSaverHelper.parseStartSecondsFromUrl(item.watchUrl)
        if (startSec > 0) {
            pendingStartSecondsForVideoId = item.videoId to startSec
        }
        binding.webView.loadUrl(item.watchUrl)
    }

    override fun onHistoryChanged() {
        val dashboardSheet = supportFragmentManager
            .findFragmentByTag(DashboardBottomSheet.TAG) as? DashboardBottomSheet
        dashboardSheet?.refreshContent()
    }

    override fun onSettingsUpdated(settings: AppSettings) {
        val prevSettings = currentSettings
        val prevSponsorKey = "${prevSettings.sponsorBlockEnabled}|${prevSettings.sponsorCategories}"
        val turnedOnBgAudio = !prevSettings.backgroundAudioEnabled && settings.backgroundAudioEnabled
        val themeChanged = prevSettings.darkModeEnabled != settings.darkModeEnabled
        val goldChanged = prevSettings.goldenThemeEnabled != settings.goldenThemeEnabled
        val glassChanged = prevSettings.liquidGlassEnabled != settings.liquidGlassEnabled
        val starsChanged = prevSettings.goldenStarsEnabled != settings.goldenStarsEnabled
        val metersChanged = prevSettings.showDataMetersEnabled != settings.showDataMetersEnabled
        val audioOnlyChanged = prevSettings.audioOnlyMode != settings.audioOnlyMode
        val bitrateChanged = prevSettings.dataSaverBitrate != settings.dataSaverBitrate
        val blockImagesChanged = prevSettings.dataSaverBlockImages != settings.dataSaverBlockImages
        val loopChanged = prevSettings.loopVideoEnabled != settings.loopVideoEnabled
        val speedChanged = prevSettings.defaultPlaybackSpeed != settings.defaultPlaybackSpeed
        currentSettings = settings

        if (metersChanged) {
            updateDataMetersUi()
        }

        if (loopChanged) {
            audioOnlyPlayer.setLooping(settings.loopVideoEnabled)
        }
        if (speedChanged) {
            audioOnlyPlayer.setSpeed(settings.defaultPlaybackSpeed)
        }
        if (loopChanged || speedChanged || goldChanged || themeChanged || glassChanged) {
            updateMusicToggleTints()
        }

        if (audioOnlyChanged || blockImagesChanged) {
            applyWebViewImageBlocking()
            updateDataSaverPillUi()
        }

        if (audioOnlyChanged) {
            if (settings.audioOnlyMode) {
                audioResolveJob?.cancel()
                audioOnlyPlayer.stop()
                stopAllMusicAnimations()
                binding.audioOnlyBar.visibility = View.GONE
                binding.floatingMusicBubble.visibility = View.GONE
                binding.webView.evaluateJavascript(
                    "if (window.__tubeShieldSetAudioOnly) { window.__tubeShieldSetAudioOnly(true, false); }",
                    null
                )
                (supportFragmentManager.findFragmentByTag(DashboardBottomSheet.TAG) as? DashboardBottomSheet)
                    ?.dismissAllowingStateLoss()
                // Hand off current video & timestamp if one is open, then enter standalone Music Mode screen
                binding.webView.evaluateJavascript(
                    "window.__tubeShieldGetCurrentMeta ? window.__tubeShieldGetCurrentMeta() : ''"
                ) { raw ->
                    val meta = try {
                        val txt = decodeJsStringResult(raw)
                        if (txt.isNotBlank()) JSONObject(txt) else null
                    } catch (_: Exception) {
                        null
                    }
                    val detectedId = meta?.optString("videoId", "").orEmpty().trim()
                    val targetId = currentVideoId.ifBlank { detectedId }
                    val title = meta?.optString("title", "").orEmpty().ifBlank { currentVideoTitle }
                    val posSec = meta?.optInt("positionSeconds", 0)?.coerceAtLeast(0) ?: 0
                    openStandaloneMusicMode(targetId, title, posSec)
                }
            } else {
                disableAudioOnlyAndResumeVideo(showToast = true)
            }
        } else if (bitrateChanged && settings.audioOnlyMode) {
            updateDataSaverPillUi()
            if (currentVideoId.isNotBlank()) {
                val posSec = audioOnlyPlayer.currentPositionMs() / 1000
                startAudioOnlyForVideo(currentVideoId, posSec)
            }
        }

        if (themeChanged || goldChanged) {
            applyAppTheme(settings.darkModeEnabled)
            if (themeChanged) {
                // Reload YouTube so the server sends the matching native Light/Dark stylesheet immediately.
                binding.webView.reload()
            } else {
                // Dark <-> Gold share the dark SSR stylesheet, so toggle gold CSS instantly without reloading.
                binding.webView.evaluateJavascript(
                    "if (window.__tubeShieldSetGoldTheme) { window.__tubeShieldSetGoldTheme(${settings.goldenThemeEnabled}); }",
                    null
                )
            }
            // Re-inflate the open bottom sheet so every Material 3 control picks up the new theme immediately.
            val sheet = supportFragmentManager.findFragmentByTag(DashboardBottomSheet.TAG) as? DashboardBottomSheet
            if (sheet != null) {
                sheet.dismissAllowingStateLoss()
                mainHandler.postDelayed({
                    if (!isFinishing && !isDestroyed) openDashboard()
                }, 120L)
            }
        } else if (glassChanged || starsChanged) {
            LiquidGlassHelper.applyToMainChrome(
                ctx = themedContext(),
                binding = binding,
                liquidGlass = settings.liquidGlassEnabled,
                isDark = settings.darkModeEnabled,
                masterEnabled = settings.masterEnabled,
                inFullscreen = customView != null,
                goldTheme = settings.goldenThemeEnabled,
                showGoldenStars = shouldShowGoldenStars()
            )
            updateShieldBadgeUi()
        } else {
            updateShieldBadgeUi()
        }

        updateShortsQualityPill(isShortsPage)
        MotionHelper.startLogoFloatMotion(
            binding.ivShieldIcon,
            settings.masterEnabled && settings.animationsEnabled
        )
        updateWebViewKeepAlive()
        pushConfigToWebView()

        if (turnedOnBgAudio) {
            requestNotificationPermissionIfNeeded()
        }

        val newSponsorKey = "${settings.sponsorBlockEnabled}|${settings.sponsorCategories}"
        if (prevSponsorKey != newSponsorKey && currentVideoId.isNotBlank()) {
            fetchAndPushSponsorSegments(currentVideoId)
        }
    }

    // ---- Audio-Only Full Floating Music Mode ----

    private fun setupAudioOnlyBar() {
        val animEnabled = { currentSettings.animationsEnabled }
        val hapticsEnabled = { currentSettings.hapticsEnabled }
        listOf(
            binding.btnDataSaverPill,
            binding.btnAudioShuffle,
            binding.btnAudioPrev,
            binding.btnAudioPlayPause,
            binding.btnAudioNext,
            binding.btnAudioLoop,
            binding.btnAudioBack10,
            binding.btnAudioFwd10,
            binding.btnAudioBitrate,
            binding.btnAudioSpeed,
            binding.btnAudioQueue,
            binding.btnAudioMinimize,
            binding.btnAudioSwitchVideo,
            binding.floatingMusicBubble,
            binding.btnMiniPlayPause,
            binding.btnMiniNext
        ).forEach { v -> MotionHelper.attachPressSpring(v, animEnabled, hapticsEnabled) }

        val togglePlayPauseAction: () -> Unit = {
            if (audioOnlyPlayer.isActiveFor(currentVideoId)) {
                audioOnlyPlayer.togglePlayPause()
            } else if (audioOnlyWebFallbackVideoId == currentVideoId && currentVideoId.isNotBlank()) {
                val targetPlay = !isVideoPlaying
                binding.webView.evaluateJavascript(
                    "if (window.__tubeShieldSetPlaying) { window.__tubeShieldSetPlaying($targetPlay); }",
                    null
                )
            }
        }

        binding.btnDataSaverPill.setOnClickListener {
            if (currentSettings.audioOnlyMode) {
                openStandaloneMusicMode()
            } else {
                openDashboard()
            }
        }
        binding.btnAudioPlayPause.setOnClickListener { togglePlayPauseAction() }
        binding.btnMiniPlayPause.setOnClickListener { togglePlayPauseAction() }
        binding.btnAudioShuffle.setOnClickListener {
            musicShuffleEnabled = !musicShuffleEnabled
            updateMusicToggleTints()
            MotionHelper.popBadge(binding.btnAudioShuffle, currentSettings.animationsEnabled)
            Toast.makeText(
                this,
                if (musicShuffleEnabled) R.string.music_shuffle_on else R.string.music_shuffle_off,
                Toast.LENGTH_SHORT
            ).show()
        }
        binding.btnAudioLoop.setOnClickListener {
            val nextLoop = !currentSettings.loopVideoEnabled
            val updated = currentSettings.copy(loopVideoEnabled = nextLoop)
            currentSettings = updated
            prefsManager.saveSettings(updated)
            audioOnlyPlayer.setLooping(nextLoop)
            updateMusicToggleTints()
            MotionHelper.popBadge(binding.btnAudioLoop, currentSettings.animationsEnabled)
            Toast.makeText(
                this,
                if (nextLoop) R.string.music_repeat_on else R.string.music_repeat_off,
                Toast.LENGTH_SHORT
            ).show()
        }
        binding.btnAudioPrev.setOnClickListener {
            playPreviousTrack()
        }
        binding.btnAudioNext.setOnClickListener {
            playNextTrack()
        }
        binding.btnMiniNext.setOnClickListener {
            playNextTrack()
        }
        binding.btnAudioBack10.setOnClickListener {
            audioOnlyPlayer.seekByMs(-10_000)
        }
        binding.btnAudioFwd10.setOnClickListener {
            audioOnlyPlayer.seekByMs(10_000)
        }
        binding.btnAudioBitrate.setOnClickListener {
            val nextMode = if (currentSettings.dataSaverBitrate == DataSaverHelper.BITRATE_ULTRA) {
                DataSaverHelper.BITRATE_STANDARD
            } else {
                DataSaverHelper.BITRATE_ULTRA
            }
            val updated = currentSettings.copy(dataSaverBitrate = nextMode)
            currentSettings = updated
            prefsManager.saveSettings(updated)
            updateDataSaverPillUi()
            if (currentVideoId.isNotBlank()) {
                val posSec = audioOnlyPlayer.currentPositionMs() / 1000
                startAudioOnlyForVideo(currentVideoId, posSec)
            }
        }
        binding.btnAudioSpeed.setOnClickListener {
            val speeds = ShortsQualityHelper.SPEED_PRESETS
            val labels = speeds.map { ShortsQualityHelper.formatSpeedLabel(it) }.toTypedArray()
            val currentIdx = speeds.indexOfFirst {
                kotlin.math.abs(it - currentSettings.defaultPlaybackSpeed) < 0.01f
            }.coerceAtLeast(0)
            MaterialAlertDialogBuilder(themedContext())
                .setTitle(R.string.playback_speed_title)
                .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                    onPlaybackSpeedSelected(speeds[which])
                    updateMusicToggleTints()
                    dialog.dismiss()
                }
                .show()
        }
        binding.btnAudioQueue.setOnClickListener {
            openMusicQueueDialog()
        }
        binding.btnAudioMinimize.setOnClickListener {
            setMusicMinimized(true)
        }
        binding.floatingMusicBubble.setOnClickListener {
            setMusicMinimized(false)
        }
        binding.btnAudioSwitchVideo.setOnClickListener {
            val updated = currentSettings.copy(audioOnlyMode = false)
            currentSettings = updated
            prefsManager.saveSettings(updated)
            applyWebViewImageBlocking()
            updateDataSaverPillUi()
            disableAudioOnlyAndResumeVideo(showToast = true)
        }
        binding.seekAudioProgress.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = audioOnlyPlayer.currentDurationMs()
                    if (dur > 0) {
                        val targetMs = (dur.toLong() * progress.toLong() / 1000L).toInt()
                        binding.tvAudioElapsed.text = com.tubeshield.app.data.WatchHistoryHelper.formatVideoDuration(targetMs / 1000)
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {
                userSeekingAudio = true
            }
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {
                userSeekingAudio = false
                val dur = audioOnlyPlayer.currentDurationMs()
                val progress = seekBar?.progress ?: 0
                if (dur > 0) {
                    val targetMs = (dur.toLong() * progress.toLong() / 1000L).toInt()
                    audioOnlyPlayer.seekToMs(targetMs)
                }
            }
        })
        updateMusicToggleTints()
    }

    private fun applyWebViewImageBlocking() {
        val blockImages = currentSettings.audioOnlyMode && currentSettings.dataSaverBlockImages
        binding.webView.settings.apply {
            blockNetworkImage = blockImages
            loadsImagesAutomatically = !blockImages
        }
        binding.musicArtFrame.visibility = View.VISIBLE
        if (blockImages) {
            binding.ivAudioThumb.setImageResource(R.drawable.ic_music_note)
        }
    }

    private fun stopAllMusicAnimations() {
        val bars = listOf(binding.eqBar1, binding.eqBar2, binding.eqBar3, binding.eqBar4, binding.eqBar5)
        MotionHelper.stopEqualizerMotion(bars)
        MotionHelper.stopGlowPulse(binding.audioPlayGlowRing)
        MotionHelper.stopDiscSpin(binding.ivMiniMusicDisc)
        binding.audioEqBars.visibility = View.GONE
    }

    private fun updateAudioEqualizerUi(playing: Boolean) {
        val bars = listOf(binding.eqBar1, binding.eqBar2, binding.eqBar3, binding.eqBar4, binding.eqBar5)
        val iconRes = if (playing) R.drawable.ic_pause else R.drawable.ic_play
        binding.btnAudioPlayPause.setImageResource(iconRes)
        binding.btnMiniPlayPause.setImageResource(iconRes)
        val animOn = currentSettings.animationsEnabled
        when {
            playing && !musicPlayerMinimized && binding.audioOnlyBar.visibility == View.VISIBLE -> {
                binding.audioEqBars.visibility = View.VISIBLE
                MotionHelper.startEqualizerMotion(bars, animOn)
                MotionHelper.startGlowPulse(binding.audioPlayGlowRing, animOn)
                MotionHelper.stopDiscSpin(binding.ivMiniMusicDisc)
            }
            playing && musicPlayerMinimized && binding.floatingMusicBubble.visibility == View.VISIBLE -> {
                MotionHelper.stopEqualizerMotion(bars)
                MotionHelper.stopGlowPulse(binding.audioPlayGlowRing)
                binding.audioEqBars.visibility = View.GONE
                MotionHelper.startDiscSpin(binding.ivMiniMusicDisc, animOn)
            }
            else -> {
                stopAllMusicAnimations()
            }
        }
    }

    private fun updateMusicToggleTints() {
        val ctx = themedContext()
        val activeColor = if (currentSettings.goldenThemeEnabled) {
            LiquidGlassHelper.GOLD_ACCENT
        } else {
            ContextCompat.getColor(ctx, R.color.shield_active)
        }
        val inactiveColor = ContextCompat.getColor(ctx, R.color.text_secondary)
        binding.btnAudioShuffle.imageTintList = ColorStateList.valueOf(
            if (musicShuffleEnabled) activeColor else inactiveColor
        )
        binding.btnAudioShuffle.alpha = if (musicShuffleEnabled) 1.0f else 0.62f
        binding.btnAudioLoop.imageTintList = ColorStateList.valueOf(
            if (currentSettings.loopVideoEnabled) activeColor else inactiveColor
        )
        binding.btnAudioLoop.alpha = if (currentSettings.loopVideoEnabled) 1.0f else 0.62f
        binding.btnAudioSpeed.text = ShortsQualityHelper.formatSpeedLabel(currentSettings.defaultPlaybackSpeed)
    }

    private fun setMusicMinimized(minimized: Boolean) {
        musicPlayerMinimized = minimized
        val animOn = currentSettings.animationsEnabled
        val showPlayer = currentSettings.audioOnlyMode && currentVideoId.isNotBlank()
        if (!showPlayer) {
            MotionHelper.animateFloatingCard(binding.audioOnlyBar, false, animOn)
            MotionHelper.animateFloatingCard(binding.floatingMusicBubble, false, animOn)
            stopAllMusicAnimations()
            return
        }
        if (minimized) {
            MotionHelper.animateFloatingCard(binding.audioOnlyBar, false, animOn)
            MotionHelper.animateFloatingCard(binding.floatingMusicBubble, true, animOn)
        } else {
            MotionHelper.animateFloatingCard(binding.floatingMusicBubble, false, animOn)
            MotionHelper.animateFloatingCard(binding.audioOnlyBar, true, animOn)
        }
        updateAudioEqualizerUi(audioOnlyPlayer.isPlaying)
    }

    private fun fetchRelatedTracks(onDone: (List<MusicTrack>) -> Unit) {
        binding.webView.evaluateJavascript(
            "window.__tubeShieldGetRelatedVideos ? window.__tubeShieldGetRelatedVideos() : '[]'"
        ) { raw ->
            if (isFinishing || isDestroyed) return@evaluateJavascript
            val merged = LinkedHashMap<String, MusicTrack>()
            val activeId = currentVideoId
            try {
                val txt = decodeJsStringResult(raw)
                if (txt.isNotBlank()) {
                    val arr = JSONArray(txt)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("videoId", "").trim()
                        val title = obj.optString("title", "").trim()
                        val channel = obj.optString("channel", "").trim()
                        if (id.isNotBlank() && id != activeId && title.isNotBlank() && !merged.containsKey(id)) {
                            merged[id] = MusicTrack(id, title, channel)
                        }
                    }
                }
            } catch (_: Exception) {
                // Fall back to watch history entries below.
            }
            watchHistoryStore.getAll().forEach { item ->
                if (item.videoId.isNotBlank() && item.videoId != activeId && !merged.containsKey(item.videoId)) {
                    merged[item.videoId] = MusicTrack(item.videoId, item.title, item.channel)
                }
            }
            val result = merged.values.toList()
            musicQueue.clear()
            musicQueue.addAll(result)
            onDone(result)
        }
    }

    private fun playMusicTrack(track: MusicTrack, pushCurrent: Boolean = true) {
        if (!com.tubeshield.app.data.WatchHistoryHelper.isValidVideoId(track.videoId)) return
        if (pushCurrent && currentVideoId.isNotBlank() && currentVideoId != track.videoId) {
            if (musicPlayedStack.size >= 50) {
                musicPlayedStack.removeFirst()
            }
            musicPlayedStack.addLast(
                MusicTrack(
                    videoId = currentVideoId,
                    title = currentVideoTitle,
                    channel = audioChannelHint
                )
            )
        }
        if (audioOnlyPlayer.isActiveFor(currentVideoId)) {
            saveAudioOnlyWatchHistory(force = true)
        }
        currentVideoId = track.videoId
        currentVideoTitle = track.title.ifBlank { "YouTube" }
        audioChannelHint = track.channel
        audioOnlyWebFallbackVideoId = ""
        binding.tvMiniMusicTitle.text = currentVideoTitle
        binding.webView.loadUrl("https://m.youtube.com/watch?v=${track.videoId}")
        startAudioOnlyForVideo(track.videoId, 0)
    }

    private fun playNextTrack() {
        fetchRelatedTracks { candidates ->
            if (isFinishing || isDestroyed || !currentSettings.audioOnlyMode) return@fetchRelatedTracks
            if (candidates.isEmpty()) {
                Toast.makeText(this, R.string.music_queue_empty, Toast.LENGTH_SHORT).show()
                return@fetchRelatedTracks
            }
            val nextTrack = if (musicShuffleEnabled && candidates.size > 1) {
                candidates[kotlin.random.Random.nextInt(candidates.size)]
            } else {
                candidates.first()
            }
            playMusicTrack(nextTrack, pushCurrent = true)
        }
    }

    private fun playPreviousTrack() {
        if (audioOnlyPlayer.isActiveFor(currentVideoId) && audioOnlyPlayer.currentPositionMs() > 4_000) {
            audioOnlyPlayer.seekToMs(0)
            return
        }
        val prev = if (musicPlayedStack.isNotEmpty()) musicPlayedStack.removeLast() else null
        if (prev != null) {
            playMusicTrack(prev, pushCurrent = false)
        } else {
            Toast.makeText(this, R.string.music_no_prev, Toast.LENGTH_SHORT).show()
        }
    }

    private fun openMusicQueueDialog() {
        fetchRelatedTracks { tracks ->
            if (isFinishing || isDestroyed) return@fetchRelatedTracks
            val builder = MaterialAlertDialogBuilder(themedContext())
                .setTitle(R.string.music_queue_title)
                .setNeutralButton(R.string.music_search_song) { _, _ ->
                    launchVoiceSearch()
                }
                .setNegativeButton(android.R.string.cancel, null)
            if (tracks.isEmpty()) {
                builder.setMessage(R.string.music_queue_empty)
            } else {
                val labels = tracks.map { t ->
                    if (t.channel.isNotBlank()) "${t.title}\n${t.channel}" else t.title
                }.toTypedArray()
                builder.setItems(labels) { _, which ->
                    playMusicTrack(tracks[which], pushCurrent = true)
                }
            }
            builder.show()
        }
    }

    private fun updateDataSaverPillUi() {
        val enabled = currentSettings.audioOnlyMode
        val kbpsShort = if (currentSettings.dataSaverBitrate == DataSaverHelper.BITRATE_STANDARD) "128k" else "48k"
        binding.btnDataSaverPill.text = getString(R.string.data_saver_pill_on, kbpsShort)
        binding.btnAudioBitrate.text = kbpsShort
        updateMusicToggleTints()
        // Only show floating pill on feed/search pages; on watch pages music player/bubble shows status.
        MotionHelper.animatePillVisibility(
            binding.btnDataSaverPill,
            show = enabled && currentVideoId.isBlank() && customView == null,
            enabled = currentSettings.animationsEnabled
        )
        if (!enabled) {
            musicPlayerMinimized = false
            stopAllMusicAnimations()
            MotionHelper.animateFloatingCard(binding.audioOnlyBar, false, currentSettings.animationsEnabled)
            MotionHelper.animateFloatingCard(binding.floatingMusicBubble, false, currentSettings.animationsEnabled)
        }
    }

    private fun startAudioOnlyForVideo(videoId: String, startSeconds: Int = 0) {
        audioResolveJob?.cancel()
        audioCandidateQueue.clear()
        audioTriedClients.clear()
        audioStartSecHint = startSeconds.coerceAtLeast(0)
        audioTitleHint = currentVideoTitle
        audioChannelHint = ""
        audioOnlyWebFallbackVideoId = ""
        audioTrackStartBytes = readUidTotalBytes()
        if (musicPlayerMinimized) {
            MotionHelper.animateFloatingCard(binding.audioOnlyBar, false, currentSettings.animationsEnabled)
            MotionHelper.animateFloatingCard(binding.floatingMusicBubble, true, currentSettings.animationsEnabled)
        } else {
            MotionHelper.animateFloatingCard(binding.floatingMusicBubble, false, currentSettings.animationsEnabled)
            MotionHelper.animateFloatingCard(binding.audioOnlyBar, true, currentSettings.animationsEnabled)
        }
        updateDataSaverPillUi()
        updateAudioEqualizerUi(false)
        updateMusicDataUsedUi(audioTrackStartBytes)
        val initialTitle = currentVideoTitle.ifBlank { getString(R.string.data_saver_loading) }
        binding.tvAudioTitle.text = initialTitle
        binding.tvMiniMusicTitle.text = initialTitle
        binding.tvAudioSubtitle.text = getString(R.string.data_saver_loading)
        binding.btnAudioPlayPause.setImageResource(R.drawable.ic_play)
        binding.btnMiniPlayPause.setImageResource(R.drawable.ic_play)
        binding.seekAudioProgress.progress = 0
        binding.tvAudioElapsed.text = com.tubeshield.app.data.WatchHistoryHelper.formatVideoDuration(startSeconds)
        binding.tvAudioDuration.text = "0:00"

        binding.musicArtFrame.visibility = View.VISIBLE
        binding.ivAudioThumb.setImageResource(R.drawable.ic_music_note)
        if (!currentSettings.dataSaverBlockImages) {
            ThumbnailLoader.load(
                binding.ivAudioThumb,
                com.tubeshield.app.data.WatchHistoryHelper.buildThumbnailUrl(videoId),
                R.drawable.ic_music_note
            )
        }

        // Immediately silence & hide WebView video and block all video bytes
        binding.webView.evaluateJavascript(
            "if (window.__tubeShieldSetAudioOnly) { window.__tubeShieldSetAudioOnly(true, false); }",
            null
        )

        audioResolveJob = lifecycleScope.launch {
            val candidates = InnertubeClientResolver.fetchAudioOnlyStreams(videoId, excludedClients = emptySet())
            if (isFinishing || isDestroyed || !currentSettings.audioOnlyMode || currentVideoId != videoId) {
                return@launch
            }
            val ranked = DataSaverHelper.rankAudioStreams(candidates, currentSettings.dataSaverBitrate)
            if (ranked.isEmpty()) {
                fallbackAudioOnlyToLowQualityWeb(videoId)
                return@launch
            }
            ranked.forEach { if (it.clientName.isNotBlank()) audioTriedClients.add(it.clientName) }
            audioCandidateQueue.clear()
            audioCandidateQueue.addAll(ranked)

            binding.webView.evaluateJavascript(
                "window.__tubeShieldGetCurrentMeta ? window.__tubeShieldGetCurrentMeta() : ''"
            ) { raw ->
                if (isFinishing || isDestroyed || !currentSettings.audioOnlyMode || currentVideoId != videoId) {
                    return@evaluateJavascript
                }
                val meta = try {
                    val txt = decodeJsStringResult(raw)
                    if (txt.isNotBlank()) JSONObject(txt) else null
                } catch (_: Exception) {
                    null
                }
                val title = meta?.optString("title", "").orEmpty().ifBlank { currentVideoTitle }
                val channel = meta?.optString("channel", "").orEmpty()
                val startSec = if (startSeconds > 0) startSeconds else (meta?.optInt("positionSeconds", 0) ?: 0)
                audioStartSecHint = startSec.coerceAtLeast(0)
                audioTitleHint = title
                audioChannelHint = channel
                if (title.isNotBlank()) {
                    currentVideoTitle = title
                    binding.tvAudioTitle.text = title
                    binding.tvMiniMusicTitle.text = title
                }
                playNextAudioCandidateOrFallback(videoId)
            }
        }
    }

    private fun playNextAudioCandidateOrFallback(videoId: String) {
        if (isFinishing || isDestroyed || !currentSettings.audioOnlyMode || currentVideoId != videoId) {
            return
        }
        val next = audioCandidateQueue.removeFirstOrNull()
        if (next != null) {
            audioOnlyPlayer.playStream(
                option = next,
                videoId = videoId,
                title = audioTitleHint.ifBlank { currentVideoTitle },
                channel = audioChannelHint,
                startSeconds = audioStartSecHint,
                loop = currentSettings.loopVideoEnabled,
                speed = currentSettings.defaultPlaybackSpeed
            )
            val kbps = if (next.audioKbps > 0) next.audioKbps else 48
            binding.tvAudioSubtitle.text = "Connecting ${kbps} kbps stream…"
            return
        }

        // Queue exhausted — try remaining Innertube client profiles before falling back to Web audio
        val remainingClients = InnertubeClientResolver.PROFILES.any { it.name !in audioTriedClients }
        if (remainingClients) {
            val excludedSnapshot = audioTriedClients.toSet()
            binding.tvAudioSubtitle.text = getString(R.string.data_saver_loading)
            audioResolveJob?.cancel()
            audioResolveJob = lifecycleScope.launch {
                val more = InnertubeClientResolver.fetchAudioOnlyStreams(videoId, excludedClients = excludedSnapshot)
                if (isFinishing || isDestroyed || !currentSettings.audioOnlyMode || currentVideoId != videoId) {
                    return@launch
                }
                val ranked = DataSaverHelper.rankAudioStreams(more, currentSettings.dataSaverBitrate)
                if (ranked.isEmpty()) {
                    audioTriedClients.addAll(InnertubeClientResolver.PROFILES.map { it.name })
                    fallbackAudioOnlyToLowQualityWeb(videoId)
                    return@launch
                }
                ranked.forEach { if (it.clientName.isNotBlank()) audioTriedClients.add(it.clientName) }
                audioCandidateQueue.addAll(ranked)
                playNextAudioCandidateOrFallback(videoId)
            }
            return
        }

        fallbackAudioOnlyToLowQualityWeb(videoId)
    }

    private fun fallbackAudioOnlyToLowQualityWeb(videoId: String) {
        audioOnlyPlayer.stop()
        audioOnlyWebFallbackVideoId = videoId
        // Keep music player/bubble visible and video strictly hidden & blocked via blockVideoOnly=true
        if (musicPlayerMinimized) {
            binding.floatingMusicBubble.visibility = View.VISIBLE
        } else {
            binding.audioOnlyBar.visibility = View.VISIBLE
        }
        binding.tvAudioSubtitle.text = getString(R.string.data_saver_fallback_144p)
        binding.webView.evaluateJavascript(
            "if (window.__tubeShieldSetAudioOnly) { window.__tubeShieldSetAudioOnly(true, true); }",
            null
        )
        Toast.makeText(this, R.string.data_saver_fallback_144p, Toast.LENGTH_SHORT).show()
    }

    private fun disableAudioOnlyAndResumeVideo(showToast: Boolean) {
        audioResolveJob?.cancel()
        audioCandidateQueue.clear()
        audioTriedClients.clear()
        val vid = currentVideoId
        val posSec = if (audioOnlyPlayer.isActiveFor(vid)) {
            saveAudioOnlyWatchHistory(force = true)
            audioOnlyPlayer.currentPositionMs() / 1000
        } else {
            0
        }
        flushDataSavedBuffer()
        audioOnlyPlayer.stop()
        audioOnlyWebFallbackVideoId = ""
        musicPlayerMinimized = false
        stopAllMusicAnimations()
        MotionHelper.animateFloatingCard(binding.audioOnlyBar, false, currentSettings.animationsEnabled)
        MotionHelper.animateFloatingCard(binding.floatingMusicBubble, false, currentSettings.animationsEnabled)
        binding.webView.evaluateJavascript(
            "if (window.__tubeShieldSetAudioOnly) { window.__tubeShieldSetAudioOnly(false, false); }",
            null
        )
        if (showToast) {
            Toast.makeText(this, R.string.data_saver_disabled_toast, Toast.LENGTH_SHORT).show()
        }
        if (vid.isNotBlank() && !isShortsPage) {
            binding.webView.loadUrl(DataSaverHelper.buildSeekUrl(vid, posSec))
        } else if (vid.isNotBlank()) {
            binding.webView.reload()
        }
    }

    private fun saveAudioOnlyWatchHistory(force: Boolean) {
        val vid = audioOnlyPlayer.currentVideoId
        if (vid.isBlank()) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (!force && now - lastAudioHistorySaveMs < 10_000L) return
        lastAudioHistorySaveMs = now
        val posSec = audioOnlyPlayer.currentPositionMs() / 1000
        val durSec = audioOnlyPlayer.currentDurationMs() / 1000
        watchHistoryStore.recordOrUpdate(
            videoId = vid,
            title = audioOnlyPlayer.currentTitle,
            channel = audioOnlyPlayer.currentChannel,
            isShort = isShortsPage,
            positionSeconds = posSec,
            durationSeconds = durSec
        )
    }

    private fun flushDataSavedBuffer() {
        if (unsavedDataBytesBuffer > 0L) {
            val delta = unsavedDataBytesBuffer
            unsavedDataBytesBuffer = 0L
            prefsManager.addDataBytesSaved(delta)
        }
    }

    // ---- AudioOnlyPlayer.Listener ----

    override fun onAudioStateChanged(isPlaying: Boolean, videoId: String, title: String) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            updateAudioEqualizerUi(isPlaying)
            if (title.isNotBlank()) {
                currentVideoTitle = title
                binding.tvAudioTitle.text = title
                binding.tvMiniMusicTitle.text = title
            }
            if (videoId.isNotBlank()) {
                saveAudioOnlyWatchHistory(force = true)
            }
            if (isInBackground && bgSessionActive && currentSettings.backgroundAudioEnabled) {
                BackgroundAudioService.update(this, currentVideoTitle, isPlaying)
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
            if (isFinishing || isDestroyed || !currentSettings.audioOnlyMode) return@runOnUiThread
            if (!userSeekingAudio && durationMs > 0) {
                val pct = ((positionMs.toLong() * 1000L) / durationMs.toLong()).toInt().coerceIn(0, 1000)
                binding.seekAudioProgress.progress = pct
            }
            binding.tvAudioElapsed.text = com.tubeshield.app.data.WatchHistoryHelper.formatVideoDuration(positionMs / 1000)
            binding.tvAudioDuration.text = if (durationMs > 0) {
                com.tubeshield.app.data.WatchHistoryHelper.formatVideoDuration(durationMs / 1000)
            } else {
                "0:00"
            }
            val nowUidBytes = readUidTotalBytes()
            val trackUsedBytes = updateMusicDataUsedUi(nowUidBytes)
            val usedTxt = formatHumanBytes(trackUsedBytes)
            val savePct = DataSaverHelper.estimateSavingsPercent(kbps)
            binding.tvAudioSubtitle.text = if (isBuffering) {
                "Data: $usedTxt · ${getString(R.string.data_saver_loading)}"
            } else {
                "Data: $usedTxt · ${kbps}k · ~${savePct}% saved"
            }
            saveAudioOnlyWatchHistory(force = false)
        }
    }

    private fun updateMusicDataUsedUi(nowUidBytes: Long): Long {
        if (nowUidBytes >= 0L && audioTrackStartBytes < 0L) {
            audioTrackStartBytes = nowUidBytes
        }
        val trackUsedBytes = if (audioTrackStartBytes >= 0L && nowUidBytes >= 0L) {
            (nowUidBytes - audioTrackStartBytes).coerceAtLeast(0L)
        } else {
            0L
        }
        val sessionBytes = if (dataMeterBaselineBytes >= 0L && nowUidBytes >= 0L) {
            (nowUidBytes - dataMeterBaselineBytes).coerceAtLeast(0L)
        } else {
            dataMeterLastTotalBytes
        }
        val usedTxt = formatHumanBytes(trackUsedBytes)
        val speedTxt = formatHumanSpeed(dataMeterSmoothedBps.toLong())
        val sessionTxt = formatHumanBytes(sessionBytes)
        binding.tvAudioDataUsed.text = getString(R.string.music_data_used_strip, usedTxt, speedTxt, sessionTxt)
        return trackUsedBytes
    }

    override fun onAudioDataSavedTick(elapsedSeconds: Double, kbps: Int) {
        val delta = DataSaverHelper.estimateBytesSaved(elapsedSeconds, kbps)
        unsavedDataBytesBuffer += delta
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastDataFlushMs >= 5_000L) {
            lastDataFlushMs = now
            flushDataSavedBuffer()
        }
    }

    override fun onAudioCompleted(videoId: String) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            flushDataSavedBuffer()
            saveAudioOnlyWatchHistory(force = true)
            updateAudioEqualizerUi(false)
            if (!currentSettings.loopVideoEnabled && currentSettings.audioOnlyMode && videoId == currentVideoId) {
                playNextTrack()
            }
        }
    }

    override fun onAudioError(videoId: String) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (currentSettings.audioOnlyMode && videoId == currentVideoId) {
                playNextAudioCandidateOrFallback(videoId)
            }
        }
    }

    private fun canPostNotifications(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !canPostNotifications()) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onStatsReset() {
        updateShieldBadgeUi()
    }

    override fun onReloadRequested() {
        binding.webView.reload()
    }

    override fun onClearCacheRequested() {
        sponsorBlockClient.clearCache()
        binding.webView.clearCache(true)
        binding.webView.reload()
        Toast.makeText(this, "Cache cleared", Toast.LENGTH_SHORT).show()
    }

    override fun onCheckUpdatesRequested() {
        checkForAppUpdates(manual = true)
    }

    private fun maybeCheckForUpdatesOnLaunch() {
        val lastCheck = prefsManager.getLastUpdateCheckMs()
        val fiveMinutesMs = 5L * 60L * 1000L
        if (System.currentTimeMillis() - lastCheck < fiveMinutesMs) return
        checkForAppUpdates(manual = false)
    }

    private fun setupUpdatePopupBanner() {
        val anim = { currentSettings.animationsEnabled }
        val haptics = { currentSettings.hapticsEnabled }
        listOf(
            binding.btnUpdateBannerClose,
            binding.btnUpdateBannerLater,
            binding.btnUpdateBannerNow
        ).forEach { MotionHelper.attachPressSpring(it, anim, haptics) }

        binding.btnUpdateBannerClose.setOnClickListener {
            hideUpdatePopupBanner()
        }
        binding.btnUpdateBannerLater.setOnClickListener {
            hideUpdatePopupBanner()
        }
        binding.btnUpdateBannerNow.setOnClickListener {
            val info = activeUpdateBannerInfo ?: return@setOnClickListener
            hideUpdatePopupBanner()
            if (!com.tubeshield.app.update.AppUpdater.canInstallPackages(this)) {
                Toast.makeText(this, R.string.update_install_permission, Toast.LENGTH_LONG).show()
                com.tubeshield.app.update.AppUpdater.openInstallPermissionSettings(this)
            } else {
                startUpdateDownload(info)
            }
        }
    }

    private fun formatBannerFeatures(releaseNotes: String): String {
        val lines = releaseNotes
            .lineSequence()
            .map { raw ->
                raw.trim()
                    .replace(Regex("^#+\\s*"), "")
                    .replace(Regex("^[-*•]+\\s*"), "")
                    .replace(Regex("^\\d+\\.\\s*"), "")
                    .replace("**", "")
                    .replace("`", "")
                    .trim()
            }
            .filter { line ->
                line.isNotBlank() &&
                    !line.startsWith("Full Changelog", ignoreCase = true) &&
                    !line.startsWith("What's Changed", ignoreCase = true) &&
                    !line.startsWith("http://", ignoreCase = true) &&
                    !line.startsWith("https://", ignoreCase = true)
            }
            .take(3)
            .map { line -> "• ${if (line.length > 72) line.take(69).trimEnd() + "…" else line}" }
            .toList()
        return if (lines.isNotEmpty()) {
            lines.joinToString("\n")
        } else {
            "• Bug fixes & performance improvements"
        }
    }

    private fun showUpdatePopupBanner(info: com.tubeshield.app.update.UpdateInfo) {
        if (isFinishing || isDestroyed) return
        if (binding.splashOverlay.visibility == View.VISIBLE) {
            pendingUpdateBannerInfo = info
            return
        }
        activeUpdateBannerInfo = info

        val ctx = themedContext()
        val isGold = currentSettings.goldenThemeEnabled
        val isDark = currentSettings.darkModeEnabled
        val accent = if (isGold) LiquidGlassHelper.GOLD_ACCENT else ContextCompat.getColor(ctx, R.color.shield_active)
        val titleColor = if (isGold) LiquidGlassHelper.GOLD_HIGHLIGHT else ContextCompat.getColor(ctx, R.color.text_primary)
        val subColor = if (isGold) Color.parseColor("#E7D6A0") else ContextCompat.getColor(ctx, R.color.text_secondary)
        val btnTextOnAccent = if (isGold) LiquidGlassHelper.GOLD_DARK_TEXT else Color.WHITE

        binding.updatePopupBanner.setBackgroundResource(
            when {
                isGold -> R.drawable.bg_gold_card
                isDark -> R.drawable.bg_modern_card_glow_dark
                else -> R.drawable.bg_modern_card_glow_light
            }
        )
        binding.ivUpdateBannerIcon.imageTintList = ColorStateList.valueOf(accent)
        binding.tvUpdateBannerTitle.setTextColor(titleColor)
        binding.tvUpdateBannerSubtitle.setTextColor(subColor)
        binding.btnUpdateBannerClose.imageTintList = ColorStateList.valueOf(subColor)
        binding.btnUpdateBannerLater.setTextColor(subColor)
        binding.btnUpdateBannerLater.strokeColor = ColorStateList.valueOf(
            if (isGold) Color.parseColor("#59F5C542") else ContextCompat.getColor(ctx, R.color.stroke_subtle)
        )
        binding.btnUpdateBannerNow.backgroundTintList = ColorStateList.valueOf(accent)
        binding.btnUpdateBannerNow.setTextColor(btnTextOnAccent)
        binding.updateBannerCountdown.progressTintList = ColorStateList.valueOf(accent)

        val sizeLabel = if (info.apkSizeBytes > 0L) " · ${VideoDownloadHelper.formatBytes(info.apkSizeBytes)}" else ""
        binding.tvUpdateBannerTitle.text = "New Update · v${info.versionName}$sizeLabel"
        binding.tvUpdateBannerSubtitle.text = formatBannerFeatures(info.releaseNotes)

        mainHandler.removeCallbacks(dismissUpdateBannerRunnable)
        updateBannerCountdownAnim?.cancel()
        binding.updateBannerCountdown.progress = 1000

        val banner = binding.updatePopupBanner
        banner.animate().cancel()
        MotionHelper.stopLogoFloatMotion(binding.ivUpdateBannerIcon)
        val slideOffset = -dpToPx(120).toFloat()
        val springIn = android.view.animation.PathInterpolator(0.18f, 0.9f, 0.24f, 1.08f)
        val easeOut = android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f)

        banner.alpha = 0f
        banner.translationY = slideOffset
        banner.scaleX = 0.93f
        banner.scaleY = 0.93f
        banner.visibility = View.VISIBLE
        banner.bringToFront()
        banner.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(420L)
            .setInterpolator(springIn)
            .withLayer()
            .withEndAction {
                if (!isFinishing && !isDestroyed && banner.visibility == View.VISIBLE) {
                    MotionHelper.startLogoFloatMotion(
                        binding.ivUpdateBannerIcon,
                        currentSettings.animationsEnabled
                    )
                }
            }
            .start()

        // Smooth staggered glide for title/features and action buttons
        binding.tvUpdateBannerTitle.animate().cancel()
        binding.tvUpdateBannerTitle.alpha = 0f
        binding.tvUpdateBannerTitle.translationY = -dpToPx(6).toFloat()
        binding.tvUpdateBannerTitle.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(80L)
            .setDuration(280L)
            .setInterpolator(easeOut)
            .start()

        binding.tvUpdateBannerSubtitle.animate().cancel()
        binding.tvUpdateBannerSubtitle.alpha = 0f
        binding.tvUpdateBannerSubtitle.translationY = -dpToPx(4).toFloat()
        binding.tvUpdateBannerSubtitle.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(130L)
            .setDuration(300L)
            .setInterpolator(easeOut)
            .start()

        binding.btnUpdateBannerNow.animate().cancel()
        binding.btnUpdateBannerNow.scaleX = 0.88f
        binding.btnUpdateBannerNow.scaleY = 0.88f
        binding.btnUpdateBannerNow.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setStartDelay(150L)
            .setDuration(320L)
            .setInterpolator(springIn)
            .start()

        updateBannerCountdownAnim = android.animation.ObjectAnimator.ofInt(
            binding.updateBannerCountdown,
            "progress",
            1000,
            0
        ).apply {
            duration = UPDATE_BANNER_AUTO_DISMISS_MS
            interpolator = android.view.animation.LinearInterpolator()
            start()
        }
        mainHandler.postDelayed(dismissUpdateBannerRunnable, UPDATE_BANNER_AUTO_DISMISS_MS)
    }

    private fun hideUpdatePopupBanner() {
        mainHandler.removeCallbacks(dismissUpdateBannerRunnable)
        updateBannerCountdownAnim?.cancel()
        updateBannerCountdownAnim = null
        MotionHelper.stopLogoFloatMotion(binding.ivUpdateBannerIcon)
        val banner = binding.updatePopupBanner
        if (banner.visibility != View.VISIBLE) return
        val slideOffset = -dpToPx(110).toFloat()
        banner.animate().cancel()
        banner.animate()
            .alpha(0f)
            .translationY(slideOffset)
            .scaleX(0.95f)
            .scaleY(0.95f)
            .setDuration(260L)
            .setInterpolator(android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f))
            .withLayer()
            .withEndAction {
                banner.visibility = View.GONE
                banner.translationY = 0f
                banner.scaleX = 1f
                banner.scaleY = 1f
            }
            .start()
    }

    private fun checkForAppUpdates(manual: Boolean) {
        if (manual) {
            Toast.makeText(this, R.string.update_checking, Toast.LENGTH_SHORT).show()
        }
        lifecycleScope.launch {
            val result = com.tubeshield.app.update.AppUpdater.checkForUpdates(this@MainActivity)
            if (isFinishing || isDestroyed) return@launch
            val currentVersion = com.tubeshield.app.update.AppUpdater.getCurrentVersionName(this@MainActivity)
            when (result) {
                is com.tubeshield.app.update.UpdateCheckResult.Available -> {
                    prefsManager.setLastUpdateCheckMs(System.currentTimeMillis())
                    if (manual) {
                        showUpdateAvailableDialog(result.info)
                    } else {
                        showUpdatePopupBanner(result.info)
                    }
                }
                is com.tubeshield.app.update.UpdateCheckResult.UpToDate -> {
                    prefsManager.setLastUpdateCheckMs(System.currentTimeMillis())
                    if (manual) {
                        Toast.makeText(
                            this@MainActivity,
                            getString(R.string.update_up_to_date, currentVersion),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                is com.tubeshield.app.update.UpdateCheckResult.NoReleasePublished -> {
                    prefsManager.setLastUpdateCheckMs(System.currentTimeMillis())
                    if (manual) {
                        Toast.makeText(this@MainActivity, R.string.update_no_release, Toast.LENGTH_LONG).show()
                    }
                }
                is com.tubeshield.app.update.UpdateCheckResult.Error -> {
                    if (manual) {
                        Toast.makeText(this@MainActivity, result.message, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun showUpdateAvailableDialog(info: com.tubeshield.app.update.UpdateInfo) {
        val sizeText = if (info.apkSizeBytes > 0L) {
            " (${VideoDownloadHelper.formatBytes(info.apkSizeBytes)})"
        } else {
            ""
        }
        val msg = "${info.releaseNotes}\n\nSize: ${if (sizeText.isNotBlank()) sizeText.trim(' ', '(', ')') else "APK"}"
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.update_available_title, info.versionName))
            .setMessage(msg)
            .setPositiveButton(R.string.update_now) { _, _ ->
                if (!com.tubeshield.app.update.AppUpdater.canInstallPackages(this)) {
                    Toast.makeText(this, R.string.update_install_permission, Toast.LENGTH_LONG).show()
                    com.tubeshield.app.update.AppUpdater.openInstallPermissionSettings(this)
                } else {
                    startUpdateDownload(info)
                }
            }
            .setNegativeButton(R.string.update_later, null)
            .show()
    }

    private fun startUpdateDownload(info: com.tubeshield.app.update.UpdateInfo) {
        val pad = dpToPx(20)
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, dpToPx(14), pad, dpToPx(8))
        }
        val statusTv = android.widget.TextView(this).apply {
            setText(R.string.update_downloading)
            textSize = 13f
            setTextColor(ContextCompat.getColor(themedContext(), R.color.text_secondary))
        }
        val progressBar = android.widget.ProgressBar(
            this,
            null,
            android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            progress = 0
            layoutParams = android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dpToPx(10) }
        }
        container.addView(statusTv)
        container.addView(progressBar)

        var downloadJob: Job? = null
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.update_available_title, info.versionName))
            .setView(container)
            .setCancelable(false)
            .setNegativeButton(R.string.cancel) { _, _ ->
                downloadJob?.cancel()
            }
            .create()
        dialog.show()

        downloadJob = lifecycleScope.launch {
            val result = com.tubeshield.app.update.AppUpdater.downloadUpdateApk(
                this@MainActivity,
                info
            ) { downloaded, total ->
                if (total > 0L) {
                    val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                    progressBar.isIndeterminate = false
                    progressBar.progress = pct
                    statusTv.text = "${VideoDownloadHelper.formatBytes(downloaded)} / ${VideoDownloadHelper.formatBytes(total)} ($pct%)"
                } else {
                    progressBar.isIndeterminate = true
                    statusTv.text = VideoDownloadHelper.formatBytes(downloaded)
                }
            }
            if (dialog.isShowing) dialog.dismiss()
            if (isFinishing || isDestroyed) return@launch

            when (result) {
                is com.tubeshield.app.update.UpdateDownloadResult.Success -> {
                    val launched = com.tubeshield.app.update.AppUpdater.launchApkInstaller(
                        this@MainActivity,
                        result.apkFile
                    )
                    if (!launched) {
                        Toast.makeText(this@MainActivity, R.string.update_install_failed, Toast.LENGTH_LONG).show()
                    }
                }
                is com.tubeshield.app.update.UpdateDownloadResult.Failure -> {
                    Toast.makeText(this@MainActivity, result.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ---- Helpers ----

    private fun readRawResource(resId: Int): String {
        return resources.openRawResource(resId).bufferedReader().use { it.readText() }
    }

    private fun buildCleanMobileUserAgent(defaultUa: String?): String {
        if (defaultUa.isNullOrBlank()) return defaultUa ?: ""
        return defaultUa.replace("; wv", "").replace("Version/4.0 ", "")
    }

    private fun extractSupportedIntentUrl(intent: Intent?): String? {
        val data: Uri = intent?.data ?: return null
        val url = data.toString()
        return if (AdBlockEngine.isYouTubeOrRelatedUrl(url)) url else null
    }

    private fun isInPictureInPictureModeCompat(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode
    }

    companion object {
        private const val HOME_URL = "https://m.youtube.com"
        private const val JS_BRIDGE_NAME = "TubeShieldBridge"
        private const val UPDATE_BANNER_AUTO_DISMISS_MS = 5_000L
    }
}
