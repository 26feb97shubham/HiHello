package com.app.hihlo.upload

import java.io.File

/**
 * Shared client-side media rules. There is no client-side file-size cap on
 * photos or videos; the 30-second cap applies only to Story video duration.
 */
object MediaUploadLimits {
    const val STORY_MAX_DURATION_MS = 30_000L

    const val STORY_DURATION_ERROR = "Story videos can be up to 30 seconds"

    fun requireNonEmptyFile(file: File) {
        require(file.isFile && file.length() > 0L) { "Selected media file is missing" }
    }

    fun requireStoryDuration(durationMs: Long) {
        require(durationMs in 1L..STORY_MAX_DURATION_MS) { STORY_DURATION_ERROR }
    }
}
