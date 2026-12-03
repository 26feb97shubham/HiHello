# Test Coverage Report (Phase 12)

## 1. Existing tests

| Source set | Files | Content |
|---|---|---|
| `app/src/test` | `ExampleUnitTest.kt` | `assertEquals(4, 2 + 2)` (template) |
| `app/src/androidTest` | none | — |
| `ucrop`, `video-trimmer` | not reviewed | — |

Effective coverage of app logic: **0%**. Test dependencies declared: JUnit 4, AndroidX JUnit, Espresso core. Not declared: MockK/Mockito, `kotlinx-coroutines-test`, `androidx.arch.core:core-testing`, `androidx.work:work-testing`, Robolectric, MockWebServer, Turbine, LeakCanary, Macrobenchmark.

The existing test was **not run** because the project cannot be configured in the audit environment (HH-029 and the blocked Android SDK; see [TEST_EXECUTION_EVIDENCE.md](TEST_EXECUTION_EVIDENCE.md)). With a single trivial test there is nothing to assess for flakiness.

## 2. Why no new tests were added in this PR

The brief asks to add tests where practical. They were not added here because none could be compiled or run in this environment, and committing unrun tests would risk a broken build and would not count as evidence. The list below is ready to implement once a build machine is available, ordered by value.

## 3. Proposed tests (priority order)

### Tier 1: JVM unit tests (fast, no device)

| # | Target | Test | Guards |
|---|---|---|---|
| T1 | `ChatViewModel` SEEN filter (after extracting a pure function) | Only messages from the friend and not yet SEEN are selected | HH-010 |
| T2 | `PersistentMediaUploadWorker` via `TestListenableWorkerBuilder` | (a) `ForegroundUpdater` throws → not a permanent failure, files kept; (b) 413 → failure with message, folder deleted; (c) `IOException` → retry until `runAttemptCount == 3`; (d) mismatched account id → no publish | HH-006, HH-008 |
| T3 | Upload queue with `WorkManagerTestInitHelper` + `TestDriver` | Job A fails, job B still runs | HH-005 |
| T4 | `ApiRepository` multipart with MockWebServer | One request per job; progress monotonic; `NO_RESPONSE` after body does not create two publishes once idempotency is added | HH-007 |
| T5 | `TokenInterceptor` / new `SessionManager` with MockWebServer | Three concurrent 401s → exactly one logout; `story-upload-status` 401 → logout | HH-012 |
| T6 | Network client factory | Release config has logging level NONE and redacts `Authorization` | HH-001 |
| T7 | Session persistence | Stored JSON contains no secret keys | HH-002 |
| T8 | `MediaUploadLimits` | File/URI size and story duration boundaries (0, 5 MiB, 5 MiB+1, 30,000 ms, 30,001 ms) | regression |
| T9 | `MultipartUtils` | Extension → MIME mapping, video/image detection, `resolveAssetType` | regression |
| T10 | `BackendMediaConverter.normalize` (Robolectric) | Pass-through for JPEG/MP4-H.264; conversion for BMP | regression |
| T11 | ID parsing helpers | Empty/non-numeric ids return null, never throw | HH-025 |
| T12 | `ViewModel` error paths with `kotlinx-coroutines-test` | Cancellation is rethrown, not posted as an error | HH-035 |

### Tier 2: Robolectric / FragmentScenario

| # | Test | Guards |
|---|---|---|
| T13 | Sign-up fragments: move to CREATED and back to RESUMED, emit a LiveData value, assert one handler call | HH-015 |
| T14 | Every `Intent(…, X::class.java)` target resolves in the merged manifest | HH-003 |
| T15 | `CallForegroundService` chooses FGS types from call type and granted permissions | HH-011 |
| T16 | `SoundService.onStartCommand` returns `START_NOT_STICKY`; null ringtone does not crash | HH-013 |

### Tier 3: Instrumentation (device/emulator)

| # | Test | Tool | Guards |
|---|---|---|---|
| T17 | 10-photo post Next under StrictMode `penaltyDeath` for disk reads | Espresso | HH-009 |
| T18 | Navigation loop × 20 (Home ↔ Reels ↔ Profile ↔ Chat) with LeakCanary instrumentation | UI Automator + `leakcanary-android-instrumentation` | HH-014, HH-015, HH-021 |
| T19 | Process death: open the reel editor, `am kill`, return | UI Automator | HH-022 |
| T20 | Upload resilience: airplane-mode toggle mid-upload | UI Automator + `svc wifi/data` | HH-005 to HH-007 |
| T21 | Fake `incoming_call` RemoteMessage delivered to `MyFirebaseService` | Instrumentation | HH-003 |

### Tier 4: Performance

| # | Test | Tool |
|---|---|---|
| T22 | Cold and warm startup | Macrobenchmark `StartupTimingMetric` |
| T23 | Home feed fling, Reels swipe | Macrobenchmark `FrameTimingMetric` |
| T24 | Baseline Profile generation | `androidx.baselineprofile` plugin |

## 4. Dependencies to add (test scopes only)

`testImplementation`: `io.mockk:mockk`, `org.jetbrains.kotlinx:kotlinx-coroutines-test`, `androidx.arch.core:core-testing`, `androidx.work:work-testing`, `org.robolectric:robolectric`, `com.squareup.okhttp3:mockwebserver` (same version as OkHttp), `app.cash.turbine:turbine`.
`androidTestImplementation`: `androidx.test.uiautomator:uiautomator`, `androidx.fragment:fragment-testing`, `com.squareup.leakcanary:leakcanary-android-instrumentation`.
`debugImplementation`: `com.squareup.leakcanary:leakcanary-android`.

Use versions compatible with AGP 8.12 / Kotlin 2.3 at the time of implementation; none of these change production dependencies.

## 5. CI suggestion

GitHub Actions on pull requests: decode `google-services.json` from a repository secret (or use a dummy one for `s3Debug`), run `./gradlew lintS3Debug testS3DebugUnitTest`, upload reports. This needs HH-029 fixed first.
