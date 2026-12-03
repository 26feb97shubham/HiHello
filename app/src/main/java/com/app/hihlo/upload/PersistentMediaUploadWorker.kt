package com.app.hihlo.upload

import android.content.Context
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.media.MediaMetadataRetriever
import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import androidx.work.workDataOf
import androidx.media3.common.util.UnstableApi
import com.app.hihlo.R
import com.app.hihlo.network_call.repository.ApiRepository
import com.app.hihlo.preferences.LOGIN_DATA
import com.app.hihlo.preferences.Preferences
import com.app.hihlo.ui.signUpToHome.LoginResponse
import com.app.hihlo.utils.BackendMediaConverter
import com.app.hihlo.utils.BackgroundVideoRenderer
import com.app.hihlo.utils.ImageThumbnailUtils
import com.app.hihlo.utils.MediaUtils
import com.app.hihlo.utils.MultipartUtils
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.io.IOException
import retrofit2.HttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Durable upload execution. WorkManager owns retries and persists the job across
 * Activity recreation and ordinary process death. Input files live in filesDir,
 * not cacheDir, until this worker reaches a terminal success.
 */
@OptIn(UnstableApi::class)
class PersistentMediaUploadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val jobDirectory = inputData.getString(KEY_JOB_DIRECTORY)?.let(::File)
            ?: return Result.failure()
        val mediaPaths = inputData.getStringArray(KEY_MEDIA_PATHS)?.toList().orEmpty()
        val mediaUris = inputData.getStringArray(KEY_MEDIA_URIS)?.toList().orEmpty()
        val uploadType = PersistentMediaUploadManager.normalizeUploadType(
            inputData.getString(KEY_UPLOAD_TYPE) ?: return Result.failure()
        )
        val assetType = inputData.getString(KEY_ASSET_TYPE) ?: return Result.failure()
        // Long captions are stored in a file so the WorkManager input stays under its 10 KB limit (HH-041).
        val caption = inputData.getString(KEY_CAPTION_PATH)
            ?.let(::File)
            ?.takeIf { it.isFile }
            ?.readText()
            ?: inputData.getString(KEY_CAPTION).orEmpty()
        val postHeight = inputData.getInt(KEY_POST_HEIGHT, 1)
        val thumbnailPath = inputData.getString(KEY_THUMBNAIL_PATH)

        val renderSourcePath = inputData.getString(KEY_RENDER_SOURCE_PATH)
        val sourceFilesFromInput = mediaPaths.map(::File)
        if (renderSourcePath == null && mediaUris.isEmpty() &&
            (sourceFilesFromInput.isEmpty() || sourceFilesFromInput.any { !it.isFile || it.length() <= 0L })
        ) {
            return permanentFailure(jobDirectory, "Selected media file is missing")
        }

        return try {
            try {
                setForeground(createForegroundInfo())
            } catch (foregroundRefused: IllegalStateException) {
                // Android 12+ refuses foreground starts while the app is in the background
                // (ForegroundServiceStartNotAllowedException). The upload can still run as
                // ordinary background work, so this must not discard the staged media (HH-006).
                android.util.Log.w(TAG, "Upload continuing without foreground notification", foregroundRefused)
            }
            val session = Preferences.getCustomModelPreference<LoginResponse>(
                applicationContext, LOGIN_DATA
            )?.payload
            val ownerUserId = inputData.getInt(KEY_USER_ID, NO_USER_ID)
            if (ownerUserId != NO_USER_ID && session?.userId != ownerUserId) {
                // The job was created by another account; never publish it as the current one (HH-008).
                return permanentFailure(jobDirectory, "Upload cancelled because the account changed")
            }
            val tokenValue = session?.authToken
                ?: return permanentFailure(jobDirectory, "Please sign in again")
            val token = "Bearer " + tokenValue.removePrefix("Bearer ").trim()

            // Edited video jobs persist their source and edit parameters. Rendering is
            // performed here so the editor/process can disappear without losing the job.
            val sourceFiles = if (renderSourcePath != null) {
                val original = File(renderSourcePath)
                val sourceStagedMarker = File(jobDirectory, ".source_staged")
                if (!sourceStagedMarker.isFile || !original.isFile || original.length() <= 0L) {
                    original.delete()
                    val sourceUri = inputData.getString(KEY_RENDER_SOURCE_URI)
                        ?.let(Uri::parse)
                        ?: return permanentFailure(jobDirectory, "Selected video is missing")
                    stageRenderSource(sourceUri, original)
                    sourceStagedMarker.writeText("complete")
                }
                if (!original.isFile || original.length() <= 0L) {
                    return permanentFailure(jobDirectory, "Selected video is missing")
                }
                MediaUploadLimits.requireFileWithinLimit(original)
                val sourceDurationMs = readDurationMs(original)
                val trimStartMs = inputData.getLong(KEY_RENDER_TRIM_START_MS, 0L).coerceAtLeast(0L)
                val requestedTrimEndMs = inputData.getLong(KEY_RENDER_TRIM_END_MS, -1L)
                val effectiveTrimEndMs = requestedTrimEndMs.takeIf {
                    it > trimStartMs && it <= sourceDurationMs
                } ?: sourceDurationMs
                if (uploadType == "status") {
                    MediaUploadLimits.requireStoryDuration(
                        (effectiveTrimEndMs - trimStartMs).coerceAtLeast(0L)
                    )
                }
                setProgress(workDataOf(KEY_PROGRESS to 2, KEY_STAGE to "processing"))
                val output = inputData.getString(KEY_RENDER_OUTPUT_PATH)?.let(::File)
                    ?: return permanentFailure(jobDirectory, "Render output path is missing")
                val renderCompleteMarker = File(jobDirectory, ".render_complete")
                if (!renderCompleteMarker.isFile || !output.isFile || output.length() <= 0L) {
                    output.delete()
                    renderEditedVideo(output, jobDirectory, original)
                    renderCompleteMarker.writeText("complete")
                }
                listOf(output)
            } else if (mediaUris.isNotEmpty()) {
                mediaUris.mapIndexed { index, uriValue ->
                    val uri = Uri.parse(uriValue)
                    val mimeType = applicationContext.contentResolver.getType(uri).orEmpty()
                    val extension = mimeType
                        .takeIf { it.startsWith("video/", ignoreCase = true) }
                        ?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
                        ?.lowercase()
                        ?.takeIf { it in setOf("mp4", "mov", "m4v", "webm", "3gp", "avi", "mkv", "qt") }
                        ?: "bin"
                    val staged = File(jobDirectory, "media_$index.$extension")
                    val marker = File(jobDirectory, ".media_${index}_staged")
                    if (!marker.isFile || !staged.isFile || staged.length() <= 0L) {
                        staged.delete()
                        stageRenderSource(uri, staged)
                        marker.writeText("complete")
                    }
                    staged
                }
            } else {
                sourceFilesFromInput
            }

            if (sourceFiles.isEmpty() || sourceFiles.any { !it.isFile || it.length() <= 0L }) {
                return permanentFailure(jobDirectory, "Selected media file is missing")
            }

            // Enforce the 5 MiB cap for every selected asset (images and videos)
            // immediately before normalization/upload. Story duration is video-only.
            sourceFiles.forEach { file ->
                MediaUploadLimits.requireFileWithinLimit(file)
                if ((assetType == "V" || MultipartUtils.isVideo(file)) && uploadType == "status") {
                    MediaUploadLimits.requireStoryDuration(readDurationMs(file))
                }
            }

            setProgress(workDataOf(KEY_PROGRESS to 15, KEY_STAGE to "preparing"))
            val normalizedFiles = sourceFiles.mapIndexed { index, file ->
                // Media3 Transformer already emits the worker's MP4/H.264/AAC render.
                // Do not send that output through a second converter/transcode pass.
                val normalized = if (renderSourcePath != null) {
                    file
                } else {
                    BackendMediaConverter.normalize(
                        applicationContext,
                        file,
                        isVideo = assetType == "V" || MultipartUtils.isVideo(file)
                    )
                }
                // The actual multipart payload must also satisfy the cap after conversion.
                MediaUploadLimits.requireFileWithinLimit(normalized)
                if ((assetType == "V" || MultipartUtils.isVideo(normalized)) && uploadType == "status") {
                    MediaUploadLimits.requireStoryDuration(readDurationMs(normalized))
                }
                val percent = 5 + ((index + 1) * 10 / sourceFiles.size)
                setProgress(workDataOf(KEY_PROGRESS to percent, KEY_STAGE to "preparing"))
                normalized
            }

            val suppliedThumbnail = thumbnailPath?.let(::File)
                ?.takeIf { it.isFile && it.length() > 0L }
            val thumbnail = suppliedThumbnail ?: if (uploadType != "status") {
                if (assetType == "V" || MultipartUtils.isVideo(normalizedFiles.first())) {
                    MediaUtils.extractVideoThumbnail(applicationContext, normalizedFiles.first())
                } else {
                    ImageThumbnailUtils.createImageThumbnail(applicationContext, normalizedFiles.first())
                }
            } else null

            val resolvedAssetType = if (assetType == "V") "V" else MultipartUtils.resolveAssetType(normalizedFiles)
            val repository = ApiRepository()
            // Multipart progress callbacks can fire for every OkHttp buffer write.
            // Persist only when the visible percentage changes to avoid flooding WorkManager's DB.
            val lastReportedProgress = AtomicInteger(-1)
            val progressCallback: (Long, Long) -> Unit = { written, total ->
                val uploadPercent = (
                    written.coerceIn(0L, total.coerceAtLeast(1L)) * 100L /
                        total.coerceAtLeast(1L)
                    ).toInt()
                val overall = 15 + uploadPercent * 83 / 100
                if (lastReportedProgress.getAndSet(overall) != overall) {
                    setProgressAsync(workDataOf(KEY_PROGRESS to overall, KEY_STAGE to "uploading"))
                }
            }

            setProgress(workDataOf(KEY_PROGRESS to 15, KEY_STAGE to "uploading"))
            // No Idempotency-Key header: the backend does not support it yet, and the
            // request must match the direct Profile upload exactly.
            val idempotencyKey: String? = null
            android.util.Log.i(
                TAG,
                "Publishing upload_type=$uploadType assetType=$resolvedAssetType endpoint=" +
                    when (uploadType) { "status" -> "add-story"; "reel" -> "post-reels"; else -> "add-post" }
            )
            val successful = when (uploadType) {
                "status" -> {
                    val response = repository.addStoryApiMultiPart(
                        token, resolvedAssetType, caption, normalizedFiles, progressCallback,
                        idempotencyKey = idempotencyKey
                    )
                    response.status == 1 && response.code == 200
                }
                "reel" -> {
                    val cover = thumbnail ?: normalizedFiles.first()
                    val response = repository.addReelApiMultiPart(
                        token, resolvedAssetType, caption, cover, normalizedFiles, progressCallback,
                        idempotencyKey = idempotencyKey
                    )
                    response.status == 1 && response.code == 200
                }
                "post" -> {
                    val cover = thumbnail ?: normalizedFiles.first()
                    val response = repository.addPostApiMultiPart(
                        token, resolvedAssetType, caption, postHeight, cover, normalizedFiles, progressCallback,
                        idempotencyKey = idempotencyKey
                    )
                    response.status == 1 && response.code == 200
                }
                // normalizeUploadType() only returns the three values above.
                else -> return permanentFailure(jobDirectory, "Unknown upload type")
            }

            if (!successful) {
                // A completed HTTP request with an application-level rejection is not
                // a transport failure. Retrying it can create duplicate publish attempts.
                return permanentFailure(jobDirectory, "The server rejected this media")
            }

            setProgress(workDataOf(KEY_PROGRESS to 100, KEY_STAGE to "completed"))
            thumbnail?.takeIf { it.parentFile != jobDirectory }?.delete()
            jobDirectory.deleteRecursively()
            Result.success(
    workDataOf(
        KEY_PROGRESS to 100,
        KEY_STAGE to "completed",
        KEY_UPLOAD_TYPE to uploadType
    )
)
        } catch (cancelled: CancellationException) {
            // Retrofit's suspend adapter cancels the underlying OkHttp call when
            // WorkManager stops this worker. Keep staged files for a scheduler retry.
            throw cancelled
        } catch (error: IllegalArgumentException) {
            permanentFailure(jobDirectory, error.localizedMessage ?: "Media validation failed")
        } catch (error: HttpException) {
            // Retry only transient HTTP statuses. Authentication, validation and other
            // client errors will not become successful by repeating the same multipart.
            if (error.code() in RETRYABLE_HTTP_CODES && runAttemptCount < MAX_RETRY_COUNT) {
                setProgress(workDataOf(KEY_PROGRESS to 1, KEY_STAGE to "retrying"))
                Result.retry()
            } else {
                val message = when (error.code()) {
                    401, 403 -> "Your session has expired. Please sign in again."
                    413 -> "The selected media is too large."
                    else -> "Media upload failed (HTTP ${error.code()})"
                }
                permanentFailure(jobDirectory, message)
            }
        } catch (error: IOException) {
            if (runAttemptCount < MAX_RETRY_COUNT) {
                setProgress(workDataOf(KEY_PROGRESS to 1, KEY_STAGE to "retrying"))
                Result.retry()
            } else {
                permanentFailure(jobDirectory, error.localizedMessage ?: "Network upload failed")
            }
        } catch (error: Exception) {
            // Unknown failures keep the staged media and use the normal retry budget before
            // giving up, instead of deleting the user's media on the first surprise (HH-006).
            android.util.Log.e(TAG, "Unexpected media upload failure", error)
            if (runAttemptCount < MAX_RETRY_COUNT) {
                setProgress(workDataOf(KEY_PROGRESS to 1, KEY_STAGE to "retrying"))
                Result.retry()
            } else {
                permanentFailure(jobDirectory, error.localizedMessage ?: "Media upload failed")
            }
        }
    }

    /**
     * Ends this job without failing the jobs queued behind it. All Home uploads share one
     * APPEND chain, and WorkManager fails every dependent of a FAILED request without running it,
     * so a business failure is reported as SUCCEEDED with [KEY_FAILED] = true (HH-005).
     */
    private fun permanentFailure(jobDirectory: File, message: String): Result {
        jobDirectory.deleteRecursively()
        return Result.success(
            workDataOf(
                KEY_FAILED to true,
                KEY_ERROR to message,
                KEY_UPLOAD_TYPE to inputData.getString(KEY_UPLOAD_TYPE)
            )
        )
    }

    private fun createForegroundInfo(): ForegroundInfo {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Media uploads",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_push_notification_bell)
            .setContentTitle("HiHello")
            .setContentText("Your media is processing and uploading")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, 0, true)
            .build()
        return ForegroundInfo(
            UPLOAD_NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
    }

    private suspend fun stageRenderSource(sourceUri: Uri, destination: File) {
        withContext(Dispatchers.IO) {
            destination.parentFile?.mkdirs()
            val temporary = File(destination.parentFile, "${destination.name}.partial")
            temporary.delete()
            if (sourceUri.scheme == "file") {
                val source = File(sourceUri.path.orEmpty())
                require(source.isFile && source.length() > 0L) { "Selected video is missing" }
                source.copyTo(temporary, overwrite = true)
            } else {
                val input = applicationContext.contentResolver.openInputStream(sourceUri)
                    ?: error("Unable to read selected video")
                input.use { stream ->
                    temporary.outputStream().use { output -> stream.copyTo(output) }
                }
            }
            require(temporary.isFile && temporary.length() > 0L) { "Selected video is empty" }
            if (!temporary.renameTo(destination)) {
                temporary.copyTo(destination, overwrite = true)
                temporary.delete()
            }
        }
    }

    private suspend fun renderEditedVideo(
        output: File,
        jobDirectory: File,
        source: File
    ): File {
        val audioUrl = inputData.getString(KEY_RENDER_AUDIO_URL).orEmpty()
        val replacementAudio = if (audioUrl.isBlank()) null else {
            downloadReplacementAudio(audioUrl, File(jobDirectory, "replacement_music.mp3"))
        }
        val trimStartMs = inputData.getLong(KEY_RENDER_TRIM_START_MS, 0L).coerceAtLeast(0L)
        val sourceDurationMs = readDurationMs(source)
        require(sourceDurationMs > trimStartMs) { "Selected trim range is outside the video" }
        val requestedTrimEndMs = inputData.getLong(KEY_RENDER_TRIM_END_MS, -1L)
        val trimEndMs = requestedTrimEndMs.takeIf { it > trimStartMs }
            ?.coerceAtMost(sourceDurationMs) ?: sourceDurationMs

        val overlayPath = inputData.getString(KEY_RENDER_OVERLAY_PATH)
        val overlay = overlayPath?.let { path ->
            BitmapFactory.decodeFile(path)
                ?: throw IllegalArgumentException("Unable to restore text and sticker overlays")
        }

        val requestedWidth = inputData.getInt(KEY_RENDER_OUTPUT_WIDTH, 1080)
        val requestedHeight = inputData.getInt(KEY_RENDER_OUTPUT_HEIGHT, 1920)
        val hasVisualEdits = overlay != null ||
            inputData.getFloatArray(KEY_RENDER_COLOR_MATRIX) != null ||
            kotlin.math.abs(inputData.getFloat(KEY_RENDER_SCALE_X, 1f) - 1f) > 0.01f ||
            kotlin.math.abs(inputData.getFloat(KEY_RENDER_SCALE_Y, 1f) - 1f) > 0.01f ||
            kotlin.math.abs(inputData.getFloat(KEY_RENDER_ROTATION, 0f)) > 0.5f ||
            kotlin.math.abs(inputData.getFloat(KEY_RENDER_TRANSLATION_X, 0f)) > 1f ||
            kotlin.math.abs(inputData.getFloat(KEY_RENDER_TRANSLATION_Y, 0f)) > 1f
        val (outputWidth, outputHeight) = if (hasVisualEdits) {
            requestedWidth to requestedHeight
        } else {
            sourceAspectOutputSize(source, requestedWidth)
        }

        return BackgroundVideoRenderer.renderInBackground(
            context = applicationContext,
            source = Uri.fromFile(source),
            output = output,
            overlay = overlay,
            outputWidth = outputWidth,
            outputHeight = outputHeight,
            scaleX = inputData.getFloat(KEY_RENDER_SCALE_X, 1f),
            scaleY = inputData.getFloat(KEY_RENDER_SCALE_Y, 1f),
            rotationDegrees = inputData.getFloat(KEY_RENDER_ROTATION, 0f),
            translationX = inputData.getFloat(KEY_RENDER_TRANSLATION_X, 0f),
            translationY = inputData.getFloat(KEY_RENDER_TRANSLATION_Y, 0f),
            sourceViewWidth = inputData.getInt(KEY_RENDER_VIEW_WIDTH, 0),
            sourceViewHeight = inputData.getInt(KEY_RENDER_VIEW_HEIGHT, 0),
            colorMatrix = inputData.getFloatArray(KEY_RENDER_COLOR_MATRIX),
            trimStartMs = trimStartMs,
            trimEndMs = trimEndMs,
            replacementAudio = replacementAudio,
            onProgress = { percent ->
                setProgressAsync(
                    workDataOf(
                        KEY_PROGRESS to (2 + percent * 13 / 100),
                        KEY_STAGE to "processing"
                    )
                )
            }
        )
    }

    private suspend fun downloadReplacementAudio(url: String, destination: File): File =
        suspendCancellableCoroutine { continuation ->
            // Shared connection pool; bounded download (HH-040).
            val call = com.app.hihlo.network_call.RetrofitBuilder.baseClient
                .newCall(Request.Builder().url(url).build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: java.io.IOException) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        if (!it.isSuccessful) {
                            if (continuation.isActive) {
                                continuation.resumeWithException(
                                    IllegalStateException("Unable to download selected music (HTTP ${it.code})")
                                )
                            }
                            return
                        }
                        try {
                            val body = it.body ?: error("Selected music response is empty")
                            if (body.contentLength() > MAX_MUSIC_BYTES) error("Selected music file is too large")
                            destination.outputStream().use { output ->
                                body.byteStream().use { input ->
                                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                    var total = 0L
                                    while (true) {
                                        val read = input.read(buffer)
                                        if (read < 0) break
                                        total += read
                                        if (total > MAX_MUSIC_BYTES) error("Selected music file is too large")
                                        output.write(buffer, 0, read)
                                    }
                                }
                            }
                            if (destination.length() <= 0L) error("Selected music file is empty")
                            if (continuation.isActive) continuation.resume(destination)
                        } catch (error: Exception) {
                            destination.delete()
                            if (continuation.isActive) continuation.resumeWithException(error)
                        }
                    }
                }
            })
        }


    private fun sourceAspectOutputSize(source: File, outputWidth: Int): Pair<Int, Int> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(source.absolutePath)
            var width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) {
                val swap = width
                width = height
                height = swap
            }
            if (width <= 0 || height <= 0) {
                inputData.getInt(KEY_RENDER_OUTPUT_WIDTH, outputWidth) to
                    inputData.getInt(KEY_RENDER_OUTPUT_HEIGHT, 1920)
            } else {
                val evenHeight = ((outputWidth.toFloat() * height / width).toInt() / 2) * 2
                outputWidth.coerceAtLeast(2) to evenHeight.coerceAtLeast(2)
            }
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun readDurationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    companion object {
        private const val TAG = "MediaUploadWorker"
        private const val MAX_MUSIC_BYTES = 20L * 1024L * 1024L
        const val NO_USER_ID = -1
        const val KEY_USER_ID = "user_id"
        const val KEY_CAPTION_PATH = "caption_path"
        const val KEY_FAILED = "failed"
        private const val CHANNEL_ID = "hihlo_media_uploads"
        private const val UPLOAD_NOTIFICATION_ID = 7402
        private const val MAX_RETRY_COUNT = 3
        private val RETRYABLE_HTTP_CODES = setOf(408, 425, 429, 500, 502, 503, 504)
        const val KEY_JOB_DIRECTORY = "job_directory"
        const val KEY_MEDIA_PATHS = "media_paths"
        const val KEY_MEDIA_URIS = "media_uris"
        const val KEY_UPLOAD_TYPE = "upload_type"
        const val KEY_ASSET_TYPE = "asset_type"
        const val KEY_CAPTION = "caption"
        const val KEY_POST_HEIGHT = "post_height"
        const val KEY_THUMBNAIL_PATH = "thumbnail_path"
        const val KEY_RENDER_SOURCE_PATH = "render_source_path"
        const val KEY_RENDER_SOURCE_URI = "render_source_uri"
        const val KEY_RENDER_OUTPUT_PATH = "render_output_path"
        const val KEY_RENDER_OVERLAY_PATH = "render_overlay_path"
        const val KEY_RENDER_OUTPUT_WIDTH = "render_output_width"
        const val KEY_RENDER_OUTPUT_HEIGHT = "render_output_height"
        const val KEY_RENDER_SCALE_X = "render_scale_x"
        const val KEY_RENDER_SCALE_Y = "render_scale_y"
        const val KEY_RENDER_ROTATION = "render_rotation"
        const val KEY_RENDER_TRANSLATION_X = "render_translation_x"
        const val KEY_RENDER_TRANSLATION_Y = "render_translation_y"
        const val KEY_RENDER_VIEW_WIDTH = "render_view_width"
        const val KEY_RENDER_VIEW_HEIGHT = "render_view_height"
        const val KEY_RENDER_COLOR_MATRIX = "render_color_matrix"
        const val KEY_RENDER_TRIM_START_MS = "render_trim_start_ms"
        const val KEY_RENDER_TRIM_END_MS = "render_trim_end_ms"
        const val KEY_RENDER_AUDIO_URL = "render_audio_url"
        const val KEY_PROGRESS = "progress"
        const val KEY_STAGE = "stage"
        const val KEY_ERROR = "error"
        const val TAG_HOME_MEDIA_UPLOAD = "home_media_upload"
    }
}
