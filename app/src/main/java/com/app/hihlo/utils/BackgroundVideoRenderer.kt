package com.app.hihlo.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Media3 export engine with no Activity, Fragment, View or main-thread dependency.
 * A dedicated Looper is used only for Transformer API confinement; Media3 performs
 * decoding, effects and encoding on its managed codec/GPU threads.
 */
@UnstableApi
object BackgroundVideoRenderer {
    @Volatile private var activeTransformer: Transformer? = null
    @Volatile private var activeThread: HandlerThread? = null

    fun cancelActive() {
        val thread = activeThread
        val transformer = activeTransformer
        if (thread != null && transformer != null) {
            Handler(thread.looper).post {
                runCatching { transformer.cancel() }
                thread.quitSafely()
            }
        } else {
        }
    }

    suspend fun renderInBackground(
        context: Context,
        source: Uri,
        output: File,
        overlay: Bitmap?,
        outputWidth: Int,
        outputHeight: Int,
        scaleX: Float,
        scaleY: Float,
        rotationDegrees: Float,
        translationX: Float,
        translationY: Float,
        sourceViewWidth: Int,
        sourceViewHeight: Int,
        colorMatrix: FloatArray?,
        trimStartMs: Long = 0L,
        trimEndMs: Long = C.TIME_UNSET,
        replacementAudio: File? = null,
        onProgress: (Int) -> Unit = {}
    ): File = suspendCancellableCoroutine { continuation ->
        val thread = HandlerThread("HiHello-Media3-Transformer")
        thread.start()
        val handler = Handler(thread.looper)
        val cancelled = AtomicBoolean(false)
        val transformerRef = AtomicReference<Transformer?>()
        val pollerRef = AtomicReference<Runnable?>()

        fun finishWithError(error: Throwable) {
            if (!continuation.isActive) return
            pollerRef.get()?.let(handler::removeCallbacks)
            activeTransformer = null
            activeThread = null
            overlay?.takeUnless { it.isRecycled }?.recycle()
            if (output.exists()) output.delete()
            thread.quitSafely()
            continuation.resumeWithException(error)
        }

        continuation.invokeOnCancellation {
            cancelled.set(true)
            handler.post {
                pollerRef.get()?.let(handler::removeCallbacks)
                runCatching { transformerRef.get()?.cancel() }
                activeTransformer = null
                activeThread = null
                overlay?.takeUnless { it.isRecycled }?.recycle()
                if (output.exists()) output.delete()
                thread.quitSafely()
            }
        }

        handler.post {
            if (cancelled.get()) {
                thread.quitSafely()
                return@post
            }
            try {
                output.parentFile?.mkdirs()
                val videoEffects = mutableListOf<androidx.media3.common.Effect>()
                videoEffects += Presentation.createForWidthAndHeight(
                    outputWidth.coerceAtLeast(2),
                    outputHeight.coerceAtLeast(2),
                    Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                )
                if (scaleX != 1f || scaleY != 1f || rotationDegrees != 0f) {
                    videoEffects += ScaleAndRotateTransformation.Builder()
                        .setScale(scaleX.coerceAtLeast(0.1f), scaleY.coerceAtLeast(0.1f))
                        .setRotationDegrees(rotationDegrees)
                        .build()
                }
                if (sourceViewWidth > 0 && sourceViewHeight > 0 &&
                    (translationX != 0f || translationY != 0f)
                ) {
                    val tx = translationX / sourceViewWidth.toFloat() * 2f
                    val ty = -translationY / sourceViewHeight.toFloat() * 2f
                    videoEffects += object : MatrixTransformation {
                        override fun getMatrix(presentationTimeUs: Long): Matrix =
                            Matrix().apply { setTranslate(tx, ty) }
                    }
                }
                colorMatrix?.takeIf { it.size == 20 }?.let { values ->
                    val gpuMatrix = floatArrayOf(
                        values[0], values[5], values[10], values[15],
                        values[1], values[6], values[11], values[16],
                        values[2], values[7], values[12], values[17],
                        values[3], values[8], values[13], values[18]
                    )
                    videoEffects += object : RgbMatrix {
                        override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray =
                            gpuMatrix
                    }
                }
                if (overlay != null && !overlay.isRecycled) {
                    videoEffects += OverlayEffect(listOf(BitmapOverlay.createStaticBitmapOverlay(overlay)))
                }

                val clipping = MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(trimStartMs.coerceAtLeast(0L))
                    .apply {
                        if (trimEndMs > trimStartMs && trimEndMs != C.TIME_UNSET) {
                            setEndPositionMs(trimEndMs)
                        }
                    }
                    .build()
                val videoItem = EditedMediaItem.Builder(
                    MediaItem.Builder().setUri(source).setClippingConfiguration(clipping).build()
                )
                    .setEffects(Effects(emptyList(), videoEffects))
                    .setRemoveAudio(replacementAudio != null)
                    .build()

                val composition = if (replacementAudio != null) {
                    require(replacementAudio.isFile && replacementAudio.length() > 0L) {
                        "Selected music track is missing"
                    }
                    val clipDurationMs = if (trimEndMs > trimStartMs && trimEndMs != C.TIME_UNSET) {
                        trimEndMs - trimStartMs
                    } else {
                        C.TIME_UNSET.toLong()
                    }
                    val audioMediaItemBuilder = MediaItem.Builder().setUri(Uri.fromFile(replacementAudio))
                    if (clipDurationMs > 0L) {
                        audioMediaItemBuilder.setClippingConfiguration(
                            MediaItem.ClippingConfiguration.Builder()
                                .setEndPositionMs(clipDurationMs)
                                .build()
                        )
                    }
                    val audioItem = EditedMediaItem.Builder(audioMediaItemBuilder.build())
                        .setRemoveVideo(true)
                        .build()
                    Composition.Builder(
                        EditedMediaItemSequence.Builder(videoItem).build(),
                        EditedMediaItemSequence.Builder(audioItem).build()
                    ).build()
                } else {
                    Composition.Builder(EditedMediaItemSequence.Builder(videoItem).build()).build()
                }

                val transformer = Transformer.Builder(context.applicationContext)
                    .setLooper(thread.looper)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            pollerRef.get()?.let(handler::removeCallbacks)
                            overlay?.takeUnless { it.isRecycled }?.recycle()
                            thread.quitSafely()
                            if (output.isFile && output.length() > 0L) {
                                if (continuation.isActive) continuation.resume(output)
                            } else {
                                if (continuation.isActive) {
                                    continuation.resumeWithException(
                                        IllegalStateException("Video export completed without an output file")
                                    )
                                }
                            }
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            finishWithError(exportException)
                        }
                    })
                    .build()

                transformerRef.set(transformer)
                val progressHolder = ProgressHolder()
                val poller = object : Runnable {
                    override fun run() {
                        if (cancelled.get() || transformerRef.get() !== transformer) return
                        val state = transformer.getProgress(progressHolder)
                        if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                            onProgress(progressHolder.progress.coerceIn(0, 100))
                        }
                        if (state != Transformer.PROGRESS_STATE_UNAVAILABLE) {
                            handler.postDelayed(this, 250L)
                        }
                    }
                }
                pollerRef.set(poller)
                transformer.start(composition, output.absolutePath)
                handler.post(poller)
            } catch (error: Throwable) {
                finishWithError(error)
            }
        }
    }

    /**
     * Legacy callback API retained for the Profile-originated compatibility path.
     * New Home jobs must call renderInBackground().
     */
    fun render(
        context: Context,
        source: Uri,
        output: File,
        overlay: Bitmap?,
        outputWidth: Int,
        outputHeight: Int,
        scaleX: Float,
        scaleY: Float,
        rotationDegrees: Float,
        translationX: Float,
        translationY: Float,
        sourceViewWidth: Int,
        sourceViewHeight: Int,
        colorMatrix: FloatArray?,
        onProgress: (Int) -> Unit = {},
        onComplete: (File) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        // Preserve the legacy signature; the new persistent worker uses the suspend API above.
        val thread = HandlerThread("HiHello-Legacy-Media3")
        thread.start()
        val handler = Handler(thread.looper)
        handler.post {
            try {
                output.parentFile?.mkdirs()
                val effects = mutableListOf<androidx.media3.common.Effect>()
                effects += Presentation.createForWidthAndHeight(outputWidth, outputHeight, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
                if (scaleX != 1f || scaleY != 1f || rotationDegrees != 0f) {
                    effects += ScaleAndRotateTransformation.Builder().setScale(scaleX.coerceAtLeast(0.1f), scaleY.coerceAtLeast(0.1f)).setRotationDegrees(rotationDegrees).build()
                }
                if (sourceViewWidth > 0 && sourceViewHeight > 0 && (translationX != 0f || translationY != 0f)) {
                    val tx = translationX / sourceViewWidth.toFloat() * 2f
                    val ty = -translationY / sourceViewHeight.toFloat() * 2f
                    effects += object : MatrixTransformation {
                        override fun getMatrix(presentationTimeUs: Long): Matrix = Matrix().apply { setTranslate(tx, ty) }
                    }
                }
                colorMatrix?.takeIf { it.size == 20 }?.let { values ->
                    val gpuMatrix = floatArrayOf(values[0], values[5], values[10], values[15], values[1], values[6], values[11], values[16], values[2], values[7], values[12], values[17], values[3], values[8], values[13], values[18])
                    effects += object : RgbMatrix {
                        override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray = gpuMatrix
                    }
                }
                if (overlay != null && !overlay.isRecycled) effects += OverlayEffect(listOf(BitmapOverlay.createStaticBitmapOverlay(overlay)))
                val item = EditedMediaItem.Builder(MediaItem.fromUri(source)).setEffects(Effects(emptyList(), effects)).build()
                val transformer = Transformer.Builder(context.applicationContext)
                    .setLooper(thread.looper)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            onProgress(100)
                            activeTransformer = null
                            activeThread = null
                            overlay?.takeUnless { it.isRecycled }?.recycle()
                            thread.quitSafely()
                            if (output.isFile && output.length() > 0L) onComplete(output) else onError(IllegalStateException("Video export completed without an output file"))
                        }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            activeTransformer = null
                            activeThread = null
                            overlay?.takeUnless { it.isRecycled }?.recycle()
                            if (output.exists()) output.delete()
                            thread.quitSafely()
                            onError(exportException)
                        }
                    }).build()
                activeTransformer = transformer
                activeThread = thread
                val progress = ProgressHolder()
                val poller = object : Runnable {
                    override fun run() {
                        if (activeTransformer !== transformer) return
                        if (transformer.getProgress(progress) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(progress.progress.coerceIn(0, 100))
                        handler.postDelayed(this, 250L)
                    }
                }
                transformer.start(item, output.absolutePath)
                handler.post(poller)
            } catch (error: Throwable) {
                activeTransformer = null
                activeThread = null
                overlay?.takeUnless { it.isRecycled }?.recycle()
                if (output.exists()) output.delete()
                thread.quitSafely()
                onError(error)
            }
        }
    }
}
