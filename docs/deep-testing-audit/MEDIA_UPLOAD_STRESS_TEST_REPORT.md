# Media Upload Stress Test Report (Phase 6)

**No upload was executed.** There was no build, device or backend access in the audit environment (see [TEST_EXECUTION_EVIDENCE.md](TEST_EXECUTION_EVIDENCE.md)). This report is a design and code review of the upload paths, plus the test matrix to run on devices. IDs refer to [BUG_REGISTER.md](BUG_REGISTER.md).

## 1. Upload paths in the app

| Path | Used for | Transport | Persistence |
|---|---|---|---|
| A. `PersistentMediaUploadManager` → `PersistentMediaUploadWorker` | Home stories, posts and reels (images, unedited video, edited video rendered in the worker) | Multipart POST to the API via `RetrofitBuilder` | WorkManager + staged files in `filesDir/media_upload_jobs/<uuid>` |
| B. `UploaderFactory` (`S3Uploader` / `BunnyUploader`) | Creator verification video (`CaptureVideoFragment`) | Direct to S3 or Bunny with client-held keys | None (in-process callbacks) |
| C. Inline `TransferUtility` in Fragments | Profile photo (`EditProfileNewFragment`, `ProfileFragment`), chat media (`ChatFragment`), contact-us attachments, `PhoneOtpFragment`, `SearchNewFragment`, `HomeFragment` | Direct to S3 with client-held keys | None |

Path A is the modern, durable pipeline. Paths B and C depend on the secrets in HH-002 and die with the screen or process.

## 2. Path A step by step

1. **Selection and staging** (`PersistentMediaUploadManager.enqueue*`, on `Dispatchers.IO`): size check (5 MiB per asset), copy to the job folder via `.partial` + rename, overlay bitmap saved as PNG, thumbnail copied. On any error the job folder is deleted and the error surfaces to the editor.
2. **Enqueue**: unique chain `home_media_upload_queue`, `APPEND_OR_REPLACE`, network required, exponential backoff 30 s.
3. **Worker** (`doWork`): `setForeground` (dataSync notification) → read token → re-stage from URI if needed (markers) → render edited video with Media3 Transformer (`BackgroundVideoRenderer`, marker `.render_complete`) → re-validate size and story duration (30 s) → `BackendMediaConverter.normalize` (pass-through for JPEG/PNG/WebP/GIF and H.264/AAC MP4; otherwise convert) → thumbnail → multipart POST with progress → delete folder on success or permanent failure.
4. **UI** (`HomeNewFragment`): observes WorkInfo by tag; shows stage and percentage on the avatar; toasts on success or failure once per job id.

## 3. Verification checklist from the brief

| Check | Result | Evidence / ID |
|---|---|---|
| No unnecessary full-resolution bitmap loading | **Fails** in multi-photo post preparation (main thread, no sampling). Path A thumbnails use bounds + sampling (`ImageThumbnailUtils`). `BackendMediaConverter.convertImageToJpeg` decodes full-size for non-JPEG/PNG/WebP/GIF (HEIC, BMP) | HH-009 |
| No unnecessary video transcoding | **Passes** in code: compatible MP4 is passed through, and worker-rendered output is not converted again (explicit comment and branch) | `PersistentMediaUploadWorker` "Do not send that output through a second converter" |
| No memory-heavy byte-array duplication | **Passes**: files stream via `File.asRequestBody`; no `readBytes()` anywhere in app code | static count 0 |
| No UI-thread blocking | Path A staging is on IO. Multi-photo prep and some metadata reads are on main | HH-009, HH-024 |
| Correct progress reporting | Aggregate progress is monotonic (`maxOf` per part) and throttled; stays at ~98% while the server processes after the last byte (cosmetic) | `ApiRepository.createMultipartProgressCallbacks` |
| No stuck uploads | Path A: no stuck state found. Path B: `S3Uploader` ignores `CANCELED` and `WAITING_FOR_NETWORK`, so callers can wait forever | HH-042 |
| No duplicate posts | **Risk**: retry after a lost response republishes | HH-007 |
| No resource leaks after completion/failure | Success and permanent failure delete the folder; cascade-failed and cancelled jobs leave folders | HH-005, HH-023 |
| Duplicate upload prevention (UI) | `recordingTriggered` guard in `ImageVideoConverter`; serial chain in WorkManager | OK |
| Upload persistence across process death | Path A yes (filesDir + markers); B and C no | — |
| Cancellation | No user-facing cancel for Path A; cancellation by the system keeps files for retry | HH-023 |
| Account isolation | Not enforced | HH-008 |

## 4. Scenario analysis

| Scenario | Predicted behaviour from code | Risk / ID |
|---|---|---|
| Small file | Normal | — |
| File above 5 MiB | Rejected before enqueue (URI size) and again in the worker; message "Each photo or video must be 5 MB or smaller" | OK; note that with APPEND chaining a worker-side rejection fails the queue behind it (HH-005) |
| Different image formats | JPEG/PNG/WebP/GIF pass through; HEIC/HEIF/BMP/TIFF decoded and re-encoded to JPEG at quality 92 | Full decode memory spike for large HEIC |
| Different video formats | H.264+AAC in MP4/MOV/M4V pass; others (HEVC, VP9, WebM, MKV) transcoded with Transformer | Transcode time and battery on long videos; decoder support varies by device |
| Corrupted media | `BitmapFactory` returns null → `IllegalArgumentException` → permanent failure with a message; extractor errors → treated as incompatible → transcode attempt → Transformer error → permanent failure | Acceptable |
| Unsupported MIME | Mapped by extension to the backend allowlist in `MultipartUtils` | Needs backend confirmation of the allowlist |
| Very long video | Story capped at 30 s; posts/reels limited only by 5 MiB | OK |
| Insufficient storage | Staging copy throws `IOException` in the editor (shown) or in the worker (retried 3×, then failed) | No `storageNotLow` constraint; orphaned partial files possible (HH-023) |
| Network drop during upload | `IOException` → retry with backoff, up to 3 attempts | Duplicate publish if the drop is after the server committed (HH-007) |
| Process killed during upload | WorkManager reschedules; markers skip finished steps | Good |
| Device restart during upload | WorkManager reschedules after boot (it declares its own boot receiver) | Good |
| App in background when retry runs (Android 12+) | `setForeground` may throw → permanent failure, media deleted | HH-006 |
| Repeated attempts / multiple uploads | Serial chain; one failure fails successors | HH-005 |
| Account switch while queued | Publishes under the new account | HH-008 |
| Caption > ~9 KB | WorkManager `Data` limit exceeded | HH-041 |
| Custom music download | New client, 10 s timeouts, no size cap | HH-040 |

## Test matrix to execute on a device

Run each on a low-end device (≤3 GB RAM, Android 10-12) and a recent device (Android 14+), s3 flavor, against a staging backend. Record result, time, peak PSS (`dumpsys meminfo`), and whether a duplicate appeared.

| # | Case | Steps | Pass criteria |
|---|---|---|---|
| U1 | Photo post, 1 image, 4 MB JPEG | Post from Home | One post, progress reaches 100, folder deleted |
| U2 | Photo post, 10 images, 12 MP each | Select 10, tap Next | No ANR, no OOM (HH-009) |
| U3 | HEIC image 5 MB | Post | Converted JPEG uploaded; no OOM |
| U4 | Story video 29 s / 31 s | Upload each | 29 s succeeds; 31 s rejected with the story message |
| U5 | Reel, HEVC 4K 5 MB | Upload | Transcoded and published once |
| U6 | Edited video with text, sticker, filter, music, trim | Upload | Rendered once, music present |
| U7 | Corrupt JPEG / truncated MP4 | Upload | Clear failure message, folder deleted |
| U8 | Airplane mode mid-upload, restore after 1 min | — | Resumes, one post |
| U9 | Throttle response so it times out after the body is sent | Proxy | Exactly one post (expected to fail today, HH-007) |
| U10 | Queue oversize video then valid photo | — | Photo still uploads (expected to fail today, HH-005) |
| U11 | `adb shell am kill` during render and during upload | — | Resumes, one post |
| U12 | Reboot during upload | — | Resumes after boot |
| U13 | Background the app, drop network, restore after 2 min (Android 12+) | — | Upload completes (HH-006) |
| U14 | Switch account while an upload is queued offline | — | Not published to the second account (HH-008) |
| U15 | Fill storage to < 50 MB free, upload 5 MB video | — | Clear failure, no partial files left |
| U16 | 20 uploads back to back | — | All succeed, `files/media_upload_jobs` empty afterwards, no memory growth across runs |
| U17 | Profile photo, chat image, contact-us attachment (Path C) during network drop | — | Clear error, no hang |
