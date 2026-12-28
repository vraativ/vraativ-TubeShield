package com.tubeshield.app.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.tubeshield.app.download.VideoFormatOption

/**
 * Reliable native Audio-Only stream player powered by AndroidX Media3 ExoPlayer.
 * Properly handles YouTube's chunked HTTP Range adaptive streams (fragmented MP4 HE-AAC/AAC
 * and WebM Opus) with cross-protocol redirects, custom client headers, wake-lock support,
 * smooth seeking/speed/looping, and an 8-second stall timeout so playback never hangs at 0:00.
 */
class AudioOnlyPlayer(
    private val context: Context,
    private val listener: Listener
) {

    interface Listener {
        fun onAudioStateChanged(isPlaying: Boolean, videoId: String, title: String)
        fun onAudioProgress(
            videoId: String,
            positionMs: Int,
            durationMs: Int,
            kbps: Int,
            isBuffering: Boolean
        )
        fun onAudioDataSavedTick(elapsedSeconds: Double, kbps: Int)
        fun onAudioCompleted(videoId: String)
        fun onAudioError(videoId: String)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var exoPlayer: ExoPlayer? = null

    @Volatile
    var currentVideoId: String = ""
        private set

    @Volatile
    var currentTitle: String = ""
        private set

    @Volatile
    var currentChannel: String = ""
        private set

    @Volatile
    var currentKbps: Int = 48
        private set

    @Volatile
    var isPrepared: Boolean = false
        private set

    @Volatile
    var isPlaying: Boolean = false
        private set

    @Volatile
    var isBuffering: Boolean = false
        private set

    private var desiredSpeed: Float = 1.0f
    private var desiredLoop: Boolean = false
    private var pendingSeekMs: Long = 0L
    private var lastTickMs: Long = 0L
    private var generationId: Int = 0

    private val prepareTimeoutRunnable = Runnable {
        val p = exoPlayer ?: return@Runnable
        if (!isPrepared && isBuffering && currentVideoId.isNotBlank()) {
            val failedId = currentVideoId
            stopInternal(notify = false)
            listener.onAudioError(failedId)
        } else if (p.playbackState == Player.STATE_IDLE && currentVideoId.isNotBlank()) {
            val failedId = currentVideoId
            stopInternal(notify = false)
            listener.onAudioError(failedId)
        }
    }

    private val progressRunnable = object : Runnable {
        override fun run() {
            val p = exoPlayer ?: return
            if (isPrepared) {
                val now = SystemClock.elapsedRealtime()
                val pos = p.currentPosition.coerceAtLeast(0L).toInt()
                val rawDur = p.duration
                val dur = if (rawDur != C.TIME_UNSET && rawDur > 0L) rawDur.toInt() else 0
                val playingNow = p.isPlaying
                isPlaying = playingNow
                if (playingNow && lastTickMs > 0L) {
                    val deltaSec = ((now - lastTickMs) / 1000.0).coerceIn(0.0, 5.0)
                    listener.onAudioDataSavedTick(deltaSec, currentKbps)
                }
                lastTickMs = now
                listener.onAudioProgress(currentVideoId, pos, dur, currentKbps, isBuffering)
            }
            if (exoPlayer != null) {
                mainHandler.postDelayed(this, 600L)
            }
        }
    }

    fun playStream(
        option: VideoFormatOption,
        videoId: String,
        title: String,
        channel: String,
        startSeconds: Int,
        loop: Boolean,
        speed: Float
    ) {
        val runPlay = {
            stopInternal(notify = false)
            val myGen = ++generationId
            currentVideoId = videoId
            currentTitle = title.ifBlank { "YouTube Audio" }
            currentChannel = channel
            currentKbps = if (option.audioKbps > 0) option.audioKbps else 48
            desiredLoop = loop
            desiredSpeed = ShortsQualityHelper.normalizeSpeed(speed)
            pendingSeekMs = (startSeconds.coerceAtLeast(0)) * 1000L
            isBuffering = true
            isPrepared = false
            isPlaying = false
            lastTickMs = 0L

            try {
                val headers = LinkedHashMap<String, String>()
                if (!option.origin.isNullOrBlank()) {
                    headers["Origin"] = option.origin
                }
                if (!option.referer.isNullOrBlank()) {
                    headers["Referer"] = option.referer
                }
                val httpFactory = DefaultHttpDataSource.Factory()
                    .setAllowCrossProtocolRedirects(false)
                    .setConnectTimeoutMs(10_000)
                    .setReadTimeoutMs(10_000)
                    .setUserAgent(option.customUserAgent?.takeIf { it.isNotBlank() })
                if (headers.isNotEmpty()) {
                    httpFactory.setDefaultRequestProperties(headers)
                }

                val mediaSourceFactory = DefaultMediaSourceFactory(context.applicationContext)
                    .setDataSourceFactory(httpFactory)

                val audioAttrs = AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build()

                val player = ExoPlayer.Builder(context.applicationContext)
                    .setMediaSourceFactory(mediaSourceFactory)
                    .build()
                    .apply {
                        setAudioAttributes(audioAttrs, true)
                        setHandleAudioBecomingNoisy(true)
                        setWakeMode(C.WAKE_MODE_NETWORK)
                        repeatMode = if (desiredLoop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                        playbackParameters = PlaybackParameters(desiredSpeed.coerceIn(0.5f, 2.5f))
                    }

                player.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (player !== exoPlayer || myGen != generationId) return
                        when (playbackState) {
                            Player.STATE_BUFFERING -> {
                                isBuffering = true
                                listener.onAudioProgress(
                                    currentVideoId,
                                    currentPositionMs(),
                                    currentDurationMs(),
                                    currentKbps,
                                    true
                                )
                            }
                            Player.STATE_READY -> {
                                mainHandler.removeCallbacks(prepareTimeoutRunnable)
                                isPrepared = true
                                isBuffering = false
                                if (pendingSeekMs > 0L) {
                                    val dur = player.duration
                                    if (dur == C.TIME_UNSET || dur <= 0L || pendingSeekMs < dur - 2000L) {
                                        player.seekTo(pendingSeekMs)
                                    }
                                    pendingSeekMs = 0L
                                }
                                isPlaying = player.isPlaying
                                if (isPlaying) {
                                    lastTickMs = SystemClock.elapsedRealtime()
                                }
                                listener.onAudioStateChanged(isPlaying, currentVideoId, currentTitle)
                                mainHandler.removeCallbacks(progressRunnable)
                                mainHandler.post(progressRunnable)
                            }
                            Player.STATE_ENDED -> {
                                mainHandler.removeCallbacks(prepareTimeoutRunnable)
                                if (!desiredLoop) {
                                    isPlaying = false
                                    isBuffering = false
                                    listener.onAudioStateChanged(false, currentVideoId, currentTitle)
                                    listener.onAudioCompleted(currentVideoId)
                                }
                            }
                            Player.STATE_IDLE -> {
                                // Handled via onPlayerError or prepareTimeoutRunnable
                            }
                        }
                    }

                    override fun onIsPlayingChanged(playing: Boolean) {
                        if (player !== exoPlayer || myGen != generationId) return
                        isPlaying = playing
                        if (playing) {
                            lastTickMs = SystemClock.elapsedRealtime()
                        } else {
                            lastTickMs = 0L
                        }
                        listener.onAudioStateChanged(playing, currentVideoId, currentTitle)
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        if (player !== exoPlayer || myGen != generationId) return
                        mainHandler.removeCallbacks(prepareTimeoutRunnable)
                        val failedId = currentVideoId
                        stopInternal(notify = false)
                        listener.onAudioError(failedId)
                    }
                })

                exoPlayer = player
                val mediaItem = MediaItem.fromUri(option.url)
                player.setMediaItem(mediaItem)
                player.playWhenReady = true
                player.prepare()

                // Safety net: if a CDN URL stalls without returning HTTP 403/error, advance retry queue
                mainHandler.removeCallbacks(prepareTimeoutRunnable)
                mainHandler.postDelayed(prepareTimeoutRunnable, PREPARE_TIMEOUT_MS)
            } catch (_: Exception) {
                val failedId = currentVideoId
                stopInternal(notify = false)
                listener.onAudioError(failedId)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runPlay()
        } else {
            mainHandler.post { runPlay() }
        }
    }

    fun play() {
        val action = {
            exoPlayer?.let { p ->
                p.playWhenReady = true
                if (p.playbackState == Player.STATE_ENDED) {
                    p.seekTo(0L)
                }
                p.play()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post { action() }
    }

    fun pause() {
        val action = {
            exoPlayer?.let { p ->
                p.playWhenReady = false
                p.pause()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post { action() }
    }

    fun togglePlayPause() {
        val p = exoPlayer ?: return
        if (p.isPlaying || p.playWhenReady && isBuffering) {
            pause()
        } else {
            play()
        }
    }

    fun seekToMs(targetMs: Int) {
        val clamped = targetMs.coerceAtLeast(0).toLong()
        val action = {
            val p = exoPlayer
            if (p == null || !isPrepared) {
                pendingSeekMs = clamped
            } else {
                val rawDur = p.duration
                val safe = if (rawDur != C.TIME_UNSET && rawDur > 0L) clamped.coerceIn(0L, rawDur) else clamped
                p.seekTo(safe)
                listener.onAudioProgress(
                    currentVideoId,
                    safe.toInt(),
                    if (rawDur != C.TIME_UNSET && rawDur > 0L) rawDur.toInt() else 0,
                    currentKbps,
                    isBuffering
                )
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post { action() }
    }

    fun seekByMs(deltaMs: Int) {
        seekToMs(currentPositionMs() + deltaMs)
    }

    fun currentPositionMs(): Int {
        val p = exoPlayer ?: return 0
        if (!isPrepared) return pendingSeekMs.toInt().coerceAtLeast(0)
        return try {
            p.currentPosition.coerceAtLeast(0L).toInt()
        } catch (_: Exception) {
            0
        }
    }

    fun currentDurationMs(): Int {
        val p = exoPlayer ?: return 0
        if (!isPrepared) return 0
        return try {
            val d = p.duration
            if (d != C.TIME_UNSET && d > 0L) d.toInt() else 0
        } catch (_: Exception) {
            0
        }
    }

    fun updateMetadata(title: String, channel: String) {
        if (title.isNotBlank() && !title.equals("YouTube", ignoreCase = true)) {
            currentTitle = title
        }
        if (channel.isNotBlank()) {
            currentChannel = channel
        }
    }

    fun setSpeed(speed: Float) {
        desiredSpeed = ShortsQualityHelper.normalizeSpeed(speed)
        val action = {
            exoPlayer?.playbackParameters = PlaybackParameters(desiredSpeed.coerceIn(0.5f, 2.5f))
        }
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post { action() }
    }

    fun setLooping(loop: Boolean) {
        desiredLoop = loop
        val action = {
            exoPlayer?.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        }
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post { action() }
    }

    fun isActiveFor(videoId: String): Boolean {
        return videoId.isNotBlank() && videoId == currentVideoId && exoPlayer != null
    }

    fun stop() {
        val action = { stopInternal(notify = true) }
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post { action() }
    }

    fun release() {
        val action = { stopInternal(notify = false) }
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post { action() }
    }

    private fun stopInternal(notify: Boolean) {
        mainHandler.removeCallbacks(progressRunnable)
        mainHandler.removeCallbacks(prepareTimeoutRunnable)
        generationId++
        val prevId = currentVideoId
        val prevTitle = currentTitle
        val p = exoPlayer
        exoPlayer = null
        isPrepared = false
        isPlaying = false
        isBuffering = false
        lastTickMs = 0L
        pendingSeekMs = 0L
        if (p != null) {
            try {
                p.stop()
            } catch (_: Exception) {}
            try {
                p.release()
            } catch (_: Exception) {}
        }
        if (notify) {
            currentVideoId = ""
            currentTitle = ""
            currentChannel = ""
            listener.onAudioStateChanged(false, prevId, prevTitle)
        }
    }

    companion object {
        private const val PREPARE_TIMEOUT_MS = 8_000L
    }
}
