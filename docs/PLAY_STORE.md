# Publishing on Google Play

Checklist for the Play Console. These are my reading of Google Play's policies as of December 2026 –
policies change, so read the current Play Console help pages for each item.

## 1. Build and sign
```bash
./gradlew :app:bundleRelease
```
Upload `app/build/outputs/bundle/release/app-release.aab` (not the APK). Enrol in **Play App Signing**;
the key in `local.properties` is then only your upload key. Keep the keystore and passwords out of git
(already ignored).

## 2. Choose how to distribute (recommended: private)
This app is for one organisation's kiosk. Consider:
* **Managed Google Play private app** (Play Console → Advanced settings → Managed Google Play) – visible only
  to your organisation, a simpler review, fits device-owner kiosks.
* **Closed testing track** – for a pilot with the field test.
* **Public production** – possible, but expect closer review of the camera and device-admin features.

## 3. Privacy policy (required)
1. Fill in `docs/privacy-policy.md`, publish it at a public **https://** URL.
2. Play Console → App content → Privacy policy → paste the URL.
3. In the app: Admin → Settings → *Privacy notice* → set organisation name, privacy contact and the URL.
   It then appears on the kiosk's **Privacy** link, in Admin → *Privacy & licences*, and on the consent screen.

## 4. Prominent disclosure and consent (done in the app)
Before any face data is collected, enrolment shows a full-screen notice to the employee (what is collected,
why, that it stays on the device, retention, the PIN/manual alternative, how to withdraw) with **"I agree"**
and **"No, I do not agree"** buttons. Nothing is captured before "I agree". The choice is written to the
audit log (`CONSENT_GIVEN_ON_SCREEN` / `CONSENT_DECLINED_ON_SCREEN`). Withdrawal deletes the face templates
(`CONSENT_WITHDRAWN`). Keep the paper consent form as well (`PRIVACY_NOTICE_TEMPLATE.md`).

## 5. Data safety form – suggested answers
Google counts data as "collected" when it is transmitted off the device. This app has no INTERNET
permission and never transmits anything, so:

| Question | Answer |
|---|---|
| Does your app collect or share any of the required user data types? | **No** |
| Is all of the user data encrypted in transit? | Not applicable (nothing is transmitted) |
| Do you provide a way for users to request that their data is deleted? | You may still describe it: the administrator can delete a person's face data or all their data on the device |

If you later add any network feature, these answers change – revisit the form.

## 6. Permissions and declarations
| Item | Notes |
|---|---|
| CAMERA | Core feature; explained in the store listing and the consent screen. |
| RECEIVE_BOOT_COMPLETED, WAKE_LOCK | Restart the kiosk after reboot; keep the screen on. |
| FOREGROUND_SERVICE (added by WorkManager) | No foreground-service *type* permission is declared (the LiteRT one was removed), so no FGS declaration form should be required. If the Console asks, answer that the app does not start foreground services itself. |
| Device admin receiver | Used only when the business makes the app **device owner** with adb for kiosk lock-task mode (`KIOSK_SETUP.md`). Mention this in the review notes. |
| INTERNET | Not requested (enforced by the build). |

## 7. Other App content items
* **App access**: the app is usable without credentials; on first start the reviewer sets their own admin PIN. Say so in the App access notes: "Long-press 'Admin' at the top right, set any 6-digit PIN."
* **Target audience**: 18+, not for children. **Ads**: none.
* **Content rating**: complete the questionnaire (no user-generated content, no sharing, no location).
* **Store listing**: describe it as offline attendance for workplaces; do not claim it is "unhackable" or "spoof-proof" (see `SPOOF_TEST_REPORT.md`). Add screenshots of the kiosk and the consent screen.

## 8. Licences
The two face models (Apache-2.0) and their attribution are shipped in the APK and shown under
Admin → *Privacy & licences*. See `docs/MODELS.md` for the training-data caveat.
