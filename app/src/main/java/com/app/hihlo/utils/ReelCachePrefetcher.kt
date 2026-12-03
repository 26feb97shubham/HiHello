package com.app.hihlo.utils

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import java.util.concurrent.Executors

/**
 * Warms the shared video disk cache (VideoCacheManager) for reels just beyond the
 * player pool window, WITHOUT creating an ExoPlayer or a video decoder.
 *
 * Reels used to call FeedPlayer.prebufferPage, which prepared the Home feed's ExoPlayers
 * to download the start of upcoming reels. That kept up to 2 extra decoders alive next to
 * the 3 Reels players (HH-021) and competed with the reel on screen. Here only the first
 * [PREFETCH_BYTES] of each progressive (MP4) file are written to the cache on one
 * background thread, one file at a time. HLS (.m3u8) is skipped: the pool's
 * next / previous players already preload it.
 */
@OptIn(UnstableApi::class)
object ReelCachePrefetcher {

    private const val TAG = "ReelCachePrefetcher"
    private const val PREFETCH_BYTES = 1L * 1024 * 1024 // about the first 2-4 s of a 2.5 Mbps reel

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "reel-prefetch").apply {
            priority = Thread.MIN_PRIORITY
            isDaemon = true
        }
    }

    @Volatile
    private var generation = 0

    @Volatile
    private var running: CacheWriter? = null

    private var dataSourceFactory: CacheDataSource.Factory? = null

    /**
     * Replace any pending prefetch with [urls] (in priority order). Safe to call on every swipe.
     */
    fun prefetch(context: Context, urls: List<String>) {
        val targets = urls.asSequence()
            .map { it.trim() }
            .filter { it.startsWith("http://", true) || it.startsWith("https://", true) }
            .filterNot { VideoStreamingSourceFactory.isHls(it) }
            .distinct()
            .toList()
        val myGeneration = ++generation
        running?.cancel()
        if (targets.isEmpty()) return

        val app = context.applicationContext
        executor.execute {
            val factory = synchronized(this) {
                dataSourceFactory ?: VideoCacheManager.buildCacheDataSource(app).also {
                    dataSourceFactory = it
                }
            }
            for (url in targets) {
                if (myGeneration != generation) return@execute
                val writer = CacheWriter(
                    factory.createDataSource(),
                    DataSpec.Builder()
                        .setUri(Uri.parse(url))
                        .setPosition(0)
                        .setLength(PREFETCH_BYTES)
                        .build(),
                    /* temporaryBuffer= */ null,
                    /* progressListener= */ null
                )
                running = writer
                try {
                    writer.cache()
                } catch (e: Exception) {
                    // Cancelled by a newer swipe, offline, or a file shorter than PREFETCH_BYTES.
                    if (myGeneration == generation) Log.d(TAG, "prefetch stopped: ${e.message}")
                } finally {
                    if (running === writer) running = null
                }
            }
        }
    }

    /** Stop any prefetch (screen left). */
    fun cancel() {
        generation++
        running?.cancel()
    }
}
