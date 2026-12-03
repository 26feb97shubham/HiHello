package com.app.hihlo.ui.reels.view_model

import android.content.Context
import android.view.Choreographer
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.util.Log
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.app.hihlo.model.add_story_model.AddStoryResponse
import com.app.hihlo.model.common_response.CommonResponse
import com.app.hihlo.network_call.repository.ApiRepository
import com.app.hihlo.preferences.UserPreference
import com.app.hihlo.upload.PersistentMediaUploadManager
import com.app.hihlo.utils.BackendMediaConverter
import com.app.hihlo.utils.BackgroundVideoRenderer
import com.app.hihlo.utils.MultipartUtils
import com.app.hihlo.utils.ImageThumbnailUtils
import com.app.hihlo.utils.MediaUtils
import com.app.hihlo.utils.RTVariable
import com.app.hihlo.utils.HomeUploadProgressStore
import com.app.hihlo.utils.network_utils.Resources
import com.app.hihlo.utils.network_utils.SingleLiveEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

private object MediaUploadProcessScope {
    // Process-scoped: continues when the media Activity/fragment is closed.
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}

class AddReelViewModel : ViewModel() {
    /**
     * Defers a lightweight upload-enqueue action until Home has crossed its next
     * display frame. The process scope is intentional: finishing the media Activity
     * must not cancel this handoff before Home becomes visible.
     *
     * The supplied action must only enqueue work; expensive media processing and
     * network operations belong in the existing process-scoped IO upload pipeline.
     */
    fun enqueueAfterHomeFrame(action: () -> Unit) {
        MediaUploadProcessScope.scope.launch {
            withContext(Dispatchers.Main.immediate) {
                // Choreographer frame callbacks run before traversal/draw. Waiting for
                // two callbacks lets Home complete one traversal/draw before any editor
                // bitmap snapshot is allowed to occupy the main thread.
                suspendCancellableCoroutine<Unit> { continuation ->
                    Choreographer.getInstance().postFrameCallback {
                        Choreographer.getInstance().postFrameCallback {
                            if (continuation.isActive) continuation.resume(Unit)
                        }
                    }
                }
                action()
            }
        }
    }

    private val uploadGeneration = AtomicLong(0L)
    fun getHomeUploadProgress(): LiveData<Int?> = HomeUploadProgressStore.liveData()
    fun updateHomeUploadProgress(progress: Int?) {
        HomeUploadProgressStore.update(progress)
    }

    private val addReelLiveData = SingleLiveEvent<Resources<CommonResponse>>()
    fun getAddReelLiveData(): LiveData<Resources<CommonResponse>> = addReelLiveData

    private val addPostLiveData = SingleLiveEvent<Resources<CommonResponse>>()
    fun getAddPostLiveData(): LiveData<Resources<CommonResponse>> = addPostLiveData

    private val addStoryLiveData = SingleLiveEvent<Resources<AddStoryResponse>>()
    fun getAddStoryLiveData(): LiveData<Resources<AddStoryResponse>> = addStoryLiveData

    /**
     * Home uploads persist the source and immutable editor parameters, then let WorkManager
     * render and upload independently of the editor/process. Profile uploads retain the
     * existing process-scoped path until the profile flow is migrated.
     */
    fun enqueueBackgroundVideoPost(
        context: Context,
        sourceUri: Uri,
        token: String,
        caption: String,
        overlayBitmap: Bitmap?,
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
        postHeightSize: Int,
        uploadType: String = "post",
        customMusicUrl: String? = null,
        trimStartMs: Long = 0L,
        trimEndMs: Long = -1L
    ) {
        val appContext = context.applicationContext
        if (uploadType == "reel") addReelLiveData.postValue(Resources.loading(null))
        else addPostLiveData.postValue(Resources.loading(null))
        updateHomeUploadProgress(0)

        if (UserPreference.mediaUploadSource != "profile") {
            val selectedCover = if (uploadType != "status") {
                RTVariable.COVER_PHOTO_PATH.takeIf { it.isNotBlank() && File(it).isFile }?.let { File(it) }
            } else null
            if (selectedCover != null || uploadType == "status") RTVariable.COVER_PHOTO_PATH = ""
            MediaUploadProcessScope.scope.launch {
                try {
                    val jobId = PersistentMediaUploadManager.enqueueRenderedVideo(
                        context = appContext,
                        sourceUri = sourceUri,
                        uploadType = uploadType,
                        caption = caption,
                        overlayBitmap = overlayBitmap,
                        thumbnailFile = selectedCover,
                        outputWidth = outputWidth,
                        outputHeight = outputHeight,
                        scaleX = scaleX,
                        scaleY = scaleY,
                        rotationDegrees = rotationDegrees,
                        translationX = translationX,
                        translationY = translationY,
                        sourceViewWidth = sourceViewWidth,
                        sourceViewHeight = sourceViewHeight,
                        colorMatrix = colorMatrix,
                        postHeightSize = postHeightSize,
                        customMusicUrl = customMusicUrl,
                        trimStartMs = trimStartMs,
                        trimEndMs = trimEndMs
                    )
                    Log.d("MediaUpload", "Persistent render/upload job enqueued: $jobId")
                } catch (error: Exception) {
                    overlayBitmap?.takeUnless { it.isRecycled }?.recycle()
                    Log.e("MediaUpload", "Unable to enqueue persistent video render", error)
                    updateHomeUploadProgress(null)
                    postUploadFailure(uploadType, error.localizedMessage ?: "Unable to queue video")
                }
            }
            return
        }

        val output = File(appContext.cacheDir, "HiHlo_${uploadType}_render_${System.currentTimeMillis()}.mp4")
        BackgroundVideoRenderer.render(
            context = appContext,
            source = sourceUri,
            output = output,
            overlay = overlayBitmap,
            outputWidth = outputWidth,
            outputHeight = outputHeight,
            scaleX = scaleX,
            scaleY = scaleY,
            rotationDegrees = rotationDegrees,
            translationX = translationX,
            translationY = translationY,
            sourceViewWidth = sourceViewWidth,
            sourceViewHeight = sourceViewHeight,
            colorMatrix = colorMatrix,
            onProgress = { renderPercent ->
                // Reserve the first 30% for video processing; upload continues from 30%.
                updateHomeUploadProgress((renderPercent * 30 / 100).coerceIn(0, 30))
            },
            onComplete = { renderedFile ->
                overlayBitmap?.takeIf { !it.isRecycled }?.recycle()
                enqueueBackgroundUpload(
                    context = appContext,
                    token = token,
                    uploadType = uploadType,
                    assetType = "V",
                    caption = caption,
                    mediaFiles = listOf(renderedFile),
                    thumbnailFile = null,
                    postHeightSize = postHeightSize,
                    progressStart = 30
                )
            },
            onError = { error ->
                overlayBitmap?.takeIf { !it.isRecycled }?.recycle()
                Log.e("BackgroundVideoRender", "Post video rendering failed", error)
                updateHomeUploadProgress(null)
                val message = error.localizedMessage ?: "Video rendering failed"
                if (uploadType == "reel") addReelLiveData.postValue(Resources.error(message, null))
                else addPostLiveData.postValue(Resources.error(message, null))
            }
        )
    }

    /**
     * Home-originated uploads are staged in filesDir and scheduled through WorkManager.
     * Profile-originated uploads temporarily retain the existing process-scoped flow.
     */
    fun enqueueBackgroundUpload(
        context: Context,
        token: String,
        uploadType: String,
        assetType: String,
        caption: String,
        mediaFiles: List<File>,
        thumbnailFile: File? = null,
        postHeightSize: Int = 1,
        progressStart: Int = 8
    ) {
        val appContext = context.applicationContext
        val files = mediaFiles.filter { it.exists() && it.isFile && it.length() > 0L }
        if (files.isEmpty()) {
            updateHomeUploadProgress(null)
            val message = "Selected media file is missing or empty"
            when (uploadType) {
                "status" -> addStoryLiveData.postValue(Resources.error(message, null))
                "reel" -> addReelLiveData.postValue(Resources.error(message, null))
                else -> addPostLiveData.postValue(Resources.error(message, null))
            }
            return
        }

        when (uploadType) {
            "status" -> addStoryLiveData.postValue(Resources.loading(null))
            "reel" -> addReelLiveData.postValue(Resources.loading(null))
            else -> addPostLiveData.postValue(Resources.loading(null))
        }
        // Home-originated uploads are handed to WorkManager after their inputs are
        // copied into durable app-private storage. Profile uploads keep the existing
        // Activity-observed path until that screen is migrated to the persistent queue.
        if (UserPreference.mediaUploadSource != "profile") {
            updateHomeUploadProgress(0)
            val selectedCover = if (uploadType != "status") RTVariable.COVER_PHOTO_PATH.takeIf { it.isNotBlank() && File(it).isFile }?.let { File(it) } else null
            if (selectedCover != null || uploadType == "status") RTVariable.COVER_PHOTO_PATH = ""
            val resolvedThumbnail = thumbnailFile ?: selectedCover
            MediaUploadProcessScope.scope.launch {
                try {
                    val jobId = PersistentMediaUploadManager.enqueue(
                        context = appContext,
                        uploadType = uploadType,
                        assetType = assetType,
                        caption = caption,
                        mediaFiles = files,
                        thumbnailFile = resolvedThumbnail,
                        postHeightSize = postHeightSize
                    )
                    Log.d("MediaUpload", "Persistent upload job enqueued: $jobId")
                } catch (error: Exception) {
                    Log.e("MediaUpload", "Unable to enqueue persistent upload", error)
                    updateHomeUploadProgress(null)
                    postUploadFailure(uploadType, error.localizedMessage ?: "Unable to queue upload")
                }
            }
            return
        }

        // Keep progress reported by the media editor; do not reset it when the
        // upload Activity starts. This state is shared with Home across Activities.
        if (HomeUploadProgressStore.current() == null) updateHomeUploadProgress(0)

        val generation = uploadGeneration.incrementAndGet()
        MediaUploadProcessScope.scope.launch {
            try {
                val safeProgressStart = maxOf(
                    progressStart.coerceIn(0, 80),
                    HomeUploadProgressStore.current() ?: 0
                )
                val uploadStart = (safeProgressStart + 12).coerceAtMost(92)
                updateHomeUploadProgress(safeProgressStart)
                val normalizedFiles = files.mapIndexed { index, file ->
                    val normalized = BackendMediaConverter.normalize(appContext, file, isVideo = MultipartUtils.isVideo(file))
                    updateHomeUploadProgress(safeProgressStart + ((index + 1) * (uploadStart - safeProgressStart) / files.size))
                    normalized
                }
                val explicitThumbnail = thumbnailFile?.takeIf { it.exists() && it.isFile && it.length() > 0L }
                val selectedCover = if (uploadType != "status") {
                    RTVariable.COVER_PHOTO_PATH.takeIf { it.isNotBlank() && File(it).exists() }?.let(::File)
                } else null
                if (selectedCover != null || uploadType == "status") RTVariable.COVER_PHOTO_PATH = ""
                val suppliedThumbnail = explicitThumbnail ?: selectedCover
                val generatedThumbnail = if (suppliedThumbnail == null && uploadType != "status") {
                    if (MultipartUtils.isVideo(normalizedFiles.first())) MediaUtils.extractVideoThumbnail(appContext, normalizedFiles.first())
                    else ImageThumbnailUtils.createImageThumbnail(appContext, normalizedFiles.first())
                } else null
                val normalizedThumbnail = suppliedThumbnail ?: generatedThumbnail
                val resolvedAssetType = MultipartUtils.resolveAssetType(normalizedFiles)
                val repository = ApiRepository()
                val progressCallback: (Long, Long) -> Unit = { written, total ->
                    val percent = (written.coerceAtMost(total) * 100L / total.coerceAtLeast(1L)).toInt()
                    updateHomeUploadProgress((uploadStart + percent * (98 - uploadStart) / 100).coerceIn(uploadStart, 98))
                }
                updateHomeUploadProgress(uploadStart)
                when (uploadType) {
                    "status" -> {
                        val response = repository.addStoryApiMultiPart(token, resolvedAssetType, caption, normalizedFiles, progressCallback)
                        if (response.status == 1 && response.code == 200) {
                            RTVariable.IS_MEDIA_UPLOADED = true
                            updateHomeUploadProgress(100)
                            addStoryLiveData.postValue(Resources.success(response))
                        } else {
                            updateHomeUploadProgress(null)
                            addStoryLiveData.postValue(Resources.error(response.message, response))
                        }
                    }
                    "reel" -> {
                        val response = repository.addReelApiMultiPart(token, resolvedAssetType, caption, normalizedThumbnail ?: normalizedFiles.first(), normalizedFiles, progressCallback)
                        if (response.status == 1 && response.code == 200) {
                            RTVariable.IS_MEDIA_UPLOADED = true
                            updateHomeUploadProgress(100)
                            addReelLiveData.postValue(Resources.success(response))
                        } else {
                            updateHomeUploadProgress(null)
                            addReelLiveData.postValue(Resources.error(response.message, response))
                        }
                    }
                    else -> {
                        val response = repository.addPostApiMultiPart(token, resolvedAssetType, caption, postHeightSize, normalizedThumbnail ?: normalizedFiles.first(), normalizedFiles, progressCallback)
                        if (response.status == 1 && response.code == 200) {
                            RTVariable.IS_MEDIA_UPLOADED = true
                            updateHomeUploadProgress(100)
                            addPostLiveData.postValue(Resources.success(response))
                        } else {
                            updateHomeUploadProgress(null)
                            addPostLiveData.postValue(Resources.error(response.message, response))
                        }
                    }
                }
                // The editor is no longer observing progress after returning Home.
                // Keep the completed state visible briefly, then clear it so the
                // Story header does not remain stuck at "100% / Uploading...".
                if (HomeUploadProgressStore.current() == 100 && uploadGeneration.get() == generation) {
                    delay(900)
                    if (uploadGeneration.get() == generation && HomeUploadProgressStore.current() == 100) {
                        updateHomeUploadProgress(null)
                    }
                }
            } catch (error: Exception) {
                val message = if (error is retrofit2.HttpException) {
                    error.response()?.errorBody()?.string() ?: error.message()
                } else error.localizedMessage ?: "Upload failed"
                Log.e("MediaUpload", "Background upload failed: $message", error)
                updateHomeUploadProgress(null)
                when (uploadType) {
                    "status" -> addStoryLiveData.postValue(Resources.error(message, null))
                    "reel" -> addReelLiveData.postValue(Resources.error(message, null))
                    else -> addPostLiveData.postValue(Resources.error(message, null))
                }
            }
        }
    }


    /**
     * Takes immutable editor snapshots and performs image composition, encoding,
     * normalization and upload on the process-scoped IO worker. No Fragment/View
     * references are retained, so Home can be shown immediately after enqueueing.
     */
    fun enqueueBackgroundImageUpload(
        context: Context,
        token: String,
        uploadType: String,
        caption: String,
        sourceBitmap: Bitmap,
        overlayBitmap: Bitmap?,
        colorMatrix: FloatArray?,
        postHeightSize: Int
    ) {
        val appContext = context.applicationContext
        when (uploadType) {
            "status" -> addStoryLiveData.postValue(Resources.loading(null))
            "reel" -> addReelLiveData.postValue(Resources.loading(null))
            else -> addPostLiveData.postValue(Resources.loading(null))
        }
        updateHomeUploadProgress(0)

        MediaUploadProcessScope.scope.launch {
            try {
                val output = File(
                    appContext.cacheDir,
                    "HiHlo_image_upload_${System.currentTimeMillis()}.jpg"
                )
                val composite = Bitmap.createBitmap(
                    sourceBitmap.width.coerceAtLeast(1),
                    sourceBitmap.height.coerceAtLeast(1),
                    Bitmap.Config.ARGB_8888
                )
                try {
                    val canvas = Canvas(composite)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    if (colorMatrix != null && colorMatrix.size == 20) {
                        paint.colorFilter = ColorMatrixColorFilter(ColorMatrix(colorMatrix))
                    }
                    canvas.drawBitmap(sourceBitmap, 0f, 0f, paint)
                    overlayBitmap?.let { overlay ->
                        canvas.drawBitmap(
                            overlay,
                            Rect(0, 0, overlay.width, overlay.height),
                            Rect(0, 0, composite.width, composite.height),
                            null
                        )
                    }
                    output.outputStream().use { stream ->
                        check(composite.compress(Bitmap.CompressFormat.JPEG, 90, stream)) {
                            "Unable to encode selected image"
                        }
                        stream.flush()
                    }
                } finally {
                    if (!sourceBitmap.isRecycled) sourceBitmap.recycle()
                    overlayBitmap?.takeIf { !it.isRecycled }?.recycle()
                    if (!composite.isRecycled) composite.recycle()
                }

                enqueueBackgroundUpload(
                    context = appContext,
                    token = token,
                    uploadType = uploadType,
                    assetType = "I",
                    caption = caption,
                    mediaFiles = listOf(output),
                    thumbnailFile = null,
                    postHeightSize = postHeightSize
                )
            } catch (error: Exception) {
                if (!sourceBitmap.isRecycled) sourceBitmap.recycle()
                overlayBitmap?.takeIf { !it.isRecycled }?.recycle()
                Log.e("MediaUpload", "Background image preparation failed", error)
                updateHomeUploadProgress(null)
                postUploadFailure(uploadType, error.localizedMessage ?: "Image upload failed")
            }
        }
    }

    /**
     * Copies a selected content URI to cache off the main thread, then hands the
     * local file to the same process-scoped upload pipeline.
     */
    fun enqueueBackgroundUriUpload(
        context: Context,
        sourceUri: Uri,
        token: String,
        uploadType: String,
        assetType: String,
        caption: String,
        postHeightSize: Int = 1
    ) {
        val appContext = context.applicationContext
        when (uploadType) {
            "status" -> addStoryLiveData.postValue(Resources.loading(null))
            "reel" -> addReelLiveData.postValue(Resources.loading(null))
            else -> addPostLiveData.postValue(Resources.loading(null))
        }
        updateHomeUploadProgress(0)

        MediaUploadProcessScope.scope.launch {
            try {
                val sourceFile = if (sourceUri.scheme == "file") {
                    File(sourceUri.path.orEmpty()).takeIf { it.exists() && it.isFile && it.length() > 0L }
                        ?: error("Selected media file is missing")
                } else {
                    val resolver = appContext.contentResolver
                    val mimeType = resolver.getType(sourceUri)
                    val displayName = resolver.query(
                        sourceUri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (index >= 0) cursor.getString(index) else null
                        } else null
                    }
                    val nameExtension = displayName?.substringAfterLast('.', "")
                        ?.takeIf { it.matches(Regex("[A-Za-z0-9]{2,8}")) }
                    val mimeExtension = MimeTypeMap.getSingleton()
                        .getExtensionFromMimeType(mimeType)
                        ?.takeIf { it.matches(Regex("[A-Za-z0-9]{2,8}")) }
                    val fallback = if (assetType == "V") "mp4" else "jpg"
                    val extension = nameExtension ?: mimeExtension ?: fallback
                    val destination = File(
                        appContext.cacheDir,
                        "HiHlo_uri_upload_${System.currentTimeMillis()}.$extension"
                    )
                    val input = resolver.openInputStream(sourceUri)
                        ?: error("Unable to open selected media")
                    input.use { inputStream ->
                        destination.outputStream().use { outputStream ->
                            inputStream.copyTo(outputStream)
                        }
                    }
                    check(destination.exists() && destination.length() > 0L) {
                        "Selected media file is empty"
                    }
                    destination
                }

                enqueueBackgroundUpload(
                    context = appContext,
                    token = token,
                    uploadType = uploadType,
                    assetType = assetType,
                    caption = caption,
                    mediaFiles = listOf(sourceFile),
                    thumbnailFile = null,
                    postHeightSize = postHeightSize
                )
            } catch (error: Exception) {
                Log.e("MediaUpload", "Background URI preparation failed", error)
                updateHomeUploadProgress(null)
                postUploadFailure(uploadType, error.localizedMessage ?: "Media upload failed")
            }
        }
    }

    private fun postUploadFailure(uploadType: String, message: String) {
        when (uploadType) {
            "status" -> addStoryLiveData.postValue(Resources.error(message, null))
            "reel" -> addReelLiveData.postValue(Resources.error(message, null))
            else -> addPostLiveData.postValue(Resources.error(message, null))
        }
    }

}
