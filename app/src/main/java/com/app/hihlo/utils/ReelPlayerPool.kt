package com.app.hihlo.utils

import android.content.Context
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter

/**
 * Instagram-style player pool for Reels.
 *
 * 3 ExoPlayers stay alive: current, next and previous. The NEXT reel is already prepared
 * (manifest parsed, first segments buffered, decoder ready) before the user swipes, so a
 * swipe only hands over the surface and calls play() - no prepare() on the swipe path.
 *
 * Re-uses VideoCacheManager (LRU SimpleCache) and VideoStreamingSourceFactory (HLS / MP4).
 *
 * Only the CURRENT player buffers up to the full 10 s. The next / previous players stop
 * loading once they hold [PRELOAD_BUFFER_US] of media (like Instagram, which preloads only
 * the start of the next reels), so they no longer compete with the reel on screen for
 * bandwidth. A player that becomes current resumes normal buffering at once.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class ReelPlayerPool(context: Context, poolSize: Int = 3) {

    /**
     * Wraps DefaultLoadControl. While [active] is false (a preloaded neighbour), loading stops
     * after [PRELOAD_BUFFER_US] so the visible reel gets the bandwidth.
     * Called on the playback thread, hence @Volatile.
     */
    private class ReelLoadControl(private val delegate: DefaultLoadControl) : LoadControl by delegate {
        @Volatile
        var active: Boolean = false

        override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
            if (!active && parameters.bufferedDurationUs >= PRELOAD_BUFFER_US) return false
            return delegate.shouldContinueLoading(parameters)
        }

        // Forwarded explicitly: these are Java default methods whose fallbacks throw.
        override fun onPrepared(playerId: PlayerId) = delegate.onPrepared(playerId)
        override fun onTracksSelected(
            parameters: LoadControl.Parameters,
            trackGroups: TrackGroupArray,
            trackSelections: Array<out ExoTrackSelection?>
        ) = delegate.onTracksSelected(parameters, trackGroups, trackSelections)
        override fun onStopped(playerId: PlayerId) = delegate.onStopped(playerId)
        override fun onReleased(playerId: PlayerId) = delegate.onReleased(playerId)
        override fun getAllocator(): Allocator = delegate.allocator
        override fun getBackBufferDurationUs(playerId: PlayerId): Long =
            delegate.getBackBufferDurationUs(playerId)
        override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean =
            delegate.retainBackBufferFromKeyframe(playerId)
        override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean =
            delegate.shouldStartPlayback(parameters)
    }

    private class Slot(val player: ExoPlayer, val loadControl: ReelLoadControl) {
        var index: Int = -1
        var url: String? = null
    }

    private val app = context.applicationContext
    private val dataSourceFactory = VideoCacheManager.buildCacheDataSource(app)

    // Process-wide meter: the estimate survives leaving and re-opening Reels, and its first
    // guess comes from Media3's per-country / per-network-type tables (2G..5G, Wi-Fi) instead
    // of a fixed 1.5 Mbps. ReelCachePrefetcher reads the same estimate to pick an HLS variant.
    private val bandwidthMeter = DefaultBandwidthMeter.getSingletonInstance(app)

    // Instagram-style ABR for HLS playback_urls: start at the variant the network can carry
    // (70 % of the estimate), step UP after 2.5 s of good throughput instead of Media3's 10 s
    // default (reels are short), step down quickly when the network drops.
    private val trackSelectionFactory = AdaptiveTrackSelection.Factory(
        /* minDurationForQualityIncreaseMs= */ 2_500,
        /* maxDurationForQualityDecreaseMs= */ 15_000,
        /* minDurationToRetainAfterDiscardMs= */ 15_000,
        /* bandwidthFraction= */ 0.7f
    )

    private val slots: List<Slot> = List(poolSize) {
        val loadControl = ReelLoadControl(createDefaultLoadControl())
        Slot(createPlayer(loadControl), loadControl)
    }

    private fun createDefaultLoadControl(): DefaultLoadControl =
        DefaultLoadControl.Builder()
            // min, max, playback start (0.5 s like Instagram's fast start), rebuffer start
            .setBufferDurationsMs(2_500, 10_000, 500, 1_000)
            // keep a little already-played data so REPEAT_MODE_ONE loops / swipe-back are instant
            .setBackBuffer(10_000, true)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

    private fun createPlayer(loadControl: LoadControl): ExoPlayer {
        return ExoPlayer.Builder(app)
            .setBandwidthMeter(bandwidthMeter)
            // DefaultTrackSelector(context, ...) also limits video to the phone's screen size.
            .setTrackSelector(DefaultTrackSelector(app, trackSelectionFactory))
            .setLoadControl(loadControl)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_ONE
                playWhenReady = false
                trackSelectionParameters = trackSelectionParameters
                    .buildUpon()
                    .setMaxVideoBitrate(2_500_000)
                    .build()
                ReelPlaybackMetrics.attach(this)
            }
    }

    /** Any player, used only so the adapter has a non-null player before the first page is selected. */
    fun defaultPlayer(): ExoPlayer = slots[0].player

    /**
     * Keep [current], [current]+1 and [current]-1 prepared; pause every other player.
     * Does NOT start playback - the caller decides (user may have paused the reel).
     * @param urlAt playable URL for an index, or null for images / missing URL.
     */
    fun updateWindow(current: Int, totalCount: Int, urlAt: (Int) -> String?) {
        // Priority: current, then next (most likely), then previous (swipe back).
        val wanted = listOf(current, current + 1, current - 1).filter {
            it in 0 until totalCount && !urlAt(it).isNullOrBlank()
        }

        for (index in wanted) {
            val url = urlAt(index)?.trim() ?: continue
            if (slots.any { it.index == index && it.url == url }) continue
            val free = slots.firstOrNull { it.index !in wanted } ?: continue
            assign(free, index, url)
        }

        slots.forEach { slot ->
            val isCurrent = slot.index == current && slot.index in wanted
            slot.loadControl.active = isCurrent
            if (!isCurrent) slot.player.playWhenReady = false
        }
    }

    private fun assign(slot: Slot, index: Int, url: String) {
        slot.index = index
        slot.url = url
        slot.player.playWhenReady = false
        // setMediaSource resets the player; no stop()/clearMediaItems() needed.
        slot.player.setMediaSource(VideoStreamingSourceFactory.create(url, dataSourceFactory), 0L)
        slot.player.prepare()
    }

    /** Player that holds [index], or null (image reel / not loaded). */
    fun playerFor(index: Int): ExoPlayer? = slots.firstOrNull { it.index == index }?.player

    /** URL currently loaded for [index], or null. Lets a page tell if its player got new media. */
    fun urlFor(index: Int): String? = slots.firstOrNull { it.index == index }?.url

    /**
     * Re-prepare every pooled player that stopped on an error (e.g. the network dropped while it
     * was loading). prepare() resumes from the same position and reuses whatever is already in
     * the disk cache, so only the missing ranges are fetched again.
     * @return how many players were restarted.
     */
    fun recoverFailed(): Int {
        var count = 0
        slots.forEach { slot ->
            if (slot.index >= 0 && slot.player.playerError != null) {
                slot.player.prepare()
                count++
            }
        }
        return count
    }

    /** Bytes currently held in the shared video disk cache (for debug metrics). */
    fun cacheSpaceBytes(): Long = VideoCacheManager.getCache(app).cacheSpace

    fun pauseAll() {
        slots.forEach { it.player.playWhenReady = false }
    }

    /** Drop everything (list replaced, e.g. pull-to-refresh). */
    fun reset() {
        slots.forEach {
            it.player.stop()
            it.player.clearMediaItems()
            it.index = -1
            it.url = null
            it.loadControl.active = false
        }
    }

    fun release() {
        slots.forEach { it.player.release() }
    }

    private companion object {
        /** How much of a neighbouring (not visible) reel to buffer ahead of the swipe. */
        const val PRELOAD_BUFFER_US = 2_500_000L
    }
}
