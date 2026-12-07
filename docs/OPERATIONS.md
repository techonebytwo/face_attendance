# Operations guide (for the admin)

## Daily
* Kiosk shows green **IN marked / OUT marked** with name and time. Amber = guidance (move closer, too dark…). Red = not recognised / please use your real face.
* People who are not recognised can use **Use PIN** (employee code + personal PIN) if PIN fallback is enabled, or ask the admin for a manual entry.
* A red **clock** banner means the device time changed unexpectedly. Check the time, then Admin → Diagnostics → *Acknowledge clock warning*. Events recorded meanwhile are flagged `CLOCK_SUSPECT` in reports.

## Admin menu (long-press "Admin" on the kiosk)
| Screen | Use it to |
|---|---|
| Employees | add, edit, deactivate/reactivate, set a fallback PIN, record consent, enrol or add more face samples, delete all data for one person (erasure request) |
| Attendance | view the log by date range / person; add a manual entry, edit or void an entry – a reason is always required and the original is kept |
| Reports | daily, monthly, late arrivals, early exits, absent, total hours → export CSV or XLSX to any folder (USB, SD card) |
| Shifts & holidays | define shift start/end and grace minutes (overnight shifts are supported), holiday dates |
| Backup | set the backup password and folder, back up now, restore (always shows a dry run first) |
| Settings | every recognition, liveness, quality, retention and device threshold; all changes are audited |
| Privacy & licences | the notice shown to employees, open-source and model licences |
| Diagnostics | model status, template counts, device owner, battery/thermal/storage, root/debugger warnings, clock state, audit log, recognition attempts |

## Enrolment tips
* Enrolment starts with a privacy notice: hand the device to the employee and let **them** choose "I agree" or "No". If they decline, set up a PIN for them or record attendance manually. Paper forms (`PRIVACY_NOTICE_TEMPLATE.md`) are recommended as well.
* To withdraw consent: Employees → person → *Withdraw consent and delete face data*.
* Even light on the face, no hat/sunglasses; glasses are fine if worn daily (enrol with them).
* Follow the 8 on-screen poses. If "looks like another enrolled person" appears, stop and check – it may be a duplicate record or a look-alike; do not force it.
* If a person is often rejected later: Employees → *Add samples* in the real kiosk lighting.

## Backups
* Automatic daily at 02:00 (device must be on) to the chosen folder; the newest 14 are kept.
* Copy backups off the device weekly (e.g. to a USB stick kept in a locked drawer). The file is encrypted with the backup password – **without the password it cannot be restored**.
* Restore: Admin → Backup → Restore → choose file → password → review dry-run counts → confirm. All current data is replaced.
* A factory reset destroys the device encryption key; the only way back is a backup.

## Changing thresholds
Only change thresholds based on the field test (`FIELD_TEST.md`). Raising `matchThreshold` reduces
false acceptances (wrong person) at the cost of more rejections. The app will not accept a value below 0.40.

## Data retention
Recognition attempts: 30 days. Attendance and audit: 3 years (configurable). Purge runs daily at 03:00.

## Troubleshooting
| Symptom | Action |
|---|---|
| "Not ready" | Diagnostics → model status. Missing/invalid model files, or the camera permission was denied. |
| Black preview | The watchdog restarts the camera after 10 s; if it persists, reboot the device. |
| Many "too dark" | Add front lighting; avoid windows behind people. |
| Locked out of admin | Wait (lockout grows to max 1 h). No back door exists by design. |
| Forgot admin PIN | Factory reset, reinstall, restore the latest backup (restores the PIN in the backup – you need that PIN or reset again). |
| Low battery / hot banner | Recognition slows down to protect the device; check the charger and ventilation. |
