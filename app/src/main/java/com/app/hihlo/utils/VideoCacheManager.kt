package com.app.hihlo.utils

import android.content.Context
import android.os.StatFs
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * The ONE shared video disk cache (Home feed, Reels, Stories).
 *
 * - [SimpleCache] locks its folder: a second instance on the same folder throws, so every
 *   caller must go through [getCache] (synchronized, created once per process).
 * - LRU eviction, bounded by [MAX_CACHE_SIZE] and by 10 % of free space on small phones.
 * - Data is written in 1 MiB fragments as Media3 reads it, so a reel is cached chunk by chunk
 *   while it plays (no full-file download, no in-memory copy of the video).
 * - Cache keys are the full URL (Media3 default). Signed / expiring URLs therefore get their
 *   own entries and are never served under another signature; public CDN URLs are stable,
 *   so revisiting a reel reads it from disk.
 */
@UnstableApi
object VideoCacheManager {

    private const val TAG = "VideoCacheManager"
    private const val MAX_CACHE_SIZE = 200L * 1024 * 1024 // Shared bounded video cache
    private const val MIN_CACHE_SIZE = 50L * 1024 * 1024
    private const val CACHE_FRAGMENT_SIZE = 1L * 1024 * 1024 // Keep cache writes in <=1 MiB fragments

    // Media3 defaults are 8 s; reels are short, so fail over (retry / error UI) a bit sooner
    // on a dead connection, but keep enough room for slow 3G first bytes.
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 10_000

    private var simpleCache: SimpleCache? = null

    @Synchronized
    fun getCache(context: Context): SimpleCache {
        simpleCache?.let { return it }
        val app = context.applicationContext
        val cacheDir = File(app.cacheDir, "video_cache")
        val evictor = LeastRecentlyUsedCacheEvictor(cacheSizeFor(app.cacheDir))
        val databaseProvider = StandaloneDatabaseProvider(app)
        return SimpleCache(cacheDir, evictor, databaseProvider).also { simpleCache = it }
    }

    /** 200 MB, but never more than 10 % of the free space (min 50 MB). */
    private fun cacheSizeFor(dir: File): Long = try {
        val free = StatFs(dir.path).availableBytes
        (free / 10).coerceIn(MIN_CACHE_SIZE, MAX_CACHE_SIZE)
    } catch (e: Exception) {
        Log.w(TAG, "StatFs failed, using default cache size", e)
        MAX_CACHE_SIZE
    }

    /**
     * Network stack for video: Media3's DefaultHttpDataSource. It sends `Range: bytes=x-y`
     * when Media3 asks for part of a file (seeks, moov atom at the end, resumed loads),
     * accepts both 206 and 200 (on a 200 it skips to the wanted offset itself, so origins
     * without Range support still play, only less efficiently), and follows https redirects.
     */
    private fun httpDataSourceFactory(): DefaultHttpDataSource.Factory =
        DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(CONNECT_TIMEOUT_MS)
            .setReadTimeoutMs(READ_TIMEOUT_MS)
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent("HiHello-Android")

    fun buildCacheDataSource(context: Context): CacheDataSource.Factory {
        val app = context.applicationContext
        val cache = getCache(app)
        // DefaultDataSource keeps file:// and content:// working (local previews).
        val upstreamFactory = DefaultDataSource.Factory(app, httpDataSourceFactory())
        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setCacheWriteDataSinkFactory(
                CacheDataSink.Factory()
                    .setCache(cache)
                    .setFragmentSize(CACHE_FRAGMENT_SIZE)
            )
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .setEventListener(ReelPlaybackMetrics.cacheEventListener)
    }
}
