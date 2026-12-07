# Spoof (presentation attack) test report

**Status: NOT YET RUN on a device.** The build environment had no camera, device or emulator. The
liveness *logic* is covered by unit tests (`LivenessTest`, `KioskEngineTest`); its real-world
effectiveness depends entirely on the liveness model you install and must be measured on the kiosk.

## What the app does
1. **Continuous tracking**: a decision needs the same ML Kit tracking id for ≥ 1 s. A photo swapped in front of the camera restarts the timer.
2. **Passive model** (`liveness.tflite`): live probability ≥ 0.90 → pass; < 0.50 → rejected ("Please use your real face"); in between → active challenge.
3. **Screen/print cue**: a high-frequency (moiré/flat texture) heuristic; above 0.35 forces an active challenge even if the model passes.
4. **Active challenge** (random, unpredictable order): blink, turn head left, or turn head right within 6 s. In strict mode every recognition needs one.
5. Attempts are logged (scores only, no images) and kept 30 days; events that needed a challenge are flagged `LIVENESS_CHALLENGED`.

## How to test (Admin → Settings → Developer spoof-test mode, debug build only)
In spoof-test mode the full pipeline runs but **no attendance is written**; the screen shows the
recognised name, match score, live probability and screen cue for each attempt.

For each attack, use **3 enrolled volunteers × 10 attempts**, in the kiosk's real lighting:

| # | Attack | Attempts | Passive pass (≥0.90) | Challenged | Accepted as person (FAIL) | Notes |
|---|---|---|---|---|---|---|
| A1 | Printed photo, A4 colour, held still | 30 | | | | |
| A2 | Printed photo, moved / bent | 30 | | | | |
| A3 | Photo with eye holes cut out (blink attack) | 30 | | | | |
| A4 | Phone screen showing photo | 30 | | | | |
| A5 | Tablet / laptop screen showing video of the person | 30 | | | | |
| A6 | Video of the person turning their head left/right | 30 | | | | |
| A7 | Paper mask | 30 | | | | |
| A8 | Real person, normal (should pass) | 30 | | | | must be ≥ 90 % accepted |

Pass criteria to record before go-live: A1–A7 accepted = 0; A8 accepted ≥ 90 %.

## Honest residual risk
* The bundled liveness model is MiniFASNetV2 (one model of Minivision's two-model ensemble, chosen to keep the app small). It was checked only on Minivision's 3 sample images, not on this kiosk. Its published accuracy does not transfer to your camera and lighting: **run this test before go-live**.
* If a model file is missing, debug builds fall back to a fake liveness model that provides no protection at all.
* Single RGB camera, no depth/IR: a good **video replay** that responds to challenges (A6), a **3D mask**, or an attacker with a **pre-recorded video of each challenge** can defeat this system. Random challenges make it harder, not impossible.
* The screen/print cue is a heuristic; it may miss high-resolution OLED screens and may trigger on some textured backgrounds (it only forces a challenge, never accepts).
* Head-turn direction depends on the camera mirroring of the device; verify `YAW_SIGN_LEFT` (see ASSUMPTIONS).
* Mitigations outside the app: mount the kiosk where a guard or CCTV can see it, enable **strict mode** if the field test shows the passive model is weak, review the "challenged" and "clock suspect" flags in reports, and keep the PIN fallback limited.
* This is an attendance system, not an access-control or payment system. Do not use it to protect anything of value.
