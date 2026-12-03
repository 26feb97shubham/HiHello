package com.app.hihlo.utils

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.UriUtil
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/**
 * Instagram-style partial prefetch: puts only the FIRST SECONDS of upcoming reels into the
 * shared disk cache (VideoCacheManager), without creating an ExoPlayer or a decoder. When the
 * user swipes there, Media3 reads those bytes from disk and starts at once.
 *
 * Who covers what:
 *  - current reel: its pool player, full buffer (highest priority);
 *  - next reel: its pool player, preloaded at once, capped at 2.5 s (ReelPlayerPool);
 *  - previous reel: its pool player plus what is already in the disk cache;
 *  - reels +2 and +3: THIS class, depending on the connection ([Budget]):
 *      Wi-Fi / unmetered: +2 and +3, ~4 s or 1.5 MiB each;
 *      mobile data:       +2 only,   ~2 s or 512 KiB;
 *      Data Saver on, low-RAM phone, or no validated network: nothing.
 *
 * HLS (`.m3u8`): the playlist is fetched through the cache, the variant the player will most
 * likely start on is chosen from the shared bandwidth estimate, and its init segment and first
 * media segments are cached. These are exactly the URLs / byte ranges Media3 requests later,
 * so they are cache hits. Progressive MP4: the first bytes (header + start of the video).
 *
 * Runs in one coroutine on Dispatchers.IO. Each call cancels the previous one, so rapid
 * scrolling never piles up downloads.
 */
@OptIn(UnstableApi::class)
object ReelCachePrefetcher {

    private const val TAG = "ReelCachePrefetcher"
    private const val MAX_VIDEO_BITRATE = 2_500_000L // same cap as the pool's track selector
    private const val BANDWIDTH_FRACTION = 0.7       // same as the pool's AdaptiveTrackSelection

    private class Budget(val reels: Int, val seconds: Int, val bytes: Long)

    private val WIFI = Budget(reels = 2, seconds = 4, bytes = 1_536L * 1024)
    private val CELLULAR = Budget(reels = 1, seconds = 2, bytes = 512L * 1024)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile
    private var dataSourceFactory: CacheDataSource.Factory? = null

    /**
     * Replace any pending prefetch with [urls] (reels +2, +3, ... in order). Main thread.
     * Only as many reels as the connection allows are taken.
     */
    fun prefetch(context: Context, urls: List<String>) {
        job?.cancel()
        val app = context.applicationContext
        val budget = budgetFor(app) ?: return
        val targets = urls.asSequence()
            .map { it.trim() }
            .filter { it.startsWith("https://", true) || it.startsWith("http://", true) }
            .distinct()
            .take(budget.reels)
            .toList()
        if (targets.isEmpty()) return
        val targetBitrate = (DefaultBandwidthMeter.getSingletonInstance(app).bitrateEstimate *
            BANDWIDTH_FRACTION).toLong().coerceAtMost(MAX_VIDEO_BITRATE)

        job = scope.launch {
            val factory = dataSourceFactory
                ?: VideoCacheManager.buildCacheDataSource(app).also { dataSourceFactory = it }
            for (url in targets) {
                ensureActive()
                try {
                    if (VideoStreamingSourceFactory.isHls(url)) {
                        prefetchHls(factory, Uri.parse(url), budget, targetBitrate)
                    } else {
                        cacheRange(factory, Uri.parse(url), 0, budget.bytes)
                    }
                } catch (e: Exception) {
                    // Cancelled by a newer swipe, offline, bad playlist, short file...
                    Log.d(TAG, "prefetch stopped: ${e.javaClass.simpleName} ${e.message}")
                }
            }
        }
    }

    /** Stop any prefetch (drag started, screen paused or destroyed). */
    fun cancel() {
        job?.cancel()
        job = null
    }

    private suspend fun prefetchHls(
        factory: CacheDataSource.Factory,
        uri: Uri,
        budget: Budget,
        targetBitrate: Long
    ) {
        val first = readPlaylist(factory, uri)
        val media: HlsMediaPlaylist = when (first) {
            is HlsMediaPlaylist -> first
            is HlsMultivariantPlaylist -> {
                val all = first.variants
                val withBitrate = all.filter { it.format.bitrate > 0 }.sortedBy { it.format.bitrate }
                val candidates = if (withBitrate.isEmpty()) all else withBitrate
                // Highest variant the network can carry, else the lowest (same rule as the player).
                val variant = candidates.lastOrNull { it.format.bitrate <= targetBitrate }
                    ?: candidates.firstOrNull()
                    ?: return
                currentCoroutineContext().ensureActive()
                readPlaylist(factory, variant.url) as? HlsMediaPlaylist ?: return
            }
            else -> return
        }
        val base = media.baseUri
        var cachedUs = 0L
        var cachedBytes = 0L
        media.segments.firstOrNull()?.initializationSegment?.let { init ->
            cachedBytes += cacheRange(
                factory, UriUtil.resolveToUri(base, init.url), init.byteRangeOffset, init.byteRangeLength
            )
        }
        for (segment in media.segments) {
            if (cachedUs >= budget.seconds * C.MICROS_PER_SECOND || cachedBytes >= budget.bytes) break
            if (segment.fullSegmentEncryptionKeyUri != null) break // needs the key flow; leave to the player
            currentCoroutineContext().ensureActive()
            cachedBytes += cacheRange(
                factory, UriUtil.resolveToUri(base, segment.url), segment.byteRangeOffset, segment.byteRangeLength
            )
            cachedUs += segment.durationUs
        }
    }

    /** Download a playlist THROUGH the cache, so the player's own request is a cache hit. */
    private fun readPlaylist(factory: CacheDataSource.Factory, uri: Uri): HlsPlaylist {
        val stream = DataSourceInputStream(factory.createDataSource(), DataSpec(uri))
        return stream.use { HlsPlaylistParser().parse(uri, it) }
    }

    /** Cache [length] bytes from [position] (C.LENGTH_UNSET = to the end). Returns bytes cached. */
    private suspend fun cacheRange(
        factory: CacheDataSource.Factory,
        uri: Uri,
        position: Long,
        length: Long
    ): Long {
        val writer = CacheWriter(
            factory.createDataSource(),
            DataSpec.Builder().setUri(uri).setPosition(position).setLength(length).build(),
            /* temporaryBuffer= */ null,
            /* progressListener= */ null
        )
        // CacheWriter is blocking; cancelling the coroutine flips its cancel flag.
        val handle = currentCoroutineContext().job.invokeOnCompletion { writer.cancel() }
        try {
            writer.cache()
        } finally {
            handle.dispose()
        }
        return if (length == C.LENGTH_UNSET.toLong()) 0L else length
    }

    private fun budgetFor(context: Context): Budget? {
        val am = context.getSystemService(ActivityManager::class.java)
        if (am?.isLowRamDevice == true) return null
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        if (cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED) {
            return null // Data Saver is on for this app
        }
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return null
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return null
        return if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) WIFI else CELLULAR
    }
}
