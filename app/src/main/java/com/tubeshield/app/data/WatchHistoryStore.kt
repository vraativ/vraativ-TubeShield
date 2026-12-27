package com.tubeshield.app.data

import android.content.Context
import java.io.File
import java.util.concurrent.Executors

/**
 * Disk-backed persistent Watch History store (`filesDir/watch_history.json`).
 *
 * Uses atomic temp-file writes on a single background executor so scrolling/playback never stutters
 * and saved videos are never corrupted or lost on app restarts. Entries are NEVER auto-expired or
 * deleted until the user explicitly removes an item or taps Clear All.
 */
class WatchHistoryStore(context: Context) {

    private val historyFile = File(context.applicationContext.filesDir, FILE_NAME)
    private val tempFile = File(context.applicationContext.filesDir, "$FILE_NAME.tmp")
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "TubeShield-WatchHistoryIO").apply { isDaemon = true }
    }
    private val lock = Any()

    @Volatile
    private var items: List<WatchHistoryItem> = loadFromDisk()

    @Volatile
    private var lastSessionVideoId: String = ""

    fun getAll(): List<WatchHistoryItem> = synchronized(lock) { items }

    fun getCount(): Int = synchronized(lock) { items.size }

    fun search(query: String): List<WatchHistoryItem> = synchronized(lock) {
        WatchHistoryHelper.filter(items, query)
    }

    fun recordOrUpdate(
        videoId: String,
        title: String?,
        channel: String?,
        isShort: Boolean,
        positionSeconds: Int,
        durationSeconds: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val cleanId = videoId.trim()
        if (!WatchHistoryHelper.isValidVideoId(cleanId)) return false

        val snapshotToWrite: List<WatchHistoryItem>
        synchronized(lock) {
            val isNewWatch = cleanId != lastSessionVideoId
            val updated = WatchHistoryHelper.upsert(
                existing = items,
                videoId = cleanId,
                rawTitle = title,
                rawChannel = channel,
                isShort = isShort,
                positionSeconds = positionSeconds,
                durationSeconds = durationSeconds,
                nowMs = nowMs,
                countAsNewWatch = isNewWatch
            )
            lastSessionVideoId = cleanId
            if (updated == items) return false
            items = updated
            snapshotToWrite = updated
        }
        persistAsync(snapshotToWrite)
        return true
    }

    fun markLeftPlayer() {
        synchronized(lock) {
            lastSessionVideoId = ""
        }
    }

    fun remove(videoId: String) {
        val snapshotToWrite: List<WatchHistoryItem>
        synchronized(lock) {
            val updated = WatchHistoryHelper.removeById(items, videoId)
            if (updated.size == items.size) return
            items = updated
            if (lastSessionVideoId == videoId.trim()) {
                lastSessionVideoId = ""
            }
            snapshotToWrite = updated
        }
        persistAsync(snapshotToWrite)
    }

    fun clearAll() {
        synchronized(lock) {
            items = emptyList()
            lastSessionVideoId = ""
        }
        ioExecutor.execute {
            try {
                if (tempFile.exists()) tempFile.delete()
                if (historyFile.exists()) historyFile.delete()
            } catch (_: Exception) {}
        }
    }

    fun flushBlocking() {
        try {
            val future = ioExecutor.submit {}
            future.get()
        } catch (_: Exception) {}
    }

    private fun loadFromDisk(): List<WatchHistoryItem> {
        return try {
            if (!historyFile.exists()) {
                emptyList()
            } else {
                val text = historyFile.readText(Charsets.UTF_8)
                WatchHistoryHelper.parseJsonString(text)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun persistAsync(snapshot: List<WatchHistoryItem>) {
        ioExecutor.execute {
            try {
                val json = WatchHistoryHelper.toJsonString(snapshot)
                historyFile.parentFile?.mkdirs()
                tempFile.writeText(json, Charsets.UTF_8)
                if (!tempFile.renameTo(historyFile)) {
                    historyFile.writeText(json, Charsets.UTF_8)
                    tempFile.delete()
                }
            } catch (_: Exception) {}
        }
    }

    companion object {
        private const val FILE_NAME = "watch_history.json"
    }
}
