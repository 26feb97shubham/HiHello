package com.app.hihlo.upload

import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

/** Boundary checks for the 5 MB media limit and the 30 s story limit. */
class MediaUploadLimitsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun fileOfSize(bytes: Long): File = tmp.newFile().also { f ->
        RandomAccessFile(f, "rw").use { it.setLength(bytes) }
    }

    @Test
    fun acceptsFileAtTheLimit() {
        MediaUploadLimits.requireFileWithinLimit(fileOfSize(MediaUploadLimits.MAX_MEDIA_BYTES))
    }

    @Test
    fun rejectsFileOneByteOverTheLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            MediaUploadLimits.requireFileWithinLimit(fileOfSize(MediaUploadLimits.MAX_MEDIA_BYTES + 1))
        }
    }

    @Test
    fun rejectsEmptyOrMissingFile() {
        assertThrows(IllegalArgumentException::class.java) {
            MediaUploadLimits.requireFileWithinLimit(fileOfSize(0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MediaUploadLimits.requireFileWithinLimit(File(tmp.root, "missing.mp4"))
        }
    }

    @Test
    fun storyDurationBoundaries() {
        MediaUploadLimits.requireStoryDuration(1)
        MediaUploadLimits.requireStoryDuration(MediaUploadLimits.STORY_MAX_DURATION_MS)
        assertThrows(IllegalArgumentException::class.java) {
            MediaUploadLimits.requireStoryDuration(MediaUploadLimits.STORY_MAX_DURATION_MS + 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MediaUploadLimits.requireStoryDuration(0)
        }
    }
}
