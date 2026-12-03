# Crash and ANR Report (Phases 2 and 3)

All entries are from static analysis; none were reproduced on a device (see [TEST_EXECUTION_EVIDENCE.md](TEST_EXECUTION_EVIDENCE.md)). Full details per ID are in [BUG_REGISTER.md](BUG_REGISTER.md).

## 1. Crash scenarios by exception type

| Exception | Where | Trigger | ID | Status |
|---|---|---|---|---|
| `ActivityNotFoundException` | `MyFirebaseService.inviteForVideoCall()` → `OldIncomingCallActivity` | Any `incoming_call` push | HH-003 | Confirmed (static) |
| `SecurityException` | `CallForegroundService.startForegroundServiceWithNotification()` | Audio call on Android 14+ without camera permission | HH-011 | Potential |
| `NullPointerException` (binding) | `ChatFragment.startTimer()` → `binding.audioTime` | Leave chat while recording a voice note | HH-019 | Potential |
| `NullPointerException` (binding) | Fragment observers registered with `observe(this)` touching a destroyed view's binding | Back-navigate in sign-up flow, then API returns | HH-015 | Potential |
| `NullPointerException` (`!!`) | 138 lines, e.g. `ImageVideoConverter` `customMusicUrl!!`, `ChatFragment` `currentPlayer!!`, `Preferences` `context!!`, `TokenInterceptor` `appContext!!` | Null in callbacks or cold-start race | HH-030, HH-012 | Potential |
| `NullPointerException` | `SoundService.onCreate()` uses `getRingtone()` result unchecked | Device without default ringtone | HH-013 | Potential |
| `IllegalStateException` (Fragment not attached) | `requireContext()` after `delay(500)` in `ChatFragment.setObserver()`, and in observers/callbacks across 66 fragments | Leave screen within the delay | HH-026 | Potential |
| `IllegalStateException` / `IllegalArgumentException` (navigation) | Delayed `navigate()` in `NotificationFragment`, `ProfileSettingFragment`; duplicate observers navigating twice | Double tap, quick back | HH-034, HH-015 | Potential |
| `UninitializedPropertyAccessException` | `Global.baseActivity` read by `BaseViewModel.onError()` | Process restored into an Activity that is not a `BaseNewActivity`, then a `BaseViewModel` error | HH-014 | Potential |
| `NumberFormatException` | `reelId.toInt()`, `postId.toInt()`, `comment_id.toInt()`, `blockedUserId.toInt()` | Empty or non-numeric id | HH-025 | Potential |
| `OutOfMemoryError` | `PostImagePagerAdapter.getCroppedFiles()` full-res decodes; `BackendMediaConverter.convertImageToJpeg()` full decode of non-JPEG images (HEIC up to 5 MB can be 48 MP) | Large photos | HH-009 | Potential |
| `IllegalStateException` (Data > 10 KB) | `PersistentMediaUploadManager.baseInput()` | Very long caption | HH-041 | Potential (caught; shows raw message) |
| `IntentReceiverLeaked` (logged, not fatal) | `SingleVideoCallActivity` `callEndBroadcast` | Any call ending | HH-016 | Confirmed (static) |
| `ForegroundServiceStartNotAllowedException` | `PersistentMediaUploadWorker.setForeground` | Retry from background on Android 12+ | HH-006 | Potential (caught, but loses media) |

Not found: `ClassCastException` risks beyond safe `as?` casts; `ConcurrentModificationException` in shared lists (adapters mutate on the main thread); `StackOverflowError` (no recursion found other than bounded UI helpers); SQL exceptions (the only SQLite helper is unused). These categories were searched but produced no specific finding; they still need device confirmation.

## 2. Scenario review

| Scenario | Assessment | IDs |
|---|---|---|
| Rapid navigation between screens | Delayed navigation and fragment-owned observers can navigate twice or from a stale destination | HH-034, HH-015 |
| Repeated button clicks | Upload Share/Next guarded by `recordingTriggered`; multi-photo Next is not guarded and blocks the UI | HH-009 |
| Multiple simultaneous API requests | Concurrent 401s each trigger logout and `startActivity` | HH-012 |
| Background and reopen | Video call ends in `onStop`; feed players keep decoders | HH-036, HH-021 |
| Rotation / configuration change | All activities locked to portrait; dark mode, locale and font-scale changes still recreate. Static state survives recreation, so the main risk is process death, not rotation | HH-022 |
| Process death and restore | Selected media held in static `UserPreference`; `Global.baseActivity` uninitialised; START_STICKY ringtone restarts | HH-022, HH-014, HH-013 |
| Empty / invalid API responses | Gson models use nullable fields widely; ViewModels wrap calls in try/catch. Main risk is `!!` and `toInt()` on fields assumed present | HH-030, HH-025 |
| Missing images and media | Upload worker validates files and fails cleanly; picker paths rely on statics | HH-022 |
| Expired session | Inconsistent; some screens never log out | HH-012 |
| Slow or unstable network | Upload retries can duplicate posts; 120 s read timeout | HH-007 |
| Server timeouts | Same | HH-007 |
| Large media | 5 MB client cap enforced in the worker; full-res decode risk in multi-photo | HH-009 |
| Low storage | Staging copies media into `filesDir` (source + rendered output + overlay PNG), and orphans are never swept; `copyTo` throws `IOException` which the worker retries 3 times, then fails | HH-023 |

## 3. ANR audit

| Source | Location | Blocking work | ID | Status |
|---|---|---|---|---|
| Input dispatch (click) | `AddReelFragment` Next → `PostImagePagerAdapter.getCroppedFiles()` | Up to 10 full-res decodes + JPEG compress | HH-009 | Confirmed (static) |
| Activity result callbacks | `HomeFragment.getVideoDuration()`, `ProfileFragment.getVideoDuration()`, `AddReelFragment` (1613, 1775), `ImageVideoConverter` (1088) | `MediaMetadataRetriever.setDataSource(context, uri)` | HH-024 | Potential |
| Main-thread disk I/O | `Preferences.setStringPreference()` uses `commit()` (19 call sites); 370 session reads with Gson parse | Synchronous prefs write and JSON parse | HH-032 | Confirmed (static), cost not measured |
| Broadcast receiver | `MyFirebaseService` runs on a background thread; `onMessageReceived` does only light work then posts to main. Call receivers in activities do short work | — | — | No finding |
| Service lifecycle | `CallForegroundService` calls `startForeground` promptly; `SoundService` plays immediately | — | HH-013 | Lifecycle issue, not ANR |
| Content provider init | Only `FileProvider` and library initialisers (WorkManager, Firebase via `androidx.startup`). Application `onCreate` is light | — | — | No finding |
| Locks / deadlocks | `@Synchronized` only in `VideoCacheManager.getCache()` and `FeedPlayer`; `FeedPlayer.warmUp` builds the cache factory on an executor and posts `ensureSlots` to main, both synchronised on the same object, short critical sections | — | — | No deadlock found |
| Thread starvation | Per-ViewModel OkHttp dispatchers add threads, but no starvation pattern found | — | HH-017 | Perf only |
| Heavy RecyclerView binds | `MessageAdapter` network call per bind (async, not blocking); `AdapterNotification` (2,067 lines) builds grouping maps; not proven to block | — | HH-018 | Needs profiling |
| Dead code | `AddReelFragment.renderVideoWithOverlaysAndUploadLegacy()` would mux video on main if re-enabled | — | HH-043 | Not reachable today |

## Device test plan

To confirm or close the items above on a device:

1. Debug build with `StrictMode.setThreadPolicy(ThreadPolicy.Builder().detectAll().penaltyLog().build())` and `VmPolicy.Builder().detectAll().penaltyLog()` in `HiHloApplication.onCreate` (debug only).
2. Developer options: "Don't keep activities" on; "Background process limit: No background processes" for process-death tests.
3. Run: incoming call (HH-003); audio call with camera denied on Android 14 (HH-011); 10-photo post on a low-end device (HH-009); voice note then back (HH-019); sign-up back-and-forth (HH-015); revoke token then open Settings and Home (HH-012); pick a Google Photos cloud video for a reel (HH-024).
4. Collect `adb logcat -b crash`, `/data/anr/` traces (`adb bugreport`), and StrictMode logs; attach to [TEST_EXECUTION_EVIDENCE.md](TEST_EXECUTION_EVIDENCE.md).
5. After release, watch Play Console Android vitals (crash rate, user-perceived ANR rate) and Crashlytics for these signatures.
