# Test Execution Evidence

This file records exactly what was and was not executed during the audit on 2026-12-03. Nothing here is estimated or simulated.

## Environment

| Item | Value |
|---|---|
| Where | Ephemeral Linux cloud container (no GPU, no KVM) |
| JDK | OpenJDK 21.0.13 |
| Android SDK | Not installed. `dl.google.com` is refused by the container's network policy |
| Device / emulator | None available |
| Repository state | `main` at `8a09576` |
| Secrets present | No `google-services.json`, no `keystore.properties` (both are needed for a full build) |

## What was executed

| # | Command | Result | Evidence |
|---|---|---|---|
| 1 | `./gradlew --no-daemon testS3DebugUnitTest` | Failed, exit 126: `gradlew` is not executable in git | `evidence/commands-and-results.txt` |
| 2 | `bash ./gradlew --no-daemon testS3DebugUnitTest` | Failed, exit 1: `Could not find or load main class org.gradle.wrapper.GradleWrapperMain` because `gradle/wrapper/gradle-wrapper.jar` is not committed | same |
| 3 | Network reachability: `services.gradle.org`, `repo1.maven.org` → 200; `dl.google.com` → refused; `maven.google.com` → 301 to `dl.google.com` | Google's Maven and SDK hosts unreachable | same |
| 4 | Gradle 8.13 downloaded directly, then `gradle --no-daemon testS3DebugUnitTest` | Failed, exit 1: `Plugin [id: 'com.android.application', version: '8.12.3'] was not found` (AGP is only hosted on Google Maven) | `evidence/gradle-unit-test-attempt.log` |
| 5 | detekt 1.23.8 CLI (static analysis) | Not run: the sandbox refused execution of a downloaded binary | same |
| 6 | Scripted source scans with `grep`/`find`/`git log` (pattern counts, call-site lists, manifest history) | Completed | `evidence/static-pattern-counts.txt`, line references in [BUG_REGISTER.md](BUG_REGISTER.md) |

Consequence: the app was **not compiled**, the single existing unit test was **not run**, and **Android Lint was not run**. HH-029 (missing wrapper jar, non-executable `gradlew`) is the only finding reproduced by execution.

## Phases not executed

| Phase | Status | Reason |
|---|---|---|
| Unit tests (JUnit) | Not executed | Build could not configure (no AGP, no SDK) |
| Instrumented tests (Espresso, UI Automator) | Not executed | No device or emulator; none exist in the repo anyway |
| Android Lint | Not executed | Needs AGP and SDK |
| Android Studio Profiler (CPU, memory, energy, network) | Not executed | No device |
| Heap dumps / LeakCanary | Not executed | No device; LeakCanary is not a dependency |
| Macrobenchmark / Baseline Profiles | Not executed | No device; no benchmark module |
| StrictMode run | Not executed | No device |
| Real-device stress (navigation loops, uploads, process death, low memory, low storage, network shaping) | Not executed | No device |
| Battery / wake lock measurement (`dumpsys batterystats`, Battery Historian) | Not executed | No device |
| Network fault injection (MockWebServer, proxy throttling) | Not executed | No build |

No profiler numbers, frame timings, memory figures or crash logs appear anywhere in this audit, because none were measured.

## What the findings are based on

Static review of all 517 Kotlin/Java source files (88,419 lines) in `app/src/main` and `app/src/bunny`, `AndroidManifest.xml`, Gradle files, resources (`xml/file_paths.xml`), and git history. High-risk areas (upload pipeline, network layer, chat, calls, media players, base classes, Application object) were read line by line. The rest was covered with targeted pattern searches whose counts are in `evidence/static-pattern-counts.txt`; counts are of matching lines and can include commented-out code.

## How to run the missing phases

On a developer machine with Android Studio, the SDK, `google-services.json` and (for release) `keystore.properties`:

1. Fix HH-029: `gradle wrapper --gradle-version 8.13 && git update-index --chmod=+x gradlew`.
2. `./gradlew lintS3Debug testS3DebugUnitTest` and attach `app/build/reports/` here.
3. Add LeakCanary as `debugImplementation` and run the navigation loop in [MEMORY_LEAK_REPORT.md](MEMORY_LEAK_REPORT.md#device-test-plan).
4. Enable StrictMode in a debug `Application` subclass (`detectAll().penaltyLog()`) and run the flows in [CRASH_AND_ANR_REPORT.md](CRASH_AND_ANR_REPORT.md#device-test-plan).
5. Run the upload matrix in [MEDIA_UPLOAD_STRESS_TEST_REPORT.md](MEDIA_UPLOAD_STRESS_TEST_REPORT.md#test-matrix-to-execute-on-a-device) on one low-end (≤3 GB RAM, Android 10-12) and one recent (Android 14+) device.
6. Record results in a new section below with date, device, build hash and attachments.

## Device results

None yet.
