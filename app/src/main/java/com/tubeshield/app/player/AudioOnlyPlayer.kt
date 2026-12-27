package com.tubeshield.app.player

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.tubeshield.app.download.VideoFormatOption

/**
 * Lightweight native Audio-Only stream player backed by Android MediaPlayer.
 * Streams ONLY audio (`audio/mp4` HE-AAC/AAC or `audio/webm` Opus) with zero video bytes downloaded,
 * full background wake-lock support, seek/speed/loop controls, and automatic error fallback signals.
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
    private var mediaPlayer: MediaPlayer? = null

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
    private var pendingSeekMs: Int = 0
    private var lastTickMs: Long = 0L

    private val progressRunnable = object : Runnable {
        override fun run() {
            val mp = mediaPlayer
            if (mp != null && isPrepared) {
                val now = android.os.SystemClock.elapsedRealtime()
                val pos = try { mp.currentPosition } catch (_: Exception) { 0 }
                val dur = try { mp.duration } catch (_: Exception) { 0 }
                val playingNow = try { mp.isPlaying } catch (_: Exception) { false }
                isPlaying = playingNow
                if (playingNow && lastTickMs > 0L) {
                    val deltaSec = ((now - lastTickMs) / 1000.0).coerceIn(0.0, 5.0)
                    listener.onAudioDataSavedTick(deltaSec, currentKbps)
                }
                lastTickMs = now
                listener.onAudioProgress(currentVideoId, pos, dur, currentKbps, isBuffering)
            }
            if (mediaPlayer != null) {
                mainHandler.postDelayed(this, 750L)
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
        stopInternal(notify = false)
        currentVideoId = videoId
        currentTitle = title.ifBlank { "YouTube Audio" }
        currentChannel = channel
        currentKbps = if (option.audioKbps > 0) option.audioKbps else 48
        desiredLoop = loop
        desiredSpeed = ShortsQualityHelper.normalizeSpeed(speed)
        pendingSeekMs = (startSeconds.coerceAtLeast(0)) * 1000
        isBuffering = true
        isPrepared = false
        isPlaying = false
        lastTickMs = 0L

        val mp = MediaPlayer()
        mediaPlayer = mp
        try {
            mp.setWakeMode(context.applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
        } catch (_: Exception) {}

        mp.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        mp.isLooping = desiredLoop

        mp.setOnPreparedListener { player ->
            if (player !== mediaPlayer) return@setOnPreparedListener
            isPrepared = true
            isBuffering = false
            applySpeedTo(player, desiredSpeed)
            if (pendingSeekMs > 0) {
                try {
                    val dur = player.duration
                    if (dur <= 0 || pendingSeekMs < dur - 2000) {
                        player.seekTo(pendingSeekMs)
                    }
                } catch (_: Exception) {}
                pendingSeekMs = 0
            }
            try {
                player.start()
                isPlaying = true
                lastTickMs = android.os.SystemClock.elapsedRealtime()
            } catch (_: Exception) {
                isPlaying = false
            }
            listener.onAudioStateChanged(isPlaying, currentVideoId, currentTitle)
            mainHandler.removeCallbacks(progressRunnable)
            mainHandler.post(progressRunnable)
        }

        mp.setOnInfoListener { player, what, _ ->
            if (player !== mediaPlayer) return@setOnInfoListener false
            when (what) {
                MediaPlayer.MEDIA_INFO_BUFFERING_START -> {
                    isBuffering = true
                    true
                }
                MediaPlayer.MEDIA_INFO_BUFFERING_END -> {
                    isBuffering = false
                    true
                }
                else -> false
            }
        }

        mp.setOnCompletionListener { player ->
            if (player !== mediaPlayer) return@setOnCompletionListener
            if (!desiredLoop) {
                isPlaying = false
                listener.onAudioStateChanged(false, currentVideoId, currentTitle)
                listener.onAudioCompleted(currentVideoId)
            }
        }

        mp.setOnErrorListener { player, _, _ ->
            if (player !== mediaPlayer) return@setOnErrorListener true
            val failedId = currentVideoId
            stopInternal(notify = false)
            listener.onAudioError(failedId)
            true
        }

        try {
            val headers = LinkedHashMap<String, String>()
            if (!option.customUserAgent.isNullOrBlank()) {
                headers["User-Agent"] = option.customUserAgent
            }
            if (!option.origin.isNullOrBlank()) {
                headers["Origin"] = option.origin
            }
            if (!option.referer.isNullOrBlank()) {
                headers["Referer"] = option.referer
            }
            mp.setDataSource(context.applicationContext, Uri.parse(option.url), headers)
            mp.prepareAsync()
        } catch (_: Exception) {
            val failedId = currentVideoId
            stopInternal(notify = false)
            listener.onAudioError(failedId)
        }
    }

    fun play() {
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        try {
            if (!mp.isPlaying) {
                mp.start()
                isPlaying = true
                lastTickMs = android.os.SystemClock.elapsedRealtime()
                listener.onAudioStateChanged(true, currentVideoId, currentTitle)
            }
        } catch (_: Exception) {}
    }

    fun pause() {
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        try {
            if (mp.isPlaying) {
                mp.pause()
            }
            isPlaying = false
            lastTickMs = 0L
            listener.onAudioStateChanged(false, currentVideoId, currentTitle)
        } catch (_: Exception) {}
    }

    fun togglePlayPause() {
        if (isPlaying) pause() else play()
    }

    fun seekToMs(targetMs: Int) {
        val mp = mediaPlayer ?: return
        if (!isPrepared) {
            pendingSeekMs = targetMs.coerceAtLeast(0)
            return
        }
        try {
            val dur = mp.duration.coerceAtLeast(0)
            val clamped = if (dur > 0) targetMs.coerceIn(0, dur) else targetMs.coerceAtLeast(0)
            mp.seekTo(clamped)
            listener.onAudioProgress(currentVideoId, clamped, dur, currentKbps, isBuffering)
        } catch (_: Exception) {}
    }

    fun seekByMs(deltaMs: Int) {
        val pos = currentPositionMs()
        seekToMs(pos + deltaMs)
    }

    fun currentPositionMs(): Int {
        val mp = mediaPlayer ?: return 0
        if (!isPrepared) return pendingSeekMs
        return try { mp.currentPosition.coerceAtLeast(0) } catch (_: Exception) { 0 }
    }

    fun currentDurationMs(): Int {
        val mp = mediaPlayer ?: return 0
        if (!isPrepared) return 0
        return try { mp.duration.coerceAtLeast(0) } catch (_: Exception) { 0 }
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
        val mp = mediaPlayer
        if (mp != null && isPrepared) {
            applySpeedTo(mp, desiredSpeed)
        }
    }

    fun setLooping(loop: Boolean) {
        desiredLoop = loop
        try {
            mediaPlayer?.isLooping = loop
        } catch (_: Exception) {}
    }

    fun isActiveFor(videoId: String): Boolean {
        return videoId.isNotBlank() && videoId == currentVideoId && mediaPlayer != null
    }

    fun stop() {
        stopInternal(notify = true)
    }

    fun release() {
        stopInternal(notify = false)
    }

    private fun applySpeedTo(mp: MediaPlayer, speed: Float) {
        try {
            val wasPlaying = mp.isPlaying
            val params = mp.playbackParams
            params.speed = speed.coerceIn(0.5f, 2.5f)
            mp.playbackParams = params
            if (!wasPlaying && mp.isPlaying) {
                mp.pause()
            }
        } catch (_: Exception) {}
    }

    private fun stopInternal(notify: Boolean) {
        mainHandler.removeCallbacks(progressRunnable)
        val prevId = currentVideoId
        val prevTitle = currentTitle
        val mp = mediaPlayer
        mediaPlayer = null
        isPrepared = false
        isPlaying = false
        isBuffering = false
        lastTickMs = 0L
        pendingSeekMs = 0
        if (mp != null) {
            try {
                if (mp.isPlaying) mp.stop()
            } catch (_: Exception) {}
            try {
                mp.reset()
            } catch (_: Exception) {}
            try {
                mp.release()
            } catch (_: Exception) {}
        }
        if (notify) {
            currentVideoId = ""
            currentTitle = ""
            currentChannel = ""
            listener.onAudioStateChanged(false, prevId, prevTitle)
        }
    }
}
