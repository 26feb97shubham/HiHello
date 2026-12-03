# API and Network Report (Phase 7)

Static review; no network fault injection was run (see [TEST_EXECUTION_EVIDENCE.md](TEST_EXECUTION_EVIDENCE.md)). No backend code or API contract was changed. IDs refer to [BUG_REGISTER.md](BUG_REGISTER.md).

## 1. HTTP clients in the app

| Client | File | Timeouts (connect/read/write) | Interceptors | Logging | Used by |
|---|---|---|---|---|---|
| Main API | `network_call/RetrofitBuilder.kt` (object, shared) | 10 s / 120 s / 120 s | Header (Accept, Content-Type JSON), logging, `TokenInterceptor` | BASIC in debug, NONE in release | `ApiRepository` (94 endpoints), upload worker |
| Auth/settings API | `connection/ApiServices.kt` `create()` (new per `BaseViewModel`) | 30 / 30 / 60 s | Logging, no-op header interceptor | **BODY in all builds** (HH-001) | `SignUpToHomeViewModel`, `SettingViewModel`, `MainViewModel` |
| FCM v1 | `network_call/PushNotificationRetrofitBuilder.kt` | Defaults (10 s) | None, HTTP/1.1 | Off | Push sending from the client (if used) |
| Music search | `imageVideoConverter/MusicPickerBottomSheet.kt` (lazy per sheet) | Defaults | None | Off | Third-party `musicapi.x007.workers.dev` |
| Ad-hoc | `MessageAdapter` (HEAD per bind), `ImageVideoConverter` (music download), upload worker (music download) | Defaults | None | Off | HH-018, HH-040 |

Base URL `https://hihlo.com/api/v1/` is hard-coded in `RetrofitBuilder` and also in `BuildConfig.BASE_URL_API`; they match today but can drift.

## 2. Checklist

| Topic | Finding | ID |
|---|---|---|
| Retrofit/OkHttp configuration | Two stacks with different behaviour; per-VM clients | HH-017 |
| Connection pooling | Shared pool for the main client; extra pools per VM and per chat row | HH-017, HH-018 |
| Timeouts | 120 s read/write on all main-API calls, including small JSON calls; a stalled feed request waits 2 minutes before error UI | P3 note: use per-call timeouts or a separate upload client |
| Retry policy | No retry for JSON calls (fine); OkHttp `retryOnConnectionFailure=true` can replay a POST on a stale pooled connection; upload worker retries transient errors | HH-007 |
| Token refresh | No refresh flow; the token is passed manually as a `@Header` from every call site (370 session reads) | HH-032 |
| Authentication handling (401) | Ignored for any URL containing "status" or "coin-details"; missing on the auth client; ErrorUtil clears the wrong store; logout from a background thread, can repeat | HH-012 |
| Error parsing | `TokenInterceptor` toasts raw `message` for 400/402/403/404 on every request; `peekBody(Long.MAX_VALUE)` | HH-033 |
| Multipart construction | `MultipartUtils.mediaPart` streams files with MIME from an extension allowlist; progress per part, aggregated monotonically | OK |
| Response body closing | Retrofit closes bodies; `MessageAdapter` leaks responses; worker download uses `response.use` | HH-018 |
| Interceptors | Header interceptor forces `Content-Type: application/json` on every request; OkHttp's bridge interceptor replaces it with the body's type for multipart, so no bug today | OK |
| Network cancellation | Retrofit `suspend` calls cancel with `viewModelScope`; ad-hoc callbacks (`MessageAdapter`, `ImageVideoConverter` music) are not cancelled when the screen closes | HH-018 |
| Duplicate requests | Home pagination guarded by `isLoadingMore`; Reels re-fetch every 15 s | HH-020 |
| Unexpected responses | Gson models mostly nullable; `setLenient()` on the auth client; `!!`/`toInt()` on fields | HH-025, HH-030 |
| Cleartext | Allowed for all hosts | HH-027 |
| Certificate validation | Default system trust; a trust-all client is present only as commented code; no pinning | HH-043 (remove the dead code) |

## 3. Behaviour under network conditions (predicted, not measured)

| Condition | Predicted behaviour |
|---|---|
| 2G/3G | JSON calls succeed slowly; uploads at 5 MB may exceed 120 s write timeout on 2G → `IOException` → retry ×3 → failure |
| Intermittent | JSON: single attempt, error UI. Uploads: backoff retry, duplicate risk |
| Offline | `UnknownHostException`/`ConnectException` → `ErrorUtil` toasts or VM error state; uploads wait for `CONNECTED` |
| DNS failure | `UnknownHostException` → "server error" string in `ErrorUtil` (misleading wording) |
| 5xx | No interceptor message for 500 (logged only); 502/429 toast a generic "technical glitch" |
| 401 / expired token | See HH-012 |
| Empty body / malformed JSON | Gson `JsonSyntaxException` caught by VM try/catch → error state; with `setLenient()` on the auth client some malformed bodies parse partially |

## 4. Recommendations

1. One `OkHttpClient` for the app (application-scoped), with `newBuilder()` variants for uploads (long timeouts) and third parties (no auth).
2. An `AuthInterceptor` that adds the bearer token from an in-memory session, and a single `onUnauthorized()` path (HH-012, HH-032).
3. Logging only in debug, with `redactHeader("Authorization")` (HH-001).
4. 15 to 30 s read timeouts for JSON calls; keep 120 s only for uploads.
5. Idempotency key on publish endpoints (needs backend agreement) (HH-007).
6. Tests with `okhttp3.mockwebserver`: 401 concurrency, malformed JSON, empty body, timeout after body (see [TEST_COVERAGE_REPORT.md](TEST_COVERAGE_REPORT.md)).
