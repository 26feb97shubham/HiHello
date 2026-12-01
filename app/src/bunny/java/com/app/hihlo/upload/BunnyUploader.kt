package com.app.hihlo.upload

import android.content.Context
import android.media.MediaMetadata
import android.net.Uri
import android.util.Log
import android.webkit.MimeTypeMap
import net.bunny.api.BunnyStreamApi
import net.bunny.api.upload.model.UploadError
import net.bunny.api.upload.service.PauseState
import net.bunny.api.upload.service.UploadListener
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Bunny.net upload backend.
 *
 * Videos use server-provided S3 credentials when available, otherwise Bunny
 * Stream TUS is used only when valid Bunny Stream credentials are configured.
 * Images are uploaded to Bunny Storage with their real file extension/MIME type.
 */
class BunnyUploader(
    private val context: Context,
    private val libraryId: String,
    private val streamApiKey: String,
    private val streamCdn: String,
    private val storageZone: String,
    private val storageApiKey: String,
    private val storageCdn: String,
) : MediaUploader {

    private val storageClient = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .writeTimeout(300, TimeUnit.SECONDS)
        .build()

    private fun initializeStreamSdk() {
        require(streamApiKey.isNotBlank()) { "Bunny Stream API key is not configured" }
        val numericLibraryId = libraryId.toLongOrNull()
            ?: throw IllegalStateException("Bunny Stream library ID is invalid")
        BunnyStreamApi.initialize(context, streamApiKey, numericLibraryId)
    }

    override fun upload(
        file: File,
        assetType: String,
        uploadType: String,
        onProgress: (Int) -> Unit,
        onSuccess: (String) -> Unit,
        onError: (Exception) -> Unit,
    ) {
        if (!file.exists() || !file.isFile || file.length() <= 0L) {
            onError(IllegalArgumentException("Selected media file is missing or empty"))
            return
        }

        try {
            if (assetType == "V") {
                uploadVideo(file, uploadType, onProgress, onSuccess, onError)
            } else if (assetType == "I") {
                uploadImageViaStorage(file, onProgress, onSuccess, onError)
            } else {
                onError(IllegalArgumentException("Unsupported media type: $assetType"))
            }
        } catch (e: Exception) {
            Log.e("BunnyUploader", "Unable to start upload", e)
            onError(e)
        }
    }

    private fun uploadVideo(
        file: File,
        uploadType: String,
        onProgress: (Int) -> Unit,
        onSuccess: (String) -> Unit,
        onError: (Exception) -> Unit,
    ) {
        val loginPayload = com.app.hihlo.preferences.Preferences.getCustomModelPreference<com.app.hihlo.ui.signUpToHome.LoginResponse>(
            context, com.app.hihlo.preferences.LOGIN_DATA
        )?.payload

        val s3 = loginPayload?.storage_config?.S3Details ?: loginPayload?.S3Details
        val cdnBaseUrl = loginPayload?.storage_config?.AWS_CDN_URL
            ?: loginPayload?.AWS_CDN_URL.orEmpty()

        val accessKey = s3?.ACCESS_KEY.orEmpty()
        val secretKey = s3?.SECRET_KEY.orEmpty()
        val bucketName = s3?.BUCKET_NAME.orEmpty()

        if (accessKey.isNotBlank() && secretKey.isNotBlank() && bucketName.isNotBlank()) {
            Log.d("BunnyUploader", "Uploading video through configured S3 storage")
            S3Uploader(
                context = context,
                accessKey = accessKey,
                secretKey = secretKey,
                bucketName = bucketName,
                cdnBaseUrl = cdnBaseUrl
            ).upload(file, "V", uploadType, onProgress, onSuccess, onError)
            return
        }

        if (streamApiKey.isBlank() || libraryId.toLongOrNull() == null || streamCdn.isBlank()) {
            onError(IllegalStateException(
                "Video upload is not configured: provide S3 credentials or valid Bunny Stream credentials"
            ))
            return
        }

        initializeStreamSdk()
        uploadVideoViaSdk(file, onProgress, onSuccess, onError)
    }

    private fun uploadVideoViaSdk(
        file: File,
        onProgress: (Int) -> Unit,
        onSuccess: (String) -> Unit,
        onError: (Exception) -> Unit,
    ) {
        val numericLibraryId = libraryId.toLongOrNull()
            ?: run {
                onError(IllegalStateException("Bunny Stream library ID is invalid"))
                return
            }

        onProgress(5)
        BunnyStreamApi.getInstance().tusVideoUploader.uploadVideo(
            numericLibraryId,
            Uri.fromFile(file),
            object : UploadListener {
                override fun onUploadStarted(uploadId: String, videoId: String) {
                    Log.d("BunnyUploader", "Started uploadId=$uploadId")
                    onProgress(10)
                }

                override fun onProgressUpdated(percentage: Int, videoId: String, pauseState: PauseState) {
                    onProgress(10 + (percentage.coerceIn(0, 100) * 85 / 100))
                }

                override fun onUploadDone(videoId: String) {
                    onProgress(100)
                    onSuccess("https://$streamCdn/$videoId/play_720p.mp4")
                }

                override fun onUploadError(error: UploadError, videoId: String?) {
                    Log.e("BunnyUploader", "Stream upload failed: $error")
                    onError(Exception("Bunny Stream upload failed: $error"))
                }

                override fun onUploadCancelled(videoId: String) {
                    onError(Exception("Bunny Stream upload cancelled"))
                }
            }
        )
    }

    private fun uploadImageViaStorage(
        file: File,
        onProgress: (Int) -> Unit,
        onSuccess: (String) -> Unit,
        onError: (Exception) -> Unit,
    ) {
        if (storageZone.isBlank() || storageApiKey.isBlank() || storageCdn.isBlank()) {
            onError(IllegalStateException("Bunny Storage is not configured"))
            return
        }

        val extension = file.extension.lowercase(Locale.ROOT)
            .takeIf { it.matches(Regex("[a-z0-9]{1,10}")) }
            ?: "bin"
        val mimeType = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(extension)
            ?: "application/octet-stream"
        val objectKey = "${System.currentTimeMillis()}_${UUID.randomUUID()}.$extension"
        val totalBytes = file.length()

        onProgress(5)
        val requestBody = ProgressRequestBody(
            delegate = file.asRequestBody(mimeType.toMediaTypeOrNull()),
            totalBytes = totalBytes
        ) { bytesWritten, contentLength ->
            if (contentLength > 0L) {
                val pct = ((bytesWritten * 90L) / contentLength).toInt().coerceIn(0, 90)
                onProgress(5 + pct)
            }
        }

        val request = Request.Builder()
            .url("https://storage.bunnycdn.com/$storageZone/$objectKey")
            .header("AccessKey", storageApiKey)
            .put(requestBody)
            .build()

        try {
            storageClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Bunny Storage upload failed: HTTP ${response.code}")
                }
            }
            onProgress(100)
            onSuccess("https://$storageCdn/$objectKey")
        } catch (e: Exception) {
            Log.e("BunnyUploader", "Storage upload error", e)
            onError(e)
        }
    }
}
