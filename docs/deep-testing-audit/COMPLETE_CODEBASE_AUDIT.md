# Complete Codebase Audit (Phase 1)

Method: static review of source, manifest, Gradle files and git history. See [TEST_EXECUTION_EVIDENCE.md](TEST_EXECUTION_EVIDENCE.md) for what could and could not be run. Issue IDs refer to [BUG_REGISTER.md](BUG_REGISTER.md).

## 1. Inventory

| Item | Value |
|---|---|
| Modules | `app`, `ucrop` (forked library), `video-trimmer` (forked library) |
| Package | `com.app.hihlo` |
| Source size | 517 Kotlin/Java files, 88,419 lines in `app/src/main` + `app/src/bunny` |
| Largest files | `ImageVideoConverter.kt` 3,511 · `AddReelFragment.kt` 3,046 · `HomeNewFragment.kt` 2,593 · `ReelsFragment.kt` 2,534 · `ProfileFragment.kt` 2,104 · `ChatFragment.kt` 2,094 · `AdapterNotification.kt` 2,067 |
| Activities | 18 classes (16 declared in the manifest, plus uCrop's; `OldIncomingCallActivity` and `OldOutgoingCallActivity` are not declared, HH-003) |
| Fragments / bottom sheets | 66 |
| ViewModels | 58 |
| RecyclerView adapters | 61 |
| Navigation graphs | `home_nav.xml`, `signup_flow_nav.xml`, `recharge_coin_nav.xml` (Safe Args) |
| Services | `MyFirebaseService` (FCM), `CallForegroundService` (camera/mic FGS), `SoundService` (ringtone), WorkManager `SystemForegroundService` (dataSync) |
| Workers | `PersistentMediaUploadWorker` (CoroutineWorker) |
| Broadcast receivers | None in the manifest; ~8 registered at runtime in call activities |
| Local storage | SharedPreferences (`Preferences` file "ContentValues", `SharedPreferenceUtil`, `ScrollPrefManager`, `SocialLinkPrefs`, `persistent_media_uploads`, comment caches); WorkManager's DB; Media3 `SimpleCache` (200 MB) in `cacheDir/video_cache`. `ReelsDatabaseManager` (SQLiteOpenHelper) exists but is never instantiated. No Room, no DataStore |
| Networking | Retrofit 3.0 + OkHttp 5.3 (`RetrofitBuilder`, 94 endpoints in `ApiService`); a second Retrofit stack in `connection/ApiServices` (12 endpoints, RxJava2 adapter, per-ViewModel client); ad-hoc `OkHttpClient()` in `MessageAdapter`, `ImageVideoConverter`, `PersistentMediaUploadWorker`; separate Retrofit for FCM and for a music API |
| Firebase | Auth, Firestore (chat, recent chats), Realtime Database dependency, Messaging, Crashlytics |
| Media | Media3 ExoPlayer/Transformer/Effect 1.6.1, CameraX 1.4.0, Glide 5, Coil 2 (SVG), PhotoEditor, uCrop, AWS S3 SDK, Bunny Stream SDK (bunny flavor) |
| Calls / payments | Agora full SDK 4.5.0, Razorpay 1.6.40 |
| DI | None. Objects are created inline (`ApiRepository()` per call, `RetrofitBuilder` object) |
| Flavors | `s3` and `bunny` (dimension `uploader`) |
| Build | AGP 8.12.3, Kotlin 2.3.20, compile/target SDK 36, min SDK 29, Java 17, data binding, kapt, release `isMinifyEnabled = false` |

## 2. Architecture as built

```
Activity (Base*Activity, data binding)
  └─ Fragments (BaseFragment / BaseNewFragment, nav graphs)
       ├─ ViewModels ──► ApiRepository() ──► RetrofitBuilder.apiService (shared OkHttp)
       │        └─ BaseViewModel ──► ApiServices.create() (new OkHttp per VM, BODY logs)
       ├─ Static state: RTVariable, UserPreference, Global, HiHloApplication.appContext
       ├─ Firestore listeners (ChatViewModel)
       └─ Upload: AddReelViewModel / ImageVideoConverter
                    └─ PersistentMediaUploadManager ──► WorkManager ──► PersistentMediaUploadWorker
                                                                         ├─ BackgroundVideoRenderer (Media3 Transformer)
                                                                         ├─ BackendMediaConverter
                                                                         └─ ApiRepository multipart + ProgressRequestBody
```

The code is MVVM in name: ViewModels expose `LiveData<Resources<T>>`, but Fragments still hold large amounts of logic (several above 2,000 lines), and cross-screen communication runs through mutable static fields polled on timers.

## 3. Findings by Phase 1 category

| # | Category | Findings | IDs |
|---|---|---|---|
| 1 | Incorrect architectural patterns | Cross-screen signalling via ~300 writes to static `RTVariable` fields, polled every 0.5 to 1 s. Activity stored statically in `Global` and used by ViewModels to show UI. Business logic inside Fragments (S3 upload, muxing, Firestore writes). | HH-020, HH-014, HH-042 |
| 2 | Duplicate or redundant implementations | Two Retrofit stacks with different interceptors; seven copies of S3 upload code; four "Old*" call activities alongside current ones; two `getVideoDuration` copies; two image loaders (Glide and Coil); RxJava2 adapter kept for one interface. | HH-017, HH-042, HH-043 |
| 3 | Unnecessary object creation | New OkHttp client per BaseViewModel and per chat-row HEAD request; new `ApiRepository()` per call; `Gson()` per preference read (370 session reads); new `Handler(Looper.getMainLooper())` per post (86 sites). | HH-017, HH-018, HH-032 |
| 4 | Improper lifecycle handling | Fragment-owned observers (16); Fragment `lifecycleScope` instead of view scope (17); receivers not unregistered; video call ended in `onStop`; delayed navigation without checks. | HH-015, HH-026, HH-016, HH-036, HH-034 |
| 5 | Memory-intensive operations | Full-resolution decode of up to 10 images; `largeHeap="true"`; up to 5 ExoPlayers; whole error bodies buffered. | HH-009, HH-021, HH-033 |
| 6 | Main-thread blocking | Multi-photo crop/compress; `MediaMetadataRetriever` on content URIs; synchronous `commit()` in `Preferences.setStringPreference`; repeated Gson parsing. | HH-009, HH-024, HH-032 |
| 7 | Incorrect coroutine scope usage | Unscoped `CoroutineScope(Dispatchers.Main)` in ChatFragment timer and call activities; process-wide scopes in `AddReelViewModel`/`ImageVideoConverter` that capture the Activity; `catch (Exception)` swallowing cancellation. | HH-019, HH-035, see threading report |
| 8 | Improper context references | `SharedPreferenceUtil` singleton keeps the first Activity; `Global.baseActivity`; `HiHloApplication.appContext!!` used from OkHttp threads. | HH-014, HH-012 |
| 9 | Potential memory retention | `FeedPlayer.owner` static ViewHolder; leaked receivers; observers holding destroyed bindings. | HH-021, HH-016, HH-015 |
| 10 | Unnecessary background processes | Reels API every 15 s; 3 polling loops; START_STICKY ringtone and call services. | HH-020, HH-013 |

## 4. Gradle and dependency review

| Observation | Risk | Note |
|---|---|---|
| `gradle-wrapper.jar` missing, `gradlew` not executable | Build cannot start from a clean clone | HH-029 (reproduced) |
| Release `isMinifyEnabled = false` | Larger APK, readable bytecode, logs shipped | HH-039 |
| `resolutionStrategy.force("com.razorpay:checkout:1.6.40")` | Pins an old Razorpay SDK; check for security advisories before release | P4 note, not a register entry |
| Media3 1.6.1 for exoplayer/effect/datasource, catalog version also 1.6.1 | Consistent | OK |
| CameraX 1.4.0 hard-coded outside the version catalog | Drift risk | P4 note |
| RxJava2 + `adapter-rxjava2` only used for the call adapter factory on `ApiServices` (all methods are `suspend`) | Dead dependency weight | P4 note |
| `kapt` plugin applied | Slower builds; no annotation processors other than data binding found | P4 note |
| `splits.abi` with universal APK | Fine for Play App Bundle builds | OK |
| No `debugImplementation` LeakCanary, no StrictMode setup, no test libraries (MockK, coroutines-test, work-testing, Robolectric) | No safety net | HH-028 |

No dependency upgrades are recommended as part of this audit. None of the findings require one.

## 5. Manifest review

| Item | Finding |
|---|---|
| Exported components | Only `MainActivity` (launcher). Verify* activities have no intent filters, so they default to not exported. OK |
| `allowBackup` | `false`. OK |
| `usesCleartextTraffic` | `true` app-wide (HH-027) |
| `largeHeap` | `true`. Masks memory problems; keep until HH-009 and HH-021 are fixed |
| `requestLegacyExternalStorage` | Ignored on API 30+; harmless |
| `screenOrientation="portrait"` on all screens | Avoids most rotation recreation, but process death and dark-mode/locale/font-scale changes still recreate Activities |
| Undeclared activities | `OldIncomingCallActivity` (used), `OldOutgoingCallActivity` (not used via Intent) (HH-003) |
| FileProvider | Broad paths (HH-038) |
| Foreground service types | `dataSync` (WorkManager) and `camera|microphone` (calls) declared; audio calls request camera type too (HH-011) |
| Permissions | `READ_PHONE_STATE`, `RECEIVE_BOOT_COMPLETED`, `BLUETOOTH_SCAN` without clear use (HH-044); `POST_NOTIFICATIONS` only via library merge (HH-046) |

## 6. Risk heat map

| Component | Crash | ANR | Leak | Data | Security | Overall |
|---|---|---|---|---|---|---|
| Login / session (`connection/`, `TokenInterceptor`, `Preferences`) | Med | Low | Med | Med | **High** | **High** |
| Calls (`calling/`, `MyFirebaseService`, `SoundService`) | **High** | Low | Med | Low | Med | **High** |
| Uploads (`upload/`, `AddReelViewModel`, `ImageVideoConverter`) | Med | Med | Low | **High** | Med | **High** |
| Post creation (`AddReelFragment`, `PostImagePagerAdapter`) | Med | **High** | Med | Low | Low | **High** |
| Chat (`ChatFragment`, `ChatViewModel`, `MessageAdapter`) | Med | Low | Med | **High** | Low | **High** |
| Feed / Reels playback (`PostsAdapter`, `ReelsFragment`, players) | Med | Low | Med | Low | Low | Medium |
| Sign-up flow fragments | Med | Low | Med | Low | Med | Medium |
| Notifications screen | Low | Low | Low | Low | Med (token log) | Low (recent fixes in #25/#26) |
| Profile / settings | Med | Med | Low | Low | Low | Medium |
