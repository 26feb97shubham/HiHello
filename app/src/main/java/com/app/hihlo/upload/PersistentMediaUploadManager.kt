package com.app.hihlo.upload

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.app.hihlo.preferences.LOGIN_DATA
import com.app.hihlo.preferences.Preferences
import com.app.hihlo.ui.signUpToHome.LoginResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Stages selected media, editor bitmaps and covers in durable app-private storage before
 * scheduling a serialized WorkManager job. Workers consume only app-owned staged files, so
 * upload recovery does not depend on temporary picker URI grants.
 */
object PersistentMediaUploadManager {

    suspend fun enqueue(
        context: Context,
        uploadType: String,
        assetType: String,
        caption: String,
        mediaFiles: List<File>,
        thumbnailFile: File?,
        postHeightSize: Int
    ): UUID = withContext(Dispatchers.IO) {
        require(mediaFiles.isNotEmpty()) { "No media selected for upload" }
        mediaFiles.forEach(MediaUploadLimits::requireFileWithinLimit)
        val appContext = context.applicationContext
        val jobId = UUID.randomUUID()
        val jobDirectory = createJobDirectory(appContext, jobId)
        try {
            // Keep each file's original name (one sub-folder per item avoids clashes), so the
            // multipart request matches the direct Profile upload exactly.
            val stagedMedia = mediaFiles.mapIndexed { index, source ->
                require(source.isFile && source.length() > 0L) { "Selected media file is missing" }
                stageKeepingName(source, File(jobDirectory, "media_$index"))
            }
            val stagedThumbnail = thumbnailFile?.takeIf { it.isFile && it.length() > 0L }?.let { source ->
                stageKeepingName(source, File(jobDirectory, "thumbnail"))
            }
            val input = baseInput(appContext, jobDirectory, uploadType, assetType, caption, postHeightSize)
                .putStringArray(PersistentMediaUploadWorker.KEY_MEDIA_PATHS, stagedMedia.map { it.absolutePath }.toTypedArray())
                .putString(PersistentMediaUploadWorker.KEY_THUMBNAIL_PATH, stagedThumbnail?.absolutePath)
                .build()
            enqueueWork(appContext, jobId, input)
        } catch (error: Exception) {
            jobDirectory.deleteRecursively()
            throw error
        }
    }

    /**
     * Stages a compatible unedited video from its MediaStore URI before scheduling.
     * The Worker skips rendering; compatible MP4/H.264/AAC is passed through unchanged
     * by BackendMediaConverter.
     */
    suspend fun enqueueUneditedVideo(
        context: Context,
        sourceUri: Uri,
        uploadType: String,
        caption: String,
        thumbnailFile: File?,
        postHeightSize: Int
    ): UUID = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        MediaUploadLimits.requireUriWithinLimit(appContext, sourceUri)
        val jobId = UUID.randomUUID()
        val jobDirectory = createJobDirectory(appContext, jobId)
        try {
            val mime = appContext.contentResolver.getType(sourceUri)
            val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                ?.takeIf { it.matches(Regex("[A-Za-z0-9]{2,8}")) } ?: "mp4"
            // Same file name pattern as the direct Profile URI upload.
            val stagedVideo = File(
                File(jobDirectory, "media_0").apply { mkdirs() },
                "HiHlo_uri_upload_${System.currentTimeMillis()}.$extension"
            )
            copyUriToFile(appContext, sourceUri, stagedVideo)
            val stagedThumbnail = thumbnailFile?.takeIf { it.isFile && it.length() > 0L }?.let { source ->
                stageKeepingName(source, File(jobDirectory, "thumbnail"))
            }
            val input = baseInput(appContext, jobDirectory, uploadType, "V", caption, postHeightSize)
                .putStringArray(PersistentMediaUploadWorker.KEY_MEDIA_PATHS, arrayOf(stagedVideo.absolutePath))
                .putStringArray(PersistentMediaUploadWorker.KEY_MEDIA_URIS, emptyArray())
                .putString(PersistentMediaUploadWorker.KEY_THUMBNAIL_PATH, stagedThumbnail?.absolutePath)
                .build()
            enqueueWork(appContext, jobId, input)
        } catch (error: Exception) {
            jobDirectory.deleteRecursively()
            throw error
        }
    }

    /**
     * Persists the original source and editor snapshot. Media3 rendering then runs
     * inside the WorkManager worker, not inside the editor Activity/process scope.
     */
    suspend fun enqueueRenderedVideo(
        context: Context,
        sourceUri: Uri,
        uploadType: String,
        caption: String,
        overlayBitmap: Bitmap?,
        thumbnailFile: File?,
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
        customMusicUrl: String? = null,
        trimStartMs: Long = 0L,
        trimEndMs: Long = -1L
    ): UUID = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        MediaUploadLimits.requireUriWithinLimit(appContext, sourceUri)
        val jobId = UUID.randomUUID()
        val jobDirectory = createJobDirectory(appContext, jobId)
        try {
            val mime = appContext.contentResolver.getType(sourceUri)
            val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                ?.takeIf { it.matches(Regex("[A-Za-z0-9]{2,8}")) } ?: "mp4"
            val sourceFile = File(jobDirectory, "source.$extension")
            // Take ownership of the selected content immediately. A WorkManager job
            // must not depend on a temporary picker URI grant surviving process death.
            copyUriToFile(appContext, sourceUri, sourceFile)
            File(jobDirectory, ".source_staged").writeText("complete")
            val overlayFile = overlayBitmap?.takeUnless { it.isRecycled }?.let { bitmap ->
                File(jobDirectory, "editor_overlay.png").also { file ->
                    file.outputStream().use { stream ->
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                            "Unable to save video overlay"
                        }
                    }
                }
            }
            overlayBitmap?.takeUnless { it.isRecycled }?.recycle()
            val stagedThumbnail = thumbnailFile?.takeIf { it.isFile && it.length() > 0L }?.let { source ->
                stageKeepingName(source, File(jobDirectory, "thumbnail"))
            }
            val safeUploadType = normalizeUploadType(uploadType)
            val renderOutput = File(
                File(jobDirectory, "rendered").apply { mkdirs() },
                "HiHlo_${safeUploadType}_render_${System.currentTimeMillis()}.mp4"
            )

            val builder = baseInput(appContext, jobDirectory, uploadType, "V", caption, postHeightSize)
                .putString(PersistentMediaUploadWorker.KEY_THUMBNAIL_PATH, stagedThumbnail?.absolutePath)
                .putStringArray(PersistentMediaUploadWorker.KEY_MEDIA_PATHS, emptyArray())
                .putString(PersistentMediaUploadWorker.KEY_RENDER_SOURCE_PATH, sourceFile.absolutePath)
                .putString(PersistentMediaUploadWorker.KEY_RENDER_SOURCE_URI, sourceUri.toString())
                .putString(PersistentMediaUploadWorker.KEY_RENDER_OUTPUT_PATH, renderOutput.absolutePath)
                .putString(PersistentMediaUploadWorker.KEY_RENDER_OVERLAY_PATH, overlayFile?.absolutePath)
                .putInt(PersistentMediaUploadWorker.KEY_RENDER_OUTPUT_WIDTH, outputWidth)
                .putInt(PersistentMediaUploadWorker.KEY_RENDER_OUTPUT_HEIGHT, outputHeight)
                .putFloat(PersistentMediaUploadWorker.KEY_RENDER_SCALE_X, scaleX)
                .putFloat(PersistentMediaUploadWorker.KEY_RENDER_SCALE_Y, scaleY)
                .putFloat(PersistentMediaUploadWorker.KEY_RENDER_ROTATION, rotationDegrees)
                .putFloat(PersistentMediaUploadWorker.KEY_RENDER_TRANSLATION_X, translationX)
                .putFloat(PersistentMediaUploadWorker.KEY_RENDER_TRANSLATION_Y, translationY)
                .putInt(PersistentMediaUploadWorker.KEY_RENDER_VIEW_WIDTH, sourceViewWidth)
                .putInt(PersistentMediaUploadWorker.KEY_RENDER_VIEW_HEIGHT, sourceViewHeight)
                .putString(PersistentMediaUploadWorker.KEY_RENDER_AUDIO_URL, customMusicUrl)
                .putLong(PersistentMediaUploadWorker.KEY_RENDER_TRIM_START_MS, trimStartMs)
                .putLong(PersistentMediaUploadWorker.KEY_RENDER_TRIM_END_MS, trimEndMs)
            if (colorMatrix != null) builder.putFloatArray(PersistentMediaUploadWorker.KEY_RENDER_COLOR_MATRIX, colorMatrix)
            enqueueWork(appContext, jobId, builder.build())
        } catch (error: Exception) {
            overlayBitmap?.takeUnless { it.isRecycled }?.recycle()
            jobDirectory.deleteRecursively()
            throw error
        }
    }

    /** Copies [source] into [folder] under its own file name. */
    private fun stageKeepingName(source: File, folder: File): File {
        check(folder.mkdirs() || folder.isDirectory) { "Unable to prepare persistent media upload" }
        val target = File(folder, source.name.ifBlank { "media.bin" })
        source.copyTo(target, overwrite = true)
        return target
    }

    /**
     * Maps every caller value onto the three publish targets. Only an explicit "reel"
     * may reach post-reels; anything else that is not a Story is a Post (add-post).
     */
    fun normalizeUploadType(uploadType: String?): String = when (uploadType?.trim()?.lowercase()) {
        "reel" -> "reel"
        "status", "story" -> "status"
        else -> "post"
    }

    private fun copyUriToFile(context: Context, sourceUri: Uri, destination: File) {
        destination.parentFile?.mkdirs()
        val temporary = File(destination.parentFile, "${destination.name}.partial")
        temporary.delete()
        val input = context.contentResolver.openInputStream(sourceUri)
            ?: error("Unable to read selected media")
        input.use { stream ->
            temporary.outputStream().use { output -> stream.copyTo(output) }
        }
        require(temporary.isFile && temporary.length() > 0L) { "Selected media is empty" }
        if (!temporary.renameTo(destination)) {
            temporary.copyTo(destination, overwrite = true)
            temporary.delete()
        }
    }

    private fun createJobDirectory(context: Context, jobId: UUID): File {
        val directory = File(context.filesDir, "media_upload_jobs/$jobId")
        check(directory.mkdirs() || directory.isDirectory) {
            "Unable to prepare persistent media upload"
        }
        return directory
    }

    private fun baseInput(
        context: Context,
        jobDirectory: File,
        uploadType: String,
        assetType: String,
        caption: String,
        postHeightSize: Int
    ): Data.Builder {
        // The caption goes to a file: WorkManager input Data is capped at 10 KB (HH-041).
        val captionFile = File(jobDirectory, "caption.txt").apply { writeText(caption) }
        // Bind the job to the account that created it (HH-008).
        val ownerUserId = Preferences.getCustomModelPreference<LoginResponse>(
            context, LOGIN_DATA
        )?.payload?.userId ?: PersistentMediaUploadWorker.NO_USER_ID
        return Data.Builder()
            .putString(PersistentMediaUploadWorker.KEY_JOB_DIRECTORY, jobDirectory.absolutePath)
            .putString(PersistentMediaUploadWorker.KEY_UPLOAD_TYPE, normalizeUploadType(uploadType))
            .putString(PersistentMediaUploadWorker.KEY_ASSET_TYPE, assetType)
            .putString(PersistentMediaUploadWorker.KEY_CAPTION_PATH, captionFile.absolutePath)
            .putInt(PersistentMediaUploadWorker.KEY_POST_HEIGHT, postHeightSize)
            .putInt(PersistentMediaUploadWorker.KEY_USER_ID, ownerUserId)
    }

    private fun enqueueWork(context: Context, jobId: UUID, input: Data): UUID {
        val request = OneTimeWorkRequestBuilder<PersistentMediaUploadWorker>()
            .setInputData(input)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(PersistentMediaUploadWorker.TAG_HOME_MEDIA_UPLOAD)
            .addTag("$JOB_TAG_PREFIX$jobId")
            .build()

        // Serialize Home uploads so one avatar percentage always refers to one job.
        WorkManager.getInstance(context).enqueueUniqueWork(
            "home_media_upload_queue",
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request
        )
        return jobId
    }

    /** Cancels every queued or running Home upload, e.g. on logout or account switch (HH-008). */
    fun cancelAll(context: Context) {
        WorkManager.getInstance(context.applicationContext)
            .cancelAllWorkByTag(PersistentMediaUploadWorker.TAG_HOME_MEDIA_UPLOAD)
    }

    /**
     * Deletes staged job folders that no unfinished WorkManager job refers to anymore
     * (cancelled, pruned or cascade-failed jobs). Blocking: call off the main thread (HH-023).
     */
    fun sweepOrphanJobs(context: Context) {
        val appContext = context.applicationContext
        val root = File(appContext.filesDir, "media_upload_jobs")
        val folders = root.listFiles()?.filter { it.isDirectory }.orEmpty()
        if (folders.isEmpty()) return
        val liveJobIds = WorkManager.getInstance(appContext)
            .getWorkInfosByTag(PersistentMediaUploadWorker.TAG_HOME_MEDIA_UPLOAD)
            .get()
            .filterNot { it.state.isFinished }
            .flatMap { info -> info.tags }
            .filter { it.startsWith(JOB_TAG_PREFIX) }
            .map { it.removePrefix(JOB_TAG_PREFIX) }
            .toSet()
        val now = System.currentTimeMillis()
        folders
            // Skip folders touched recently: an enqueue may still be staging into them.
            .filter { it.name !in liveJobIds && now - it.lastModified() > ORPHAN_MIN_AGE_MS }
            .forEach { it.deleteRecursively() }
    }

    private const val JOB_TAG_PREFIX = "media_upload_"
    private const val ORPHAN_MIN_AGE_MS = 10L * 60L * 1000L

    fun observeHomeUploads(context: Context) =
        WorkManager.getInstance(context.applicationContext)
            .getWorkInfosByTagLiveData(PersistentMediaUploadWorker.TAG_HOME_MEDIA_UPLOAD)
}
