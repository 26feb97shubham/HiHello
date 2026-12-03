# Recommended Fix Plan

This plan was written before the fix pass. See [FIX_STATUS.md](FIX_STATUS.md) for what has since been changed in code. Each step should land as its own small PR with the regression test named in [BUG_REGISTER.md](BUG_REGISTER.md), and be verified on a device before it is called fixed. Effort is a rough estimate for one Android developer: S ≤ half a day, M ≤ 2 days, L > 2 days.

## Phase 0: Unblock verification (start now, in parallel)

| Step | IDs | Change | Effort |
|---|---|---|---|
| 0.1 | HH-029 | Commit `gradle-wrapper.jar`, make `gradlew` executable, document required secret files | S |
| 0.2 | HH-028 | Add test dependencies (test scopes only) and LeakCanary as `debugImplementation`; debug-only StrictMode in a debug `Application` hook | S |
| 0.3 | — | Run the device plans in the Crash/ANR, Memory and Upload reports on one low-end and one Android 14+ device; record in TEST_EXECUTION_EVIDENCE.md | M |

## Phase 1: Critical (P0), this week

| Step | IDs | Change | Effort | Risk to existing behaviour |
|---|---|---|---|---|
| 1.1 | HH-001 | `ApiServices` logging to BASIC in debug / NONE in release; gate `logD` on `BuildConfig.DEBUG` | S | None |
| 1.2 | HH-004 | Delete token and payload logs (list in register) | S | None |
| 1.3 | HH-003 | Declare `OldIncomingCallActivity` in the manifest (non-exported, `showWhenLocked`, `turnScreenOn`) or point the three call sites to the intended declared Activity; then plan a full-screen-intent call notification | S (+M) | Confirm on device which Activity is intended |
| 1.4 | HH-002 | Agree a backend change: pre-signed upload URLs, server-side Agora token generation, remove Razorpay secret from responses. Client: drop the fields, store only the token (EncryptedSharedPreferences). Rotate all exposed keys after release | L (backend + app) | Needs backend; keep old fields until the new endpoints are live |

## Phase 2: High (P1), next 1 to 2 sprints

| Step | IDs | Change | Effort |
|---|---|---|---|
| 2.1 | HH-005, HH-023 | Unique work per job + in-worker serial `Mutex` (or return success-with-error for business failures); startup sweeper for orphan job folders | M |
| 2.2 | HH-006 | Wrap `setForeground` failures; implement `getForegroundInfo()`; never delete media on unknown exceptions (retry instead, up to the cap) | S |
| 2.3 | HH-008 | Store `userId` in job input; cancel upload work by tag on logout and account switch | S |
| 2.4 | HH-007 | Send the job UUID as an idempotency key (backend agreement required); until then, check for an existing post before retrying a publish | M |
| 2.5 | HH-009 | Move multi-photo crop/compress off the main thread with sampled decoding and `use {}`; disable Next while preparing | M |
| 2.6 | HH-010 | Restore the SEEN guard, update only `statusSent`, batch writes, skip pending-write snapshots | S |
| 2.7 | HH-011 | Pick FGS types by call type and granted permissions | S |
| 2.8 | HH-012 | Single `SessionManager.onUnauthorized()` (atomic, main thread); exact-path ignore list; interceptor on all authenticated clients; remove ErrorUtil 401 branch | M |

## Phase 3: Medium (P2)

| Step | IDs | Change | Effort |
|---|---|---|---|
| 3.1 | HH-014 | Remove `Global.baseActivity` use from ViewModels (expose UI events instead); `SharedPreferenceUtil` uses `applicationContext` | M |
| 3.2 | HH-015, HH-026 | `observe(viewLifecycleOwner)` in 16 places; `viewLifecycleOwner.lifecycleScope` in 17; `context ?: return` in callbacks; turn on lint `FragmentLiveDataObserve` as error | M |
| 3.3 | HH-016 | `RECEIVER_NOT_EXPORTED` + `setPackage`; unregister `callEndBroadcast` | S |
| 3.4 | HH-017, HH-018 | One shared OkHttp client; remove the unused HEAD call in `MessageAdapter` | S |
| 3.5 | HH-019 | Lifecycle-scoped voice timer; stop recorder in `onPause` | S |
| 3.6 | HH-020 | Replace `RTVariable` polling with an activity-scoped `SharedFlow`; drop the 15 s Reels refresh (refresh on pull or on events) | M |
| 3.7 | HH-021 | Stop feed players when Home is hidden; clear `FeedPlayer.owner` unconditionally; trim on `onTrimMemory` | M |
| 3.8 | HH-022 | Move selection state to Safe Args / `SavedStateHandle` | L |
| 3.9 | HH-024 | Metadata reads on `Dispatchers.IO` | S |
| 3.10 | HH-025 | `toIntOrNull()` for all id parsing | S |
| 3.11 | HH-027 | Remove `usesCleartextTraffic`, add a network security config | S (verify all media URLs are https first) |
| 3.12 | HH-028 | Tier 1 and Tier 2 tests from TEST_COVERAGE_REPORT.md | L |

## Phase 4: Low and informational (P3/P4)

Batch into hygiene PRs: HH-030 (`!!` in callback paths first), HH-031, HH-032 (in-memory session + auth interceptor), HH-033, HH-034, HH-035 (`safeApiCall` helper), HH-036 (product decision on PiP), HH-037, HH-038, HH-039 (R8 with keep rules, then log stripping; needs careful testing of Gson models, Agora, Razorpay), HH-040, HH-041, HH-042 (consolidate S3 code, or retire it with 1.4), HH-043 (delete dead code), HH-044, HH-045, HH-046.

## Guardrails for every fix

- No backend or API contract change without backend agreement (1.4 and 2.4 are flagged).
- No dependency upgrades; none of the fixes need one.
- No feature removals; dead-code deletions (HH-043) only where call sites are proven absent.
- Keep the upload pipeline behaviour identical for the success path; add tests before changing chain policy.
- Do not wrap new code in generic `catch (Exception)`; let unexpected errors reach Crashlytics.
- Mark an item fixed only after its regression test passes and it is checked on a device.

## Suggested PR order (first ten)

1.1 → 1.2 → 1.3 → 0.1 → 2.6 → 2.2 → 2.3 → 2.1 → 2.5 → 2.8
