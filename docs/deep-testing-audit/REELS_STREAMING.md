# Reels chunk-based streaming, cache and preloading (December 2026)

Follows [REELS_PERFORMANCE.md](REELS_PERFORMANCE.md) (PR #29). Benchmark: Instagram Reels.

**What was and was not done here.** The code was read and changed. Nothing was compiled, run or measured:
- The Gradle build cannot start in the cloud environment (`com.android.application` 8.12.3 cannot be downloaded; Google Maven is blocked). Neither `s3Debug` nor `bunnyDebug` was built. No unit tests were run.
- No real HTTP request reached the media hosts. The environment's network policy blocks `hihlo.com`, `hihlo.b-cdn.net`, `vz-001c4556-1c0.b-cdn.net` and the CloudFront host, and the reels API needs a logged-in token. **HTTP Range support is therefore NOT verified.** Section 6 gives the exact checks to run.

## 1. Existing playback architecture (audit)

| Piece | Where | What it does |
|---|---|---|
| URL choice | `ReelsFragment.reelVideoUrl` | `playback_url`, else `asset_url`; adds `https://` when the scheme is missing |
| Source type | `VideoStreamingSourceFactory` (shared by Home, Reels, Stories) | `.m3u8` → `HlsMediaSource` (chunkless preparation); anything else → `ProgressiveMediaSource`. MIME set for `.mp4` |
| Network + cache | `VideoCacheManager` | One process-wide `SimpleCache` (`cacheDir/video_cache`, LRU 200 MB, 1 MiB cache fragments), `CacheDataSource` over `DefaultDataSource` → `DefaultHttpDataSource` |
| Players | `ReelPlayerPool` | 3 ExoPlayers (previous / current / next). Buffers 2.5–10 s, start after 0.5 s, 2.5 Mbps video cap, shared bandwidth meter. Since PR #29: neighbours capped at 2.5 s, next page shows the first frame during the drag |
| Pages | `ReelsAdapter` + ViewPager2 (`offscreenPageLimit = 1`) | Pool player attached to each page's TextureView; `surfaceOwner` keeps one surface per player |
| Prefetch | `ReelCachePrefetcher` (PR #29) | First 1 MiB of progressive reels beyond the pool, via `CacheWriter` |
| Stories | `PlayStatusActivity` → `FeedPlayer.acquire` | Separate Home/Story player slots, same `VideoCacheManager` cache. **Not changed** in this PR |
| Uploads | `PersistentMediaUploadWorker`, `S3Uploader`, `BunnyUploader` (bunny flavor) | Upload to the backend / S3 / Bunny; the **backend** sets `playback_url`. Bunny Stream uploads return `https://<stream-cdn>/<videoId>/play_720p.mp4` as the asset URL. **Not changed** |

**Is Media3 already streaming in chunks?** Yes, by design. Neither path downloads a whole file before playback: `ProgressiveMediaSource` reads the MP4 as a stream and starts after 0.5 s of media; for HLS, `HlsMediaSource` fetches the playlist then segment by segment. `CacheDataSource` writes what is read into the disk cache in 1 MiB fragments. Nothing in the reels path calls `readBytes()` or holds a full video in memory. So "chunk-based streaming" already exists. What was missing is around it (section 2). No custom DataSource is needed or added.

**What is `playback_url` in production?** Not verifiable from here (see top). From the code: the comments and `isHls` checks show HLS `.m3u8` is expected for at least some media, and Bunny Stream files are also reachable as progressive `play_720p.mp4`. The app handles both.

## 2. Root causes of buffering / slow start found in code

| # | Cause | Effect | Status |
|---|---|---|---|
| 1 | The next reel's player was prepared but hidden; the page faded in only after playback began | Black page / cover, then a fade on every swipe | Fixed in PR #29 |
| 2 | All 3 pooled players buffered 10 s in parallel | Hidden reels took bandwidth from the visible one | Fixed in PR #29 |
| 3 | Prefetch used the Home feed's ExoPlayers | Up to 5 decoders, contention on low-end phones | Fixed in PR #29 |
| 4 | Any player error: one immediate `prepare()` (before PR #29: an endless loop), then nothing. No recovery when the network comes back, no fallback to `asset_url` | A dropped connection or network switch left the reel frozen until the user swiped away and back | **This PR** |
| 5 | A neighbour that failed while preloading stayed failed when it became the visible reel | Swipe lands on a dead player | **This PR** |
| 6 | Buffering indicator was disabled (`showLoader()` did nothing) | A stalled reel looked frozen | **This PR** (spinner after 500 ms of real stall) |
| 7 | Second-upcoming prefetch ran on every page change, on any network | Wasted data on mobile networks; downloads started during fast flings | **This PR** (idle + unmetered + no Data Saver + not low-RAM) |
| 8 | `DefaultHttpDataSource` refused https↔http redirects | A CDN redirect to another scheme fails | **This PR** (cross-protocol redirects allowed; cleartext is still off in the manifest) |
| 9 | Fixed 200 MB cache regardless of free space | Can fill small phones | **This PR** (min(200 MB, 10 % of free), at least 50 MB) |
| 10 | MP4s muxed on the phone with `MediaMuxer` (e.g. `AddReelFragment.muxVideoWithOriginalAudio`) have the `moov` atom at the **end** | Progressive start needs a second Range request to the end of the file; without Range support the whole file must download first | **Not changed** (upload is out of scope). See section 7 |
| 11 | No way to see TTFF, rebuffers, cache hits or what the CDN answers | Tuning blind | **This PR** (`ReelMetrics` logcat in debug builds) |

## 3. Architecture (kept native Media3, no new dependency)

```
playback_url (unchanged API) ──► VideoStreamingSourceFactory
                                   ├─ .m3u8 → HlsMediaSource (playlist + segments)
                                   └─ else  → ProgressiveMediaSource (MP4 via Range)
                                              │
                         CacheDataSource (shared SimpleCache, LRU, 1 MiB fragments)
                                              │ miss
                         DefaultDataSource → DefaultHttpDataSource (Range 206 / 200 fallback)
```

Priorities, as in the brief:
- **Current reel**: its pool player, full buffer window (2.5–10 s), starts after 0.5 s buffered.
- **Next reel**: pool player prepared at once, capped at 2.5 s, first frame on its page.
- **Previous reel**: pool player, plus everything already in the disk cache (10 s back buffer).
- **Reels +2 and +3**: only their first seconds go into the disk cache, when scrolling has stopped. Wi-Fi: +2 and +3, ~4 s or 1.5 MiB each. Mobile data: +2 only, ~2 s or 512 KiB. Data Saver, low-RAM phone or no validated network: nothing. HLS: the playlist, the variant the player will start on (from the shared bandwidth estimate), its init segment and first segments. MP4: the first bytes.
- **Adaptive bitrate (HLS)**: process-wide bandwidth meter (Media3's per-network-type first guess, kept between visits), start at 70 % of the estimate, step up after 2.5 s (Media3 default 10 s), video limited to the screen size and 2.5 Mbps. Start after 0.5 s buffered, 1 s after a stall.
- **Covers**: covers of the next 3 reels are preloaded with Glide at page size on every page change.
- **Rapid scrolling**: prefetch cancelled when a drag starts; restarted only at rest. The pool re-targets with `setMediaSource`, which cancels the old loads. Max 3 ExoPlayers.

## 4. Files changed in this PR

| File | Change |
|---|---|
| `utils/VideoCacheManager.kt` | Explicit `DefaultHttpDataSource.Factory` (8 s connect, 10 s read, cross-protocol redirects, user agent); cache size bounded by free space; debug cache-hit listener. Still one `SimpleCache` per process |
| `utils/ReelPlayerPool.kt` | ABR tuning (`AdaptiveTrackSelection`, singleton bandwidth meter), 1 s rebuffer start, `recoverFailed()`, metrics hook, `cacheSpaceBytes()` |
| `utils/ReelCachePrefetcher.kt` | Coroutines (`Dispatchers.IO`) instead of a thread executor; network-dependent budget for +2 / +3; HLS playlist + first-segment prefetch |
| `utils/ReelPlaybackMetrics.kt` (new) | Debug-only `AnalyticsListener`: TTFF, rebuffers, bytes loaded vs from cache, disk cache size, first HTTP response per host (status, Accept-Ranges, Content-Range, Content-Length, Content-Type) |
| `ui/reels/fragment/ReelsFragment.kt` | Error policy, network-callback recovery, `asset_url` fallback, prefetch on scroll idle, failed neighbour re-prepare, metrics, adapter cleanup in `onDestroyView` |
| `ui/reels/adapter/ReelsAdapter.kt` | Real buffering spinner (500 ms delay), `releasePoolPlayers()` |
| `docs/deep-testing-audit/evidence/check_reel_media_url.sh` (new) | Range / HLS / fast-start check for one URL |
| `docs/deep-testing-audit/REELS_BACKEND_CDN.md` (new) | What the server / CDN needs to match Instagram (no backend change made) |

Not touched: API models and contracts, upload code (S3, Bunny, multipart), auth, Story viewer code. Home and Stories share `VideoCacheManager`, so they get the same HTTP settings (redirects, timeouts) and cache-size bound; nothing else changes for them.

## 5. Error handling

| Case | Behaviour |
|---|---|
| Slow internet | Media3 keeps loading; spinner after 500 ms of stall; neighbours capped so the visible reel gets the bandwidth |
| Disconnection / network switch | Cover + spinner; re-prepare when `onAvailable` fires; if the network looks up but loads fail, up to 3 delayed retries (2 s, 4 s, 6 s). Cached ranges are not downloaded again |
| HTTP 4xx (expired signed URL, 404), invalid content type | Switch once from `playback_url` to `asset_url` if different; else stop on the cover |
| Unsupported codec / bad container / empty response | Same as 4xx (parsing 3xxx, decoding 4xxx error codes) |
| Invalid URL / no URL | Treated as image-less video: no player, cover only (unchanged) |
| Background / foreground | Unchanged: pause on `onPause`, resume on `onResume`; prefetch cancelled on pause; network callback only while started |
| "Completed" while still downloading | Cannot happen: reels loop (`REPEAT_MODE_ONE`) and a broken download surfaces as an error, not `STATE_ENDED` |

## 6. HTTP Range support: how to verify (not done here)

1. Run a debug build, open Reels, and watch `adb logcat -s ReelMetrics`. For each media host the first response is printed, e.g. `http host=… status=HTTP/1.1 206 Partial Content Accept-Ranges=bytes Content-Range=bytes 0-…/… Content-Type=video/mp4`. Requests for the start of a file often have no Range, so expect 200 there; a 206 appears on seeks and on the moov-at-end tail read.
2. On a laptop: `docs/deep-testing-audit/evidence/check_reel_media_url.sh "<playback_url>"`. It prints HEAD headers, does `Range: bytes=0-1023` (expects **206** and **1024 bytes**), prints the playlist for HLS, and for MP4 says whether `moov` comes before `mdat`.

Expected from the providers' documentation (to be confirmed with the steps above): S3, CloudFront and Bunny CDN normally answer Range with 206. If a host answers 200 with the full body, Media3 still plays (it skips to the wanted offset), but seeks and moov-at-end files cost a full download.

## 7. Backend / CDN recommendations (no change made, needs approval)

1. **Fast-start MP4** (moov at the start) for every progressive `playback_url`, e.g. `ffmpeg -movflags +faststart` on the server, or use the Bunny Stream HLS playlist as `playback_url`.
2. **HLS for reels** with 2–4 s segments and a 360p/540p/720p ladder: fastest start and ABR on weak networks.
3. Serve `Accept-Ranges: bytes`, `Content-Type: video/mp4` (or `application/vnd.apple.mpegurl`), and long `Cache-Control` on immutable media.
4. If media URLs are ever signed, keep them valid for at least a session; the app caches per full URL, so a new signature means a new download (by design, so private media is not served after its URL expires).

## 8. Device test plan (none of this was run)

Use a debug build of **both** `s3Debug` and `bunnyDebug`, with `adb logcat -s ReelMetrics REELS_EXO`.

| # | Test | Pass when |
|---|---|---|
| 1 | Short reel (<10 s) and long reel (>60 s) | Starts in under ~1 s on Wi-Fi (`ttff`), plays to the end and loops |
| 2 | Slow network (emulator / Charles 3G, ~750 kbps) | Starts; spinner only on real stalls; `rebuffer` lines rare |
| 3 | Fast scrolling, 20 flings | No black pages, no wrong video, no prefetch log while flinging, max 3 players (`dumpsys media.codec`) |
| 4 | Open the same reel 5 times | `summary` shows `fromCache` growing; second and later `ttff` lower |
| 5 | Switch between reels and back | Previous reel shows a frame at once |
| 6 | Background 30 s, foreground | Same reel resumes; no crash |
| 7 | Airplane mode mid-reel, then off | Cover + spinner, then playback continues from the same point within a few seconds |
| 8 | Wi-Fi → mobile switch mid-reel | Continues or recovers by itself |
| 9 | Cache eviction | Watch reels until `diskCache` reaches the limit; it stays at the limit |
| 10 | Broken / expired URL (staging) | One fallback to `asset_url` or the cover; no retry loop in logcat |
| 11 | Stories and Home videos | Unchanged behaviour |
| 12 | Upload a reel (both flavors) | Unchanged |

Numbers to record (from `ReelMetrics` and Android Studio profilers): time to first frame, initial buffering, rebuffers per 10 minutes, cache hit ratio, network bytes, memory (Profiler), active players, disk cache size.

## 9. Remaining limitations

- Nothing compiled, tested or measured; Range support unverified (see top).
- HLS prefetch skips encrypted segments (AES key flow left to the player) and separate audio renditions (muxed audio is cached).
- Server side (HLS ladder, 2 s segments, fast-start MP4, edge caching) is described in [REELS_BACKEND_CDN.md](REELS_BACKEND_CDN.md) and not done.
- Cache-hit ratio in `ReelMetrics` is approximate (cache reads are counted for all video players, loads only for Reels).
- `RTVariable` polling loops and per-call login JSON parsing (HH-020, HH-032) remain.
- Moov-at-end uploads need the backend step in section 7.
