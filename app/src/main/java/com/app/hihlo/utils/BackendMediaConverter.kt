package com.app.hihlo.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicReference
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Normalizes selected media to the MIME types accepted by the HiHello API.
 * Supported formats are passed through unchanged. Unsupported image formats
 * are decoded and re-encoded as JPEG; unsupported video formats are transcoded
 * to MP4/H.264/AAC with Media3 Transformer.
 */
@OptIn(UnstableApi::class)
object BackendMediaConverter {
    private val acceptedImage = setOf("jpg", "jpeg", "png", "webp", "gif")

    suspend fun normalize(context: Context, source: File, isVideo: Boolean): File {
        require(source.exists() && source.isFile && source.length() > 0L) {
            "Selected media file is missing or empty"
        }
        val ext = source.extension.lowercase(Locale.ROOT)
        if (isVideo) {
            // Avoid a lossy encode when the selected file is already a backend-safe
            // MP4/QuickTime/M4V container containing H.264 video and optional AAC audio.
            if (isBackendCompatibleVideoContainer(source)) return source
            return transcodeVideo(context, source)
        }
        if (ext in acceptedImage) return source
        return convertImageToJpeg(source)
    }

    private fun isBackendCompatibleVideoContainer(source: File): Boolean {
        if (source.extension.lowercase(Locale.ROOT) !in setOf("mp4", "mov", "m4v", "qt")) return false
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(source.absolutePath)
            var hasVideoTrack = false
            var allVideoTracksCompatible = true
            var allAudioTracksCompatible = true
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                when {
                    mime.startsWith("video/") -> {
                        hasVideoTrack = true
                        allVideoTracksCompatible = allVideoTracksCompatible && mime == MimeTypes.VIDEO_H264
                    }
                    mime.startsWith("audio/") -> {
                        allAudioTracksCompatible = allAudioTracksCompatible && mime == MimeTypes.AUDIO_AAC
                    }
                }
            }
            hasVideoTrack && allVideoTracksCompatible && allAudioTracksCompatible
        } catch (_: Exception) {
            false
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun convertImageToJpeg(source: File): File {
        val bitmap = BitmapFactory.decodeFile(source.absolutePath)
            ?: throw IllegalArgumentException("This image format cannot be decoded on this device")
        val output = File(source.parentFile, "converted_${source.nameWithoutExtension}.jpg")
        try {
            FileOutputStream(output).use { stream ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, stream)) {
                    "Could not convert image to JPEG"
                }
                stream.flush()
            }
        } catch (error: Exception) {
            output.delete()
            throw error
        } finally {
            bitmap.recycle()
        }
        return output
    }

    private suspend fun transcodeVideo(context: Context, source: File): File =
        suspendCancellableCoroutine { continuation ->
            val output = File(
                source.parentFile ?: context.filesDir,
                "converted_${source.nameWithoutExtension}_${System.currentTimeMillis()}.mp4"
            )
            val thread = HandlerThread("HiHello-Backend-Media-Converter")
            thread.start()
            val handler = Handler(thread.looper)
            val transformerRef = AtomicReference<Transformer?>()

            continuation.invokeOnCancellation {
                handler.post {
                    runCatching { transformerRef.get()?.cancel() }
                    output.delete()
                    thread.quitSafely()
                }
            }

            handler.post {
                try {
                    val transformer = Transformer.Builder(context.applicationContext)
                        .setLooper(thread.looper)
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                thread.quitSafely()
                                if (output.isFile && output.length() > 0L) {
                                    if (continuation.isActive) continuation.resume(output)
                                } else if (continuation.isActive) {
                                    continuation.resumeWithException(
                                        IllegalArgumentException("Video conversion completed without an output file")
                                    )
                                }
                            }

                            override fun onError(
                                composition: Composition,
                                exportResult: ExportResult,
                                exportException: ExportException
                            ) {
                                output.delete()
                                thread.quitSafely()
                                if (continuation.isActive) {
                                    continuation.resumeWithException(
                                        IllegalArgumentException(
                                            "Video conversion to MP4 failed: ${exportException.message}",
                                            exportException
                                        )
                                    )
                                }
                            }
                        })
                        .build()
                    transformerRef.set(transformer)
                    transformer.start(
                        EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(source))).build(),
                        output.absolutePath
                    )
                } catch (error: Exception) {
                    output.delete()
                    thread.quitSafely()
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
        }

}
