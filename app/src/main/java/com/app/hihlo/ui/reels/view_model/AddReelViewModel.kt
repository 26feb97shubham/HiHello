package com.app.hihlo.ui.reels.view_model

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.app.hihlo.model.add_story_model.AddStoryResponse
import com.app.hihlo.model.common_response.CommonResponse
import com.app.hihlo.network_call.repository.ApiRepository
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
import java.io.File

private object MediaUploadProcessScope {
    // Process-scoped: continues when the media Activity/fragment is closed.
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}

class AddReelViewModel : ViewModel() {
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
     * Starts video rendering independently of the editor Fragment. Once Media3 finishes,
     * the already-rendered MP4 is passed to the existing background multipart upload/API flow.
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
        uploadType: String = "post"
    ) {
        val appContext = context.applicationContext
        val output = File(appContext.cacheDir, "HiHlo_${uploadType}_render_${System.currentTimeMillis()}.mp4")
        if (uploadType == "reel") addReelLiveData.postValue(Resources.loading(null))
        else addPostLiveData.postValue(Resources.loading(null))
        updateHomeUploadProgress(0)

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
     * Runs on the Activity-scoped ViewModel so leaving the media editor immediately
     * does not cancel conversion, storage upload, or the final create API request.
     * Large media files are uploaded once to the configured storage provider; only
     * their resulting URLs are sent to the create endpoints.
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
        // Keep progress reported by the media editor; do not reset it when the
        // upload Activity starts. This state is shared with Home across Activities.
        if (HomeUploadProgressStore.current() == null) updateHomeUploadProgress(0)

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

}
