package com.app.hihlo.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File

/**
 * UI-independent video export. All editor-specific state is passed in as immutable values
 * and a bitmap snapshot, so the Fragment/TextureView can be destroyed immediately.
 */
@UnstableApi
object BackgroundVideoRenderer {
    // Keep the asynchronous export strongly reachable until Media3 reports completion.
    @Volatile private var activeTransformer: Transformer? = null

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
        try {
            output.parentFile?.mkdirs()
            val videoEffects = mutableListOf<androidx.media3.common.Effect>()
            videoEffects += Presentation.createForWidthAndHeight(
                outputWidth,
                outputHeight,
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
            colorMatrix?.let { values ->
                if (values.size == 20) {
                    // Android ColorMatrix is 4x5 row-major. Media3 RgbMatrix expects a
                    // 4x4 column-major matrix; current HiHlo filters have zero offsets.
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
            }
            if (overlay != null && !overlay.isRecycled) {
                videoEffects += OverlayEffect(listOf(BitmapOverlay.createStaticBitmapOverlay(overlay)))
            }

            val editedItem = EditedMediaItem.Builder(MediaItem.fromUri(source))
                .setEffects(Effects(emptyList(), videoEffects))
                .build()
            val transformer = Transformer.Builder(context.applicationContext).build()
            activeTransformer = transformer
            val progressHolder = ProgressHolder()
            val progressHandler = Handler(Looper.getMainLooper())
            val progressPoller = object : Runnable {
                override fun run() {
                    if (activeTransformer !== transformer) return
                    val state = transformer.getProgress(progressHolder)
                    if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                        onProgress(progressHolder.progress.coerceIn(0, 100))
                    }
                    if (state != Transformer.PROGRESS_STATE_UNAVAILABLE) {
                        progressHandler.postDelayed(this, 250L)
                    }
                }
            }
            transformer.addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    progressHandler.removeCallbacks(progressPoller)
                    onProgress(100)
                    activeTransformer = null
                    if (output.exists() && output.length() > 0L) onComplete(output)
                    else onError(IllegalStateException("Video export completed without an output file"))
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    progressHandler.removeCallbacks(progressPoller)
                    activeTransformer = null
                    if (output.exists()) output.delete()
                    onError(exportException)
                }
            })
            transformer.start(editedItem, output.absolutePath)
            progressHandler.post(progressPoller)
        } catch (error: Throwable) {
            activeTransformer = null
            if (output.exists()) output.delete()
            onError(error)
        }
    }
}
