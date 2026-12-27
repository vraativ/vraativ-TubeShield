package com.tubeshield.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Lightweight, dependency-free async thumbnail loader with an in-memory LRU cache.
 * Only fetches HTTPS YouTube thumbnail URLs (`i.ytimg.com`).
 */
object ThumbnailLoader {

    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val executor = Executors.newFixedThreadPool(3) { r ->
        Thread(r, "TubeShield-ThumbLoader").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    fun load(imageView: ImageView, url: String, placeholderResId: Int = 0) {
        imageView.tag = url
        if (url.isBlank() || !url.startsWith("https://i.ytimg.com/")) {
            if (placeholderResId != 0) imageView.setImageResource(placeholderResId)
            else imageView.setImageDrawable(null)
            return
        }

        val cached = cache.get(url)
        if (cached != null && !cached.isRecycled) {
            imageView.setImageBitmap(cached)
            return
        }

        if (placeholderResId != 0) imageView.setImageResource(placeholderResId)
        else imageView.setImageDrawable(null)
        val viewRef = WeakReference(imageView)
        executor.execute {
            val bitmap = downloadBitmap(url) ?: return@execute
            cache.put(url, bitmap)
            mainHandler.post {
                val target = viewRef.get() ?: return@post
                if (target.tag == url) {
                    target.setImageBitmap(bitmap)
                }
            }
        }
    }

    private fun downloadBitmap(urlStr: String): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                instanceFollowRedirects = false
                useCaches = true
            }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.use { stream ->
                BitmapFactory.decodeStream(stream)
            }
        } catch (_: Exception) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {}
        }
    }
}
