package com.app.hihlo.utils

import android.webkit.MimeTypeMap
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.URLConnection

/**
 * Media type helpers shared by S3 uploads and API multipart uploads.
 *
 * Do not assume that every image is JPEG or every video is MP4. Keep the
 * source extension and send a MIME type matching that extension whenever
 * Android knows it.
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

    private val mimeOverrides = mapOf(
        "heic" to "image/heic",
        "heif" to "image/heif",
        "avif" to "image/avif",
        "jxl" to "image/jxl",
        "m4v" to "video/x-m4v",
        "3g2" to "video/3gpp2",
        "3gp" to "video/3gpp",
        "3gpp" to "video/3gpp",
        "mkv" to "video/x-matroska",
        "avi" to "video/x-msvideo",
        "wmv" to "video/x-ms-wmv",
        "flv" to "video/x-flv",
        "ts" to "video/mp2t",
        "mts" to "video/mp2t",
        "m2ts" to "video/mp2t",
        "ogv" to "video/ogg",
        "webm" to "video/webm"
    )

    fun text(value: String): RequestBody =
        value.toRequestBody("text/plain".toMediaTypeOrNull())

    fun isVideo(file: File): Boolean {
        val extension = file.extension.lowercase()
        if (extension in videoExtensions) return true
        if (extension in imageExtensions) return false
        return getMimeType(file).startsWith("video/", ignoreCase = true)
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

    /** Returns the best known MIME type without incorrectly labelling unknown files as JPEG. */
    fun getMimeType(file: File): String {
        val extension = file.extension.lowercase()
        mimeOverrides[extension]?.let { return it }

        val fromAndroid = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(extension)
        if (!fromAndroid.isNullOrBlank()) return fromAndroid

        val fromName = URLConnection.guessContentTypeFromName(file.name)
        if (!fromName.isNullOrBlank()) return fromName

        return when {
            extension in videoExtensions -> "video/*"
            extension in imageExtensions -> "image/*"
            else -> "application/octet-stream"
        }
    }

    fun mediaPart(file: File, fieldName: String = "media"): MultipartBody.Part {
        require(file.exists() && file.isFile && file.length() > 0L) {
            "Selected media file is missing or empty: ${file.name}"
        }
        val mimeType = getMimeType(file)
        val body = file.asRequestBody(mimeType.toMediaTypeOrNull())
        return MultipartBody.Part.createFormData(fieldName, file.name, body)
    }
}
