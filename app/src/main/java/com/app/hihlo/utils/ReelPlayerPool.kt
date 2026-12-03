package com.app.hihlo.utils

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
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

    /**
     * One pooled player. Ownership is by REEL KEY (stable reel id), never by adapter position:
     * positions shift when the list is refreshed, a reel is deleted or the list is replaced,
     * and a position-keyed slot could then hand one reel's media to another reel's page.
     */
    private class Slot(val player: ExoPlayer, val loadControl: ReelLoadControl) {
        var key: String? = null
        var url: String? = null
    }

    /** What a page needs: the reel's stable key and its playable URL. */
    data class Entry(val key: String, val url: String)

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
                volume = 0f // silent until it becomes the visible reel (see updateWindow)
                // Correct media attributes. Audio focus is NOT taken (handleAudioFocus = false),
                // as before: taking it would stop the user's music even for muted reels.
                // Instead the pool guarantees that only the active player is audible.
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    /* handleAudioFocus= */ false
                )
                trackSelectionParameters = trackSelectionParameters
                    .buildUpon()
                    .setMaxVideoBitrate(2_500_000)
                    .build()
                ReelPlaybackMetrics.attach(this)
            }
    }

    /** Any player, used only so the adapter has a non-null player before the first page is selected. */
    fun defaultPlayer(): ExoPlayer = slots[0].player

    /** Key of the reel that may be heard / played now, or null (photo reel, nothing selected). */
    var activeKey: String? = null
        private set

    private var muted: Boolean = false

    /**
     * Centre the pool on [current] and keep [next] / [previous] prepared (each may be null:
     * photo reel, no URL, list edge). Does NOT start playback; the caller decides.
     *
     * Guarantees after the call:
     *  - at most one slot per reel key, and its media is exactly that reel's URL;
     *  - every player except the active reel's is paused AND at volume 0, so a preloaded or
     *    stale player can never be heard, whatever other code does with it;
     *  - only the active player buffers beyond the preload cap.
     */
    fun updateWindow(current: Entry?, next: Entry?, previous: Entry?, muted: Boolean) {
        this.muted = muted
        // Priority: current, then next (most likely), then previous (swipe back).
        val wanted = listOfNotNull(current, next, previous).distinctBy { it.key }

        // 1. Slots that already hold exactly the wanted reel + URL are kept as they are.
        val keep = mutableSetOf<Slot>()
        for (entry in wanted) {
            slots.firstOrNull { it.key == entry.key && it.url == entry.url && it !in keep }
                ?.let { keep += it }
        }
        // 2. Any other slot still claiming a wanted key holds stale media for that reel
        //    (URL changed, e.g. asset_url fallback): it must not be found by key any more.
        slots.filter { it !in keep && it.key != null && wanted.any { e -> e.key == it.key } }
            .forEach { clear(it) }
        // 3. Load the missing reels into slots outside the window.
        for (entry in wanted) {
            if (keep.any { it.key == entry.key }) continue
            val free = slots.firstOrNull { it !in keep } ?: break
            assign(free, entry.key, entry.url)
            keep += free
        }

        activeKey = current?.key
        slots.forEach { slot ->
            val isActive = current != null && slot.key == current.key
            slot.loadControl.active = isActive
            if (isActive) {
                slot.player.volume = if (muted) 0f else 1f
            } else {
                slot.player.playWhenReady = false
                slot.player.volume = 0f
            }
        }
    }

    private fun assign(slot: Slot, key: String, url: String) {
        slot.key = key
        slot.url = url
        slot.player.playWhenReady = false
        slot.player.volume = 0f
        // A fresh MediaSource per assignment (never shared between players). setMediaSource
        // resets the player and cancels the previous reel's loads; the MediaItem carries the
        // reel key as mediaId so the player's content can be checked against the page.
        slot.player.setMediaSource(
            VideoStreamingSourceFactory.create(url, dataSourceFactory, mediaId = key), 0L
        )
        slot.player.prepare()
    }

    private fun clear(slot: Slot) {
        slot.player.playWhenReady = false
        slot.player.volume = 0f
        slot.player.stop()
        slot.player.clearMediaItems()
        slot.key = null
        slot.url = null
        slot.loadControl.active = false
    }

    /**
     * The player holding [key], or null. Double-checked against the player's own MediaItem,
     * so a page can never be given a player whose media belongs to another reel.
     */
    fun playerFor(key: String?): ExoPlayer? {
        if (key == null) return null
        val slot = slots.firstOrNull { it.key == key } ?: return null
        val mediaId = slot.player.currentMediaItem?.mediaId
        return slot.player.takeIf { mediaId == key }
    }

    /** URL loaded for [key], or null. */
    fun urlFor(key: String?): String? =
        if (key == null) null else slots.firstOrNull { it.key == key }?.url

    /** The visible reel's player, or null when the visible reel is a photo / has no video. */
    fun activePlayer(): ExoPlayer? = playerFor(activeKey)

    /** Apply the mute setting to the active player only; others stay at volume 0. */
    fun setMuted(muted: Boolean) {
        this.muted = muted
        activePlayer()?.volume = if (muted) 0f else 1f
    }

    /**
     * Re-prepare every pooled player that stopped on an error (e.g. the network dropped while it
     * was loading). prepare() resumes from the same position and reuses whatever is already in
     * the disk cache, so only the missing ranges are fetched again.
     * @return how many players were restarted.
     */
    fun recoverFailed(): Int {
        var count = 0
        slots.forEach { slot ->
            if (slot.key != null && slot.player.playerError != null) {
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
        slots.forEach { clear(it) }
        activeKey = null
    }

    fun release() {
        activeKey = null
        slots.forEach {
            it.key = null
            it.url = null
            it.player.release()
        }
    }

    private companion object {
        /** How much of a neighbouring (not visible) reel to buffer ahead of the swipe. */
        const val PRELOAD_BUFFER_US = 2_500_000L
    }
}
