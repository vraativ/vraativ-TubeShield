package com.tubeshield.app.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import androidx.core.app.NotificationCompat
import com.tubeshield.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

sealed class DownloadResult {
    data class Success(val uri: Uri?, val fileName: String, val bytesWritten: Long) : DownloadResult()
    data class Failure(val message: String) : DownloadResult()
}

/**
 * Downloads a direct video stream using chunked HTTP Range requests (to avoid
 * YouTube CDN 403/throttling), falls back to fresh Innertube ANDROID_VR/ANDROID/IOS
 * URLs if the WebView URL returns HTTP 403, and saves directly into the device Gallery
 * (Movies/TubeShield) via MediaStore.
 */
object GalleryDownloader {

    private const val CHANNEL_ID = "tubeshield_downloads"
    private const val MAX_REDIRECTS = 5
    private const val BUFFER_SIZE = 32 * 1024
    private const val CHUNK_SIZE_BYTES = 2L * 1024L * 1024L // 2 MB Range chunks
    private const val MAX_CHUNK_RETRIES = 2
    private val nextNotificationId = AtomicInteger(5100)

    private class HttpStatusException(val code: Int, message: String) : IOException(message)

    suspend fun downloadToGallery(
        context: Context,
        format: VideoFormatOption,
        videoTitle: String,
        userAgent: String
    ): DownloadResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val notifManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureNotificationChannel(appContext, notifManager)

        val notifId = nextNotificationId.getAndIncrement()
        val safeTitle = videoTitle.trim().ifBlank { "YouTube Video" }

        showProgressNotification(appContext, notifManager, notifId, safeTitle, -1, format.contentLengthBytes, 0L)

        // Build candidate list: start with user's selected format, then resolve fresh fallback clients on 403/error.
        val triedUrls = HashSet<String>()
        val candidates = ArrayDeque<VideoFormatOption>()
        candidates.addLast(format)
        var fallbackResolved = false
        var lastError: Exception? = null

        while (candidates.isNotEmpty()) {
            val candidate = candidates.removeFirst()
            if (!triedUrls.add(candidate.url)) continue

            val attempt = tryDownloadCandidate(
                appContext = appContext,
                notifManager = notifManager,
                notifId = notifId,
                candidate = candidate,
                safeTitle = safeTitle,
                defaultUserAgent = userAgent
            )

            if (attempt is DownloadResult.Success) {
                return@withContext attempt
            }

            val err = (attempt as _InternalFailure).cause
            lastError = err

            val shouldTryFallback = !fallbackResolved &&
                format.videoId.isNotBlank() &&
                (err is HttpStatusException && err.code in listOf(403, 404, 410, 429) || err is IOException)

            if (shouldTryFallback) {
                fallbackResolved = true
                showProgressNotification(appContext, notifManager, notifId, safeTitle, -1, 0L, 0L)
                val freshFormats = InnertubeClientResolver.fetchProgressiveFormats(format.videoId)
                val ordered = prioritizeFallbackFormats(freshFormats, format)
                for (f in ordered) {
                    if (f.url !in triedUrls) {
                        candidates.addLast(f)
                    }
                }
            }
        }

        val errorMsg = lastError?.message?.takeIf { it.isNotBlank() }
            ?: appContext.getString(R.string.download_failed)
        showFailedNotification(appContext, notifManager, notifId, safeTitle, errorMsg)
        DownloadResult.Failure(errorMsg)
    }

    private sealed class _InternalAttempt
    private class _InternalFailure(val cause: Exception) : _InternalAttempt()

    private suspend fun tryDownloadCandidate(
        appContext: Context,
        notifManager: NotificationManager,
        notifId: Int,
        candidate: VideoFormatOption,
        safeTitle: String,
        defaultUserAgent: String
    ): Any {
        val fileName = VideoDownloadHelper.sanitizeFileName(
            rawTitle = safeTitle,
            qualityLabel = candidate.qualityLabel,
            extension = candidate.fileExtension
        )

        val ua = candidate.customUserAgent?.takeIf { it.isNotBlank() } ?: defaultUserAgent
        val origin = candidate.origin ?: "https://m.youtube.com"
        val referer = candidate.referer ?: "https://m.youtube.com/"
        val cookieHeader = if (candidate.includeCookies) buildYouTubeCookieHeader(candidate.url) else ""

        var mediaStoreUri: Uri? = null
        var legacyFile: File? = null
        var outputStream: OutputStream? = null
        var probeConn: HttpURLConnection? = null

        try {
            // Probe first chunk with Range header (fixes HTTP 403 & lets us validate content before creating MediaStore row).
            val firstEnd = CHUNK_SIZE_BYTES - 1L
            probeConn = openFollowingRedirects(
                startUrl = candidate.url,
                userAgent = ua,
                origin = origin,
                referer = referer,
                cookieHeader = cookieHeader,
                rangeStart = 0L,
                rangeEnd = firstEnd
            )

            val firstCode = probeConn.responseCode
            if (firstCode != HttpURLConnection.HTTP_OK && firstCode != HttpURLConnection.HTTP_PARTIAL) {
                throw HttpStatusException(firstCode, "Server returned HTTP $firstCode")
            }

            val contentTypeHeader = probeConn.contentType?.substringBefore(';')?.trim().orEmpty()
            if (contentTypeHeader.startsWith("text/", ignoreCase = true)) {
                throw HttpStatusException(403, "Stream returned non-video response ($contentTypeHeader)")
            }

            val mimeType = if (contentTypeHeader.startsWith("video/", ignoreCase = true)) {
                contentTypeHeader
            } else {
                candidate.cleanMimeType
            }

            val contentRangeTotal = VideoDownloadHelper.parseContentRangeTotal(
                probeConn.getHeaderField("Content-Range")
            )
            val totalBytes = when {
                contentRangeTotal > 0L -> contentRangeTotal
                firstCode == HttpURLConnection.HTTP_OK && probeConn.contentLengthLong > 0L -> probeConn.contentLengthLong
                candidate.contentLengthBytes > 0L -> candidate.contentLengthBytes
                else -> -1L
            }
            val serverSupportsRange = (firstCode == HttpURLConnection.HTTP_PARTIAL)

            if (totalBytes in 1..4095L) {
                throw HttpStatusException(403, "Stream did not return a valid video file")
            }

            // Create Gallery destination only after the stream is verified!
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/TubeShield")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val insertedUri = appContext.contentResolver.insert(collection, values)
                    ?: throw IOException("Unable to create Gallery entry")
                mediaStoreUri = insertedUri
                outputStream = appContext.contentResolver.openOutputStream(insertedUri)
                    ?: throw IOException("Unable to open output stream")
            } else {
                @Suppress("DEPRECATION")
                val moviesDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    "TubeShield"
                )
                if (!moviesDir.exists()) moviesDir.mkdirs()
                val targetFile = uniqueLegacyFile(moviesDir, fileName)
                legacyFile = targetFile
                outputStream = FileOutputStream(targetFile)
            }

            val buffer = ByteArray(BUFFER_SIZE)
            var bytesWritten = 0L
            var lastNotifTime = 0L

            outputStream.use { outStream ->
                // Write the already-opened first response
                val firstConn = probeConn ?: throw IOException("Connection lost before reading stream")
                bytesWritten += copyStreamWithProgress(
                    conn = firstConn,
                    outStream = outStream,
                    buffer = buffer,
                    startWritten = bytesWritten,
                    totalBytes = totalBytes
                ) { written, now ->
                    if (now - lastNotifTime >= 400L) {
                        lastNotifTime = now
                        val percent = computePercent(written, totalBytes)
                        showProgressNotification(appContext, notifManager, notifId, safeTitle, percent, totalBytes, written)
                    }
                }
                firstConn.disconnect()
                probeConn = null

                // Fetch remaining chunks if server honored Range (HTTP 206) and more bytes remain.
                if (serverSupportsRange && (totalBytes <= 0L || bytesWritten < totalBytes)) {
                    while (totalBytes <= 0L || bytesWritten < totalBytes) {
                        val start = bytesWritten
                        val end = if (totalBytes > 0L) {
                            minOf(start + CHUNK_SIZE_BYTES - 1L, totalBytes - 1L)
                        } else {
                            start + CHUNK_SIZE_BYTES - 1L
                        }

                        val chunkBytes = downloadChunkWithRetry(
                            candidateUrl = candidate.url,
                            ua = ua,
                            origin = origin,
                            referer = referer,
                            cookieHeader = cookieHeader,
                            start = start,
                            end = end,
                            outStream = outStream,
                            buffer = buffer,
                            baseWritten = bytesWritten,
                            totalBytes = totalBytes
                        ) { written, now ->
                            if (now - lastNotifTime >= 400L) {
                                lastNotifTime = now
                                val percent = computePercent(written, totalBytes)
                                showProgressNotification(appContext, notifManager, notifId, safeTitle, percent, totalBytes, written)
                            }
                        }

                        if (chunkBytes <= 0L) break
                        bytesWritten += chunkBytes
                    }
                }
                outStream.flush()
            }

            if (bytesWritten < 4096L) {
                throw IOException("Downloaded file is empty or incomplete")
            }

            val resultUri: Uri?
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mediaStoreUri != null) {
                val completeValues = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                appContext.contentResolver.update(mediaStoreUri, completeValues, null, null)
                resultUri = mediaStoreUri
            } else {
                val file = legacyFile
                if (file != null) {
                    MediaScannerConnection.scanFile(
                        appContext,
                        arrayOf(file.absolutePath),
                        arrayOf(mimeType),
                        null
                    )
                    resultUri = Uri.fromFile(file)
                } else {
                    resultUri = null
                }
            }

            showCompletedNotification(appContext, notifManager, notifId, safeTitle, resultUri, mimeType, bytesWritten)
            return DownloadResult.Success(resultUri, fileName, bytesWritten)
        } catch (e: Exception) {
            try {
                probeConn?.disconnect()
            } catch (_: Exception) {}
            try {
                outputStream?.close()
            } catch (_: Exception) {}
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mediaStoreUri != null) {
                try {
                    appContext.contentResolver.delete(mediaStoreUri, null, null)
                } catch (_: Exception) {}
            }
            val fileToDelete = legacyFile
            if (fileToDelete != null && fileToDelete.exists()) {
                try {
                    fileToDelete.delete()
                } catch (_: Exception) {}
            }
            return _InternalFailure(e)
        }
    }

    private suspend fun downloadChunkWithRetry(
        candidateUrl: String,
        ua: String,
        origin: String,
        referer: String,
        cookieHeader: String,
        start: Long,
        end: Long,
        outStream: OutputStream,
        buffer: ByteArray,
        baseWritten: Long,
        totalBytes: Long,
        onProgress: (written: Long, nowMs: Long) -> Unit
    ): Long {
        var attempt = 0
        var lastErr: Exception? = null
        while (attempt <= MAX_CHUNK_RETRIES) {
            var conn: HttpURLConnection? = null
            try {
                conn = openFollowingRedirects(
                    startUrl = candidateUrl,
                    userAgent = ua,
                    origin = origin,
                    referer = referer,
                    cookieHeader = cookieHeader,
                    rangeStart = start,
                    rangeEnd = end
                )
                val code = conn.responseCode
                if (code == 416) {
                    // Range Not Satisfiable => reached EOF
                    return 0L
                }
                if (code != HttpURLConnection.HTTP_PARTIAL && code != HttpURLConnection.HTTP_OK) {
                    throw HttpStatusException(code, "Server returned HTTP $code")
                }
                return copyStreamWithProgress(conn, outStream, buffer, baseWritten, totalBytes, onProgress)
            } catch (e: HttpStatusException) {
                if (e.code == 403 || e.code == 404 || e.code == 410) throw e
                lastErr = e
            } catch (e: Exception) {
                lastErr = e
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Exception) {}
            }
            attempt++
            if (attempt <= MAX_CHUNK_RETRIES) {
                delay(450L * attempt)
            }
        }
        throw lastErr ?: IOException("Chunk download failed")
    }

    private fun copyStreamWithProgress(
        conn: HttpURLConnection,
        outStream: OutputStream,
        buffer: ByteArray,
        startWritten: Long,
        totalBytes: Long,
        onProgress: (written: Long, nowMs: Long) -> Unit
    ): Long {
        var chunkWritten = 0L
        conn.inputStream.use { inStream ->
            while (true) {
                val read = inStream.read(buffer)
                if (read == -1) break
                outStream.write(buffer, 0, read)
                chunkWritten += read
                onProgress(startWritten + chunkWritten, System.currentTimeMillis())
            }
        }
        // Check sanity only against totalBytes when known (not strict in case of chunk EOF)
        if (totalBytes > 0L) {
            onProgress(startWritten + chunkWritten, System.currentTimeMillis())
        }
        return chunkWritten
    }

    private fun openFollowingRedirects(
        startUrl: String,
        userAgent: String,
        origin: String,
        referer: String,
        cookieHeader: String,
        rangeStart: Long,
        rangeEnd: Long
    ): HttpURLConnection {
        var currentUrl = startUrl
        var redirects = 0

        while (true) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("Origin", origin)
                setRequestProperty("Referer", referer)
                setRequestProperty("Range", "bytes=$rangeStart-$rangeEnd")
                if (cookieHeader.isNotBlank()) {
                    setRequestProperty("Cookie", cookieHeader)
                }
            }

            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308) && redirects < MAX_REDIRECTS) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("Redirect missing Location header")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
                redirects++
                continue
            }
            return conn
        }
    }

    private fun buildYouTubeCookieHeader(targetUrl: String): String {
        val cm = try {
            CookieManager.getInstance()
        } catch (_: Exception) {
            return ""
        }
        val cookieMap = LinkedHashMap<String, String>()
        val sources = listOf("https://m.youtube.com", "https://www.youtube.com", targetUrl)
        for (src in sources) {
            val raw = try {
                cm.getCookie(src)
            } catch (_: Exception) {
                null
            } ?: continue
            for (pair in raw.split(';')) {
                val trimmed = pair.trim()
                val eq = trimmed.indexOf('=')
                if (eq > 0) {
                    cookieMap[trimmed.substring(0, eq).trim()] = trimmed.substring(eq + 1).trim()
                }
            }
        }
        return cookieMap.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun prioritizeFallbackFormats(
        candidates: List<VideoFormatOption>,
        requested: VideoFormatOption
    ): List<VideoFormatOption> {
        val targetRank = VideoDownloadHelper.parseResolutionRank(requested.qualityLabel)
        return candidates.sortedWith(
            compareByDescending<VideoFormatOption> { requested.itag != 0 && it.itag == requested.itag }
                .thenBy { f ->
                    val rank = VideoDownloadHelper.parseResolutionRank(f.qualityLabel)
                    if (targetRank > 0 && rank > 0) abs(rank - targetRank) else Int.MAX_VALUE
                }
                .thenByDescending { VideoDownloadHelper.parseResolutionRank(it.qualityLabel) }
        )
    }

    private fun computePercent(written: Long, total: Long): Int {
        return if (total > 0L) {
            ((written * 100L) / total).toInt().coerceIn(0, 99)
        } else {
            -1
        }
    }

    private fun uniqueLegacyFile(dir: File, desiredName: String): File {
        var candidate = File(dir, desiredName)
        if (!candidate.exists()) return candidate
        val dot = desiredName.lastIndexOf('.')
        val stem = if (dot > 0) desiredName.substring(0, dot) else desiredName
        val ext = if (dot > 0) desiredName.substring(dot) else ""
        var index = 1
        while (candidate.exists()) {
            candidate = File(dir, "${stem}_$index$ext")
            index++
        }
        return candidate
    }

    private fun ensureNotificationChannel(context: Context, nm: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.download_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.download_channel_desc)
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun showProgressNotification(
        context: Context,
        nm: NotificationManager,
        notifId: Int,
        title: String,
        percent: Int,
        totalBytes: Long,
        writtenBytes: Long
    ) {
        val text = if (totalBytes > 0L && percent >= 0) {
            "$percent% · ${VideoDownloadHelper.formatBytes(writtenBytes)} / ${VideoDownloadHelper.formatBytes(totalBytes)}"
        } else if (writtenBytes > 0L) {
            VideoDownloadHelper.formatBytes(writtenBytes)
        } else {
            context.getString(R.string.download_started)
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent.coerceAtLeast(0), percent < 0)

        try {
            nm.notify(notifId, builder.build())
        } catch (_: Exception) {}
    }

    private fun showCompletedNotification(
        context: Context,
        nm: NotificationManager,
        notifId: Int,
        title: String,
        uri: Uri?,
        mimeType: String,
        bytesWritten: Long
    ) {
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .setContentText("Saved to Gallery · ${VideoDownloadHelper.formatBytes(bytesWritten)}")
            .setAutoCancel(true)
            .setOngoing(false)
            .setProgress(0, 0, false)

        if (uri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                notifId,
                viewIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.setContentIntent(pendingIntent)
        }

        try {
            nm.notify(notifId, builder.build())
        } catch (_: Exception) {}
    }

    private fun showFailedNotification(
        context: Context,
        nm: NotificationManager,
        notifId: Int,
        title: String,
        errorMessage: String
    ) {
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle("Download failed: $title")
            .setContentText(errorMessage)
            .setAutoCancel(true)
            .setOngoing(false)
            .setProgress(0, 0, false)

        try {
            nm.notify(notifId, builder.build())
        } catch (_: Exception) {}
    }
}
