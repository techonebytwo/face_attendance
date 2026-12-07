# Field test – setting thresholds with real models

Do this **after installing the real models** and **before go-live**, on the real kiosk, in the real
location, at the times people actually arrive (morning light, evening light).

## Setup
1. Debug build (for spoof-test mode) or release build with a test database.
2. Enrol 20–30 volunteers who agreed to take part (mix of ages, skin tones, glasses, beards, head-covers).
3. Settings: note the current thresholds. Keep strict mode off for the first round.

## Genuine attempts (false rejections)
Each volunteer: 10 attempts over ≥ 3 days, normal walking approach. Record each result.

## Impostor attempts (false acceptances) – the important one
1. Temporarily **deactivate** 5–10 enrolled volunteers.
2. Have those deactivated people try the kiosk 10 times each. Any "IN/OUT marked" for them = **false acceptance**.
3. Also test look-alikes (siblings, twins) if present.
4. In spoof-test mode the screen shows the best match score for each attempt – write it down even when rejected.

## Choosing thresholds
* Recognition attempts (Admin → Diagnostics → Attempts) list `bestScore` and `secondScore` for every attempt; copy them into the sheet below.
* Set `matchThreshold` **above the highest impostor score observed + 0.05** (never below 0.40).
* Check the resulting genuine acceptance rate; if it is below ~95 %, improve lighting and add enrolment samples before lowering anything.
* Set `marginThreshold` above the highest (best − second) gap seen in look-alike pairs if any were accepted.
* Liveness: set `livenessPassThreshold` above the highest live score seen in spoof attempts (`SPOOF_TEST_REPORT.md`).

**Target**: 0 false acceptances in ≥ 500 impostor attempts. A wrong person must never be marked present.

## Results template (CSV)
Save as `field_test_results.csv`:
```csv
date,time,volunteer_id,attempt_type,lighting,glasses,result,best_score,second_score,live_score,seconds_to_result,notes
2026-12-08,09:02,V01,genuine,morning,no,MARKED_IN,0.78,0.31,0.97,1.8,
2026-12-08,09:03,V07,impostor,morning,yes,NOT_RECOGNISED,0.44,0.40,0.95,4.0,deactivated V07
2026-12-08,09:05,V03,spoof_phone,morning,no,SPOOF_REJECTED,0.71,0.22,0.12,2.2,phone screen A4
```
`attempt_type`: genuine | impostor | spoof_print | spoof_phone | spoof_video | spoof_mask.
`result`: MARKED_IN | MARKED_OUT | ALREADY | NOT_RECOGNISED | SPOOF_REJECTED | CHALLENGE_FAILED | TIMEOUT.

## Summary to record
| Metric | Value |
|---|---|
| Genuine attempts / accepted / FRR | |
| Impostor attempts / accepted (FAR) | |
| Highest impostor score | |
| Chosen matchThreshold / margin | |
| Spoof attempts / accepted | |
| Median time to result (s) | |
