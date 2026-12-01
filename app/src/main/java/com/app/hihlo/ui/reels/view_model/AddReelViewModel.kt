package com.app.hihlo.ui.reels.view_model

import android.content.Context
import android.util.Log
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.hihlo.model.add_post.request.AddPostRequest
import com.app.hihlo.model.add_story.request.AddStoryRequest
import com.app.hihlo.model.add_story_model.AddStoryResponse
import com.app.hihlo.model.common_response.CommonResponse
import com.app.hihlo.network_call.repository.ApiRepository
import com.app.hihlo.upload.MediaUploader
import com.app.hihlo.upload.UploaderFactory
import com.app.hihlo.utils.BackendMediaConverter
import com.app.hihlo.utils.MultipartUtils
import com.app.hihlo.utils.ImageThumbnailUtils
import com.app.hihlo.utils.MediaUtils
import com.app.hihlo.utils.RTVariable
import com.app.hihlo.utils.network_utils.Resources
import com.app.hihlo.utils.network_utils.SingleLiveEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class AddReelViewModel : ViewModel() {
    private val homeUploadProgress = MutableLiveData<Int?>(null)
    fun getHomeUploadProgress(): LiveData<Int?> = homeUploadProgress
    fun updateHomeUploadProgress(progress: Int?) {
        homeUploadProgress.postValue(progress?.coerceIn(0, 100))
    }

    private val addReelLiveData = SingleLiveEvent<Resources<CommonResponse>>()
    fun getAddReelLiveData(): LiveData<Resources<CommonResponse>> = addReelLiveData

    private val addPostLiveData = SingleLiveEvent<Resources<CommonResponse>>()
    fun getAddPostLiveData(): LiveData<Resources<CommonResponse>> = addPostLiveData

    private val addStoryLiveData = SingleLiveEvent<Resources<AddStoryResponse>>()
    fun getAddStoryLiveData(): LiveData<Resources<AddStoryResponse>> = addStoryLiveData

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
        postHeightSize: Int = 1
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
        updateHomeUploadProgress(0)

        viewModelScope.launch {
            try {
                val normalizedFiles = files.map { file ->
                    BackendMediaConverter.normalize(appContext, file, isVideo = MultipartUtils.isVideo(file))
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
                when (uploadType) {
                    "status" -> {
                        val response = repository.addStoryApiMultiPart(token, resolvedAssetType, caption, normalizedFiles)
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
                        val response = repository.addReelApiMultiPart(token, resolvedAssetType, caption, normalizedThumbnail ?: normalizedFiles.first(), normalizedFiles)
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
                        val response = repository.addPostApiMultiPart(token, resolvedAssetType, caption, postHeightSize, normalizedThumbnail ?: normalizedFiles.first(), normalizedFiles)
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
