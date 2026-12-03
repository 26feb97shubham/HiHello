package com.app.hihlo.utils

import android.content.Context
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter

/**
 * Instagram-style player pool for Reels.
 *
 * 3 ExoPlayers stay alive: current, next and previous. The NEXT reel is already prepared
 * (manifest parsed, first segments buffered, decoder ready) before the user swipes, so a
 * swipe only hands over the surface and calls play() - no prepare() on the swipe path.
 *
 * Re-uses VideoCacheManager (LRU SimpleCache) and VideoStreamingSourceFactory (HLS / MP4).
 */
@androidx.annotation.OptIn(UnstableApi::class)
class ReelPlayerPool(context: Context, poolSize: Int = 3) {

    private class Slot(val player: ExoPlayer) {
        var index: Int = -1
        var url: String? = null
    }

    private val app = context.applicationContext
    private val dataSourceFactory = VideoCacheManager.buildCacheDataSource(app)

    // Shared, so every player benefits from the same bandwidth estimate.
    private val bandwidthMeter = DefaultBandwidthMeter.Builder(app)
        .setInitialBitrateEstimate(1_500_000L)
        .build()

    private val slots: List<Slot> = List(poolSize) { Slot(createPlayer()) }

    private fun createPlayer(): ExoPlayer {
        val loadControl = DefaultLoadControl.Builder()
            // min, max, playback start, rebuffer start
            .setBufferDurationsMs(2_500, 10_000, 500, 1_500)
            // keep a little already-played data so REPEAT_MODE_ONE loops / swipe-back are instant
            .setBackBuffer(10_000, true)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        return ExoPlayer.Builder(app)
            .setBandwidthMeter(bandwidthMeter)
            .setLoadControl(loadControl)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_ONE
                playWhenReady = false
                trackSelectionParameters = trackSelectionParameters
                    .buildUpon()
                    .setMaxVideoBitrate(2_500_000)
                    .build()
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
        }
    }

    fun release() {
        slots.forEach { it.player.release() }
    }
}
