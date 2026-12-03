package com.app.hihlo.utils

import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import com.app.hihlo.BuildConfig
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Debug-build playback numbers for Reels, printed to logcat under the tag `ReelMetrics`.
 * Filter with: `adb logcat -s ReelMetrics`.
 *
 * - `ttff`: time from a reel becoming the visible one to it actually playing (ms).
 * - `rebuffer`: playback stalled after it had started.
 * - `http`: the first response from each media host, with status, Accept-Ranges,
 *   Content-Range, Content-Length and Content-Type. This is the on-device check that the
 *   CDN / origin really answers Range requests with 206.
 * - `summary`: bytes loaded, bytes served from the disk cache (cache hit ratio), disk cache
 *   size, rebuffer count. Printed on [logSummary] (Reels onPause).
 *
 * Release builds: listeners are not attached and counters stay at zero.
 */
@OptIn(UnstableApi::class)
object ReelPlaybackMetrics {

    private const val TAG = "ReelMetrics"
    private val enabled = BuildConfig.DEBUG

    private val bytesLoaded = AtomicLong()      // everything Media3 read (cache + network)
    private val cachedBytesRead = AtomicLong()  // the part that came from disk
    private val rebuffers = AtomicLong()
    private val loggedHosts = ConcurrentHashMap.newKeySet<String>()
    private val activatedAt = ConcurrentHashMap<ExoPlayer, Long>()

    /** Plug into CacheDataSource.Factory (shared by every video player). */
    val cacheEventListener = object : CacheDataSource.EventListener {
        override fun onCachedBytesRead(cacheSizeBytes: Long, cachedBytesRead: Long) {
            if (enabled) this@ReelPlaybackMetrics.cachedBytesRead.addAndGet(cachedBytesRead)
        }

        override fun onCacheIgnored(reason: Int) {
            if (enabled) Log.d(TAG, "cache ignored, reason=$reason")
        }
    }

    fun attach(player: ExoPlayer) {
        if (!enabled) return
        player.addAnalyticsListener(object : AnalyticsListener {
            private var started = false

            override fun onLoadCompleted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData
            ) {
                bytesLoaded.addAndGet(loadEventInfo.bytesLoaded)
                val host = loadEventInfo.uri.host ?: return
                val headers = loadEventInfo.responseHeaders
                if (headers.isEmpty() || !loggedHosts.add(host)) return
                fun h(name: String): String? = headers.entries
                    .firstOrNull { it.key?.equals(name, ignoreCase = true) == true }
                    ?.value?.firstOrNull()
                // HttpURLConnection puts the status line ("HTTP/1.1 206 Partial Content")
                // under a null key. Looked up via entries: headers[null] does not compile.
                val statusLine: String? = headers.entries
                    .firstOrNull { it.key == null }
                    ?.value?.firstOrNull()
                Log.i(
                    TAG,
                    "http host=$host status=$statusLine " +
                        "range=${loadEventInfo.dataSpec.position}+${loadEventInfo.dataSpec.length} " +
                        "Accept-Ranges=${h("Accept-Ranges")} Content-Range=${h("Content-Range")} " +
                        "Content-Length=${h("Content-Length")} Content-Type=${h("Content-Type")}"
                )
            }

            override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
                if (state == Player.STATE_BUFFERING && started && player.playWhenReady) {
                    rebuffers.incrementAndGet()
                    Log.i(TAG, "rebuffer at ${player.currentPosition} ms")
                }
            }

            override fun onIsPlayingChanged(eventTime: AnalyticsListener.EventTime, isPlaying: Boolean) {
                if (!isPlaying) return
                started = true
                val t0 = activatedAt.remove(player) ?: return
                Log.i(TAG, "ttff=${SystemClock.elapsedRealtime() - t0} ms")
            }

            override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) {
                Log.w(TAG, "error ${error.errorCodeName}: ${error.message}")
            }
        })
    }

    /** The reel on [player] just became the visible one. */
    fun markActivated(player: ExoPlayer) {
        if (enabled) activatedAt[player] = SystemClock.elapsedRealtime()
    }

    fun logSummary(cacheSpaceBytes: Long) {
        if (!enabled) return
        val loaded = bytesLoaded.get()
        val fromCache = cachedBytesRead.get()
        val hitPct = if (loaded > 0) fromCache * 100 / loaded else 0
        Log.i(
            TAG,
            "summary loaded=${loaded / 1024} KiB fromCache=${fromCache / 1024} KiB " +
                "(~$hitPct %) network~${(loaded - fromCache).coerceAtLeast(0) / 1024} KiB " +
                "diskCache=${cacheSpaceBytes / (1024 * 1024)} MiB rebuffers=${rebuffers.get()}"
        )
    }
}
