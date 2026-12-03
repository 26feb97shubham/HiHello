# Coroutine, Threading and WorkManager Report (Phase 5)

Static analysis only. IDs refer to [BUG_REGISTER.md](BUG_REGISTER.md).

## 1. Inventory

| Construct | Count (matching lines) | Notes |
|---|---|---|
| `viewModelScope` | 169 | Main pattern for API calls |
| `lifecycleScope` | 99 | 17 Fragment uses are not `viewLifecycleOwner` scoped |
| `CoroutineScope(` (manual) | 12 | See table below |
| `GlobalScope`, `runBlocking` | 0 | Good |
| `Dispatchers.IO` / `Dispatchers.Main` | 40 / 27 | Retrofit `suspend` calls are main-safe, so most VMs need no dispatcher |
| `Thread(` / `Thread {` | 39 lines (mostly `runOnUiThread`) | One raw `Thread {}` in `TrimVIdeoActivity:230` |
| `Executors.` | 1 | `FeedPlayer` single-thread executor |
| `Handler(` / `postDelayed` | 86 / 82 | Many new main-looper Handlers |
| WorkManager workers | 1 | `PersistentMediaUploadWorker` |

## 2. Manual scopes

| Location | Scope | Cancelled? | Assessment | ID |
|---|---|---|---|---|
| `AddReelViewModel` `MediaUploadProcessScope` | `SupervisorJob + IO`, process-wide | Never | Intentional so staging survives screen close; acceptable because work is short (copy then enqueue). Exceptions are caught inside launches | — |
| `ImageVideoConverter` `PersistentVideoEnqueueScope` | `SupervisorJob + IO`, process-wide | Never | Same intent; lambda captures the Activity until enqueue finishes (bounded retention) | — |
| `ReelsAdapter.scope` | `Main + SupervisorJob` | `release()` calls `cancel()` | OK if `release()` is always called | — |
| `ChatFragment.startTimer()` | `CoroutineScope(Dispatchers.Main)` | Only stops when `isRecording` flips | Can outlive the view and crash | HH-019 |
| Call activities `enforcementJob` | `CoroutineScope(Dispatchers.Main)` | Cancelled in teardown; bounded to 30 s | OK; should use `lifecycleScope` | — |
| `CallForegroundService.updateJob` | `CoroutineScope(Dispatchers.Main)` | Cancelled in `onDestroy`/stop | OK; prefer `LifecycleService` | — |
| `SecondStoryFragment.navigationScope` | `Main + navigationJob` | `navigationJob.cancel()` at line 462 | OK | — |

## 3. Cancellation and exception handling

- Many ViewModels wrap `suspend` calls in `catch (ex: Exception)`, which also catches `CancellationException` and posts an error after the scope is cancelled (HH-035). Harmless while the VM is cleared, but it breaks structured cancellation when the pattern is reused in longer-lived scopes.
- The upload worker correctly rethrows `CancellationException` before its other catches.
- No `CoroutineExceptionHandler` is installed on manual scopes; an uncaught exception in `ChatFragment.startTimer()` crashes the app.

## 4. Race conditions

| Race | Where | ID |
|---|---|---|
| Parallel 401s each clearing prefs and starting the sign-in Activity from OkHttp threads | `TokenInterceptor` | HH-012 |
| Account switch between enqueue and worker execution | Upload worker reads the token at run time | HH-008 |
| `FeedPlayer` state touched from main and executor; `ensureSlots`/`release` are `@Synchronized`, but `active`, `owner`, `pagePrefetchQueue` are plain fields accessed from main only (OK as long as that holds) | `PostsAdapter.FeedPlayer` | — |
| `ProgressRequestBody` callback runs on OkHttp's writer thread and calls `setProgressAsync`; the worker uses an `AtomicInteger` to dedupe. OK | Upload | — |
| Static `RTVariable` flags written on main and read by polling loops on main. No cross-thread race, but lossy (two events in one tick collapse) | Home, Reels | HH-020 |

No deadlock pattern was found (no nested locks, no `runBlocking` on main).

## 5. WorkManager review

| Aspect | Current behaviour | Assessment | ID |
|---|---|---|---|
| Unique work policy | One chain `home_media_upload_queue`, `APPEND_OR_REPLACE` | A failed job fails every queued successor without running them | HH-005 |
| Constraints | `NetworkType.CONNECTED` | OK; consider `setRequiresStorageNotLow(true)` | — |
| Backoff | Exponential, 30 s | OK | — |
| Retry policy | Retry on `IOException` and HTTP 408/425/429/5xx up to 3 attempts; validation and 4xx fail permanently | Good classification; but a lost response leads to a duplicate publish | HH-007 |
| Foreground | `setForeground` at start with `dataSync` type | Refusal on Android 12+ becomes permanent failure and deletes media | HH-006 |
| Idempotency of steps | `.source_staged`, `.media_N_staged`, `.render_complete` markers; `.partial` + rename | Good: re-runs skip completed steps | — |
| Cancellation | `CancellationException` rethrown; staged files kept for the next run | Good; but cancelled-for-good jobs leave folders | HH-023 |
| Process death | Inputs in `filesDir`; job resumes from markers | Good | — |
| Account binding | None | Wrong-account publishes | HH-008 |
| Duplicate execution | Unique chain prevents parallel runs; UI guards prevent double enqueue in the editor | OK | — |
| Progress | Throttled to visible percentage changes | Good | — |
| Android 15 `dataSync` 6-hour FGS limit | A single upload is short; not a practical issue | Informational | — |
| Concurrent media processing | Serial chain, so only one Transformer render at a time | Good for memory | — |

## 6. Recommendations

1. Replace manual `CoroutineScope(Dispatchers.Main)` in UI classes with `viewLifecycleOwner.lifecycleScope` / `lifecycleScope`.
2. Add a small `suspend inline fun <T> safeApiCall(block)` that rethrows `CancellationException` and maps errors, then migrate ViewModels gradually.
3. Fix the upload chain (HH-005), wrap `setForeground` (HH-006), and store the account id in job input (HH-008).
4. Replace `RTVariable` polling with a `MutableSharedFlow` held by an activity-scoped ViewModel (HH-020).
5. Tests: `kotlinx-coroutines-test` with `StandardTestDispatcher` for ViewModels; `androidx.work:work-testing` `TestListenableWorkerBuilder` for the worker (see [TEST_COVERAGE_REPORT.md](TEST_COVERAGE_REPORT.md)).
