# Assumptions and defaults

Every decision taken without asking is listed here. Change any of them freely; most thresholds are
also editable at runtime in **Admin → Settings** (all changes are audited).

## Project
| Item | Choice | Why |
|---|---|---|
| Package / applicationId | `com.faceattendance.kiosk` | Neutral name; change before publishing. |
| Module layout | Single `:app` module, Clean Architecture by package (`core`, `data`, `domain`, `ml`, `camera`, `app`, `ui`, `work`, `kiosk`) | ~100 users, one device; multi-module adds build cost without benefit. `domain` has no Android imports except where noted. |
| Kotlin | 2.4.21 (not 2.5.0) | Hilt 2.61's kotlin-metadata reader supports metadata up to 2.4. |
| AGP | 9.5.3 with built-in Kotlin | Latest stable at build time. |
| compileSdk / targetSdk / minSdk | 37.2 / 37 / 26 | Compose BOM 2026.12 requires compileSdk ≥ 37.1. |
| Test framework | JUnit 5 (Jupiter) for pure JVM tests, JUnit 4 + Robolectric (via vintage engine) for Android-dependent tests | Robolectric and Compose test rules are JUnit 4 only. |
| Device tests | Robolectric on the JVM; real-device tests in `app/src/androidTest` | The build machine has no KVM, so no emulator. |
| Robolectric repository | Google's Maven Central mirror, only for `org.robolectric` | Maven Central rate-limited the native runtime jar. |
| Versions | See `docs/VERSIONS.md` | All checked against Maven metadata. |

## Security / privacy
| Item | Choice |
|---|---|
| DB encryption | SQLCipher 4 (`sqlcipher-android`); random 32-byte passphrase wrapped with an AES-256-GCM Android Keystore key, stored in `noBackupFilesDir`. Losing the Keystore (factory reset) makes the DB unreadable – **backups are the recovery path**. |
| Template encryption | Each embedding is additionally AES-GCM encrypted with a separate Keystore key, AAD bound to the employee id (templates cannot be swapped between people). |
| Admin PIN hash | PBKDF2-HMAC-SHA256, 120 000 iterations, 16-byte salt. (Argon2/scrypt not in the platform; avoided an extra native dependency.) |
| Admin PIN rules | ≥ 6 digits, not all the same digit, not a simple ascending/descending run. |
| Lockout | 5 free failures, then 30 s doubling up to 1 h. Counted on the monotonic clock; failure count persisted (process kill does not reset it). |
| Admin session | Logs out after 5 min idle. FLAG_SECURE on all admin screens (no screenshots/recents thumbnail). |
| Employee fallback PIN | ≥ 4 digits, per-employee hash, per-code and global lockout, unknown codes cost the same time as wrong PINs. Can be disabled in settings. Codes are case-sensitive (trimmed). |
| Backup crypto | Format `FABK` v1: PBKDF2-SHA256 200 000 iterations → AES-256-GCM, header authenticated as AAD, gzip JSON inside. Password ≥ 8 chars. Backup password for scheduled backups is stored wrapped by the Keystore. |
| Backup location | SAF folder chosen by the admin (recommended: USB/SD card), else app-specific external files `Android/data/<pkg>/files/backups`. Keep newest 14. Daily at 02:00. |
| Restore | Dry-run first (decrypts and validates counts/references without touching data); restore replaces all data in one transaction and re-encrypts templates with this device's key. |
| Retention | Recognition attempts 30 days; attendance events and audit 3 years; purge runs daily at 03:00. |
| Logging | `SafeLog` logs only in debug builds; R8 also strips `Log.v/d/i` from release. No names, scores or embeddings in release logs. |
| Root / debugger | Shown as a warning on the diagnostics screen and banner; the app keeps working (spec: warn, don't crash). |
| Face models | Bundled: SFace (embedding) and MiniFASNetV2 (liveness), both Apache-2.0, converted to float32 TFLite (float16 variants use float16 inputs, which the validator rejects). Embedding alignment uses the two eye landmarks (OpenCV uses 5 points); confirm accuracy in the field test. See `docs/MODELS.md`. |
| Fake models | Used only if a model file is missing or invalid, and only when `BuildConfig.DEV_TOOLS` (debug). Release builds refuse to recognise without real model files, and events made with fake models are flagged `FAKE_MODEL`. |
| Network | `INTERNET` is removed with `tools:node="remove"`; a Gradle task fails the build if it appears in a merged manifest, and tests check both source and merged manifests. `ACCESS_NETWORK_STATE` remains (merged in by WorkManager/CameraX deps; harmless without INTERNET). `FOREGROUND_SERVICE_DATA_SYNC` from LiteRT is removed (NPU delivery unused). |
| ML Kit | Bundled face detection model (no Play Services download). ML Kit's `datatransport` telemetry components are present in the merged manifest but cannot send anything without INTERNET. |

## Recognition defaults (all in Settings)
| Setting | Default | Notes |
|---|---|---|
| matchThreshold (cosine) | 0.60 | Hard floor 0.40 – cannot be lowered further from the UI. Must be tuned with the real model (docs/FIELD_TEST.md). |
| marginThreshold | 0.08 | Best person must beat the 2nd-best person by this much. |
| matchStrategy | Mean of top 3 templates | Alternative: best single template. |
| Temporal confirmation | 3 of last 5 frames agree on the same person | |
| Cooldown | 60 s per person | Shows "already marked" instead. |
| "Not recognised" after | 12 qualifying frames without a match | |
| minGapMinutes | 30 | A punch within 30 min of the previous one is a duplicate. |
| Quality gates | face ≥ 25 % of frame height; Laplacian variance ≥ 40; brightness 50–210; |yaw| ≤ 20°, |pitch| ≤ 20°, |roll| ≤ 15°; both eyes open ≥ 0.5 | |
| Alignment | 5-point ArcFace canonical eye positions, similarity transform from ML Kit eye landmarks | |

## Liveness defaults
| Setting | Default |
|---|---|
| Passive pass / reject | ≥ 0.90 pass, < 0.50 reject, in between → random active challenge |
| Strict mode | off (when on, every match also needs an active challenge) |
| Continuous tracking before decision | ≥ 1 000 ms on the same ML Kit tracking id |
| Challenge | random blink / turn left / turn right, 6 s timeout, 18° yaw |
| Screen/print cue threshold | 0.35 (moiré/flatness heuristic; high value → challenge) |
| Head-turn sign | `YAW_SIGN_LEFT = +1` (ML Kit `headEulerAngleY` positive = turned to the person's left on a mirrored front camera). **Verify on the target device**; flip the constant if "turn left" never succeeds. |

## Attendance rules
* Times are stored as UTC epoch millis plus `elapsedRealtime`; the **local date** (device time zone) is stored separately.
* IN/OUT alternates per employee per shift-date. First punch of a shift-date is IN.
* Midnight-crossing shifts (end < start): the shift-date is decided by the midpoint of the off-duty period, so a 22:00–06:00 worker's 05:55 OUT belongs to the previous date.
* Late = IN after start + grace (default grace 10 min); early exit = OUT before end − grace. Shift is optional; without one nothing is flagged late/early.
* A punch with a timestamp *earlier* than the previous one is not treated as a duplicate; it is recorded and flagged `CLOCK_SUSPECT`.
* Holidays are a list of dates; punches on them are flagged `HOLIDAY`, absences are not reported.

## Clock tamper
* On start, on `TIME_SET`/`TIMEZONE_CHANGED` and daily, the monotonic clock is compared with the wall clock against the last checkpoint. A drift beyond 120 s (or wall time going backwards across a reboot) marks the clock suspect, logs `CLOCK_TAMPER_SUSPECTED`, flags every following event `CLOCK_SUSPECT` and shows a banner until an admin acknowledges it.

## Employees
* Never hard-deleted when they have history: deactivate instead. Only people with no events can be deleted.
* "Delete all data for this person" (erasure request) removes the employee, templates, events and attempts, keeps an audit entry without the name.
* Consent: enrolment always starts with a full-screen notice that the employee answers themselves (Play "prominent disclosure"); "I agree" records consent, "No" collects nothing. The paper-form checkbox on the employee screen is optional extra evidence. "Withdraw consent and delete face data" removes all templates and keeps attendance history.
* Privacy notice text uses Settings → Privacy notice (organisation, contact, https-only policy URL). A "Privacy" link on the kiosk shows it to anyone.
* Enrolment: 8 guided poses (front, left, right, up, down, front-near, front-far, front-smile); each must pass quality gates; a sample with cosine < 0.35 to the first (frontal) sample fails enrolment as "inconsistent person"; duplicate-person check against everyone else at 0.55; self-test must re-recognise the person on 3 of 5 frames before saving. Raw frames never leave memory.

## Device / UX
* Portrait, single activity, lock-task when the app is device owner (see `docs/KIOSK_SETUP.md`), registered as HOME so it returns after reboot.
* Screen kept on; dims to 5 % after 60 s idle; restores immediately on a face.
* Camera watchdog: rebinds after 10 s without frames.
* Thermal throttling: analysis limited to 1 fps at critical thermal status, 2.5 fps when hot, 4 fps on battery ≤ 15 % (not charging); a banner is shown. Storage < 200 MB: banner and backups warn.
* Languages: English and Hindi (Hindi translations are machine-quality first drafts – have a native speaker review).
* Feedback: short beep (ToneGenerator). TTS optional and used only if an offline voice is installed (`isNetworkConnectionRequired == false`).
* Admin entry: long-press the small "Admin" label on the kiosk screen.
* Reports: CSV (UTF-8 with BOM, formula-injection guard) and a minimal XLSX writer (no Apache POI – too large for Android).
