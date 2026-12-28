package com.tubeshield.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

sealed class UpdateCheckResult {
    data class Available(val info: UpdateInfo) : UpdateCheckResult()
    data object UpToDate : UpdateCheckResult()
    data object NoReleasePublished : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

sealed class UpdateDownloadResult {
    data class Success(val apkFile: File) : UpdateDownloadResult()
    data class Failure(val message: String) : UpdateDownloadResult()
}

/**
 * Checks GitHub Releases for newer TubeShield APKs, downloads them into cacheDir,
 * and launches Android's package installer via FileProvider.
 */
object AppUpdater {

    private const val UPDATES_DIR = "updates"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val MAX_METADATA_BYTES = 2 * 1024 * 1024
    private const val MAX_APK_BYTES = 200L * 1024L * 1024L

    fun getCurrentVersionName(context: Context): String {
        return try {
            @Suppress("DEPRECATION")
            val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            pInfo.versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }
    }

    suspend fun checkForUpdates(context: Context): UpdateCheckResult = withContext(Dispatchers.IO) {
        val currentVersion = getCurrentVersionName(context)
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(AppUpdateHelper.LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "TubeShield-Android/$currentVersion")
            }

            when (val code = conn.responseCode) {
                HttpURLConnection.HTTP_OK -> {
                    val body = readBoundedText(conn.inputStream, MAX_METADATA_BYTES)
                    val update = AppUpdateHelper.parseLatestReleaseJson(body, currentVersion)
                    if (update != null) {
                        UpdateCheckResult.Available(update)
                    } else {
                        UpdateCheckResult.UpToDate
                    }
                }
                HttpURLConnection.HTTP_NOT_FOUND -> UpdateCheckResult.NoReleasePublished
                else -> UpdateCheckResult.Error("Update server returned HTTP $code")
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.message ?: "Unable to check for updates")
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun downloadUpdateApk(
        context: Context,
        info: UpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): UpdateDownloadResult = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, UPDATES_DIR).apply {
            if (!exists()) mkdirs()
        }
        // Clean up stale APKs before downloading the new one
        dir.listFiles()?.forEach { file ->
            try {
                if (file.isFile && file.name.endsWith(".apk")) file.delete()
            } catch (_: Exception) {}
        }

        if (!AppUpdateHelper.isTrustedUpdateUrl(info.apkUrl)) {
            return@withContext UpdateDownloadResult.Failure("Blocked untrusted update URL")
        }

        val rawSafeName = info.apkFileName.ifBlank { "TubeShield-${info.versionName}.apk" }
        val safeName = if (rawSafeName.endsWith(".apk", ignoreCase = true)) rawSafeName else "$rawSafeName.apk"
        val targetFile = File(dir, safeName)
        if (!targetFile.canonicalPath.startsWith(dir.canonicalPath + File.separator)) {
            return@withContext UpdateDownloadResult.Failure("Invalid update file path")
        }
        var conn: HttpURLConnection? = null
        try {
            var currentUrl = info.apkUrl
            var redirects = 0
            var activeConn: HttpURLConnection? = null
            while (redirects < 5) {
                if (!AppUpdateHelper.isTrustedUpdateUrl(currentUrl)) {
                    return@withContext UpdateDownloadResult.Failure("Blocked untrusted download redirect")
                }
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "TubeShield-Android")
                }
                val code = conn.responseCode
                if (code in 301..308) {
                    val location = conn.getHeaderField("Location").orEmpty()
                    conn.disconnect()
                    conn = null
                    if (!AppUpdateHelper.isTrustedUpdateUrl(location)) {
                        return@withContext UpdateDownloadResult.Failure("Invalid download redirect")
                    }
                    currentUrl = location
                    redirects++
                    continue
                }
                activeConn = conn
                break
            }

            if (activeConn == null) {
                return@withContext UpdateDownloadResult.Failure("Too many redirects while downloading update")
            }
            if (activeConn.responseCode != HttpURLConnection.HTTP_OK) {
                return@withContext UpdateDownloadResult.Failure("Download failed (HTTP ${activeConn.responseCode})")
            }

            val total = if (activeConn.contentLengthLong > 0L) activeConn.contentLengthLong else info.apkSizeBytes
            if (total > MAX_APK_BYTES) {
                return@withContext UpdateDownloadResult.Failure("Update APK exceeds maximum allowed size")
            }
            var downloaded = 0L
            var lastEmitMs = 0L
            val buf = ByteArray(16 * 1024)
            val digest = if (info.sha256Digest.isNotBlank()) {
                java.security.MessageDigest.getInstance("SHA-256")
            } else {
                null
            }

            activeConn.inputStream.use { input ->
                FileOutputStream(targetFile).use { output ->
                    while (true) {
                        kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]?.let { job ->
                            if (!job.isActive) {
                                targetFile.delete()
                                throw kotlinx.coroutines.CancellationException("Download cancelled")
                            }
                        }
                        val read = input.read(buf)
                        if (read <= 0) break
                        if (downloaded + read > MAX_APK_BYTES) {
                            throw java.io.IOException("Update APK exceeds maximum allowed size")
                        }
                        digest?.update(buf, 0, read)
                        output.write(buf, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 100L || (total > 0 && downloaded >= total)) {
                            lastEmitMs = now
                            withContext(Dispatchers.Main) {
                                onProgress(downloaded, total)
                            }
                        }
                    }
                    output.flush()
                }
            }

            if (downloaded < 50_000L || !hasZipMagicBytes(targetFile)) {
                targetFile.delete()
                return@withContext UpdateDownloadResult.Failure("Downloaded APK appears invalid or incomplete")
            }

            if (digest != null) {
                val actualHex = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualHex.equals(info.sha256Digest, ignoreCase = true)) {
                    targetFile.delete()
                    return@withContext UpdateDownloadResult.Failure("Update integrity check failed (SHA-256 mismatch)")
                }
            }

            UpdateDownloadResult.Success(targetFile)
        } catch (ce: kotlinx.coroutines.CancellationException) {
            targetFile.delete()
            throw ce
        } catch (e: Exception) {
            targetFile.delete()
            UpdateDownloadResult.Failure(e.message ?: "APK download failed")
        } finally {
            conn?.disconnect()
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
            } catch (_: Exception) {}
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): Boolean {
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun readBoundedText(inputStream: java.io.InputStream, maxBytes: Int): String {
        val buffer = ByteArray(8 * 1024)
        val out = java.io.ByteArrayOutputStream()
        var total = 0
        inputStream.use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw java.io.IOException("Update response exceeds maximum allowed size")
                }
                out.write(buffer, 0, read)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun hasZipMagicBytes(file: File): Boolean {
        return try {
            java.io.FileInputStream(file).use { input ->
                val header = ByteArray(4)
                val read = input.read(header)
                read == 4 &&
                    header[0] == 'P'.code.toByte() &&
                    header[1] == 'K'.code.toByte() &&
                    header[2] == 0x03.toByte() &&
                    header[3] == 0x04.toByte()
            }
        } catch (_: Exception) {
            false
        }
    }
}
