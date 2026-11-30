package com.app.hihlo.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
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
import kotlinx.coroutines.withContext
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
    private val acceptedVideo = setOf("mp4", "mov", "qt", "webm", "m4v")

    suspend fun normalize(context: Context, source: File, isVideo: Boolean): File {
        require(source.exists() && source.isFile && source.length() > 0L) {
            "Selected media file is missing or empty"
        }
        val ext = source.extension.lowercase(Locale.ROOT)
        if (isVideo) {
            if (ext in acceptedVideo) return source
            return transcodeVideo(context, source)
        }
        if (ext in acceptedImage) return source
        return convertImageToJpeg(source)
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
        withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { continuation ->
                val output = File(context.cacheDir, "converted_${System.currentTimeMillis()}.mp4")
                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (continuation.isActive) continuation.resume(output)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            output.delete()
                            if (continuation.isActive) continuation.resumeWithException(
                                IllegalArgumentException("Video conversion to MP4 failed: ${exportException.message}", exportException)
                            )
                        }
                    })
                    .build()

                continuation.invokeOnCancellation {
                    runCatching { transformer.cancel() }
                    output.delete()
                }

                try {
                    transformer.start(
                        EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(source))).build(),
                        output.absolutePath
                    )
                } catch (error: Exception) {
                    output.delete()
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
        }
}
