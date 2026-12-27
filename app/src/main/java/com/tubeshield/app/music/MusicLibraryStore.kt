package com.tubeshield.app.music

import android.content.Context
import com.tubeshield.app.data.WatchHistoryHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Local atomic JSON store for Music Mode Favorites (`filesDir/music_library.json`).
 * Zero cloud/network overhead — keeps user's liked songs permanently on device.
 */
class MusicLibraryStore(context: Context) {

    private val libraryFile = File(context.applicationContext.filesDir, FILE_NAME)
    private val tempFile = File(context.applicationContext.filesDir, "$FILE_NAME.tmp")
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "TubeShield-MusicLibraryIO").apply { isDaemon = true }
    }
    private val lock = Any()

    @Volatile
    private var favorites: List<MusicTrack> = loadFromDisk()

    fun getFavorites(): List<MusicTrack> = synchronized(lock) { favorites }

    fun isFavorite(videoId: String): Boolean = synchronized(lock) {
        favorites.any { it.videoId == videoId }
    }

    /** Returns true if the track is now favorited, false if removed. */
    fun toggleFavorite(track: MusicTrack): Boolean {
        val cleanId = track.videoId.trim()
        if (!WatchHistoryHelper.isValidVideoId(cleanId)) return false
        val added: Boolean
        val snapshot: List<MusicTrack>
        synchronized(lock) {
            val idx = favorites.indexOfFirst { it.videoId == cleanId }
            if (idx >= 0) {
                favorites = favorites.filterNot { it.videoId == cleanId }
                added = false
            } else {
                val entry = track.copy(
                    videoId = cleanId,
                    title = track.title.ifBlank { "Music" },
                    addedAtMs = System.currentTimeMillis()
                )
                favorites = listOf(entry) + favorites.take(MAX_FAVORITES - 1)
                added = true
            }
            snapshot = favorites
        }
        persistAsync(snapshot)
        return added
    }

    private fun loadFromDisk(): List<MusicTrack> {
        return try {
            if (!libraryFile.exists()) return emptyList()
            val arr = JSONArray(libraryFile.readText())
            val out = ArrayList<MusicTrack>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("videoId", "").trim()
                if (!WatchHistoryHelper.isValidVideoId(id)) continue
                out.add(
                    MusicTrack(
                        videoId = id,
                        title = o.optString("title", "Music"),
                        channel = o.optString("channel", ""),
                        durationText = o.optString("durationText", ""),
                        addedAtMs = o.optLong("addedAtMs", 0L)
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun persistAsync(snapshot: List<MusicTrack>) {
        ioExecutor.execute {
            try {
                val arr = JSONArray()
                for (t in snapshot) {
                    arr.put(
                        JSONObject().apply {
                            put("videoId", t.videoId)
                            put("title", t.title)
                            put("channel", t.channel)
                            put("durationText", t.durationText)
                            put("addedAtMs", t.addedAtMs)
                        }
                    )
                }
                tempFile.writeText(arr.toString())
                if (!tempFile.renameTo(libraryFile)) {
                    libraryFile.writeText(arr.toString())
                    tempFile.delete()
                }
            } catch (_: Exception) {}
        }
    }

    companion object {
        private const val FILE_NAME = "music_library.json"
        private const val MAX_FAVORITES = 300
    }
}
