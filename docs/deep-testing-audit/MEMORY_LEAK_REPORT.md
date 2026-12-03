# Memory Leak and Memory Management Report (Phase 4)

No heap dump, LeakCanary run or profiler session was possible (no device; see [TEST_EXECUTION_EVIDENCE.md](TEST_EXECUTION_EVIDENCE.md)). Everything below is static analysis. Each item is labelled as one of:

- **Retained object (leak)**: a reference path keeps an object alive after its lifecycle ends.
- **Bounded retention**: an object is kept longer than needed but released later (not a leak).
- **Transient spike**: large temporary allocation, freed afterwards; risk is OOM or GC jank, not growth.
- **Unbounded growth**: memory or storage that grows with usage and is never trimmed.
- **Normal caching**: intentional and bounded.

## 1. Checklist of the 25 leak classes

| # | Class | Result | Type | IDs |
|---|---|---|---|---|
| 1 | Activity leaks | `Global.baseActivity` (static), `SharedPreferenceUtil` singleton context | Retained object | HH-014 |
| 2 | Fragment leaks | Observers with fragment owner keep lambdas that capture old bindings | Retained object (until fragment destroyed) | HH-015 |
| 3 | Context leaks | Same as 1; `HiHloApplication.appContext` is the Application (fine) | Retained object | HH-014 |
| 4 | View leaks | `FeedPlayer.owner` static ViewHolder; captured `viewBinding` in sign-up observers | Retained object | HH-021, HH-015 |
| 5 | Adapter leaks | `PostsAdapter` reachable from `FeedPlayer.owner` (inner ViewHolder) | Retained object | HH-021 |
| 6 | Bitmap leaks | Multi-photo crop recycles bitmaps; overlay bitmap recycled after staging; `ImageVideoConverter.loadPickedCoverImage` decodes full-size cover and composites (no `recycle` of source) | Transient spike | HH-009 |
| 7 | Drawable leaks | None found (no static drawables) | — | — |
| 8 | Handler / Runnable leaks | 82 `postDelayed`; most short (≤150 ms). `AddReelFragment` has 8 with no `removeCallbacks`; they capture binding but complete quickly | Bounded retention | HH-034 |
| 9 | Coroutine scope leaks | `ChatFragment.startTimer()` unscoped; call activities' `enforcementJob` (cancelled in onDestroy); process scopes in `AddReelViewModel` and `ImageVideoConverter` capture the Activity until enqueue finishes | Retained object / bounded retention | HH-019 |
| 10 | Executor / thread leaks | `FeedPlayer` single-thread executor (process lifetime, by design); `BackendMediaConverter` HandlerThread quits on completion and cancellation; per-ViewModel OkHttp dispatchers idle out after 60 s | Normal / bounded | HH-017 |
| 11 | Listener / callback leaks | Player listeners removed in `FeedPlayer.release()` (never called); Firestore message listener removed in `onDestroyView` | Mostly OK | HH-021 |
| 12 | Observer leaks | 16 fragment-owned LiveData observers | Retained object | HH-015 |
| 13 | Static reference leaks | `Global`, `SharedPreferenceUtil`, `FeedPlayer.owner`, `UserPreference.uploadStatusFile` (File only) | Retained object | HH-014, HH-021 |
| 14 | Singleton-held Activity | `SharedPreferenceUtil.getInstance(this)` from `BaseNewActivity.onCreate` | Retained object | HH-014 |
| 15 | Dialog / PopupWindow leaks | `Global.progressDialog` tied to a static Activity; `BaseFragment`/`BaseNewActivity` dismiss dialogs on hide but not in `onDestroy` (possible `WindowLeaked` if destroyed while showing) | Retained object (potential) | HH-014 |
| 16 | WebView leaks | 9 references; no long-lived WebView found | — | — |
| 17 | MediaPlayer / ExoPlayer | Editors and `ReelPlayerPool` release in `onDestroy(View)`; `FeedPlayer` 2 players for process lifetime | Bounded (by design) but decoder pressure | HH-021 |
| 18 | Camera | CameraX bound to lifecycle owners; `VerifyCameraActivity` not reviewed in depth | Not assessed on device | — |
| 19 | File descriptor leaks | `PostImagePagerAdapter.getCroppedFiles()` never closes the `InputStream`; `MessageAdapter` never closes OkHttp `Response` | Retained object (until GC / connection eviction) | HH-009, HH-018 |
| 20 | Cursor leaks | `MediaUploadLimits` uses `use {}`; unused `ReelsDatabaseManager` closes cursors without `finally` | OK in live code | HH-043 |
| 21 | Database connection leaks | No live SQLite usage | — | — |
| 22 | Stream leaks | See 19; upload staging uses `use {}` correctly | — | HH-009 |
| 23 | Temporary files | Job folders orphaned on cancel/cascade; `cacheDir` `temp_custom_audio_*.mp3` and `cropped_multi_*.jpg` never deleted explicitly (cache is OS-trimmable) | Unbounded growth (filesDir) | HH-023 |
| 24 | Native memory | ExoPlayer/MediaCodec buffers and Agora engine are native; 5 concurrent players raise native/graphics memory | Needs profiling | HH-021 |
| 25 | Direct ByteBuffer | Only `ByteBuffer.allocate(1 MiB)` (heap) in dead legacy mux code | — | HH-043 |

## 2. Collections and caches

| Structure | Bound | Type |
|---|---|---|
| Media3 `SimpleCache` (`VideoCacheManager`) | 200 MB LRU on disk | Normal caching |
| `CoverPhotoCache.memoryCache` (`ConcurrentHashMap<String,String>`) | Unbounded, but holds short strings | Minor growth |
| `AdapterNotification` maps (avatars, users, locations, groups) | Grow with loaded notifications; cleared with adapter | Normal |
| `persistent_media_uploads` prefs | One key per upload forever | Unbounded growth (HH-037) |
| WorkManager history | Pruned by WorkManager after ~1 day for finished work | Normal |
| Glide memory/disk cache | Library defaults | Normal caching |
| `RTVariable` / `UserPreference` statics | Fixed set of fields; `selectedMediaList` ≤ 10 URIs | Normal size, but lost on process death (HH-022) |

No duplicate image caching was found beyond Glide and Coil both being present (Coil used for SVG only).

## 3. Expected memory behaviour by flow (to be measured)

| Flow | Expected pattern from the code | Risk |
|---|---|---|
| Open/close Home ↔ Reels repeatedly | Reels creates 3 players per view and releases them in `onDestroyView`; feed keeps 2 | Native memory steps up while both exist; should return to baseline when Reels closes |
| Upload several stories/posts/reels | Work happens in the worker; editor bitmaps recycled after staging | Transient spikes during render (Transformer) and multi-photo prep |
| Multi-photo post (10 photos) | 10 sequential full-res decodes on main | Large transient spike, possible OOM on 2-3 GB devices |
| Sign-up flow back and forth | Observer count grows per return | Retained bindings until flow ends |
| Background and resume | Feed decoders kept; no trimming on `onTrimMemory` | Native memory stays high in background, raising kill probability |

## Device test plan

1. Add `debugImplementation("com.squareup.leakcanary:leakcanary-android:<current>")` (no code needed).
2. Script with UI Automator or manually, 20 iterations each: Home → Reels → back; Home → Profile → Edit profile → back; Sign-up step forward/back; open/close a chat; open/close the story viewer; post 3 stories.
3. After each loop: `adb shell dumpsys meminfo com.app.hihlo` (Java heap, Native heap, Graphics, TOTAL PSS); record in a table with the build hash.
4. Capture a heap dump at the end (Android Studio Profiler) and check for multiple instances of `HomeActivity`, `SignupFlowActivity`, `MainActivity`, `*Binding`.
5. Distinguish growth that returns after a forced GC (temporary/caching) from growth that persists across loops (leak).
