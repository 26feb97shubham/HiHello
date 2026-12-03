package com.app.hihlo.utils

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/**
 * Warms the shared video disk cache (VideoCacheManager) for the reel AFTER the player pool
 * window (current + 2), WITHOUT creating an ExoPlayer or a video decoder.
 *
 * Instagram-style priorities:
 *  - current reel: its pool player, full buffer (highest priority);
 *  - next reel: its pool player, preloaded at once but capped at 2.5 s (ReelPlayerPool);
 *  - previous reel: its pool player plus whatever is already in the disk cache;
 *  - second upcoming reel: THIS class, only the first [PREFETCH_BYTES], only when the user has
 *    stopped scrolling and the connection is unmetered and Data Saver is off, and never on a
 *    low-RAM phone.
 *
 * Runs in a coroutine on Dispatchers.IO (no hand-made threads). A new call cancels the
 * previous prefetch, so rapid scrolling never piles up downloads. HLS (.m3u8) is skipped:
 * a segment prefetch would need the playlist parsed first; the pool covers HLS for +-1.
 */
@OptIn(UnstableApi::class)
object ReelCachePrefetcher {

    private const val TAG = "ReelCachePrefetcher"
    private const val PREFETCH_BYTES = 1L * 1024 * 1024 // roughly the first 2-4 s of a 2.5 Mbps reel

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile
    private var dataSourceFactory: CacheDataSource.Factory? = null

    /** Replace any pending prefetch with [urls] (priority order). Call on the main thread. */
    fun prefetch(context: Context, urls: List<String>) {
        job?.cancel()
        val app = context.applicationContext
        if (!conditionsAllow(app)) return
        val targets = urls.asSequence()
            .map { it.trim() }
            .filter { it.startsWith("https://", true) || it.startsWith("http://", true) }
            .filterNot { VideoStreamingSourceFactory.isHls(it) }
            .distinct()
            .toList()
        if (targets.isEmpty()) return

        job = scope.launch {
            val factory = dataSourceFactory
                ?: VideoCacheManager.buildCacheDataSource(app).also { dataSourceFactory = it }
            for (url in targets) {
                ensureActive()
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
                // CacheWriter is blocking; cancelling the coroutine flips its cancel flag.
                val handle = coroutineContext.job.invokeOnCompletion { writer.cancel() }
                try {
                    writer.cache()
                } catch (e: Exception) {
                    // Cancelled by a newer swipe, offline, or a file shorter than PREFETCH_BYTES.
                    Log.d(TAG, "prefetch stopped: ${e.javaClass.simpleName} ${e.message}")
                } finally {
                    handle.dispose()
                }
            }
        }
    }

    /** Stop any prefetch (screen paused or destroyed). */
    fun cancel() {
        job?.cancel()
        job = null
    }

    private fun conditionsAllow(context: Context): Boolean {
        val am = context.getSystemService(ActivityManager::class.java)
        if (am?.isLowRamDevice == true) return false
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        if (cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED) {
            return false // Data Saver is on for this app
        }
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
}
