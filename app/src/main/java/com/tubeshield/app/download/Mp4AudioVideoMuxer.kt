package com.tubeshield.app.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Losslessly muxes an adaptive H.264/MP4 video file and an AAC/M4A audio file
 * into a single universal MP4 using Android's built-in MediaExtractor + MediaMuxer
 * (zero re-encoding, zero external dependencies, preserves Shorts portrait rotation).
 */
object Mp4AudioVideoMuxer {

    private const val DEFAULT_BUFFER_BYTES = 2 * 1024 * 1024 // 2 MB handles 1080p60/4K keyframes
    private const val MAX_BUFFER_BYTES = 8 * 1024 * 1024

    fun mux(
        videoFile: File,
        audioFile: File,
        outputFile: File,
        onProgress: ((percent: Int) -> Unit)? = null
    ) {
        if (!videoFile.exists() || videoFile.length() == 0L) {
            throw IOException("Video track file is missing or empty")
        }
        if (!audioFile.exists() || audioFile.length() == 0L) {
            throw IOException("Audio track file is missing or empty")
        }
        outputFile.parentFile?.let { parent ->
            if (!parent.exists()) parent.mkdirs()
        }
        if (outputFile.exists()) outputFile.delete()

        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            val videoTrackInfo = findFirstTrack(videoExtractor, "video/")
                ?: throw IOException("No video track found in downloaded stream")
            val audioTrackInfo = findFirstTrack(audioExtractor, "audio/")
                ?: throw IOException("No audio track found in downloaded stream")

            videoExtractor.selectTrack(videoTrackInfo.index)
            audioExtractor.selectTrack(audioTrackInfo.index)

            val videoMaxInput = readMaxInputSize(videoTrackInfo.format)
            val audioMaxInput = readMaxInputSize(audioTrackInfo.format)
            val initialBufSize = maxOf(videoMaxInput, audioMaxInput, DEFAULT_BUFFER_BYTES)
                .coerceAtMost(MAX_BUFFER_BYTES)

            val videoDurationUs = readDurationUs(videoTrackInfo.format)
            val audioDurationUs = readDurationUs(audioTrackInfo.format)
            val totalDurationUs = maxOf(videoDurationUs, audioDurationUs)

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            if (videoTrackInfo.format.containsKey(MediaFormat.KEY_ROTATION)) {
                val rotation = try {
                    videoTrackInfo.format.getInteger(MediaFormat.KEY_ROTATION)
                } catch (_: Exception) {
                    0
                }
                if (rotation == 0 || rotation == 90 || rotation == 180 || rotation == 270) {
                    muxer.setOrientationHint(rotation)
                }
            }

            val outVideoTrack = muxer.addTrack(videoTrackInfo.format)
            val outAudioTrack = muxer.addTrack(audioTrackInfo.format)
            muxer.start()
            muxerStarted = true

            var buffer = ByteBuffer.allocate(initialBufSize)
            val bufferInfo = MediaCodec.BufferInfo()

            var videoDone = false
            var audioDone = false
            var lastVideoPts = -1L
            var lastAudioPts = -1L
            var lastReportedPct = -1

            // Interleave samples by presentation timestamp for smooth seeking across all Gallery players.
            while (!videoDone || !audioDone) {
                val vPts = if (!videoDone) videoExtractor.sampleTime else Long.MAX_VALUE
                val aPts = if (!audioDone) audioExtractor.sampleTime else Long.MAX_VALUE

                if (vPts < 0L && !videoDone) {
                    videoDone = true
                    continue
                }
                if (aPts < 0L && !audioDone) {
                    audioDone = true
                    continue
                }
                if (videoDone && audioDone) break

                val pickVideo = !videoDone && (audioDone || vPts <= aPts)
                val extractor = if (pickVideo) videoExtractor else audioExtractor
                val outTrack = if (pickVideo) outVideoTrack else outAudioTrack

                val expectedSize = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    extractor.sampleSize
                } else {
                    -1L
                }
                if (expectedSize > buffer.capacity() && buffer.capacity() < MAX_BUFFER_BYTES) {
                    val safeExpected = expectedSize.coerceAtMost(MAX_BUFFER_BYTES.toLong()).toInt()
                    val doubled = (buffer.capacity().toLong() * 2L).coerceAtMost(MAX_BUFFER_BYTES.toLong()).toInt()
                    val expectedDoubled = (safeExpected.toLong() * 2L).coerceAtMost(MAX_BUFFER_BYTES.toLong()).toInt()
                    val biggerCap = maxOf(expectedDoubled, doubled)
                    buffer = ByteBuffer.allocate(biggerCap)
                }

                val actualSize = try {
                    extractor.readSampleData(buffer, 0)
                } catch (e: IllegalArgumentException) {
                    if (buffer.capacity() >= MAX_BUFFER_BYTES) throw e
                    val biggerCap = minOf(buffer.capacity() * 2, MAX_BUFFER_BYTES)
                    buffer = ByteBuffer.allocate(biggerCap)
                    extractor.readSampleData(buffer, 0)
                }
                if (actualSize < 0) {
                    if (pickVideo) videoDone = true else audioDone = true
                    continue
                }

                val rawPts = extractor.sampleTime.coerceAtLeast(0L)
                val pts = if (pickVideo) {
                    val fixed = if (rawPts <= lastVideoPts) lastVideoPts + 1L else rawPts
                    lastVideoPts = fixed
                    fixed
                } else {
                    val fixed = if (rawPts <= lastAudioPts) lastAudioPts + 1L else rawPts
                    lastAudioPts = fixed
                    fixed
                }

                val rawFlags = extractor.sampleFlags
                var muxFlags = 0
                if ((rawFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    muxFlags = muxFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                }

                bufferInfo.offset = 0
                bufferInfo.size = actualSize
                bufferInfo.presentationTimeUs = pts
                bufferInfo.flags = muxFlags

                muxer.writeSampleData(outTrack, buffer, bufferInfo)
                extractor.advance()

                if (onProgress != null && totalDurationUs > 0L) {
                    val pct = ((pts * 100L) / totalDurationUs).toInt().coerceIn(0, 99)
                    if (pct >= lastReportedPct + 5) {
                        lastReportedPct = pct
                        onProgress(pct)
                    }
                }
            }

            onProgress?.invoke(100)
        } catch (e: Exception) {
            if (outputFile.exists()) {
                try {
                    outputFile.delete()
                } catch (_: Exception) {}
            }
            if (e is IOException) throw e
            throw IOException("Failed to merge video and audio: ${e.message}", e)
        } finally {
            try {
                videoExtractor.release()
            } catch (_: Exception) {}
            try {
                audioExtractor.release()
            } catch (_: Exception) {}
            if (muxer != null) {
                try {
                    if (muxerStarted) muxer.stop()
                } catch (_: Exception) {}
                try {
                    muxer.release()
                } catch (_: Exception) {}
            }
        }

        if (!outputFile.exists() || outputFile.length() < 4096L) {
            throw IOException("Merged MP4 file is empty or incomplete")
        }
    }

    private data class TrackInfo(val index: Int, val format: MediaFormat)

    private fun findFirstTrack(extractor: MediaExtractor, mimePrefix: String): TrackInfo? {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(mimePrefix, ignoreCase = true)) {
                return TrackInfo(i, format)
            }
        }
        return null
    }

    private fun readMaxInputSize(format: MediaFormat): Int {
        return try {
            if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(0)
            } else {
                0
            }
        } catch (_: Exception) {
            0
        }
    }

    private fun readDurationUs(format: MediaFormat): Long {
        return try {
            if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(0L)
            } else {
                0L
            }
        } catch (_: Exception) {
            0L
        }
    }
}
