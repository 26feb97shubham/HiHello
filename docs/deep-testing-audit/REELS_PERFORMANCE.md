# Reels speed and smoothness pass (December 2026)

Builds on [PERFORMANCE_AND_BATTERY_REPORT.md](PERFORMANCE_AND_BATTERY_REPORT.md) (HH-020, HH-021, HH-004). Benchmark: Instagram Reels, where the next reel's first frame is already on screen while you drag, and playback starts the moment the swipe settles.

**Nothing here was compiled or measured.** The Android SDK cannot be downloaded in the cloud container, so every claim below is from reading the code. Please build and run the device checks at the end.

## What was slow

| # | Cause in code (before) | Effect |
|---|---|---|
| 1 | Only the current page had a player attached. Next / previous pages were `playerView.isVisible = false`, and the new page's view was set to `alpha = 0` on every swipe until `onIsPlayingChanged(true)` | Swipe revealed a cover image or a black page, then a fade-in after the swipe settled, even though the pool had already prepared that reel |
| 2 | All 3 pool players buffered up to 10 s each | The two hidden neighbours downloaded ~20 s of video in parallel with the reel on screen, slowing its start and causing rebuffers on slow networks |
| 3 | `FeedPlayer.prebufferPage` called for every API page and on every swipe | Prepared the **Home feed's** ExoPlayers (2 more decoders next to the 3 Reels players, HH-021) just to warm the disk cache |
| 4 | Progress ticker every 50 ms, forever | Main thread woke 20×/s even while paused or with the screen covered by a sheet |
| 5 | `Gson().toJson(it)` of whole API responses in 10 log lines | JSON serialisation of large payloads on the main thread (HH-004) |
| 6 | Side buttons RecyclerView got a new adapter on every bind | Side button views inflated again on each bind |
| 7 | `onPlayerError` retried `prepare()` with no limit | A broken URL looped retries, hammering network and main thread |
| 8 | `markReelSeen` called twice per swipe | Two extra login-JSON parses on the main thread per swipe |

## What changed

| # | Change | Files |
|---|---|---|
| 1 | The pool's prepared players are put on the **next and previous pages' own PlayerViews** (paused). Media3 draws the first frame onto a new surface even while paused, so the neighbour shows a real frame during the drag. When the swipe settles, `ReelAdapter.showAsCurrent` keeps the frame (no alpha 0, no re-attach) and `play()` starts at once. The cover image stays on top only until `onRenderedFirstFrame` for that page. A `surfaceOwner` map makes sure a player is only on one page at a time. | `ReelsAdapter.kt`, `ReelsFragment.kt` |
| 2 | `ReelLoadControl` wraps `DefaultLoadControl`: neighbours stop loading at 2.5 s buffered; the current reel keeps the full 2.5–10 s window. Switching is a volatile flag, no re-prepare. | `ReelPlayerPool.kt` |
| 3 | New `ReelCachePrefetcher`: writes the first 1 MiB of reels +2 and +3 into the shared `SimpleCache` with `CacheWriter` on one low-priority thread. No ExoPlayer, no decoder. Cancelled on each swipe and in `onPause`. HLS URLs are skipped (the pool already preloads ±1). All `FeedPlayer.prebufferPage` calls in Reels removed. | `ReelCachePrefetcher.kt`, `ReelsFragment.kt` |
| 4 | Progress ticker stops when the player is not playing; `onIsPlayingChanged(true)` restarts it. | `ReelsFragment.kt` |
| 5 | The 10 `Gson().toJson(it)` log payloads in `ReelsFragment` removed (messages kept). | `ReelsFragment.kt` |
| 6 | `swapAdapter(…, false)` reuses the side button views. | `ReelsAdapter.kt` |
| 7 | One retry per reel, reset on page change. | `ReelsFragment.kt` |
| 8 | Duplicate `markReelSeen` removed from `playVideo`. | `ReelsFragment.kt` |

Unchanged on purpose: `offscreenPageLimit = 1` (exactly the 3-player window), buffer durations, 2.5 Mbps cap, 200 MB cache, the 0.5 s / 1 s `RTVariable` flag loops (HH-020 partial, ~300 call sites).

## Not done / follow-ups

- HLS beyond ±1 is not prefetched (would need a segment-level prefetch).
- `Preferences.getCustomModelPreference<LoginResponse>` is still parsed per API call (HH-032).
- Media3 `DefaultPreloadManager` could replace the hand-made pool later; it is a bigger change.
- A `ReelsSwipeBenchmark` (Macrobenchmark) is still the right way to put numbers on this.

## Device test steps

Use a mid-range phone and, if possible, a low-end one (2–3 GB RAM). Release-like build.

1. **Instant next reel**: open Reels, wait 2 s, then drag the next reel up slowly and hold halfway. Expected: the next reel shows a real video frame (not black, not only a cover). Release: it starts playing with no fade or black flash.
2. **Fast swipes**: flick through 20 reels quickly, then back 5. No black pages, no wrong video on a page, audio only from the visible reel.
3. **Swipe back**: watch a reel 3 s, swipe to next, swipe back. Previous reel shows a frame immediately and restarts from 0.
4. **Slow network**: Developer options or Charles → 3G profile (~750 kbps). The current reel should start and keep playing; neighbours load only ~2.5 s each. Compare rebuffer count with the previous build.
5. **Image reels**: a photo reel between two videos still shows the image and does not steal the next video's frame.
6. **Pause**: tap to pause, wait 10 s. In Android Studio CPU profiler the main thread should be idle (no 50 ms ticks).
7. **Decoders**: `adb shell dumpsys media.player` (or `dumpsys media.codec` on newer Android) while on Reels: at most 3 video decoders from the app; open Home first, then Reels, and check the count does not go to 5.
8. **Network**: Network Inspector for 2 minutes of swiping: progressive reels show one ~1 MiB ranged request for reels +2/+3, no full downloads of the whole page.
9. **Broken URL** (if you can stage one): one retry in logcat (`REELS_EXO`), then it stops.
10. **Frame pacing**: `adb shell dumpsys gfxinfo com.app.hihlo reset`, swipe 20 reels, then `adb shell dumpsys gfxinfo com.app.hihlo` and compare "Janky frames" with the previous build.
