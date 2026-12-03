# Executive Summary – HiHello Deep Stability Audit

Date: 2026-12-03 · Code: `main` @ `8a09576` · Scope: whole Android app (`app`, plus build config; `ucrop` and `video-trimmer` modules were not reviewed in depth)

## Bottom line

The audit found **46 issues: 3 P0, 9 P1, 16 P2, 13 P3, 5 P4**. All findings come from static review. The app could not be built or tested in the audit environment, and no device was available, so **no runtime, profiler or device result exists yet** (details in [TEST_EXECUTION_EVIDENCE.md](TEST_EXECUTION_EVIDENCE.md)).

The three critical items:

1. **HH-001 – Login traffic logged in release.** The client used by sign-in and sign-up logs full request and response bodies in every build, so passwords, auth tokens and the server-supplied cloud and payment secrets reach logcat.
2. **HH-002 – Secrets shipped to the device.** The login API returns S3 keys, Bunny keys, the Razorpay secret and the Agora app certificate, and the app stores them in plain SharedPreferences for every saved account. This needs a backend change and key rotation.
3. **HH-003 – Incoming calls crash.** `OldIncomingCallActivity`, which the push handler, call service and chat list launch for incoming calls, has never been declared in the manifest, so an incoming-call push throws `ActivityNotFoundException`. This needs a quick device check because it is certain from the code but was not observed.

## Highest-risk areas

| Area | Key findings | Why it matters |
|---|---|---|
| Security and privacy | HH-001, HH-002, HH-004, HH-016, HH-027 | Credential exposure; any app can hang up an outgoing call |
| Background uploads | HH-005, HH-006, HH-007, HH-008, HH-023 | One failure fails the whole queue; possible silent loss on Android 12+; possible duplicate posts; uploads can post under the wrong account |
| ANR and memory | HH-009, HH-014, HH-015, HH-021, HH-024 | Multi-photo post does full-resolution decoding on the main thread; static Activity references; up to 5 video players alive |
| Chat | HH-010, HH-018, HH-019 | Every snapshot rewrites every message (wrong read receipts, Firestore cost); leaked network calls per row |
| Session handling | HH-012 | Expired sessions are not logged out on several screens, and logout can fire more than once |
| Battery | HH-020 | Reels calls the API every 15 s while watching; three screens poll static flags 1 to 2 times a second |

## What is in good shape

- The new upload pipeline (`PersistentMediaUploadManager` and `PersistentMediaUploadWorker`) stages media in app storage, uses atomic `.partial` renames and stage markers, releases `MediaMetadataRetriever` in `finally`, throttles progress writes, and limits retries to transient HTTP codes. The issues found are in how jobs are chained and classified, not in the core design.
- The main Retrofit client gates logging on `BuildConfig.DEBUG`.
- No `GlobalScope` or `runBlocking`; `allowBackup="false"`; only the launcher Activity is exported; internal broadcasts mostly use `RECEIVER_NOT_EXPORTED`.
- Video playback uses a bounded shared cache (200 MB LRU) and pooled players rather than one player per row.

## Previously reported items, re-checked

| Earlier item | Status now | Register |
|---|---|---|
| S3 keys sent to the client | Still present; also Bunny, Razorpay and Agora secrets | HH-002 |
| Agora and push tokens logged in release | Still present; bearer tokens too | HH-004 |
| Inconsistent 401 handling, TODO logout in ErrorUtil | Still present; four root causes listed | HH-012 |
| Unchecked `toInt()` on IDs | Still present | HH-025 |
| ~140 uses of `!!` | 138 lines | HH-030 |
| `requireContext()` in network callbacks | Still present | HH-026 |
| Gender saved by list index | Mitigated; residual "null" case | HH-031 |

## Recommended order of work

1. **This week (P0):** remove BODY logging and token logs (HH-001, HH-004); declare or redirect the incoming-call Activity (HH-003); agree the backend plan to stop sending secrets, then rotate them (HH-002).
2. **Next (P1):** upload queue fixes (HH-005 to HH-008), multi-photo off-main-thread (HH-009), chat SEEN writes (HH-010), call service type (HH-011), single 401 path (HH-012).
3. **Then:** leaks and lifecycle (P2), then hygiene (P3/P4).
4. **In parallel:** fix the Gradle wrapper (HH-029), add LeakCanary and StrictMode in debug, and run the device test plans so potential issues can be confirmed or closed.

Full plan with effort estimates: [RECOMMENDED_FIX_PLAN.md](RECOMMENDED_FIX_PLAN.md). Every issue with file, method, root cause, steps and regression test: [BUG_REGISTER.md](BUG_REGISTER.md).

Fix status after the fix pass (all unverified on a device): [FIX_STATUS.md](FIX_STATUS.md).

## Documents

| Document | Contents |
|---|---|
| [COMPLETE_CODEBASE_AUDIT.md](COMPLETE_CODEBASE_AUDIT.md) | Architecture map and risk assessment |
| [CRASH_AND_ANR_REPORT.md](CRASH_AND_ANR_REPORT.md) | Crash and ANR scenarios |
| [MEMORY_LEAK_REPORT.md](MEMORY_LEAK_REPORT.md) | Leak and memory review |
| [COROUTINE_AND_THREADING_REPORT.md](COROUTINE_AND_THREADING_REPORT.md) | Coroutines, threads, WorkManager |
| [MEDIA_UPLOAD_STRESS_TEST_REPORT.md](MEDIA_UPLOAD_STRESS_TEST_REPORT.md) | Upload pipeline review and test matrix |
| [API_AND_NETWORK_REPORT.md](API_AND_NETWORK_REPORT.md) | Networking review |
| [PERFORMANCE_AND_BATTERY_REPORT.md](PERFORMANCE_AND_BATTERY_REPORT.md) | Performance and battery |
| [SECURITY_AUDIT.md](SECURITY_AUDIT.md) | Security and privacy |
| [TEST_COVERAGE_REPORT.md](TEST_COVERAGE_REPORT.md) | Existing coverage and proposed tests |
| [BUG_REGISTER.md](BUG_REGISTER.md) | All 46 issues |
| [RECOMMENDED_FIX_PLAN.md](RECOMMENDED_FIX_PLAN.md) | Phased remediation |
| [FIX_STATUS.md](FIX_STATUS.md) | What was fixed in code, what is partial or deferred, device checks, backend to-do |
| [TEST_EXECUTION_EVIDENCE.md](TEST_EXECUTION_EVIDENCE.md) | What ran and what did not |
