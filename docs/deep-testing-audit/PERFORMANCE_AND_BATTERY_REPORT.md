# Performance and Battery Report (Phase 10)

**No performance or battery measurement was taken.** There was no device, profiler, Macrobenchmark module or build (see [TEST_EXECUTION_EVIDENCE.md](TEST_EXECUTION_EVIDENCE.md)). This report lists code-level causes of slowness and drain, ranked by likely impact, and the measurement plan. IDs refer to [BUG_REGISTER.md](BUG_REGISTER.md).

## 1. Likely hotspots

| Rank | Area | Cause in code | Expected effect | ID |
|---|---|---|---|---|
| 1 | Reels screen | `getReels(…, 6)` every 15 s while STARTED, plus 500 ms flag loop | Repeated network radio wake-ups (each one keeps the cellular radio in a high-power state for several seconds), JSON parsing and list diffing during playback | HH-020 |
| 2 | Chat | Firestore `update` per message per snapshot | Write bursts proportional to conversation length; radio and CPU use; cost | HH-010 |
| 3 | Post creation | Full-resolution decode/compress on main | Multi-second freeze | HH-009 |
| 4 | Video decoders | 2 feed + 3 reels players can coexist | Decoder contention on low-end devices, black frames, higher native memory, more kills in background | HH-021 |
| 5 | Session reads | Gson parse of the full login payload 370 places, often per API call or bind | Main-thread CPU and allocations (GC churn) | HH-032 |
| 6 | Polling loops | Home 1 s, Reels 0.5 s, Followers 0.5 s | Main thread wakes; small CPU but prevents deep idle while screens are visible | HH-020 |
| 7 | Chat list scroll | HEAD request per document row bind on a fresh OkHttp client | Thread creation and network per bind | HH-018 |
| 8 | Network stacks | New OkHttp per ViewModel | Extra TLS handshakes on first calls of each screen | HH-017 |
| 9 | Release build | No R8 | Larger APK and dex, slower cold start class loading | HH-039 |
| 10 | Logging | 1,009 `Log` calls (some with `Gson().toJson` of large objects, e.g. whole RemoteMessage, Agora responses) | String building and JSON serialisation on hot paths | HH-004 |

## 2. Area notes

| Topic | Observation |
|---|---|
| Cold start | `HiHloApplication.onCreate` is light (lifecycle tracker, activity callbacks). Launcher `MainActivity` → sign-up or Home. Library initialisers (Firebase, WorkManager) run via `androidx.startup`. No Baseline Profile in the repo. Main levers: R8 + Baseline Profile |
| Warm start | Home `onViewCreated` starts several API calls and the feed player warm-up (executor) |
| Rendering / RecyclerView | `PostsAdapter` sets `setItemViewCacheSize(4)`, video activation is debounced on scroll; `AdapterNotification` is 2,067 lines with grouping maps rebuilt on updates (needs profiling) |
| Frame drops | Not measured. Target 60 fps (16.7 ms per frame) and 8.3 ms per frame on 120 Hz devices |
| Allocations / GC | Repeated Gson parsing (HH-032), `Handler` per post (86 sites), new `OkHttpClient` per bind (HH-018) |
| Background CPU | Upload worker (Transformer render) by design; no other background work found besides FCM |
| Wake locks | No direct `PowerManager.WakeLock` use in app code; WorkManager and Agora manage their own |
| Network use | Reels refresh every 15 s; feed video capped at 2.5 Mbps (`setMaxVideoBitrate`) and 200 MB LRU cache, which is good |
| Image loading | Glide 5 with defaults; Coil for SVG. Not measured |
| Video decoding | Buffers tuned for fast start (`500–700 ms` playback start) with 10 s max buffer; reasonable |

## 3. Low-end vs high-end devices

Main risks concentrate on low-end hardware: decoder limits (HH-021), main-thread decode (HH-009), `largeHeap` masking memory pressure, and Transformer renders in the worker taking long on slow SoCs. High-end devices mostly expose the battery items (HH-020, HH-010).

## 4. Measurement plan

1. **Macrobenchmark module** (`:benchmark`, `com.android.test`): `StartupBenchmark` (cold/warm, `StartupMode.COLD`), `FeedScrollBenchmark` (fling the Home list 10×, `FrameTimingMetric`), `ReelsSwipeBenchmark` (swipe 20 reels). Run on a Pixel 6a-class and a low-end device.
2. **Baseline Profile** generated from the same journeys; ship via `androidx.profileinstaller`.
3. **Battery**: `adb shell dumpsys batterystats --reset`, watch Reels for 15 minutes, then `adb bugreport` and open in Battery Historian; compare before/after the HH-020 fix. Count radio wake-ups.
4. **Network**: Android Studio Network Inspector during 10 minutes of Reels and 5 minutes of an open chat; count requests and Firestore writes (Firebase console usage).
5. **Frame pacing**: `adb shell dumpsys gfxinfo com.app.hihlo framestats` after scrolling Home and Notifications.
6. Record all numbers with device model, OS and build hash in [TEST_EXECUTION_EVIDENCE.md](TEST_EXECUTION_EVIDENCE.md).
