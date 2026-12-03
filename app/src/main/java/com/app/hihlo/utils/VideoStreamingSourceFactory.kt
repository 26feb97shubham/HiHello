package com.app.hihlo.utils

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource

/**
 * Shared streaming source selector for Home posts, Reels and Stories.
 * HLS is downloaded as media segments; MP4 is read progressively and uses
 * HTTP byte ranges when the S3/CDN origin supports Range requests.
 * CacheDataSource caches only the data requested by Media3.
 */
@OptIn(UnstableApi::class)
object VideoStreamingSourceFactory {

    fun isHls(url: String): Boolean =
        url.substringBefore('?').substringBefore('#')
            .endsWith(".m3u8", ignoreCase = true)

    /**
     * @param mediaId optional identity stored on the MediaItem (Reels pass the reel key so a
     *   player's content can be verified). Default null keeps Media3's default (the URI),
     *   so Home and Story callers are unchanged. Cache keys stay the URL either way.
     */
    fun create(
        url: String,
        dataSourceFactory: CacheDataSource.Factory,
        mediaId: String? = null
    ): MediaSource {
        val normalizedUrl = url.trim()
        require(normalizedUrl.isNotEmpty()) { "Video URL cannot be empty" }

        val hls = isHls(normalizedUrl)
        val path = normalizedUrl.substringBefore('?').substringBefore('#')
        val item = MediaItem.Builder()
            .setUri(Uri.parse(normalizedUrl))
            .apply {
                if (mediaId != null) setMediaId(mediaId)
                if (hls) setMimeType(MimeTypes.APPLICATION_M3U8)
                else if (path.endsWith(".mp4", ignoreCase = true)) {
                    setMimeType(MimeTypes.VIDEO_MP4)
                }
            }
            .build()

        return if (hls) {
            HlsMediaSource.Factory(dataSourceFactory)
                .setAllowChunklessPreparation(true)
                .createMediaSource(item)
        } else {
            ProgressiveMediaSource.Factory(dataSourceFactory)
                .createMediaSource(item)
        }
    }
}
