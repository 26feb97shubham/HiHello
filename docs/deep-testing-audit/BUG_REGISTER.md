# Bug Register

Audit date: 2026-12-03. Code audited: `main` at commit `8a09576` (after PRs #23 to #26).

## How to read this register

**Verification status** uses four values. Nothing in this register was reproduced on a device or emulator, because none was available (see [TEST_EXECUTION_EVIDENCE.md](TEST_EXECUTION_EVIDENCE.md)).

| Status | Meaning |
|---|---|
| Confirmed (executed) | Reproduced by running a command in this audit. |
| Confirmed (static) | The defect is certain from the code or config alone. The runtime symptom has not been observed. |
| Potential (static) | The code allows the failure, but it depends on device, OS version, timing or backend behaviour. Needs device verification. |
| Partly fixed | An earlier fix covers the main case. A residual risk remains. |

**Severity**: P0 critical, P1 high, P2 medium, P3 low, P4 informational (definitions in the brief).

"Actual behaviour" is recorded only when reproduced. For every entry below it is "Not reproduced in this audit (no device)", so that line is omitted and implied.

Already fixed and not repeated here: feed carousel scrolling (#23), upload blur with percentage (#24), profile refresh after delete (#25), notification swipe to delete (#26). The grouped notification delete still needs a backend change and is tracked outside this register.

## Summary table

| ID | Sev | Area | Title | Status |
|---|---|---|---|---|
| HH-001 | P0 | Security | Login and signup traffic (password, auth token, cloud and payment secrets) logged at BODY level in release | Confirmed (static) |
| HH-002 | P0 | Security | Backend ships S3, Bunny, Razorpay and Agora secrets to the app; stored in plain SharedPreferences | Confirmed (static) |
| HH-003 | P0 | Crash | Incoming-call screen `OldIncomingCallActivity` is not declared in the manifest | Confirmed (static) |
| HH-004 | P1 | Security | Bearer, Agora and FCM tokens and full push payloads logged in release | Confirmed (static) |
| HH-005 | P1 | Upload | A failed upload cascades failure to every queued upload behind it | Confirmed (static) |
| HH-006 | P1 | Upload | Worker `setForeground` refusal on Android 12+ is treated as a permanent failure and deletes the staged media | Potential (static) |
| HH-007 | P1 | Upload | Retry after a lost response can publish the same post, reel or story twice | Potential (static) |
| HH-008 | P1 | Upload / data | Queued uploads publish under whichever account is active when the worker runs | Potential (static) |
| HH-009 | P1 | ANR / memory | Multi-photo "Next" decodes up to 10 full-resolution images on the main thread and leaks the streams | Confirmed (static) |
| HH-010 | P1 | Data / battery | Chat marks every message as SEEN on every snapshot, rewriting all fields, including the user's own messages | Confirmed (static) |
| HH-011 | P1 | Crash | Audio calls start a camera-type foreground service; Android 14+ throws if camera permission is missing | Potential (static) |
| HH-012 | P1 | Auth | 401 handling is inconsistent; several endpoints never log out; ErrorUtil "logout" clears the wrong store | Confirmed (static) |
| HH-013 | P2 | Lifecycle | Ringtone service is START_STICKY and can ring forever after process death | Potential (static) |
| HH-014 | P2 | Memory | Static Activity references in `Global` and `SharedPreferenceUtil` | Confirmed (static) |
| HH-015 | P2 | Lifecycle / memory | 16 LiveData observers bound to the Fragment instead of its view | Confirmed (static) |
| HH-016 | P2 | Security / memory | Call-end receiver exported in outgoing calls; never unregistered in SingleVideoCallActivity | Confirmed (static) |
| HH-017 | P2 | Network / perf | A new OkHttpClient and Retrofit per BaseViewModel instance | Confirmed (static) |
| HH-018 | P2 | Network / leak | Chat document rows fire a HEAD request per bind on a new client, never close the response, and discard the result | Confirmed (static) |
| HH-019 | P2 | Crash | Voice-note timer outlives the chat view and dereferences a null binding | Potential (static) |
| HH-020 | P2 | Battery | Reels re-fetches every 15 s while visible; Home, Reels and Followers poll static flags 1 to 2 times a second | Confirmed (static) |
| HH-021 | P2 | Memory / media | Up to 5 ExoPlayer instances alive at once; feed players never released; static ViewHolder reference | Potential (static) |
| HH-022 | P2 | State | Media selection lives in static objects and is lost on process death | Potential (static) |
| HH-023 | P2 | Storage | Upload job folders in filesDir are never swept after cancel, cascade failure or app update | Confirmed (static) |
| HH-024 | P2 | ANR | MediaMetadataRetriever on content URIs on the main thread | Potential (static) |
| HH-025 | P2 | Crash | Unchecked `toInt()` on IDs | Potential (static) |
| HH-026 | P2 | Crash | `requireContext()` / `requireActivity()` after delays and in async callbacks | Potential (static) |
| HH-027 | P2 | Security | Cleartext HTTP allowed app-wide | Confirmed (static) |
| HH-028 | P2 | Testing | No meaningful automated tests | Confirmed (static) |
| HH-029 | P3 | Build | Gradle wrapper jar missing and `gradlew` not executable | Confirmed (executed) |
| HH-030 | P3 | Crash | 138 lines with `!!` | Potential (static) |
| HH-031 | P3 | Data | Edit profile gender can be sent as "null" | Partly fixed |
| HH-032 | P3 | Perf | LoginResponse JSON re-parsed with Gson 370 times, mostly on the main thread | Confirmed (static) |
| HH-033 | P3 | Network / UX | Global interceptor toasts every 400/402/403/404 and buffers whole error bodies | Confirmed (static) |
| HH-034 | P3 | Navigation | Delayed navigation through Handler without lifecycle checks | Potential (static) |
| HH-035 | P3 | Coroutines | `catch (Exception)` swallows CancellationException; 490 generic catches hide crashes | Confirmed (static) |
| HH-036 | P3 | Calls | Video call ends in `onStop` even though PiP is declared | Potential (static) |
| HH-037 | P3 | Storage | `persistent_media_uploads` prefs gain one key per upload forever | Confirmed (static) |
| HH-038 | P3 | Security | FileProvider exposes external Download/ and the whole cache dir | Confirmed (static) |
| HH-039 | P3 | Build | Release build has minify off and ships ~1,000 log calls | Confirmed (static) |
| HH-040 | P3 | Upload | Worker music download: default client, no size cap | Confirmed (static) |
| HH-041 | P3 | Upload | Very long captions can exceed WorkManager's 10 KB input limit | Potential (static) |
| HH-042 | P4 | Architecture | Seven copies of S3 upload code in Fragments | Confirmed (static) |
| HH-043 | P4 | Maintainability | Dead code that would be dangerous if re-enabled | Confirmed (static) |
| HH-044 | P4 | Privacy | Permissions declared but not used by app code | Potential (static) |
| HH-045 | P4 | UI | Custom-view Toasts (deprecated, suppressed from background on API 30+) | Confirmed (static) |
| HH-046 | P4 | Manifest | POST_NOTIFICATIONS relies on a library manifest merge | Confirmed (static) |

Count: 3 P0, 9 P1, 16 P2, 13 P3, 5 P4 (46 total). 1 confirmed by execution, 28 confirmed statically, 16 potential, 1 partly fixed.

---

## P0 – Critical

### HH-001 Login and signup traffic logged at BODY level in release builds
- **Severity**: P0 (security)
- **File / method**: `app/src/main/java/com/app/hihlo/connection/ApiServices.kt`, `ApiServices.create()` (lines ~46-51); logger `utils/Logger.kt` `logD()`
- **Root cause**: `HttpLoggingInterceptor.Level.BODY` is set unconditionally, and `logD()` writes with `Log.d` in every build type. `RetrofitBuilder` correctly gates its own logger on `BuildConfig.DEBUG`, but this second client does not.
- **Technical explanation**: `BaseViewModel.apiService` uses this client. `SignUpToHomeViewModel` (login, social login, signup, OTP, reset password), `SettingViewModel` and `MainViewModel` extend `BaseViewModel`. Every request and response body therefore reaches logcat, including the password on login and the `LoginResponse` that carries `authToken`, S3 keys, Bunny keys, `RAZOR_PAY_SECRET` and `AGORA_APP_CERTIFICATE` (see HH-002).
- **Reproduction**: Install a release build, run `adb logcat -s HiHlo`, sign in. Expect `okhttp:: {"payload":{"authToken":...` lines.
- **Expected**: No request or response bodies are logged in release.
- **Impact**: Anyone with logcat access (USB debugging, bug-report zips, OEM log collectors, rooted devices) can take over the account and the shared cloud/payment credentials.
- **Recommended solution**: Set the level to `if (BuildConfig.DEBUG) BASIC else NONE`, add `redactHeader("Authorization")`, and gate `logD` on `BuildConfig.DEBUG`. Better, make `BaseViewModel` reuse the single `RetrofitBuilder` client (also fixes HH-017).
- **Regression test**: JVM unit test that builds the client via a factory and asserts the logging interceptor level is NONE when `debug=false`; a lint/detekt rule forbidding `Level.BODY` outside debug source sets.
- **Verification status**: Confirmed (static).

### HH-002 Long-lived cloud and payment secrets delivered to and stored on the device
- **Severity**: P0 (security, needs a backend change)
- **File / method**: `ui/signUpToHome/SignUpToHomeModel.kt` data classes `S3Detail`, `BunnyDetail`, `RazorPayDetails`, `AgoraDetails`; `preferences/Preferences.kt` `setCustomModelPreference()`; `utils/AccountSessionManager.kt` `saveSession()`; consumers in `upload/UploaderFactory.kt`, `upload/S3Uploader.kt`, and seven Fragments that build `BasicAWSCredentials` (`AddReelFragment`, `ContactUsFragment`, `EditProfileNewFragment`, `PhoneOtpFragment`, `ChatFragment`, `SearchNewFragment`, `HomeFragment`).
- **Root cause**: The login API returns the S3 access/secret key, Bunny storage and stream API keys, the Razorpay secret and the Agora app certificate. The app saves the whole `LoginResponse` as JSON in a MODE_PRIVATE SharedPreferences file (named "ContentValues"), and a copy for every saved account in `SAVED_ACCOUNTS_LIST`, which survives a 401 logout.
- **Technical explanation**: Any extracted APK runtime, rooted device, or log leak (HH-001) yields credentials that work against the company's storage and payment accounts for all users. The Razorpay secret and Agora certificate are server-side-only by design.
- **Reproduction**: Sign in, then inspect `/data/data/com.app.hihlo/shared_prefs/ContentValues.xml` on a debuggable build or rooted device.
- **Expected**: The client holds only short-lived, user-scoped credentials (pre-signed upload URLs or STS tokens; Agora RTC tokens generated by the server).
- **Impact**: Full read/write/delete of the media bucket, abuse of payment and calling accounts, cost exposure.
- **Recommended solution**: Backend: stop returning these fields; issue pre-signed PUT URLs (S3) or per-upload signed URLs (Bunny), and keep Razorpay secret and Agora certificate server-side. Rotate all exposed keys after the change. Client: remove the fields from the models, and stop persisting `LoginResponse` wholesale (store only the token, preferably with EncryptedSharedPreferences or a Keystore-wrapped key). Do not change the API contract without backend agreement.
- **Regression test**: Unit test that serialises the stored session and asserts no key named `SECRET`, `API_KEY`, `CERTIFICATE` is present.
- **Verification status**: Confirmed (static). Reported earlier; still present.

### HH-003 Incoming-call Activity is not declared in the manifest
- **Severity**: P0 (crash in a core feature)
- **File / method**: `utils/MyFirebaseService.kt` `inviteForVideoCall()` → `CommonUtils.launchActivityWithBundle(OldIncomingCallActivity::class.java, …)` (line ~144); also `ui/calling/CallForegroundService.kt` lines 107 and 121 (notification PendingIntents) and `ui/chat/fragment/ChatListFragment.kt` line 686.
- **Root cause**: `com.app.hihlo.ui.calling.activity.OldIncomingCallActivity` (file `OldIncommingCallActivity.kt`) has no `<activity>` entry in `app/src/main/AndroidManifest.xml`. `git log` shows no version of the manifest ever declared it, and no library manifest declares it.
- **Technical explanation**: `startActivity` with an undeclared component throws `ActivityNotFoundException`. In `MyFirebaseService.onMessageReceived` nothing catches it, so the FCM service crashes the process when a `type=incoming_call` push arrives. A notification tap that targets it silently fails.
- **Reproduction**: Sign in on device A, call from device B. Expect a crash with `ActivityNotFoundException: Unable to find explicit activity class {com.app.hihlo/com.app.hihlo.ui.calling.activity.OldIncomingCallActivity}` in logcat.
- **Expected**: The incoming-call screen opens (or a full-screen-intent call notification shows when the app is in the background).
- **Impact**: Every incoming call push crashes the app; calls cannot be received.
- **Recommended solution**: Declare the activity (non-exported, `showWhenLocked`/`turnScreenOn`, portrait) or point the three call sites at the declared `SingleVideoCallActivity` if that is the intended incoming screen. Separately, Android 10+ blocks background activity starts, so incoming calls should post a `CATEGORY_CALL` notification with a full-screen intent (and declare `USE_FULL_SCREEN_INTENT`) instead of calling `startActivity` from the FCM service.
- **Regression test**: Robolectric test that resolves every Activity class referenced in `Intent(…, X::class.java)` against the merged manifest; instrumentation test that delivers a fake `incoming_call` RemoteMessage.
- **Verification status**: Confirmed (static). Not run on a device; if the backend never sends `incoming_call`, the crash will not occur, so please confirm on a device.

---

## P1 – High

### HH-004 Auth, Agora and FCM tokens logged in release
- **Severity**: P1 (security)
- **Files**: `ui/home/fragment/HomeFragment.kt:237` (logs `authToken`), `ui/home/fragment/NotificationFragment.kt:1161` ("TOKEN = Bearer …"), `utils/MyFirebaseService.kt:46` (FCM token), `:61` (entire RemoteMessage as JSON), `:73` and `:180` (Agora token and channel), `ui/calling/activity/SingleVideoCallActivity.kt:305,902`, `OutgoingVideoCallActivity.kt:1070`, `OldIncommingCallActivity.kt:298,895`, `OldOutgoingCallActivity.kt:995`, `ui/reels/fragment/ReelsFragment.kt:1869` and `ui/chat/fragment/ChatFragment.kt:748` (Agora token response as JSON).
- **Root cause**: Plain `Log.*` calls with secrets; only 1 `BuildConfig.DEBUG` check exists in the codebase.
- **Reproduction**: Release build, `adb logcat | grep -i token`, open Home and Notifications, place a call.
- **Expected**: No tokens in logs.
- **Impact**: Session hijack and call eavesdropping (Agora token + channel name is enough to join).
- **Recommended solution**: Delete these lines; route remaining logs through a debug-only logger; add R8 `-assumenosideeffects` for `android.util.Log` in release once minify is enabled (HH-039).
- **Regression test**: Lint/grep CI check rejecting `Log.*(… [Tt]oken …)`.
- **Verification status**: Confirmed (static). Reported earlier; still present.

### HH-005 One failed upload fails every upload queued behind it
- **Severity**: P1 (upload failures, storage leak)
- **File / method**: `upload/PersistentMediaUploadManager.kt` `enqueueWork()` (lines 225-245)
- **Root cause**: All jobs share one unique chain (`home_media_upload_queue`) with `ExistingWorkPolicy.APPEND_OR_REPLACE`. In WorkManager, when a work request ends FAILED or CANCELLED, all work that depends on it is marked FAILED/CANCELLED without running. `APPEND_OR_REPLACE` only helps if the predecessor has already failed at enqueue time.
- **Technical explanation**: User queues story A then post B. A fails permanently (for example a 5 MB limit or a server rejection). B is marked FAILED without `doWork()` running: no `KEY_ERROR` output, so Home shows the generic "Media upload failed" toast, and B's staged files in `filesDir/media_upload_jobs/<id>` are never deleted because only the worker deletes them.
- **Reproduction**: Airplane mode off; queue an oversize video (fails validation in the worker) and immediately queue a valid photo. Observe both report failure; inspect `files/media_upload_jobs/`.
- **Expected**: Each upload succeeds or fails on its own.
- **Impact**: Lost uploads and growing private storage.
- **Recommended solution**: Keep serial execution but don't chain: enqueue each job as its own unique work (`media_upload_<jobId>`) and serialise inside the worker with a process-wide `Mutex`, or keep APPEND but have the worker return `success()` with an error flag for business failures. Add a sweeper (HH-023).
- **Regression test**: `work-testing` (`TestDriver`) test: enqueue A (forced failure) then B; assert B runs and succeeds.
- **Verification status**: Confirmed (static), based on documented WorkManager chaining semantics.

### HH-006 Foreground start refusal turns a transient condition into permanent upload loss
- **Severity**: P1
- **File / method**: `upload/PersistentMediaUploadWorker.kt` `doWork()` (`setForeground(createForegroundInfo())` at the top of the try block, generic `catch (error: Exception)` at the end)
- **Root cause**: On Android 12+ `setForeground` can throw `ForegroundServiceStartNotAllowedException` (an `IllegalStateException`) when the worker starts while the app is in the background, which is common for retries after network returns. That exception is caught by the generic handler and becomes `permanentFailure()`, which deletes the staged media.
- **Reproduction**: Android 12+ device. Queue a video upload, cut network, background the app, wait > 1 minute, restore network so the retry runs with no visible activity. Watch for the failure toast and the job folder being deleted.
- **Expected**: The upload continues without a foreground notification, or is retried later.
- **Impact**: Silent loss of user media.
- **Recommended solution**: Wrap `setForeground` in its own try/catch and continue without foreground on failure; or mark requests `setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)` and implement `getForegroundInfo()`. Never map an unknown exception to deletion of user media; prefer `retry()` up to the cap.
- **Regression test**: Worker unit test with a `ForegroundUpdater` that throws; assert result is not failure and files remain.
- **Verification status**: Potential (static). Requires an Android 12+ device.

### HH-007 Retries can publish duplicate posts, reels or stories
- **Severity**: P1 (data integrity)
- **File / method**: `upload/PersistentMediaUploadWorker.kt` `doWork()` `catch (error: IOException)` → `Result.retry()`; `network_call/RetrofitBuilder.kt` client (OkHttp default `retryOnConnectionFailure = true`, 120 s read timeout)
- **Root cause**: A multipart POST that the server fully received and committed can still surface as `IOException` (read timeout, connection reset while reading the response). The worker retries the whole publish. No idempotency key is sent.
- **Reproduction**: Throttle downlink with a proxy (e.g. Charles) so the response takes > 120 s after the upload completes; observe two identical posts on the profile.
- **Expected**: At most one post per job.
- **Impact**: Duplicate content visible to followers.
- **Recommended solution**: Send the job UUID as an idempotency header or multipart field and have the backend dedupe (contract addition: needs backend agreement). Short of that, before retrying a publish that may have reached the server, query the user's latest items for the caption/time to detect a prior success.
- **Regression test**: MockWebServer test with `SocketPolicy.NO_RESPONSE` after body; assert one publish request per job id, or that the retry carries the same key.
- **Verification status**: Potential (static).

### HH-008 Queued uploads publish under the account active at run time
- **Severity**: P1 (data integrity / privacy)
- **File / method**: `upload/PersistentMediaUploadWorker.kt` `doWork()` reads `LOGIN_DATA` when it runs; `utils/AccountSessionManager.kt` `activateSession()`; logout paths in `network_call/TokenInterceptor.kt` and settings.
- **Root cause**: The job stores no account identity. Nothing cancels `TAG_HOME_MEDIA_UPLOAD` work on logout or account switch.
- **Reproduction**: With two saved accounts, queue a video on account A while offline, switch to account B, go online. The video is published by B.
- **Expected**: Uploads belong to the account that created them, or are cancelled on switch/logout.
- **Impact**: Content posted to the wrong account.
- **Recommended solution**: Store the `userId` in the job input and fail (or hold) if the active user differs; cancel all upload work by tag on logout.
- **Regression test**: Worker unit test with mismatched stored and active user ids.
- **Verification status**: Potential (static).

### HH-009 Multi-photo "Next" does heavy image work on the main thread
- **Severity**: P1 (ANR, OOM, FD leak)
- **File / method**: `ui/reels/adapter/PostImagePagerAdapter.kt` `getCroppedFiles()` (line 113, decode at 134), called from `ui/reels/fragment/AddReelFragment.kt` `btnNext` click listener (line ~742)
- **Root cause**: For up to 10 selected photos it calls `BitmapFactory.decodeStream(contentResolver.openInputStream(uri))` with no `inSampleSize`, crops, and JPEG-compresses each one, all inside the click handler. The `InputStream` is never closed.
- **Technical explanation**: A 12 MP photo decodes to ~48 MB ARGB_8888; 10 photos take several seconds on mid-range devices, well past the 5 s input-dispatch ANR threshold. `largeHeap="true"` only delays OOM. Each unclosed stream holds a file descriptor until GC.
- **Reproduction**: Select 10 camera photos for a post, tap Next. Watch for "Application Not Responding" or a long freeze.
- **Expected**: UI stays responsive; a progress indicator shows while files are prepared off the main thread.
- **Impact**: ANRs and OOM crashes on the post-creation path.
- **Recommended solution**: Move `getCroppedFiles` into `viewLifecycleOwner.lifecycleScope.launch(Dispatchers.Default)`; decode with bounds + `inSampleSize` (or `ImageDecoder` with `setTargetSize`) to the max upload dimension; use `openInputStream(uri)?.use {}`; disable Next while running.
- **Regression test**: Instrumentation test with StrictMode `detectDiskReads/detectCustomSlowCalls` + `penaltyDeath` on the Next action; unit test that the helper closes its streams (fake ContentResolver).
- **Verification status**: Confirmed (static).

### HH-010 Chat rewrites every message as SEEN on every snapshot
- **Severity**: P1 (data integrity, Firestore cost, battery)
- **File / method**: `ui/chat/view_model/ChatViewModel.kt` `startMessagesListener()` (line 508, call at 526) and `changeSentStatus()` (line 540)
- **Root cause**: The guard `if (sender != userId && statusSent != SEEN)` is commented out. On every snapshot, for every message in the conversation, the app issues an `update()` to the other user's copy that rewrites `sender`, `receiver`, `message`, `time` with `toString()` values and sets `statusSent=SEEN`.
- **Technical explanation**: Opening a 500-message chat costs 500 writes, and each new message costs another 500. The user's own sent messages are marked SEEN in the friend's copy even if the friend has not read them. Null fields become the literal string "null".
- **Reproduction**: Open a long chat and watch Firestore usage in the console; send one message and count writes. Check that a message you sent shows "seen" on the receiver's copy immediately.
- **Expected**: Only messages received by the current user and not yet SEEN are updated, with `update("statusSent", "SEEN")` only, batched.
- **Impact**: Wrong read receipts, possible data corruption, high Firestore bills, battery and data use.
- **Recommended solution**: Restore the guard, update only `statusSent`, and use a `WriteBatch`; skip snapshots with `metadata.hasPendingWrites()`.
- **Regression test**: Unit test of the filtering function (pure Kotlin) given a list of messages and the current user id.
- **Verification status**: Confirmed (static).

### HH-011 Audio calls start a camera-type foreground service
- **Severity**: P1 (crash on Android 14+)
- **File / method**: `ui/calling/CallForegroundService.kt` `startForegroundServiceWithNotification()` (lines ~174-180)
- **Root cause**: `startForeground(…, FOREGROUND_SERVICE_TYPE_MICROPHONE or FOREGROUND_SERVICE_TYPE_CAMERA)` is used for all calls. From Android 14 (targetSdk 34+, this app targets 36) the system throws `SecurityException` if the app lacks the runtime permission for any requested type.
- **Reproduction**: Android 14 device, deny camera permission, accept microphone, start an audio call.
- **Expected**: Audio calls use only the microphone type; the camera type is added only for video calls with permission granted.
- **Impact**: Crash at call start for users who declined camera.
- **Recommended solution**: Choose types from `callType` and granted permissions; consider `FOREGROUND_SERVICE_TYPE_PHONE_CALL` with the matching permission.
- **Regression test**: Robolectric/instrumented test of the type-selection helper.
- **Verification status**: Potential (static). Needs an Android 14+ device.

### HH-012 Inconsistent 401 (expired session) handling
- **Severity**: P1 (auth)
- **Files / methods**: `network_call/TokenInterceptor.kt` `intercept()`; `utils/ErrorUtil.kt` `handlerGeneralError()` (401 branch with `//TODO Logout`); `utils/SharedPreferenceUtil.kt` `logoutUser()`; `connection/ApiServices.kt` (client has no TokenInterceptor).
- **Root cause**:
  1. The interceptor ignores 401 for any URL containing `status` or `coin-details`. "status" matches five endpoints: `get-all-status-temp`, `user-to-creator-status`, `story-upload-status`, `live-status`, `update-call-status`.
  2. The `ApiServices` client (login/signup/settings view models) has no `TokenInterceptor`, so its 401s go to `ErrorUtil`, whose "logout" clears `SharedPreferenceUtil` (file `AppConstants.PREFERENCE_NAME`), not the real session in `Preferences` (file "ContentValues"). The user stays "logged in" with a dead token.
  3. The interceptor performs logout (prefs clear + `startActivity`) on an OkHttp worker thread; N parallel 401s start the sign-in screen N times.
  4. `HiHloApplication.appContext!!` in the interceptor can NPE in a cold-start race.
- **Reproduction**: Revoke the token server-side, open Settings or a story screen: no logout. Open Home (several parallel calls): sign-in screen opens more than once.
- **Expected**: Any 401 from an authenticated endpoint triggers exactly one logout on the main thread.
- **Impact**: Users stuck on broken screens; duplicated navigation.
- **Recommended solution**: Single `SessionManager.onUnauthorized()` guarded by an `AtomicBoolean`, posting to main; match ignored endpoints by exact path; add the interceptor to all authenticated clients; delete the `ErrorUtil` 401 branch.
- **Regression test**: MockWebServer test returning 401 to three concurrent calls; assert one logout callback.
- **Verification status**: Confirmed (static). Reported earlier; root causes now itemised.

---

## P2 – Medium

### HH-013 Ringtone service can ring forever after process death
- **File / method**: `utils/SoundService.java` `onStartCommand()` returns `1` (START_STICKY); `onCreate()` uses `RingtoneManager.getRingtone()` without a null check.
- **Root cause**: If the process is killed while ringing, the system recreates the service with a null intent and `r.play()` loops with no call UI to stop it. `getRingtone` returns null on some devices (no default ringtone) → NPE.
- **Reproduction**: Start an outgoing call, `adb shell am kill com.app.hihlo` from another shell while it rings.
- **Expected**: Return `START_NOT_STICKY`; null-check the ringtone; stop on task removal.
- **Regression test**: Robolectric service test asserting the return value.
- **Status**: Potential (static).

### HH-014 Static Activity references
- **Files / methods**: `HiHloApplication.kt` `object Global` (`lateinit var baseActivity: Activity`, `progressDialog`); `utils/SharedPreferenceUtil.kt` singleton storing the first `Context` passed (`BaseNewActivity.onCreate` passes `this`); `base/BaseViewModel.kt` `onError()` and `showToast()`.
- **Root cause**: Static fields hold Activities. `Global.baseActivity` is only set by `BaseNewActivity` (MainActivity, SignupFlowActivity), so while HomeActivity runs it still points to a finished MainActivity/SignupFlowActivity, and view-model errors try to show dialogs and toasts on it. If a `BaseViewModel` error fires before any `BaseNewActivity` exists (process restore straight into another activity), `lateinit` throws `UninitializedPropertyAccessException`.
- **Reproduction**: LeakCanary: open the app, sign in (SignupFlow → Home), rotate or navigate; LeakCanary should report `SignupFlowActivity` retained via `Global.baseActivity`.
- **Expected**: No static Activity references; errors delivered to the current UI via state.
- **Recommended solution**: Use `applicationContext` in `SharedPreferenceUtil`; replace `Global` with UI state (`SingleLiveEvent`/`SharedFlow`) observed by the screen.
- **Regression test**: LeakCanary in debug + an instrumentation test that finishes the first activity and asserts no retention (`leakcanary-android-instrumentation`).
- **Status**: Confirmed (static).

### HH-015 LiveData observed with the Fragment as owner
- **Files**: 16 sites, e.g. `ui/signUpToHome/SigninFragment.kt:68,89`, `RegistrationFragment.kt:281,295,319`, `OtpFragment.kt:60,68`, `AddDetailsFragment.kt:45`, `SelectInterestFragment.kt:41,56`, `GetStartedFragment.kt:171,197`, `ForgotPasswordFragment.kt:27`, `NewPasswordFragment.kt:56`, `AddCountryFragment.kt:55`, `ui/profile/fragment/ChangePasswordFragment.kt:32`.
- **Root cause**: `observe(this)` inside view setup. When the fragment returns from the back stack, a second observer is added; the old one keeps a reference to the destroyed binding (e.g. `AddDetailsFragment.observer(viewBinding)` captures it).
- **Reproduction**: Sign-up flow: go forward a step and back twice, then trigger the API; observe double handling or a crash touching a destroyed view.
- **Recommended solution**: `observe(viewLifecycleOwner)`; enable lint check `FragmentLiveDataObserve` as error.
- **Regression test**: FragmentScenario test: `recreate()` / move to CREATED and back, trigger value, assert handler called once.
- **Status**: Confirmed (static).

### HH-016 Call broadcast receivers: exported in one screen, leaked in another
- **Files**: `ui/calling/activity/OutgoingVideoCallActivity.kt:543,549` (`RECEIVER_EXPORTED` for actions `app_background_action` and `callEnd`); `ui/calling/activity/SingleVideoCallActivity.kt:270` registers `callEndBroadcast`, unregister commented out at line 1178.
- **Root cause / impact**: Any installed app can broadcast `callEnd` and hang up the user's outgoing call. In SingleVideoCallActivity the receiver leaks (`IntentReceiverLeaked`) and holds the Activity.
- **Recommended solution**: `RECEIVER_NOT_EXPORTED` everywhere, explicit `setPackage` on sends (already done in `MyFirebaseService.callEnd()`, not for `app_background_action`); unregister in the matching lifecycle callback.
- **Regression test**: Instrumentation test sending `callEnd` from a second test APK; assert the call continues.
- **Status**: Confirmed (static).

### HH-017 New OkHttp client per BaseViewModel
- **File / method**: `base/BaseViewModel.kt` `apiService by lazy { ApiServices.create(...) }`
- **Root cause**: Each ViewModel instance builds its own `OkHttpClient` (own connection pool, dispatcher thread pool, TLS sessions) and Retrofit. Also uses `setLenient()` Gson and BODY logging (HH-001).
- **Impact**: Extra TLS handshakes, threads and memory; no shared interceptors (no TokenInterceptor, HH-012).
- **Recommended solution**: One app-wide `OkHttpClient`; derive variants with `client.newBuilder()`.
- **Status**: Confirmed (static).

### HH-018 Chat document rows: wasted HEAD request and leaked responses
- **File / method**: `ui/chat/adapter/MessageAdapter.kt` `getMimeType()` / `fetchMimeTypeFromHeader()` (lines 594-622), called from `bind()` at 349 and 403.
- **Root cause**: When the URL has no known extension, each bind creates a new `OkHttpClient()` and sends a HEAD request. `onResponse` never closes `response` (OkHttp logs "A connection to … was leaked"). The callback result is assigned to a local `mimeType` that is never used (the Glide line using it is commented out), and the callback runs on an OkHttp thread.
- **Impact**: Network and thread churn while scrolling chats; connection leaks.
- **Recommended solution**: Remove the call (result unused) or cache by URL with a shared client and `response.use {}`; post results to main.
- **Status**: Confirmed (static).

### HH-019 Voice-note timer outlives the chat view
- **File / method**: `ui/chat/fragment/ChatFragment.kt` `startTimer()` (line 1813) uses `CoroutineScope(Dispatchers.Main).launch { while (isRecording) { binding.audioTime… } }`; `MediaRecorder` created at 1770 is not stopped in `onPause`/`onDestroyView`.
- **Root cause**: Unscoped coroutine plus `BaseFragment.binding` = `_binding!!` (null after `onDestroyView`).
- **Reproduction**: Start recording a voice note, press system Back or open a notification that navigates away. Expect `NullPointerException` within 1 s, and the mic stays on.
- **Recommended solution**: `viewLifecycleOwner.lifecycleScope`; stop and release the recorder in `onPause`.
- **Status**: Potential (static). Depends on whether the record gesture allows leaving the screen while recording.

### HH-020 Polling instead of events
- **Files**: `ui/reels/fragment/ReelsFragment.kt` lines 338-360 (reels API `getReels(…, 6)` every 15 s while STARTED) and 376-392 (flag poll every 500 ms); `ui/HomeNew/HomeNewFragment.kt` 319-340 (1 s); `ui/profile/fragment/FollowersFragment.kt` 81-92 (500 ms).
- **Root cause**: Cross-screen signals are static booleans in `RTVariable`, polled with `while(true) delay()`.
- **Impact**: Reels watching makes an API call every 15 s (data, battery, list churn during playback); main thread wakes 1 to 2 times a second per screen.
- **Recommended solution**: A shared `MutableSharedFlow` event bus (or ViewModel shared with the activity) and refresh on events/pull-to-refresh only.
- **Status**: Confirmed (static). Battery impact not measured.

### HH-021 Too many live ExoPlayers; feed players never released
- **Files**: `ui/HomeNew/adapter/PostsAdapter.kt` `object FeedPlayer` (2 players, `release()` never called anywhere, `owner` holds a `PostViewHolder`); `utils/ReelPlayerPool.kt` (3 players per Reels view); others in editors.
- **Root cause**: The feed pool is process-lifetime by design, so with Reels open, 5 players and up to 5 hardware decoders exist. Low-end devices often support 2 to 4 concurrent decoders → `MediaCodec` errors / black video. `FeedPlayer.owner` is a static reference to a ViewHolder (→ adapter → fragment callbacks) that is cleared only if it equals `currentViewHolder` at detach.
- **Recommended solution**: Pause and `stop()` feed players (frees decoders but keeps instances) when Home is not visible; clear `owner` unconditionally in `onDetachedFromRecyclerView`; release on `onTrimMemory(TRIM_MEMORY_UI_HIDDEN)`.
- **Status**: Potential (static). Needs a low-end device test.

### HH-022 Media selection stored in static objects
- **Files**: `preferences/UserPreference.kt` (`seletedUri`, `selectedMediaList`, `selectedMediaType`, `selectedMediaToUpload`, trim values, `uploadStatusFile`); `utils/RTVariable.kt` (≈300 assignments across the app).
- **Root cause**: Process death while the user is in the editor (camera app, low memory) restores the Fragment but these statics are reset to `Uri.EMPTY` / empty lists.
- **Reproduction**: Pick a video for a reel, enable "Don't keep activities", background and return. The editor shows nothing or the wrong media.
- **Recommended solution**: Pass selections through Safe Args / `SavedStateHandle`, keep URI permissions with `takePersistableUriPermission` or stage the file early.
- **Status**: Potential (static).

### HH-023 Upload job folders are never swept
- **File**: `upload/PersistentMediaUploadManager.kt` `createJobDirectory()`; deletion only in the worker's success/permanent-failure paths.
- **Root cause**: Cancelled work, cascade-failed work (HH-005), and jobs pruned by WorkManager leave `files/media_upload_jobs/<uuid>` behind (each up to the 5 MB source plus a rendered copy and overlay PNG).
- **Recommended solution**: On app start, delete job folders whose UUID has no non-finished WorkInfo.
- **Status**: Confirmed (static).

### HH-024 Main-thread metadata reads on content URIs
- **Files**: `ui/home/fragment/HomeFragment.kt:461` `getVideoDuration()`, `ui/profile/fragment/ProfileFragment.kt:1425`, `ui/reels/fragment/AddReelFragment.kt:1613,1775`, `imageVideoConverter/ImageVideoConverter.kt:1088`.
- **Root cause**: `MediaMetadataRetriever.setDataSource(context, uri)` in result callbacks. For cloud-backed picker URIs (Google Photos) it can download data and block for seconds.
- **Recommended solution**: Move to `Dispatchers.IO`.
- **Status**: Potential (static).

### HH-025 Unchecked `toInt()` on IDs
- **Files**: `ui/reels/fragment/ReelsFragment.kt:1683,1701,1720,1740,1752` (`reelId.toInt()`, `reelId` defaults to `""`), `ui/home/fragment/UserPostListFragment.kt:458,472,487` (`postId.toInt()`), `ui/reels/adapter/AdapterComments.kt:123`, `ui/profile/adapter/BlockedUserAdapter.kt:66`. 423 `.toInt()` calls overall.
- **Root cause**: `NumberFormatException` if the id is empty or non-numeric (e.g. comment posted before a reel id is set, server sends a string id).
- **Recommended solution**: `toIntOrNull() ?: return` with logging.
- **Status**: Potential (static). Reported earlier; still present.

### HH-026 `requireContext()` / `requireActivity()` in delayed or async code
- **Examples**: `ui/chat/fragment/ChatFragment.kt` `setObserver()` (`lifecycleScope.launch { delay(500); … requireContext() }` on the Fragment lifecycle, not the view lifecycle); `BaseFragment.showToast()` called from observers; 1,248 `requireContext()` and 263 `requireActivity()` calls; 17 Fragment `lifecycleScope` launches that are not `viewLifecycleOwner` scoped.
- **Root cause**: `IllegalStateException: Fragment not attached` when the callback lands after detach.
- **Recommended solution**: Use `viewLifecycleOwner.lifecycleScope`; use `context ?: return` in callbacks.
- **Status**: Potential (static). Reported earlier.

### HH-027 Cleartext traffic allowed app-wide
- **File**: `AndroidManifest.xml` `android:usesCleartextTraffic="true"`; no `networkSecurityConfig`.
- **Impact**: Any `http://` URL (media URLs from the backend, third-party music API, CDN fallbacks) travels unencrypted and can be modified on hostile Wi-Fi.
- **Recommended solution**: Remove the flag; add a network security config that allows cleartext only for specific hosts if truly needed.
- **Status**: Confirmed (static).

### HH-028 No meaningful automated tests
- **Files**: `app/src/test/java/com/app/hihlo/ExampleUnitTest.kt` (2 + 2 = 4) is the only test; no `androidTest` sources; no test dependencies beyond JUnit/Espresso defaults.
- **Impact**: None of the upload, auth or chat logic is covered.
- **Recommended solution**: See [TEST_COVERAGE_REPORT.md](TEST_COVERAGE_REPORT.md).
- **Status**: Confirmed (static).

---

## P3 – Low

### HH-029 Build cannot start from a clean checkout
- **Files**: `gradlew` (mode `-rw-r--r--` in git), `gradle/wrapper/gradle-wrapper.jar` (missing).
- **Actual behaviour (reproduced)**: `./gradlew` → "Permission denied" (exit 126); `bash ./gradlew` → "Could not find or load main class org.gradle.wrapper.GradleWrapperMain" (exit 1). See `evidence/commands-and-results.txt`.
- **Recommended solution**: Commit the wrapper jar (`gradle wrapper --gradle-version 8.13`) and `git update-index --chmod=+x gradlew`. Also document that `google-services.json` and `keystore.properties` are required.
- **Status**: Confirmed (executed).

### HH-030 Non-null assertions
- 138 lines with `!!`. Hotspots: `imageVideoConverter/ImageVideoConverter.kt` (11, e.g. `customMusicUrl!!`), `preferences/Preferences.kt` (6, `context!!` on every call), `ui/signUpToHome/SignUpToHomeViewModel.kt` (7), `ui/chat/fragment/ChatFragment.kt` (`currentPlayer!!` in `onPauseOtherAudio`).
- **Recommended solution**: Replace with `?: return` / `requireNotNull(…) { message }` at boundaries; prioritise code reachable from callbacks.
- **Status**: Potential (static). Reported earlier.

### HH-031 Edit-profile gender can be sent as "null"
- **File / method**: `ui/profile/fragment/EditProfileNewFragment.kt` save handler (line ~788 sends `selectedGenderId_.toString()`), listener at 1066.
- **Status of earlier bug**: The "gender saved by list index" bug is mitigated: the request now sends the id from `selectedGenderId[position]`. Residual: if the gender list fails to load or the spinner never fires `onItemSelected`, `selectedGenderId_` is null and the literal "null" is sent; `val gender = selectedItemId.toInt() + 1` is now dead code.
- **Recommended solution**: Block save until a gender id is known; delete the dead line.
- **Status**: Partly fixed.

### HH-032 Session JSON parsed 370 times
- `Preferences.getCustomModelPreference<LoginResponse>(…)` appears 370 times; each call reads SharedPreferences and Gson-parses the full login payload (including nested config), mostly on the main thread to build a header.
- **Recommended solution**: Cache the parsed session in memory (invalidate on login/logout) and add the `Authorization` header in an interceptor.
- **Status**: Confirmed (static). Cost not measured.

### HH-033 Global error toasts from the network layer
- `TokenInterceptor` toasts the server message for every 400/402/403/404 on any request (prefetches, background refreshes), and uses `peekBody(Long.MAX_VALUE)` (whole error body in memory). Screens also show their own errors → duplicate toasts.
- **Recommended solution**: Let callers decide; cap `peekBody` at e.g. 64 KB.
- **Status**: Confirmed (static).

### HH-034 Delayed navigation without lifecycle checks
- `ui/home/fragment/NotificationFragment.kt:463` and `ui/profile/fragment/ProfileSettingFragment.kt:168` navigate inside `Handler.postDelayed`; ProfileSetting falls back to the activity's NavController from the wrong destination. Double taps queue two navigations.
- **Recommended solution**: `viewLifecycleOwner.lifecycleScope.launch { delay(); if (findNavController().currentDestination?.id == expected) navigate() }`.
- **Status**: Potential (static).

### HH-035 Exception handling hides failures
- 490 `catch (e: Exception)` / `Throwable` blocks and 178 `printStackTrace()`. Several catch around suspend calls (e.g. `ui/home/view_model/NotificationViewModel.kt` `hitNotificationListDataApi()`), which also swallows `CancellationException` and posts an error state.
- **Recommended solution**: Rethrow `CancellationException`; report caught exceptions with `FirebaseCrashlytics.recordException` so they are visible.
- **Status**: Confirmed (static).

### HH-036 Video call ends when the screen stops
- `ui/calling/activity/SingleVideoCallActivity.kt` `onStop()` calls `endCallAndRelease()` for video calls, though the manifest enables picture-in-picture. Pressing Home without entering PiP ends the call. Product decision; Instagram keeps the call in PiP.
- **Status**: Potential (static).

### HH-037 Upload bookkeeping prefs grow forever
- `ui/HomeNew/HomeNewFragment.kt` `markPersistentUploadHandled()` writes one boolean per job id to `persistent_media_uploads`; never removed.
- **Recommended solution**: Remove the key when WorkManager prunes the job, or keep only the last N.
- **Status**: Confirmed (static).

### HH-038 Broad FileProvider paths
- `res/xml/file_paths.xml` exposes `external-path Download/` and `cache-path` with `path="/"` and `"."`. Any URI the app grants can reach the whole cache (including `video_cache`).
- **Recommended solution**: Narrow to dedicated subfolders (`cache/shared/`).
- **Status**: Confirmed (static).

### HH-039 Release build not minified; logs shipped
- `app/build.gradle.kts` release `isMinifyEnabled = false`; 1,009 `Log.*` and 17 `println` calls.
- **Recommended solution**: Enable R8 with keep rules for Gson models, Agora and Razorpay; strip logs in release.
- **Status**: Confirmed (static). APK size not measured.

### HH-040 Worker music download is unbounded
- `upload/PersistentMediaUploadWorker.kt` `downloadReplacementAudio()` creates `OkHttpClient()` per call with default 10 s timeouts and copies the whole body with no size cap.
- **Recommended solution**: Shared client; reject `Content-Length` above a limit; count bytes while copying.
- **Status**: Confirmed (static).

### HH-041 Caption can exceed WorkManager's input size limit
- `Data` is limited to 10,240 bytes. Caption + file paths + edit parameters for a very long caption throws `IllegalStateException` at `build()`; `ImageVideoConverter` catches it and shows the raw message.
- **Recommended solution**: Write the caption to a file in the job folder and pass its path.
- **Status**: Potential (static).

---

## P4 – Informational

### HH-042 Duplicate S3 upload code
`initializeS3Client()` / `uploadImageToS3()` are copied into `AddReelFragment`, `ContactUsFragment`, `EditProfileNewFragment`, `PhoneOtpFragment`, `ChatFragment`, `SearchNewFragment` and `HomeFragment`, besides `upload/S3Uploader.kt`. `S3Uploader` also ignores `TransferState.CANCELED` and `WAITING_FOR_NETWORK`, so a transfer can stay pending forever with no callback. Consolidate behind `UploaderFactory` (and move to pre-signed URLs, HH-002).

### HH-043 Dead code that is unsafe if re-enabled
`AddReelFragment.renderVideoWithOverlaysAndUploadLegacy()` (never called) muxes whole videos on the main thread; `RecentChatListViewModel.getRecentChatLists()` (never called) adds a Firestore listener with no way to remove it; `RetrofitBuilder.kt` keeps a commented trust-all TLS client; four "Old*" call activities duplicate the current ones. Remove them.

### HH-044 Permissions without app-code usage
`READ_PHONE_STATE`, `RECEIVE_BOOT_COMPLETED`, `BLUETOOTH_SCAN` (without `neverForLocation`) and `FOREGROUND_SERVICE_DATA_SYNC`'s companions have no direct use in app code (Agora may use phone state). Confirm with the merged manifest and drop unused ones to reduce Play policy review risk.

### HH-045 Custom-view toasts
`BaseFragment.showToast()` and `BaseViewModel.showToast()` use `Toast.setView` (deprecated; on API 30+ custom toasts are not shown when the app is in the background). Use Snackbar or plain text toasts.

### HH-046 POST_NOTIFICATIONS not declared by the app
The app requests `POST_NOTIFICATIONS` at runtime (`HomeActivity`, `BaseNewActivity`, `ChatFragment`) but only gets the declaration through Firebase Messaging's manifest merge. Declare it explicitly so it does not disappear if the dependency changes.
