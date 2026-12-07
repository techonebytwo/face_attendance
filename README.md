# Face Attendance Kiosk (offline, Android)

A shared Android phone/tablet at the entrance records IN/OUT attendance for ~100 employees by face.
Everything stays on the device: **no INTERNET permission, no server, no cloud, no analytics, no crash SDK**.
A PIN-protected admin enrols employees, edits records, exports reports and makes encrypted backups.

Kotlin · Jetpack Compose (Material 3) · MVVM + Clean Architecture · Hilt · Coroutines/StateFlow ·
CameraX · ML Kit face detection (bundled) · LiteRT · Room + SQLCipher (key in Android Keystore) · WorkManager.

## Build
Requirements: JDK 21, Android SDK with platform `android-37.2` and build-tools 37.0.0.

```bash
echo "sdk.dir=/path/to/android-sdk" > local.properties
```
```bash
./gradlew :app:assembleDebug
```
```bash
./gradlew :app:testDebugUnitTest
```
```bash
./gradlew :app:assembleRelease
```
Device tests (need a connected device/emulator):
```bash
./gradlew :app:connectedDebugAndroidTest
```

The app ships with free, Apache-2.0 face models (SFace + MiniFASNet, see `docs/MODELS.md`). The debug
build also enables the developer spoof-test mode.

### Release signing
Add to `local.properties` (never commit it, nor the keystore):
```
release.storeFile=/absolute/path/release.jks
release.storePassword=...
release.keyAlias=...
release.keyPassword=...
```
Without these the release APK is built unsigned. Create a key with:
```bash
keytool -genkeypair -v -keystore release.jks -keyalg RSA -keysize 4096 -validity 10000 -alias kiosk
```

## Network guarantee
* `INTERNET` is stripped from the merged manifest (`tools:node="remove"`).
* The build task `verify<Variant>ManifestPolicy` fails the build if INTERNET appears or `allowBackup` is not false (report: `app/build/reports/manifestPolicy/`).
* `ManifestPolicyTest`, `SourceManifestTest` and the device test `DeviceSecurityTest` check it again.

## Layout
```
app/src/main/java/com/faceattendance/kiosk/
  core/      crypto (PIN hash, lockout, AES-GCM, DB key, backup crypto), time, math, safe logging
  data/      Room entities/DAOs/migrations, repositories (attendance, employees, backup, retention, clock monitor)
  domain/    quality gates, alignment, matching, temporal confirmation, liveness policy, attendance rules, enrolment, reports
  ml/        model interfaces, LiteRT loaders + shape validation, fake models
  camera/    CameraX + ML Kit frame pipeline, watchdog
  app/       bootstrap, admin session, PIN punch, gallery, device health, feedback
  ui/        Compose screens (kiosk + admin)
  work/      daily backup and maintenance workers
  kiosk/     device-owner / lock-task, boot and time-change receivers
```

## Documentation
| File | Content |
|---|---|
| `docs/ASSUMPTIONS.md` | every default and decision |
| `docs/VERSIONS.md` | library versions used |
| `docs/MODELS.md` | where to put models, required shapes, licence checklist |
| `docs/SPOOF_TEST_REPORT.md` | liveness design, test protocol, residual risk |
| `docs/KIOSK_SETUP.md` | device-owner / adb setup |
| `docs/OPERATIONS.md` | admin guide, backups, troubleshooting |
| `docs/PRIVACY_NOTICE_TEMPLATE.md` | notice + consent form (India DPDP Act notes, non-face alternative) |
| `docs/FIELD_TEST.md` | how to set thresholds, CSV template |
| `docs/PLAY_STORE.md` | Play Console checklist (privacy policy, Data safety, declarations) |
| `docs/privacy-policy.md` | privacy policy to fill in and host |
| `THIRD_PARTY_LICENSES.md` | licences |
| `tools/models/README.md` | how the bundled models were converted and checked |

## Before production
1. Read the model licence notes and the remaining training-data risk (`docs/MODELS.md`).
2. Run the field test and set thresholds from it (`docs/FIELD_TEST.md`).
3. Run and record the spoof tests (`docs/SPOOF_TEST_REPORT.md`).
4. Publish the privacy policy and set its URL in Admin → Settings (`docs/PLAY_STORE.md`); keep paper consent forms too (`docs/PRIVACY_NOTICE_TEMPLATE.md`).
5. Set up the device as kiosk (`docs/KIOSK_SETUP.md`), configure backups.
