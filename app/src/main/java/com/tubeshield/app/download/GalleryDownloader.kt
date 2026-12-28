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
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

sealed class DownloadResult {
    data class Success(
        val uri: Uri?,
        val fileName: String,
        val bytesWritten: Long,
        val isAudio: Boolean = false
    ) : DownloadResult()

    data class Failure(val message: String) : DownloadResult()
}

/**
 * Downloads direct progressive video, adaptive HD H.264+AAC video (losslessly muxed
 * on-device via MediaExtractor+MediaMuxer), or audio-only M4A tracks.
 *
 * Omits browser Origin/Referer headers for native/JS-less Innertube clients (VISIONOS,
 * IOS_PRODUCER, ANDROID, IOS), tries Range chunking with a plain-GET fallback on 403,
 * rotates across excluded clients when a client fails, and saves straight to the phone
 * Gallery (Movies/TubeShield) or Music library (Music/TubeShield).
 */
object GalleryDownloader {

    private const val CHANNEL_ID = "tubeshield_downloads"
    private const val MAX_REDIRECTS = 5
    private const val BUFFER_SIZE = 32 * 1024
    private const val CHUNK_SIZE_BYTES = 2L * 1024L * 1024L // 2 MB Range chunks
    private const val MAX_CHUNK_RETRIES = 2
    private const val TEMP_DIR_NAME = "dl_tmp"
    private const val STALE_TEMP_MS = 60L * 60L * 1000L
    private val nextNotificationId = AtomicInteger(5100)

    private class HttpStatusException(val code: Int, message: String) : IOException(message)

    private sealed class AttemptOutcome {
        data class Ok(val result: DownloadResult.Success) : AttemptOutcome()
        data class Fail(val cause: Exception) : AttemptOutcome()
    }

    suspend fun downloadToGallery(
        context: Context,
        format: VideoFormatOption,
        videoTitle: String,
        userAgent: String
    ): DownloadResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val notifManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureNotificationChannel(appContext, notifManager)
        cleanupStaleTempFiles(appContext)

        val notifId = nextNotificationId.getAndIncrement()
        val safeTitle = videoTitle.trim().ifBlank { "YouTube Video" }

        val startLabel = if (format.isAudioOnly) "Downloading audio…" else appContext.getString(R.string.download_started)
        showProgressNotification(appContext, notifManager, notifId, safeTitle, -1, format.estimatedTotalBytes, 0L, startLabel)

        val triedUrls = HashSet<String>()
        val failedClients = LinkedHashSet<String>()
        val candidates = ArrayDeque<VideoFormatOption>()
        candidates.addLast(format)
        var lastError: Exception? = null
        var fallbackQueries = 0

        while (candidates.isNotEmpty()) {
            val candidate = candidates.removeFirst()
            if (!triedUrls.add(candidate.url)) continue

            val attempt = when {
                candidate.isAdaptiveVideoOnly && candidate.pairedAudio != null -> {
                    tryDownloadAndMuxAdaptive(
                        appContext = appContext,
                        notifManager = notifManager,
                        notifId = notifId,
                        videoCandidate = candidate,
                        audioCandidate = candidate.pairedAudio,
                        safeTitle = safeTitle,
                        defaultUserAgent = userAgent,
                        excludedClients = failedClients
                    )
                }
                else -> {
                    tryDownloadSingleStreamToMediaStore(
                        appContext = appContext,
                        notifManager = notifManager,
                        notifId = notifId,
                        candidate = candidate,
                        safeTitle = safeTitle,
                        defaultUserAgent = userAgent
                    )
                }
            }

            if (attempt is AttemptOutcome.Ok) {
                return@withContext attempt.result
            }

            val err = (attempt as AttemptOutcome.Fail).cause
            lastError = err
            if (candidate.clientName.isNotBlank()) {
                failedClients.add(candidate.clientName)
            }

            val retryable = (err is HttpStatusException && err.code in listOf(403, 404, 410, 429)) || err is IOException
            if (retryable && format.videoId.isNotBlank() && fallbackQueries < InnertubeClientResolver.PROFILES.size) {
                val hasUnexhaustedClient = InnertubeClientResolver.PROFILES.any { it.name !in failedClients }
                if (hasUnexhaustedClient && candidates.isEmpty()) {
                    fallbackQueries++
                    showProgressNotification(
                        appContext,
                        notifManager,
                        notifId,
                        safeTitle,
                        -1,
                        0L,
                        0L,
                        "Switching stream source…"
                    )
                    val fresh = InnertubeClientResolver.fetchAllFormats(
                        videoId = format.videoId,
                        excludedClients = failedClients,
                        stopOnFirstRichSuccess = true
                    )
                    val pool = if (format.isAudioOnly) {
                        fresh.audioOptions
                    } else {
                        fresh.videoOptions
                    }
                    val ordered = prioritizeFallbackFormats(pool, format)
                    for (f in ordered) {
                        if (f.url !in triedUrls) {
                            candidates.addLast(f)
                        }
                    }
                }
            }
        }

        val baseMsg = lastError?.message?.takeIf { it.isNotBlank() }
            ?: appContext.getString(R.string.download_failed)
        val triedSummary = if (failedClients.size > 1) {
            " (tried ${failedClients.joinToString(", ")})"
        } else {
            ""
        }
        val finalMsg = baseMsg + triedSummary
        showFailedNotification(appContext, notifManager, notifId, safeTitle, finalMsg)
        DownloadResult.Failure(finalMsg)
    }

    private suspend fun tryDownloadAndMuxAdaptive(
        appContext: Context,
        notifManager: NotificationManager,
        notifId: Int,
        videoCandidate: VideoFormatOption,
        audioCandidate: VideoFormatOption,
        safeTitle: String,
        defaultUserAgent: String,
        excludedClients: Set<String>
    ): AttemptOutcome {
        val tempDir = File(appContext.cacheDir, TEMP_DIR_NAME).apply { if (!exists()) mkdirs() }
        val stamp = "${System.currentTimeMillis()}_${notifId}"
        val videoTmp = File(tempDir, "v_$stamp.mp4")
        val audioTmp = File(tempDir, "a_$stamp.m4a")
        val muxedTmp = File(tempDir, "m_$stamp.mp4")

        val fileName = VideoDownloadHelper.sanitizeFileName(
            rawTitle = safeTitle,
            qualityLabel = videoCandidate.qualityLabel,
            extension = "mp4"
        )

        return try {
            // 1. Download video track (0% - 75%)
            var lastNotifTime = 0L
            downloadStreamToFile(
                candidate = videoCandidate,
                defaultUserAgent = defaultUserAgent,
                destFile = videoTmp
            ) { written, total ->
                val now = System.currentTimeMillis()
                if (now - lastNotifTime >= 350L || (total > 0L && written >= total)) {
                    lastNotifTime = now
                    val rawPct = computePercent(written, total)
                    val scaledPct = if (rawPct >= 0) ((rawPct * 75) / 100).coerceIn(0, 75) else -1
                    showProgressNotification(
                        appContext, notifManager, notifId, safeTitle, scaledPct, total, written,
                        if (scaledPct >= 0) "Video $scaledPct%" else "Downloading video…"
                    )
                }
            }

            // 2. Download paired audio track (75% - 92%), with fresh fallback audio if needed.
            showProgressNotification(appContext, notifManager, notifId, safeTitle, 75, audioCandidate.contentLengthBytes, 0L, "Downloading audio…")
            var audioErr: Exception? = null
            val audioCandidates = ArrayDeque<VideoFormatOption>().apply { addLast(audioCandidate) }
            val triedAudioUrls = HashSet<String>()
            var audioSaved = false

            while (audioCandidates.isNotEmpty() && !audioSaved) {
                val aCand = audioCandidates.removeFirst()
                if (!triedAudioUrls.add(aCand.url)) continue
                try {
                    downloadStreamToFile(
                        candidate = aCand,
                        defaultUserAgent = defaultUserAgent,
                        destFile = audioTmp
                    ) { written, total ->
                        val now = System.currentTimeMillis()
                        if (now - lastNotifTime >= 350L || (total > 0L && written >= total)) {
                            lastNotifTime = now
                            val rawPct = computePercent(written, total)
                            val scaledPct = if (rawPct >= 0) 75 + ((rawPct * 17) / 100).coerceIn(0, 17) else 76
                            showProgressNotification(
                                appContext, notifManager, notifId, safeTitle, scaledPct, total, written,
                                "Audio $scaledPct%"
                            )
                        }
                    }
                    audioSaved = true
                } catch (e: Exception) {
                    audioErr = e
                    if (audioTmp.exists()) audioTmp.delete()
                    if (triedAudioUrls.size == 1 && videoCandidate.videoId.isNotBlank()) {
                        val excl = excludedClients + setOfNotNull(aCand.clientName.takeIf { it.isNotBlank() })
                        val fresh = InnertubeClientResolver.fetchAllFormats(
                            videoId = videoCandidate.videoId,
                            excludedClients = excl,
                            stopOnFirstRichSuccess = false
                        )
                        fresh.audioOptions
                            .filter { VideoDownloadHelper.isMp4AacAudio(it.mimeType) && it.url !in triedAudioUrls }
                            .forEach { audioCandidates.addLast(it) }
                    }
                }
            }
            if (!audioSaved) {
                throw audioErr ?: IOException("Failed to download paired audio track")
            }

            // 3. Mux video + audio losslessly into universal MP4 (92% - 99%)
            showProgressNotification(appContext, notifManager, notifId, safeTitle, 92, 0L, 0L, "Merging HD video…")
            Mp4AudioVideoMuxer.mux(videoTmp, audioTmp, muxedTmp) { muxPct ->
                val scaled = 92 + ((muxPct * 7) / 100).coerceIn(0, 7)
                showProgressNotification(appContext, notifManager, notifId, safeTitle, scaled, 0L, 0L, "Merging HD video… $muxPct%")
            }

            // 4. Write final muxed MP4 into Gallery (Movies/TubeShield)
            val finalSize = muxedTmp.length()
            val savedUri = copyFileToMediaStore(
                appContext = appContext,
                sourceFile = muxedTmp,
                fileName = fileName,
                mimeType = "video/mp4",
                isAudio = false
            )

            showCompletedNotification(
                appContext, notifManager, notifId, safeTitle, savedUri, "video/mp4", finalSize, isAudio = false
            )
            AttemptOutcome.Ok(DownloadResult.Success(savedUri, fileName, finalSize, isAudio = false))
        } catch (e: Exception) {
            AttemptOutcome.Fail(e)
        } finally {
            safeDelete(videoTmp)
            safeDelete(audioTmp)
            safeDelete(muxedTmp)
        }
    }

    private suspend fun tryDownloadSingleStreamToMediaStore(
        appContext: Context,
        notifManager: NotificationManager,
        notifId: Int,
        candidate: VideoFormatOption,
        safeTitle: String,
        defaultUserAgent: String
    ): AttemptOutcome {
        val isAudio = candidate.isAudioOnly
        val fileName = VideoDownloadHelper.sanitizeFileName(
            rawTitle = safeTitle,
            qualityLabel = candidate.qualityLabel,
            extension = candidate.fileExtension
        )

        val ua = candidate.customUserAgent?.takeIf { it.isNotBlank() } ?: defaultUserAgent
        val origin = candidate.origin?.takeIf { it.isNotBlank() }
        val referer = candidate.referer?.takeIf { it.isNotBlank() }
        val cookieHeader = if (candidate.includeCookies) buildYouTubeCookieHeader(candidate.url) else ""

        var mediaStoreUri: Uri? = null
        var legacyFile: File? = null
        var outputStream: OutputStream? = null
        var probeConn: HttpURLConnection? = null

        return try {
            val probe = openFirstProbeWithFallback(
                url = candidate.url,
                userAgent = ua,
                origin = origin,
                referer = referer,
                cookieHeader = cookieHeader,
                isAudio = isAudio
            )
            probeConn = probe.conn

            val firstCode = probe.code
            val contentTypeHeader = probeConn.contentType?.substringBefore(';')?.trim().orEmpty()
            if (contentTypeHeader.startsWith("text/", ignoreCase = true)) {
                throw HttpStatusException(403, "Stream returned non-media response ($contentTypeHeader)")
            }

            val expectedPrefix = if (isAudio) "audio/" else "video/"
            val mimeType = if (contentTypeHeader.startsWith(expectedPrefix, ignoreCase = true)) {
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
            val serverSupportsRange = (firstCode == HttpURLConnection.HTTP_PARTIAL) && probe.usedRange

            if (totalBytes in 1..4095L) {
                throw HttpStatusException(403, "Stream did not return a valid media file")
            }

            val dest = createMediaStoreDestination(appContext, fileName, mimeType, isAudio)
            mediaStoreUri = dest.mediaStoreUri
            legacyFile = dest.legacyFile
            outputStream = dest.outputStream

            val buffer = ByteArray(BUFFER_SIZE)
            var bytesWritten = 0L
            var lastNotifTime = 0L

            outputStream.use { outStream ->
                val firstConn = probeConn ?: throw IOException("Connection lost before reading stream")
                bytesWritten += copyStreamWithProgress(
                    conn = firstConn,
                    outStream = outStream,
                    buffer = buffer,
                    startWritten = bytesWritten,
                    totalBytes = totalBytes
                ) { written, now ->
                    if (now - lastNotifTime >= 350L) {
                        lastNotifTime = now
                        val percent = computePercent(written, totalBytes)
                        showProgressNotification(appContext, notifManager, notifId, safeTitle, percent, totalBytes, written)
                    }
                }
                firstConn.disconnect()
                probeConn = null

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
                            if (now - lastNotifTime >= 350L) {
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

            val resultUri = finalizeMediaStoreDestination(appContext, mediaStoreUri, legacyFile, mimeType, isAudio)
            showCompletedNotification(appContext, notifManager, notifId, safeTitle, resultUri, mimeType, bytesWritten, isAudio)
            AttemptOutcome.Ok(DownloadResult.Success(resultUri, fileName, bytesWritten, isAudio))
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
            safeDelete(legacyFile)
            AttemptOutcome.Fail(e)
        }
    }

    private suspend fun downloadStreamToFile(
        candidate: VideoFormatOption,
        defaultUserAgent: String,
        destFile: File,
        onProgress: (written: Long, total: Long) -> Unit
    ) {
        val ua = candidate.customUserAgent?.takeIf { it.isNotBlank() } ?: defaultUserAgent
        val origin = candidate.origin?.takeIf { it.isNotBlank() }
        val referer = candidate.referer?.takeIf { it.isNotBlank() }
        val cookieHeader = if (candidate.includeCookies) buildYouTubeCookieHeader(candidate.url) else ""

        var probeConn: HttpURLConnection? = null
        try {
            val probe = openFirstProbeWithFallback(
                url = candidate.url,
                userAgent = ua,
                origin = origin,
                referer = referer,
                cookieHeader = cookieHeader,
                isAudio = candidate.isAudioOnly
            )
            probeConn = probe.conn

            val contentTypeHeader = probeConn.contentType?.substringBefore(';')?.trim().orEmpty()
            if (contentTypeHeader.startsWith("text/", ignoreCase = true)) {
                throw HttpStatusException(403, "Stream returned non-media response ($contentTypeHeader)")
            }

            val contentRangeTotal = VideoDownloadHelper.parseContentRangeTotal(
                probeConn.getHeaderField("Content-Range")
            )
            val totalBytes = when {
                contentRangeTotal > 0L -> contentRangeTotal
                probe.code == HttpURLConnection.HTTP_OK && probeConn.contentLengthLong > 0L -> probeConn.contentLengthLong
                candidate.contentLengthBytes > 0L -> candidate.contentLengthBytes
                else -> -1L
            }
            val serverSupportsRange = (probe.code == HttpURLConnection.HTTP_PARTIAL) && probe.usedRange

            if (totalBytes in 1..4095L) {
                throw HttpStatusException(403, "Stream did not return a valid media file")
            }

            val buffer = ByteArray(BUFFER_SIZE)
            var bytesWritten = 0L

            FileOutputStream(destFile).use { outStream ->
                val firstConn = probeConn ?: throw IOException("Connection lost before reading stream")
                bytesWritten += copyStreamWithProgress(
                    conn = firstConn,
                    outStream = outStream,
                    buffer = buffer,
                    startWritten = bytesWritten,
                    totalBytes = totalBytes
                ) { written, _ ->
                    onProgress(written, totalBytes)
                }
                firstConn.disconnect()
                probeConn = null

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
                        ) { written, _ ->
                            onProgress(written, totalBytes)
                        }
                        if (chunkBytes <= 0L) break
                        bytesWritten += chunkBytes
                    }
                }
                outStream.flush()
            }

            if (bytesWritten < 4096L) {
                throw IOException("Downloaded track is empty or incomplete")
            }
            onProgress(bytesWritten, if (totalBytes > 0L) totalBytes else bytesWritten)
        } catch (e: Exception) {
            try {
                probeConn?.disconnect()
            } catch (_: Exception) {}
            safeDelete(destFile)
            throw e
        }
    }

    private data class ProbeResponse(
        val conn: HttpURLConnection,
        val code: Int,
        val usedRange: Boolean
    )

    private fun openFirstProbeWithFallback(
        url: String,
        userAgent: String,
        origin: String?,
        referer: String?,
        cookieHeader: String,
        isAudio: Boolean
    ): ProbeResponse {
        val rangeConn = openFollowingRedirects(
            startUrl = url,
            userAgent = userAgent,
            origin = origin,
            referer = referer,
            cookieHeader = cookieHeader,
            rangeStart = 0L,
            rangeEnd = CHUNK_SIZE_BYTES - 1L
        )
        val rangeCode = rangeConn.responseCode
        if (rangeCode == HttpURLConnection.HTTP_OK || rangeCode == HttpURLConnection.HTTP_PARTIAL) {
            return ProbeResponse(rangeConn, rangeCode, usedRange = true)
        }
        rangeConn.disconnect()

        // Some YouTube CDN edges reject Range header on certain clients; retry once with plain GET.
        if (rangeCode == 403 || rangeCode == 416 || isAudio) {
            val plainConn = openFollowingRedirects(
                startUrl = url,
                userAgent = userAgent,
                origin = origin,
                referer = referer,
                cookieHeader = cookieHeader,
                rangeStart = null,
                rangeEnd = null
            )
            val plainCode = plainConn.responseCode
            if (plainCode == HttpURLConnection.HTTP_OK || plainCode == HttpURLConnection.HTTP_PARTIAL) {
                return ProbeResponse(plainConn, plainCode, usedRange = false)
            }
            plainConn.disconnect()
            throw HttpStatusException(plainCode, "Server returned HTTP $plainCode")
        }

        throw HttpStatusException(rangeCode, "Server returned HTTP $rangeCode")
    }

    private data class MediaStoreDestination(
        val mediaStoreUri: Uri?,
        val legacyFile: File?,
        val outputStream: OutputStream
    )

    private fun createMediaStoreDestination(
        appContext: Context,
        fileName: String,
        mimeType: String,
        isAudio: Boolean
    ): MediaStoreDestination {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                if (isAudio) {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/TubeShield")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                } else {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/TubeShield")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val collection = if (isAudio) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
            val insertedUri = appContext.contentResolver.insert(collection, values)
                ?: throw IOException(if (isAudio) "Unable to create Music entry" else "Unable to create Gallery entry")
            val out = try {
                appContext.contentResolver.openOutputStream(insertedUri)
            } catch (e: Exception) {
                try {
                    appContext.contentResolver.delete(insertedUri, null, null)
                } catch (_: Exception) {}
                throw e
            }
            if (out == null) {
                try {
                    appContext.contentResolver.delete(insertedUri, null, null)
                } catch (_: Exception) {}
                throw IOException("Unable to open output stream")
            }
            MediaStoreDestination(insertedUri, null, out)
        } else {
            @Suppress("DEPRECATION")
            val baseDir = Environment.getExternalStoragePublicDirectory(
                if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
            )
            val targetDir = File(baseDir, "TubeShield")
            if (!targetDir.exists()) targetDir.mkdirs()
            val targetFile = uniqueLegacyFile(targetDir, fileName)
            MediaStoreDestination(null, targetFile, FileOutputStream(targetFile))
        }
    }

    private fun finalizeMediaStoreDestination(
        appContext: Context,
        mediaStoreUri: Uri?,
        legacyFile: File?,
        mimeType: String,
        isAudio: Boolean
    ): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mediaStoreUri != null) {
            val completeValues = ContentValues().apply {
                put(if (isAudio) MediaStore.Audio.Media.IS_PENDING else MediaStore.Video.Media.IS_PENDING, 0)
            }
            appContext.contentResolver.update(mediaStoreUri, completeValues, null, null)
            mediaStoreUri
        } else if (legacyFile != null) {
            MediaScannerConnection.scanFile(
                appContext,
                arrayOf(legacyFile.absolutePath),
                arrayOf(mimeType),
                null
            )
            Uri.fromFile(legacyFile)
        } else {
            null
        }
    }

    private fun copyFileToMediaStore(
        appContext: Context,
        sourceFile: File,
        fileName: String,
        mimeType: String,
        isAudio: Boolean
    ): Uri? {
        val dest = createMediaStoreDestination(appContext, fileName, mimeType, isAudio)
        try {
            val buf = ByteArray(BUFFER_SIZE)
            FileInputStream(sourceFile).use { input ->
                dest.outputStream.use { output ->
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        output.write(buf, 0, read)
                    }
                    output.flush()
                }
            }
            return finalizeMediaStoreDestination(appContext, dest.mediaStoreUri, dest.legacyFile, mimeType, isAudio)
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && dest.mediaStoreUri != null) {
                try {
                    appContext.contentResolver.delete(dest.mediaStoreUri, null, null)
                } catch (_: Exception) {}
            }
            safeDelete(dest.legacyFile)
            throw e
        }
    }

    private suspend fun downloadChunkWithRetry(
        candidateUrl: String,
        ua: String,
        origin: String?,
        referer: String?,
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
                    return 0L
                }
                if (code != HttpURLConnection.HTTP_PARTIAL && !(start == 0L && code == HttpURLConnection.HTTP_OK)) {
                    throw HttpStatusException(code, "Server returned HTTP $code for Range chunk")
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
        if (totalBytes > 0L) {
            onProgress(startWritten + chunkWritten, System.currentTimeMillis())
        }
        return chunkWritten
    }

    private fun openFollowingRedirects(
        startUrl: String,
        userAgent: String,
        origin: String?,
        referer: String?,
        cookieHeader: String,
        rangeStart: Long?,
        rangeEnd: Long?
    ): HttpURLConnection {
        var currentUrl = startUrl
        var redirects = 0

        while (true) {
            val parsed = URL(currentUrl)
            val isHttps = parsed.protocol.equals("https", ignoreCase = true)
            if (!isHttps) {
                throw IOException("Blocked non-HTTPS download URL")
            }
            val conn = (parsed.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Accept-Encoding", "identity")
                // Only attach Origin/Referer for browser-originated URLs; native clients fail with 403 otherwise.
                if (!origin.isNullOrBlank()) {
                    setRequestProperty("Origin", origin)
                }
                if (!referer.isNullOrBlank()) {
                    setRequestProperty("Referer", referer)
                }
                if (rangeStart != null && rangeEnd != null) {
                    setRequestProperty("Range", "bytes=$rangeStart-$rangeEnd")
                }
                if (cookieHeader.isNotBlank() && isTrustedCookieHost(parsed.host)) {
                    setRequestProperty("Cookie", cookieHeader)
                }
            }

            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (redirects >= MAX_REDIRECTS) {
                    throw IOException("Too many download redirects")
                }
                if (location.isNullOrBlank()) {
                    throw IOException("Redirect missing Location header")
                }
                val resolved = URL(parsed, location)
                if (!resolved.protocol.equals("https", ignoreCase = true)) {
                    throw IOException("Blocked non-HTTPS download redirect")
                }
                currentUrl = resolved.toString()
                redirects++
                continue
            }
            return conn
        }
    }

    internal fun isTrustedCookieHost(host: String?): Boolean {
        val h = host?.lowercase()?.trim()?.trimEnd('.').orEmpty()
        if (h.isBlank()) return false
        return h == "youtube.com" || h.endsWith(".youtube.com") ||
            h == "googlevideo.com" || h.endsWith(".googlevideo.com")
    }

    private fun buildYouTubeCookieHeader(targetUrl: String): String {
        val host = try {
            URL(targetUrl).host
        } catch (_: Exception) {
            return ""
        }
        if (!targetUrl.startsWith("https://", ignoreCase = true) || !isTrustedCookieHost(host)) {
            return ""
        }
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

    internal fun prioritizeFallbackFormats(
        candidates: List<VideoFormatOption>,
        requested: VideoFormatOption
    ): List<VideoFormatOption> {
        if (requested.isAudioOnly) {
            val targetKbps = requested.audioKbps
            return candidates
                .filter { it.isAudioOnly }
                .sortedWith(
                    compareByDescending<VideoFormatOption> { requested.itag != 0 && it.itag == requested.itag }
                        .thenBy { f ->
                            if (targetKbps > 0 && f.audioKbps > 0) abs(f.audioKbps - targetKbps) else Int.MAX_VALUE
                        }
                        .thenByDescending { it.audioKbps }
                )
        }

        val targetHeight = requested.effectiveHeight
        return candidates
            .filter { !it.isAudioOnly }
            .sortedWith(
                compareByDescending<VideoFormatOption> { requested.itag != 0 && it.itag == requested.itag }
                    .thenBy { f ->
                        val h = f.effectiveHeight
                        if (targetHeight > 0 && h > 0) abs(h - targetHeight) else Int.MAX_VALUE
                    }
                    .thenByDescending { f -> if (!f.isAdaptiveVideoOnly) 1 else 0 }
                    .thenByDescending { it.effectiveHeight }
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

    private fun cleanupStaleTempFiles(appContext: Context) {
        try {
            val dir = File(appContext.cacheDir, TEMP_DIR_NAME)
            if (!dir.exists()) return
            val cutoff = System.currentTimeMillis() - STALE_TEMP_MS
            dir.listFiles()?.forEach { file ->
                if (file.lastModified() < cutoff) {
                    safeDelete(file)
                }
            }
        } catch (_: Exception) {}
    }

    private fun safeDelete(file: File?) {
        if (file != null && file.exists()) {
            try {
                file.delete()
            } catch (_: Exception) {}
        }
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
        writtenBytes: Long,
        stageText: String? = null
    ) {
        val text = when {
            !stageText.isNullOrBlank() && totalBytes > 0L && writtenBytes > 0L ->
                "$stageText · ${VideoDownloadHelper.formatBytes(writtenBytes)} / ${VideoDownloadHelper.formatBytes(totalBytes)}"
            !stageText.isNullOrBlank() -> stageText
            totalBytes > 0L && percent >= 0 ->
                "$percent% · ${VideoDownloadHelper.formatBytes(writtenBytes)} / ${VideoDownloadHelper.formatBytes(totalBytes)}"
            writtenBytes > 0L -> VideoDownloadHelper.formatBytes(writtenBytes)
            else -> context.getString(R.string.download_started)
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
        bytesWritten: Long,
        isAudio: Boolean
    ) {
        val where = if (isAudio) "Saved to Music" else "Saved to Gallery"
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .setContentText("$where · ${VideoDownloadHelper.formatBytes(bytesWritten)}")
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
