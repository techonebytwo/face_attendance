# Face models

## Bundled models (free, Apache-2.0, OK for commercial / Play Store use)
| File | Model | Source | Input → output | SHA-256 |
|---|---|---|---|---|
| `face_embedding.tflite` | SFace (MobileFaceNet, SFace loss), float32, 38.5 MB | [OpenCV Zoo](https://github.com/opencv/opencv_zoo/tree/main/models/face_recognition_sface) | `[1,112,112,3]` RGB 0..255 (normalised inside the model) → `[1,128]` | `34daa605…5d93dc6` |
| `liveness.tflite` | MiniFASNetV2, 80×80, crop scale 2.7, float32, 1.7 MB | [Minivision Silent-Face-Anti-Spoofing](https://github.com/minivision-ai/Silent-Face-Anti-Spoofing) | `[1,80,80,3]` BGR 0..255 → `[1,3]` softmax (index 1 = real) | `79b99ed6…5dced59` |

* Both licence files were read from the official repositories (Apache-2.0, which covers the weights published there). The licence text and attribution ship inside the APK at `assets/models/LICENSES.txt`.
* Conversion steps, scripts and the checks that were run are in `tools/models/README.md`. The SFace TFLite output equals the original ONNX (cosine 1.000000). The rebuilt MiniFASNet classifies Minivision's sample images correctly (real 0.99; both fakes → spoof).
* The liveness crop reproduces Minivision's `CropImage` exactly (unit-tested in `LivenessCropTest`). The face box comes from ML Kit instead of their RetinaFace detector, so scores on the device may shift slightly – confirm in the spoof test.
* **Residual licence risk:** the repositories do not state the training datasets. Apache-2.0 from the publishers is the cleanest free option available, but face-recognition training data is often research-licensed. If the app becomes a significant business, have a lawyer review this or buy a commercially licensed model.
* SFace reference: OpenCV uses cosine ≥ 0.363 as "same person" on LFW photos. The app's default 0.60 is deliberately much stricter (kiosk conditions are controlled and a wrong person must never be accepted). Set the final value from the field test.

To replace a model, follow the rest of this page.

## Replacing the models

The app needs both files. If a file is missing or invalid, debug builds fall back to fake deterministic models (`FakeEmbeddingModel`,
`FakeLivenessModel`) and release builds refuse to recognise or enrol. Do **not** download models from
unknown sites.

## Where to put them
```
app/src/main/assets/models/face_embedding.tflite   (required)
app/src/main/assets/models/liveness.tflite         (required – the kiosk stays "Not ready" without it)
app/src/main/assets/models/model_config.json       (optional overrides, see below)
```
Rebuild after adding them. `*.tflite` is stored uncompressed in the APK.

## Required tensor shapes (checked at start-up)
| Model | Input | Output |
|---|---|---|
| Embedding | `[1, H, W, 3]` FLOAT32, H and W in 48..320 (typically 112×112) | `[1, D]` FLOAT32, D ∈ {128, 192, 256, 512} |
| Liveness | `[1, H, W, 3]` FLOAT32, H and W in 32..320 | `[1, N]` FLOAT32, N ∈ 1..4 (single probability/logit, or class scores) |

Both files must be present and valid; if either is missing or a check fails, **Admin → Diagnostics** shows the exact reason (e.g. "Embedding output must be [1,D] …")
and the kiosk shows "Not ready". Quantised (INT8/UINT8) inputs are not supported – use a float model.

The model version stored with each template is `<file name without extension>-<first 12 hex of SHA-256>`. Changing the
embedding model makes all existing templates stale: Diagnostics shows the count and every person must
be re-enrolled (old templates are never compared against a new model).

## model_config.json (optional)
```json
{
  "embeddingMean": 127.5, "embeddingStd": 128.0, "embeddingBgr": false,
  "livenessMean": 0.0, "livenessStd": 255.0, "livenessBgr": false,
  "livenessCropScale": 2.7, "livenessLiveIndex": 1, "livenessOutputIsLogits": false
}
```
`pixel' = (pixel − mean) / std`. The embedding input is the face aligned with the 5-point ArcFace
template (eyes at the canonical positions for 112×112, scaled to the model size). The liveness input
is a square crop of `cropScale ×` the face box around the face centre.

## Choosing models – licence checklist
Before using any model, confirm and record **for each file**:
- [ ] Source URL and the organisation that published it (official repository only).
- [ ] Licence of the **weights** (not just the code). Many face-recognition weights are research-only / non-commercial (e.g. some InsightFace releases) – these cannot be used in a commercial deployment.
- [ ] Licence of the **training data** and any restrictions it carries.
- [ ] Commercial use permitted? Attribution required? Add the notice to `THIRD_PARTY_LICENSES.md`.
- [ ] SHA-256 of the file you ship (Diagnostics shows the prefix).
- [ ] Conversion steps to `.tflite`, if you converted it yourself.
- [ ] Measured accuracy on your own field test (`docs/FIELD_TEST.md`) – published benchmarks do not transfer to your lighting, camera and population.
- [ ] Bias check across age, gender and skin tone groups in your workforce.

Typical candidates to evaluate (check licences yourself): MobileFaceNet-style 112×112 → 128/192-d
embedding models; MiniFASNet-style passive anti-spoofing models (80×80, 2–3 classes).

## After installing real models
1. Re-enrol everybody (8 poses each).
2. Run the field test and set `matchThreshold`, `marginThreshold` and liveness thresholds from its results.
3. Run the spoof tests in `docs/SPOOF_TEST_REPORT.md` and fill in the results table.
