# Security and Privacy Audit (Phase 11)

Static review of source, manifest and resources. No secret values are reproduced in this document. IDs refer to [BUG_REGISTER.md](BUG_REGISTER.md).

## 1. Summary

| Sev | Count | Items |
|---|---|---|
| P0 | 2 | HH-001 (BODY logs of auth traffic in release), HH-002 (cloud and payment secrets on the device) |
| P1 | 2 | HH-004 (tokens in logs), HH-012 (expired sessions not logged out) |
| P2 | 2 | HH-016 (exported call-end receiver), HH-027 (cleartext allowed) |
| P3 | 2 | HH-038 (broad FileProvider paths), HH-039 (no minification) |
| P4 | 2 | HH-044 (unused permissions), HH-043 (dead trust-all TLS code) |

## 2. Checklist

| Topic | Finding | ID |
|---|---|---|
| API token storage | Whole `LoginResponse` (token + secrets) stored as JSON in plain SharedPreferences ("ContentValues" file); every saved account kept in `SAVED_ACCOUNTS_LIST`, which survives a 401 logout | HH-002 |
| Sensitive data logging | BODY logging on the auth client in release; bearer tokens, Agora tokens, FCM token and full push payloads logged | HH-001, HH-004 |
| Hard-coded credentials | No secret values hard-coded in source. `BUNNY_*_API_KEY` build fields are empty strings; Bunny library id and CDN hostnames are public identifiers. `upload_certificate.pem` at the repo root is a public upload certificate (Play App Signing), not a private key | OK |
| Secrets from the backend | S3 access/secret key, Bunny storage and stream keys, Razorpay secret, Agora app certificate delivered at login | HH-002 |
| Insecure local storage | See token storage; no encryption; `allowBackup=false` limits backup extraction | HH-002 |
| Network security config | None; `usesCleartextTraffic=true` | HH-027 |
| Certificate validation | System default; no pinning; commented trust-all code remains in `RetrofitBuilder.kt` | HH-043 |
| Exported components | Only `MainActivity` (launcher). Services `exported=false` | OK |
| Runtime receivers | `OutgoingVideoCallActivity` uses `RECEIVER_EXPORTED` for `callEnd` and `app_background_action`; `app_background_action` is also sent without `setPackage` | HH-016 |
| Intent handling | Call activities read extras (token, channel, user ids) from Intents; they are not exported, so only the app can start them | OK |
| FileProvider | `external-path Download/`, `cache-path` `/` and `.` | HH-038 |
| URI permissions | Picker URIs staged to app storage before background work (good); no persistable grants requested | OK |
| Deep links | None declared | OK |
| WebView | 9 references; no `addJavascriptInterface`, no `setAllowUniversalAccessFromFileURLs`, no `setWebContentsDebuggingEnabled` found | OK |
| Backup | `allowBackup=false`; `backup_rules.xml` and `data_extraction_rules.xml` present but not referenced by the manifest | OK |
| Debug code in release | Logs everywhere; `minifyEnabled=false`; `test` package name (`ui/test/ui/Verify*`) ships in release | HH-039 |
| Third-party endpoints | Music search uses `musicapi.x007.workers.dev` (a personal Cloudflare worker); user search terms go to a third party. Product/privacy review recommended | P4 note |
| Permissions | `READ_PHONE_STATE`, `RECEIVE_BOOT_COMPLETED`, `BLUETOOTH_SCAN` without `neverForLocation` | HH-044 |

## 3. Priority actions

1. Turn off BODY logging and delete token logs (client-only, quick): HH-001, HH-004.
2. Backend: stop returning secrets; move to pre-signed upload URLs and server-generated Agora tokens; then **rotate every exposed key** (S3, Bunny, Razorpay, Agora certificate). Until rotation, assume the current keys are compromised, since they have shipped in every login response.
3. Store only the session token, in EncryptedSharedPreferences (or Keystore-wrapped), and clear saved accounts on forced logout.
4. Remove `usesCleartextTraffic`, add a network security config.
5. `RECEIVER_NOT_EXPORTED` and `setPackage` for all internal broadcasts.
6. Enable R8 in release with log stripping.

## 4. Tests to keep it fixed

- Unit test: the release logging level is NONE.
- Unit test: the persisted session JSON contains no key matching `SECRET|API_KEY|CERTIFICATE`.
- CI grep: fail on `Level.BODY` outside `src/debug`, and on `Log.` lines containing `token`.
- Manifest check (`aapt dump xmltree` or a lint rule): no `usesCleartextTraffic="true"`, no exported receivers.
