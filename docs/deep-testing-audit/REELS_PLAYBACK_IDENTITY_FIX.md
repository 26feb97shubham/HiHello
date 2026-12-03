# Reels: wrong audio / stuck reel after scrolling back

## Symptom
Scroll Reel 1 → 5, then back to 1: Reel 1 does not play, plays another reel's audio, or stays on a frozen frame.

## Root causes
1. **Pool keyed by adapter position.** `ReelPlayerPool` stored players by index. When a URL at an index changed (playback_url → asset_url fallback, list refresh, page appended), a second slot was created for the same index and `playerFor(index)` (`firstOrNull`) could return the slot holding the OLD reel's media.
2. **Two different lists.** The pool took URLs from the fragment's `currentReelsList` (process-wide `RTVariable.reelsCache`, shared with the Home-video Reels screen, which clears and refills it), while the pages show the adapter's own list. The page at index N could get the player of a different reel.
3. **The "current" player was played blindly.** `onResume`, the comments sheet callbacks, the story loop and the page's tap / long-press / scrub handlers all called `exoPlayer.play()` on the adapter's last current player. On a photo reel, or after a stale swap, that was another reel's player, so its audio played over the wrong page.
4. **Bind attached the generic player.** Binding the current page attached `exoPlayer` whatever reel it held.
5. **Neighbours could be audible.** Only the current player's volume was set; preloaded players kept whatever volume they had.
6. **Cached pages re-attached without a rebind** (ViewPager2 / RecyclerView cache) could keep a player that had meanwhile been given another reel.

## Fix
- Identity = reel id (`reelPlaybackKey(reel)` = `reel:<id>`), carried as `MediaItem.mediaId`. Pool slots are owned by key + URL; `playerFor(key)` double-checks the player's own `mediaId`.
- Pool URLs and keys come from the adapter's displayed list.
- `updateWindow(current, next, previous, muted)`: one slot per key, stale slots for a wanted key are cleared, every non-active player is paused AND at volume 0, only the active one buffers past the 2.5 s preload cap.
- Mute applies only to the active player (`setMuted`).
- All resume paths go through `resumeActiveReel()` (active reel's own player, or nothing on a photo reel). Page gestures use `pagePlayer()` (this page's player, only while it is the visible and active one).
- `activationGeneration` is bumped when a different reel becomes active; posted and delayed callbacks (page-select fallback, network retries) bail out if stale. Player errors are handled only for the active reel's player.
- `onViewAttachedToWindow` re-validates a cached page: drops a player whose media is not its reel and takes its own.
- Cache stays keyed by URL (shared `SimpleCache`), so reels never share cached data; pool stays at 3 players.

## Manual test
1. Reel 1 → 5 → 1 slowly, then fast flings: each page plays its own video and audio.
2. Mute on reel 2, swipe: stays muted on the visible reel only; neighbours never audible.
3. A photo reel between videos: silence on the photo, video resumes on the next video.
4. Open / close comments, open a story and come back, background / foreground: only the visible reel resumes.
5. Pull to refresh, then scroll back: no old audio.
6. Airplane mode on a reel, off again: that reel recovers; swiping away during the retry does not restart the old one.
