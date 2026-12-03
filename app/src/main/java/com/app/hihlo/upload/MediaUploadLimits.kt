package com.app.hihlo.upload

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/**
 * Shared client-side media limits. The 5 MiB cap applies to every selected
 * image/video asset; the 30-second cap applies only to Story video duration.
 */
object MediaUploadLimits {
    const val MAX_MEDIA_BYTES = 5L * 1024L * 1024L
    const val STORY_MAX_DURATION_MS = 30_000L

    const val MEDIA_SIZE_ERROR = "Each photo or video must be 5 MB or smaller"
    const val STORY_DURATION_ERROR = "Story videos can be up to 30 seconds"

    fun requireFileWithinLimit(file: File) {
        require(file.isFile && file.length() > 0L) { "Selected media file is missing" }
        require(file.length() <= MAX_MEDIA_BYTES) { MEDIA_SIZE_ERROR }
    }

    fun requireUriWithinLimit(context: Context, uri: Uri) {
        val size = if (uri.scheme == "file") {
            File(uri.path.orEmpty()).length()
        } else {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val column = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (column >= 0 && !cursor.isNull(column)) cursor.getLong(column) else -1L
                } else -1L
            } ?: -1L
        }
        require(size > 0L) { "Unable to determine selected media size" }
        require(size <= MAX_MEDIA_BYTES) { MEDIA_SIZE_ERROR }
    }

    fun requireStoryDuration(durationMs: Long) {
        require(durationMs in 1L..STORY_MAX_DURATION_MS) { STORY_DURATION_ERROR }
    }
}
