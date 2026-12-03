# Fix Status

This file tracks the fixes made for the findings in [BUG_REGISTER.md](BUG_REGISTER.md). They were all made in the same PR as the audit.

**Nothing here has been compiled, run or tested on a device.** The audit environment cannot reach `dl.google.com`, so the Android Gradle Plugin and SDK cannot be downloaded. The Gradle wrapper itself now works (HH-029). Every item marked "Fixed" means **fixed in code, not verified**. Run the device steps below before you treat any item as closed.

Status values:
- **Fixed (unverified):** the root cause is changed in code.
- **Partial:** the main risk is handled; the rest is listed.
- **Deferred:** not changed in this PR, with the reason.
- **Backend:** needs a server change; the app side is done where it can be.

## Summary

| Status | Count |
|---|---|
| Fixed (31 unverified; HH-029 checked here) | 32 |
| Partial | 8 |
| Deferred | 4 |
| Needs the backend (app side done) | 2 (HH-002, HH-007) |
| **Total** | **46** |

## Per finding

| ID | Pri | Status | What changed | Device check |
|---|---|---|---|---|
| HH-001 | P0 | Fixed (unverified) | `ApiServices` no longer adds a BODY logger; it shares `RetrofitBuilder.baseClient` (BODY in debug only, `Authorization` redacted). `logD` is a no-op in release. | Release build: sign in and check `adb logcat` has no request/response bodies or tokens. |
| HH-002 | P0 | Backend + partial | `RAZOR_PAY_SECRET` and `AGORA_APP_CERTIFICATE` are `@Transient` (never stored). At startup, stored sessions and saved accounts are re-saved without them. S3 and Bunny keys are still used by the client upload code, so they stay until the backend offers pre-signed URLs. | Sign in, pull `shared_prefs/ContentValues.xml` on a debug build, confirm the two fields are gone. |
| HH-003 | P0 | Fixed (unverified) | `OldIncomingCallActivity` is declared (not exported, `showWhenLocked`, `turnScreenOn`). With the app in the background, incoming calls now use a full-screen-intent notification (call category, 45 s timeout) instead of a blocked `startActivity`. `USE_FULL_SCREEN_INTENT` and `POST_NOTIFICATIONS` are declared. | Call the device (a) with the app open, (b) in the background, (c) with the screen locked, on Android 10, 12 and 14. The call screen must appear each time. On Android 14, check Settings → Apps → Special access → Full-screen intents. |
| HH-004 | P1 | Fixed (unverified) | 14 log lines that printed bearer, Agora or FCM tokens or full push payloads are removed. | `adb logcat` grep for `Bearer`, `token` during sign-in, a call and a push. |
| HH-005 | P1 | Fixed (unverified) | Business failures (413, validation, account changed) return `success` with `KEY_FAILED` instead of `failure`, so the APPEND chain keeps running. Home treats `KEY_FAILED` as failed. | Queue 3 uploads where the 1st is over the server limit. Uploads 2 and 3 must still post; the 1st shows the failure. |
| HH-006 | P1 | Fixed (unverified) | A refused `setForeground` (Android 12+) is logged and the upload continues. Unknown exceptions retry up to the cap instead of deleting the media. | Start an upload, background the app right away on Android 13/14. The post must still be published. |
| HH-007 | P1 | Backend + app side | Each publish request now sends `Idempotency-Key: <job id>` (same on every retry). The backend must honour it, otherwise behaviour is unchanged. | Once the backend supports it: start an upload, toggle airplane mode right after the progress hits 100%. Only one post should appear. |
| HH-008 | P1 | Fixed (unverified) | Jobs store the user id. The worker refuses to publish for another account. Logout, block/delete and account switch cancel all upload work. | Queue an upload, switch account before it finishes. Nothing is posted on the second account. |
| HH-009 | P1 | Fixed (unverified) | Multi-photo crop runs on `Dispatchers.Default`, with sampled decoding (max side 2160) and closed streams. Next is disabled while it runs. | Select 10 large photos and tap Next on a low-end device. No ANR dialog; the caption screen shows all 10. |
| HH-010 | P1 | Fixed (unverified) | Only the friend's unseen messages are marked SEEN, each once per screen, and only the `statusSent` field is written. Unit test added. | Open a chat with 50 messages; Firestore usage must not show writes to your own messages; ticks turn blue on the sender's device. |
| HH-011 | P1 | Fixed (unverified) | Call service type is MICROPHONE, plus CAMERA only for video calls with camera permission granted. | Android 14: deny camera, start an audio call. No crash. |
| HH-012 | P1 | Fixed (unverified) | One `SessionManager.onUnauthorized()` (one logout, on the main thread, skipped if not signed in). Exact-path ignore list (`coin-details`, `live-status`, `update-call-status`). `ErrorUtil` 401 uses it too. | Expire the token on the server, open Home, Stories and Chat. Exactly one "Session expired" and one sign-in screen. **Confirm with the backend** that story and creator-status 401s mean a dead session. |
| HH-013 | P2 | Fixed (unverified) | `SoundService` and `CallForegroundService` return `START_NOT_STICKY`; null ringtone handled. | Incoming call ringing → `adb shell am kill`. The ringtone must not restart. |
| HH-014 | P2 | Fixed (unverified) | `Global` holds the activity in a `WeakReference`; ViewModels use `Global.string()` / application context. `SharedPreferenceUtil` stores the application context. | LeakCanary (debug) after Home ↔ Chat ↔ Profile × 20. |
| HH-015 | P2 | Fixed (unverified) | 16 observers in sign-up and change-password fragments use `viewLifecycleOwner`. | Sign-in: go to Forgot password and back, sign in once. One toast, one navigation. |
| HH-016 | P2 | Fixed (unverified) | Outgoing call receivers are `RECEIVER_NOT_EXPORTED`; `app_background_action` is sent with `setPackage`; `callEndBroadcast` is unregistered in `SingleVideoCallActivity.onDestroy`. | Make and end 5 calls in a row; the call screen closes each time. |
| HH-017 | P2 | Fixed (unverified) | All `BaseViewModel`s share one `ApiServices`; all clients derive from one `OkHttpClient`. | n/a (lower thread count in a profiler). |
| HH-018 | P2 | Fixed (unverified) | The unused HEAD request per chat document row is removed; the helper uses the shared client and closes the response. | Scroll a chat with documents; no HEAD requests in the network inspector. |
| HH-019 | P2 | Fixed (unverified) | Voice-note timer runs in the view's scope; leaving the chat while recording discards the note and releases the mic. | Start recording, press Back. No crash; the mic indicator turns off. |
| HH-020 | P2 | Partial | The 15 s Reels API refresh is gone; Reels refreshes once each time you come back to it. The 0.5 to 1 s static-flag polls (`RTVariable`) remain; moving them to events touches ~300 call sites. | Watch Reels for 2 minutes; no `reels` calls in the network log. |
| HH-021 | P2 | Partial | `FeedPlayer.owner` is cleared whenever the adapter that owns it detaches, so it cannot keep a dead screen. Home already releases visible players in `onPause`. Releasing the pool on `onTrimMemory` is not done (needs a device test of the Reels hand-off). | LeakCanary after Home → Profile → back × 10. |
| HH-022 | P2 | Fixed (unverified) | The editor selection (`seletedUri`, `selectedMediaList`, media type, upload type, crop ratio, trim range, source) is also saved to a small `media_selection` preferences file and reloaded after process death (`MediaSelectionStore`). Content URIs ask for persistable read access where the provider allows it (system photo picker, documents); for other providers the restored URI may not open, as before. | Developer options → "Don't keep activities". Pick a video for a reel, open the trim/editor screen, background, return. The media is still there. Repeat with 3 photos for a post. |
| HH-023 | P2 | Fixed (unverified) | At startup, job folders with no unfinished work and older than 10 minutes are deleted (background thread). | Cancel an upload, restart the app after 10 min; `files/media_upload_jobs` is empty. |
| HH-024 | P2 | Partial | The unused main-thread duration read in `HomeFragment` is removed. `ImageVideoConverter.setupVideo` still reads it on the main thread (the source is usually a local file there). | Pick a Google Photos cloud video from Home; no freeze. |
| HH-025 | P2 | Fixed (unverified) | Comment cache, reply tap and blocked-user list use `toIntOrNull()`. | Open comments before a reel has loaded; no crash. |
| HH-026 | P2 | Fixed (unverified) | Every Fragment `lifecycleScope.launch` that touched views now uses the view lifecycle (no-op once the view is gone): Home, Reels, Profile, Search, post list, story viewer, music picker, Chat. S3 upload callbacks in 8 screens return early (closing the progress dialog) if the screen is gone. Chat voice playback, story and ad seek-bar runnables stop in `onDestroyView`. The Home refresh delay checks the view. Plain `requireContext()` in click handlers and view-scoped observers is safe and was left as is. **Behaviour change:** an S3 upload that finishes after you leave the screen (e.g. a chat voice note) is not sent; before, the app crashed there. | Start a chat voice-note or profile-photo upload and leave the screen at once, 10 times. No crash. |
| HH-027 | P2 | Fixed (unverified) | `usesCleartextTraffic="false"`. **Risk:** any `http://` media URL from the server will now fail. | Browse Home, Reels, Stories, Chat media and profile pictures; check logcat for `CLEARTEXT communication not permitted`. |
| HH-028 | P2 | Partial | First JVM unit tests: `MessagesToMarkSeenTest`, `MediaUploadLimitsTest`. **Not run** (no Android build here). | `./gradlew testS3DebugUnitTest` |
| HH-029 | P3 | Fixed (verified here) | `gradle-wrapper.jar` committed (generated by Gradle 8.13), `gradlew` executable, `.gitignore` exception added. `./gradlew --version` prints Gradle 8.13. Please run `gradle/actions/wrapper-validation` once, because the official checksum page could not be reached from here. | — |
| HH-030 | P3 | Fixed (unverified) | About 95 risky `!!` replaced with null-safe code (Google sign-in token, UCrop results in 10 screens, adapters, OTP fields, story/ad seek bars, call enforcement runnables, video editor and trimmer, preferences, services restarted with a null Intent, progress dialog with a non-Activity context, Search reading an uninitialised `lateinit` list). The only `!!` left are the 24 standard `_binding!!` getters, which are valid between `onCreateView` and `onDestroyView`. | Sign in with Google, cancel a crop, search before stories load; no crash. |
| HH-031 | P3 | Fixed (unverified) | Edit profile blocks save until a gender is chosen; dead line removed. | Turn off network, open Edit profile, turn on, tap Save. "Please select gender" instead of saving "null". |
| HH-032 | P3 | Deferred | Caching the parsed session returns shared mutable objects to 370 callers; needs a design and tests. | — |
| HH-033 | P3 | Partial | Error bodies are read with a 64 KB cap. The global error toasts stay (removing them changes what users see on many screens). | — |
| HH-034 | P3 | Fixed (unverified) | Delayed navigation in Notifications and Profile settings runs only if the screen is still started, once per tap burst; the fallback can no longer crash. | Double-tap a notification; one screen opens. |
| HH-035 | P3 | Partial | 114 ViewModel catch blocks now rethrow `CancellationException`. Crashlytics reporting of caught errors is not added. | — |
| HH-036 | P3 | Deferred | Product decision: keep video calls alive in PiP like Instagram, or end on Home? | — |
| HH-037 | P3 | Fixed (unverified) | Handled-upload keys for jobs WorkManager no longer knows are pruned. | — |
| HH-038 | P3 | Deferred | Narrowing FileProvider paths needs every `getUriForFile` caller (10) to write into one shared folder; risky without a device. | — |
| HH-039 | P3 | Deferred | Enabling R8 needs keep rules for Gson models, Agora and Razorpay and a full regression pass. | — |
| HH-040 | P3 | Fixed (unverified) | Music download uses the shared client and a 20 MB cap. | — |
| HH-041 | P3 | Fixed (unverified) | Caption is written to a file in the job folder; only its path goes into WorkManager data. | Post with a 5,000-character caption. |
| HH-042 | P4 | Partial | `S3Uploader` reports `CANCELED`. The 7 copies of S3 code remain (to be retired with HH-002). | — |
| HH-043 | P4 | Fixed (unverified) | Removed: `renderVideoWithOverlaysAndUploadLegacy` and its two helpers, `RecentChatListViewModel.getRecentChatLists`, commented trust-all TLS code. The "Old*" call activities stay because they are in use. | — |
| HH-044 | P4 | Fixed (unverified) | `RECEIVE_BOOT_COMPLETED` removed; `BLUETOOTH_SCAN` is `neverForLocation`. `READ_PHONE_STATE` kept (Agora may use it). | Bluetooth headset in a call still works. |
| HH-045 | P4 | Partial | Toast helpers fall back to a plain toast when no activity is showing. The custom-view toast on screen remains. | — |
| HH-046 | P4 | Fixed (unverified) | `POST_NOTIFICATIONS` declared in the app manifest. | — |

## New finding during the fix pass

| ID | Pri | Finding | Status |
|---|---|---|---|
| HH-047 | P4 | `CallForegroundService` loads the caller photo with Glide `submit().get()` on the main thread. Glide throws there, the error is caught, so the call notification never shows the photo. | Deferred: load the bitmap off the main thread and update the notification. |

## What the backend still owes

1. **Stop sending secrets at login (HH-002).** S3 access/secret keys, Bunny storage/stream keys, the Razorpay secret and the Agora app certificate. Provide pre-signed upload URLs (S3/Bunny) and server-generated Agora tokens instead. Then **rotate every one of these keys**, because they have shipped in every login response.
2. **Honour `Idempotency-Key`** on the add-post, add-reel and add-story multipart endpoints (HH-007). The same key on a retry must return the first result instead of creating a second post.
3. **Confirm the 401 contract (HH-012).** The app now signs out on any 401 except `coin-details`, `live-status` and `update-call-status`. If other endpoints return 401 for reasons other than an expired session, they need a different status code.
4. **Serve all media over HTTPS (HH-027).** Cleartext is now blocked in the app.
