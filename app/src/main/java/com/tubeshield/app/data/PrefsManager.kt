package com.tubeshield.app.data

import android.content.Context
import android.content.SharedPreferences

class PrefsManager(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var sessionStats = BlockStats()

    @Volatile
    private var allTimeStats = BlockStats(
        networkRequestsBlocked = prefs.getLong(KEY_STAT_REQUESTS, 0L),
        bannersHidden = prefs.getLong(KEY_STAT_BANNERS, 0L),
        videoAdsSkipped = prefs.getLong(KEY_STAT_VIDEO_ADS, 0L),
        sponsorsSkipped = prefs.getLong(KEY_STAT_SPONSORS, 0L),
        secondsSaved = Double.fromBits(
            prefs.getLong(KEY_STAT_SECONDS_BITS, 0.0.toBits())
        ).let { if (it.isFinite() && it >= 0.0) it else 0.0 }
    )

    @Volatile
    private var statsDirty = false
    private val flushHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val flushRunnable = Runnable { flushPendingStats() }

    private val recentEvents = ArrayDeque<BlockedEvent>(MAX_RECENT_EVENTS)
    private val eventsLock = Any()

    @Synchronized
    fun getSettings(): AppSettings {
        val savedCategories = prefs.getStringSet(KEY_SPONSOR_CATEGORIES, null)
            ?: AppSettings.DEFAULT_SPONSOR_CATEGORIES
        return AppSettings(
            masterEnabled = prefs.getBoolean(KEY_MASTER_ENABLED, true),
            blockAdRequestsAndBanners = prefs.getBoolean(KEY_BLOCK_REQUESTS_BANNERS, true),
            autoSkipVideoAds = prefs.getBoolean(KEY_AUTO_SKIP_VIDEO_ADS, true),
            deepJsonAdStripping = prefs.getBoolean(KEY_DEEP_JSON_STRIPPING, true),
            sponsorBlockEnabled = prefs.getBoolean(KEY_SPONSOR_BLOCK_ENABLED, true),
            backgroundAudioEnabled = prefs.getBoolean(KEY_BACKGROUND_AUDIO_ENABLED, true),
            hideShorts = prefs.getBoolean(KEY_HIDE_SHORTS, false),
            lockShortsFullscreen = prefs.getBoolean(KEY_LOCK_SHORTS_FULLSCREEN, true),
            darkModeEnabled = prefs.getBoolean(KEY_DARK_MODE_ENABLED, false),
            goldenThemeEnabled = prefs.getBoolean(KEY_GOLDEN_THEME_ENABLED, false),
            liquidGlassEnabled = prefs.getBoolean(KEY_LIQUID_GLASS_ENABLED, false),
            goldenStarsEnabled = prefs.getBoolean(KEY_GOLDEN_STARS_ENABLED, true),
            showDataMetersEnabled = prefs.getBoolean(KEY_SHOW_DATA_METERS_ENABLED, true),
            preferredVideoQuality = prefs.getString(KEY_PREFERRED_VIDEO_QUALITY, "auto") ?: "auto",
            preferredShortsQuality = prefs.getString(KEY_PREFERRED_SHORTS_QUALITY, "auto") ?: "auto",
            defaultPlaybackSpeed = prefs.getFloat(KEY_DEFAULT_PLAYBACK_SPEED, 1.0f)
                .let { if (it.isFinite() && it in 0.25f..2.5f) it else 1.0f },
            volumeBoostPercent = com.tubeshield.app.player.VolumeBoosterHelper.normalizePercent(
                prefs.getInt(KEY_VOLUME_BOOST_PERCENT, 100)
            ),
            audioOnlyMode = prefs.getBoolean(KEY_AUDIO_ONLY_MODE, false),
            dataSaverBitrate = com.tubeshield.app.player.DataSaverHelper.normalizeBitrateMode(
                prefs.getString(KEY_DATA_SAVER_BITRATE, com.tubeshield.app.player.DataSaverHelper.BITRATE_ULTRA)
            ),
            dataSaverBlockImages = prefs.getBoolean(KEY_DATA_SAVER_BLOCK_IMAGES, false),
            loopVideoEnabled = prefs.getBoolean(KEY_LOOP_VIDEO_ENABLED, false),
            hapticsEnabled = prefs.getBoolean(KEY_HAPTICS_ENABLED, true),
            animationsEnabled = prefs.getBoolean(KEY_ANIMATIONS_ENABLED, true),
            sponsorCategories = savedCategories.toSet()
        )
    }

    @Synchronized
    fun saveSettings(settings: AppSettings) {
        prefs.edit()
            .putBoolean(KEY_MASTER_ENABLED, settings.masterEnabled)
            .putBoolean(KEY_BLOCK_REQUESTS_BANNERS, settings.blockAdRequestsAndBanners)
            .putBoolean(KEY_AUTO_SKIP_VIDEO_ADS, settings.autoSkipVideoAds)
            .putBoolean(KEY_DEEP_JSON_STRIPPING, settings.deepJsonAdStripping)
            .putBoolean(KEY_SPONSOR_BLOCK_ENABLED, settings.sponsorBlockEnabled)
            .putBoolean(KEY_BACKGROUND_AUDIO_ENABLED, settings.backgroundAudioEnabled)
            .putBoolean(KEY_HIDE_SHORTS, settings.hideShorts)
            .putBoolean(KEY_LOCK_SHORTS_FULLSCREEN, settings.lockShortsFullscreen)
            .putBoolean(KEY_DARK_MODE_ENABLED, settings.darkModeEnabled)
            .putBoolean(KEY_GOLDEN_THEME_ENABLED, settings.goldenThemeEnabled)
            .putBoolean(KEY_LIQUID_GLASS_ENABLED, settings.liquidGlassEnabled)
            .putBoolean(KEY_GOLDEN_STARS_ENABLED, settings.goldenStarsEnabled)
            .putBoolean(KEY_SHOW_DATA_METERS_ENABLED, settings.showDataMetersEnabled)
            .putString(KEY_PREFERRED_VIDEO_QUALITY, settings.preferredVideoQuality)
            .putString(KEY_PREFERRED_SHORTS_QUALITY, settings.preferredShortsQuality)
            .putFloat(KEY_DEFAULT_PLAYBACK_SPEED, settings.defaultPlaybackSpeed)
            .putInt(KEY_VOLUME_BOOST_PERCENT, settings.volumeBoostPercent)
            .putBoolean(KEY_AUDIO_ONLY_MODE, settings.audioOnlyMode)
            .putString(KEY_DATA_SAVER_BITRATE, com.tubeshield.app.player.DataSaverHelper.normalizeBitrateMode(settings.dataSaverBitrate))
            .putBoolean(KEY_DATA_SAVER_BLOCK_IMAGES, settings.dataSaverBlockImages)
            .putBoolean(KEY_LOOP_VIDEO_ENABLED, settings.loopVideoEnabled)
            .putBoolean(KEY_HAPTICS_ENABLED, settings.hapticsEnabled)
            .putBoolean(KEY_ANIMATIONS_ENABLED, settings.animationsEnabled)
            .putStringSet(KEY_SPONSOR_CATEGORIES, HashSet(settings.sponsorCategories))
            .apply()
    }

    @Synchronized
    fun getAllTimeStats(): BlockStats = allTimeStats

    @Synchronized
    fun getSessionStats(): BlockStats = sessionStats

    @Synchronized
    fun recordNetworkBlock(domainOrPath: String) {
        sessionStats = sessionStats.copy(
            networkRequestsBlocked = sessionStats.networkRequestsBlocked + 1
        )
        allTimeStats = allTimeStats.copy(
            networkRequestsBlocked = allTimeStats.networkRequestsBlocked + 1
        )
        markStatsDirty()
        addEvent(BlockedEvent(type = "request", label = domainOrPath))
    }

    @Synchronized
    fun recordBannersHidden(count: Int, sampleLabel: String = "Ad container hidden") {
        if (count <= 0) return
        sessionStats = sessionStats.copy(
            bannersHidden = sessionStats.bannersHidden + count
        )
        allTimeStats = allTimeStats.copy(
            bannersHidden = allTimeStats.bannersHidden + count
        )
        markStatsDirty()
        addEvent(BlockedEvent(type = "banner", label = if (count == 1) sampleLabel else "$count banners hidden"))
    }

    @Synchronized
    fun recordVideoAdSkipped(secondsSaved: Double, label: String = "Video ad skipped") {
        val safeSeconds = secondsSaved.coerceIn(0.0, 300.0)
        sessionStats = sessionStats.copy(
            videoAdsSkipped = sessionStats.videoAdsSkipped + 1,
            secondsSaved = sessionStats.secondsSaved + safeSeconds
        )
        allTimeStats = allTimeStats.copy(
            videoAdsSkipped = allTimeStats.videoAdsSkipped + 1,
            secondsSaved = allTimeStats.secondsSaved + safeSeconds
        )
        markStatsDirty()
        addEvent(BlockedEvent(type = "video_ad", label = label))
    }

    @Synchronized
    fun recordSponsorSkipped(category: String, secondsSaved: Double) {
        val safeSeconds = secondsSaved.coerceIn(0.0, 1800.0)
        sessionStats = sessionStats.copy(
            sponsorsSkipped = sessionStats.sponsorsSkipped + 1,
            secondsSaved = sessionStats.secondsSaved + safeSeconds
        )
        allTimeStats = allTimeStats.copy(
            sponsorsSkipped = allTimeStats.sponsorsSkipped + 1,
            secondsSaved = allTimeStats.secondsSaved + safeSeconds
        )
        markStatsDirty()
        val niceCat = category.replaceFirstChar { it.uppercase() }
        addEvent(BlockedEvent(type = "sponsor", label = "Skipped $niceCat (${com.tubeshield.app.util.Formatters.formatDurationShort(safeSeconds)})"))
    }

    @Synchronized
    fun flushPendingStats() {
        flushHandler.removeCallbacks(flushRunnable)
        if (!statsDirty) return
        statsDirty = false
        val snap = allTimeStats
        prefs.edit()
            .putLong(KEY_STAT_REQUESTS, snap.networkRequestsBlocked)
            .putLong(KEY_STAT_BANNERS, snap.bannersHidden)
            .putLong(KEY_STAT_VIDEO_ADS, snap.videoAdsSkipped)
            .putLong(KEY_STAT_SPONSORS, snap.sponsorsSkipped)
            .putLong(KEY_STAT_SECONDS_BITS, snap.secondsSaved.toBits())
            .apply()
    }

    private fun markStatsDirty() {
        if (!statsDirty) {
            statsDirty = true
            flushHandler.removeCallbacks(flushRunnable)
            flushHandler.postDelayed(flushRunnable, 1500L)
        }
    }

    @Synchronized
    fun resetStats() {
        flushHandler.removeCallbacks(flushRunnable)
        statsDirty = false
        sessionStats = BlockStats()
        allTimeStats = BlockStats()
        prefs.edit()
            .putLong(KEY_STAT_REQUESTS, 0L)
            .putLong(KEY_STAT_BANNERS, 0L)
            .putLong(KEY_STAT_VIDEO_ADS, 0L)
            .putLong(KEY_STAT_SPONSORS, 0L)
            .putLong(KEY_STAT_SECONDS_BITS, 0.0.toBits())
            .putLong(KEY_DATA_BYTES_SAVED, 0L)
            .apply()
        synchronized(eventsLock) {
            recentEvents.clear()
        }
    }

    fun getLastUpdateCheckMs(): Long = prefs.getLong(KEY_LAST_UPDATE_CHECK_MS, 0L)

    fun setLastUpdateCheckMs(ts: Long) {
        prefs.edit().putLong(KEY_LAST_UPDATE_CHECK_MS, ts).apply()
    }

    @Synchronized
    fun getDataBytesSaved(): Long = prefs.getLong(KEY_DATA_BYTES_SAVED, 0L).coerceAtLeast(0L)

    @Synchronized
    fun addDataBytesSaved(deltaBytes: Long) {
        if (deltaBytes <= 0L) return
        val current = getDataBytesSaved()
        val next = if (Long.MAX_VALUE - current < deltaBytes) Long.MAX_VALUE else current + deltaBytes
        prefs.edit().putLong(KEY_DATA_BYTES_SAVED, next).apply()
    }

    @Synchronized
    fun resetDataBytesSaved() {
        prefs.edit().putLong(KEY_DATA_BYTES_SAVED, 0L).apply()
    }

    fun getRecentEvents(): List<BlockedEvent> {
        synchronized(eventsLock) {
            return recentEvents.toList()
        }
    }

    private fun addEvent(event: BlockedEvent) {
        synchronized(eventsLock) {
            if (recentEvents.size >= MAX_RECENT_EVENTS) {
                recentEvents.removeLast()
            }
            recentEvents.addFirst(event)
        }
    }

    companion object {
        private const val PREFS_NAME = "tubeshield_prefs"
        private const val MAX_RECENT_EVENTS = 40

        private const val KEY_MASTER_ENABLED = "master_enabled"
        private const val KEY_BLOCK_REQUESTS_BANNERS = "block_requests_banners"
        private const val KEY_AUTO_SKIP_VIDEO_ADS = "auto_skip_video_ads"
        private const val KEY_DEEP_JSON_STRIPPING = "deep_json_stripping"
        private const val KEY_SPONSOR_BLOCK_ENABLED = "sponsor_block_enabled"
        private const val KEY_BACKGROUND_AUDIO_ENABLED = "background_audio_enabled"
        private const val KEY_HIDE_SHORTS = "hide_shorts"
        private const val KEY_LOCK_SHORTS_FULLSCREEN = "lock_shorts_fullscreen"
        private const val KEY_DARK_MODE_ENABLED = "dark_mode_enabled"
        private const val KEY_GOLDEN_THEME_ENABLED = "golden_theme_enabled"
        private const val KEY_LIQUID_GLASS_ENABLED = "liquid_glass_enabled"
        private const val KEY_GOLDEN_STARS_ENABLED = "golden_stars_enabled"
        private const val KEY_SHOW_DATA_METERS_ENABLED = "show_data_meters_enabled"
        private const val KEY_PREFERRED_VIDEO_QUALITY = "preferred_video_quality"
        private const val KEY_PREFERRED_SHORTS_QUALITY = "preferred_shorts_quality"
        private const val KEY_DEFAULT_PLAYBACK_SPEED = "default_playback_speed"
        private const val KEY_VOLUME_BOOST_PERCENT = "volume_boost_percent"
        private const val KEY_AUDIO_ONLY_MODE = "audio_only_mode"
        private const val KEY_DATA_SAVER_BITRATE = "data_saver_bitrate"
        private const val KEY_DATA_SAVER_BLOCK_IMAGES = "data_saver_block_images"
        private const val KEY_DATA_BYTES_SAVED = "data_bytes_saved"
        private const val KEY_LOOP_VIDEO_ENABLED = "loop_video_enabled"
        private const val KEY_HAPTICS_ENABLED = "haptics_enabled"
        private const val KEY_ANIMATIONS_ENABLED = "animations_enabled"
        private const val KEY_SPONSOR_CATEGORIES = "sponsor_categories"
        private const val KEY_LAST_UPDATE_CHECK_MS = "last_update_check_ms"

        private const val KEY_STAT_REQUESTS = "stat_requests"
        private const val KEY_STAT_BANNERS = "stat_banners"
        private const val KEY_STAT_VIDEO_ADS = "stat_video_ads"
        private const val KEY_STAT_SPONSORS = "stat_sponsors"
        private const val KEY_STAT_SECONDS_BITS = "stat_seconds_bits"
    }
}
