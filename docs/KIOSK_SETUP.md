# Kiosk device setup

Tested only in code; **these steps were not run on a device** during development.

## 1. Prepare the device
* Android 8.0 (API 26) or newer, front camera, ideally a 10" tablet on a fixed wall/desk mount at face height (~1.5 m), facing away from windows.
* Factory reset. During setup **do not add a Google account** (device owner can only be set with no accounts).
* Settings → About → tap *Build number* 7× → Developer options → enable **USB debugging**.
* Set the correct time zone and time. Turn on **Airplane mode** (Wi-Fi off). The app needs no network.

## 2. Build and install
```bash
./gradlew :app:assembleRelease
```
```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```
(Configure signing first – see README. For a trial you can install the debug APK, which also enables fake models and spoof-test mode.)

## 3. Make the app device owner (enables true lock-task kiosk)
```bash
adb shell dpm set-device-owner com.faceattendance.kiosk/.kiosk.KioskDeviceAdminReceiver
```
If this fails with "already several accounts on the device", remove all accounts or factory-reset again.

On the next start the app:
* whitelists itself for lock task and starts lock-task mode (no home/recents, status bar blocked);
* sets itself as the persistent HOME app, so it comes back after reboot;

Without device owner the app still works (screen kept on by the app) but is not locked: HOME/recents can
leave it. You can use Android *screen pinning* manually as a weaker alternative. A boot receiver relaunches it after a restart in either case.

## 4. First run
1. Grant camera permission.
2. Long-press **Admin** (small label at the bottom) → set the admin PIN (6+ digits). Write it down and store it securely – there is no recovery other than a factory reset + restore from backup.
3. Admin → **Diagnostics**: confirm models are REAL (not FAKE/MISSING), device owner = yes, clock OK.
4. Admin → **Backup**: set a backup password (≥ 8 chars) and choose a backup folder (USB OTG drive or SD card recommended).
5. Admin → **Shifts / Holidays**, then **Employees** → add → record consent → **Enrol**.

## 5. Leaving kiosk mode (maintenance)
Admin → Diagnostics → *Exit lock-task (maintenance)* (stops lock task until the app is restarted). To remove device owner completely:
```bash
adb shell dpm remove-active-admin com.faceattendance.kiosk/.kiosk.KioskDeviceAdminReceiver
```
(Only works for test-only builds on newer Android; otherwise factory reset.)

## 6. Power and placement
* Keep the tablet on a charger. The screen dims after 60 s idle and wakes when a face appears.
* Avoid backlight (window behind people) – it causes "too dark" rejections.
* Keep ≥ 200 MB free storage; Diagnostics shows free space.
