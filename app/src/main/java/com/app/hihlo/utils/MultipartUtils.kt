package com.app.hihlo.utils

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.ForwardingSink
import okio.buffer
import java.io.File

/**
 * Media type helpers shared by S3 uploads and API multipart uploads.
 * API MIME values are restricted to the backend's currently accepted allowlist.
 */
object MultipartUtils {

    private val videoExtensions = setOf(
        "3g2", "3gp", "3gpp", "amv", "asf", "avi", "drc", "flv", "m2ts",
        "m2v", "m4v", "mkv", "mng", "mov", "mp2", "mp4", "mpe", "mpeg",
        "mpg", "mpv", "mts", "mxf", "nsv", "ogg", "ogv", "qt", "rm",
        "rmvb", "roq", "svi", "ts", "vob", "webm", "wmv", "yuv"
    )

    private val imageExtensions = setOf(
        "avif", "bmp", "dib", "gif", "heic", "heif", "ico", "jfif", "jif",
        "jp2", "jpe", "jpeg", "jpg", "jxl", "png", "psd", "raw", "svg",
        "tif", "tiff", "webp"
    )

    private val backendMimeByExtension = mapOf(
        // Backend-supported image MIME types
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "jpe" to "image/jpeg",
        "jfif" to "image/jpeg",
        "jif" to "image/jpeg",
        "png" to "image/png",
        "webp" to "image/webp",
        "gif" to "image/gif",

        // Backend-supported video MIME types
        "mp4" to "video/mp4",
        "mov" to "video/quicktime",
        "qt" to "video/quicktime",
        "m4v" to "video/x-m4v",
        "webm" to "video/webm"
    )

    private val allowedBackendMimeTypes = setOf(
        "image/jpeg",
        "image/png",
        "image/webp",
        "image/gif",
        "video/mp4",
        "video/quicktime",
        "video/webm",
        "video/x-m4v",
        "application/octet-stream"
    )

    fun text(value: String): RequestBody =
        value.toRequestBody("text/plain".toMediaTypeOrNull())

    fun isVideo(file: File): Boolean {
        val extension = file.extension.lowercase()
        if (extension in videoExtensions) return true
        if (extension in imageExtensions) return false
        return file.typeFromExtension().startsWith("video/", ignoreCase = true)
    }

    fun resolveAssetType(files: List<File>): String {
        val hasVideo = files.any(::isVideo)
        val hasImage = files.any { !isVideo(it) }
        return when {
            hasVideo && hasImage -> "H"
            hasVideo -> "V"
            else -> "I"
        }
    }

    /**
     * Return only MIME types accepted by the current backend.
     * Other media extensions use application/octet-stream, which is accepted
     * by the backend allowlist.
     */
    fun getMimeType(file: File): String {
        val extension = file.extension.lowercase()
        val mimeType = backendMimeByExtension[extension]
            ?: "application/octet-stream"
        return mimeType.takeIf { it in allowedBackendMimeTypes }
            ?: "application/octet-stream"
    }

    fun mediaPart(file: File, fieldName: String = "media", onProgress: ((Long, Long) -> Unit)? = null): MultipartBody.Part {
        require(file.exists() && file.isFile && file.length() > 0L) {
            "Selected media file is missing or empty: ${file.name}"
        }
        val mimeType = getMimeType(file)
        val baseBody = file.asRequestBody(mimeType.toMediaTypeOrNull())
        val body = if (onProgress == null) baseBody else object : RequestBody() {
            override fun contentType() = baseBody.contentType()
            override fun contentLength() = baseBody.contentLength()
            override fun writeTo(sink: BufferedSink) {
                var written = 0L
                val forwarding = object : ForwardingSink(sink) {
                    override fun write(source: okio.Buffer, byteCount: Long) {
                        super.write(source, byteCount)
                        written += byteCount
                        onProgress(written, contentLength().coerceAtLeast(1L))
                    }
                }
                val bufferedSink = forwarding.buffer()
                baseBody.writeTo(bufferedSink)
                bufferedSink.flush()
            }
        }
        return MultipartBody.Part.createFormData(fieldName, file.name, body)
    }

    private fun File.typeFromExtension(): String {
        return when (extension.lowercase()) {
            in videoExtensions -> "video/*"
            in imageExtensions -> "image/*"
            else -> "application/octet-stream"
        }
    }
}
