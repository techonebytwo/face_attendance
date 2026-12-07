# Third-party licences

The app bundles the following libraries (all fetched from Google Maven or Maven Central).

| Component | Licence |
|---|---|
| AndroidX (Core, Activity, Compose, Material 3, Navigation, Lifecycle, Room, SQLite, WorkManager, CameraX, DocumentFile, Hilt-AndroidX) | Apache License 2.0 |
| Dagger / Hilt | Apache License 2.0 |
| Kotlin standard library, kotlinx.coroutines, kotlinx.serialization | Apache License 2.0 |
| LiteRT (`com.google.ai.edge.litert`) | Apache License 2.0 |
| ML Kit Face Detection (bundled model) | ML Kit Terms of Service (https://developers.google.com/ml-kit/terms) |
| SQLCipher for Android (`net.zetetic:sqlcipher-android`) | BSD-style (Zetetic LLC) – include its notice in distributions |
| SQLite | Public domain |

Test-only (not shipped): JUnit 5/4 (EPL 2.0 / EPL 1.0), MockK (Apache 2.0), Turbine (Apache 2.0),
Robolectric (MIT), AndroidX Test (Apache 2.0).

## Face models
| Model file | Source | Licence | Commercial use | Changes made |
|---|---|---|---|---|
| face_embedding.tflite | SFace by Yaoyao Zhong, ONNX by Chengrui Wang, OpenCV Zoo – https://github.com/opencv/opencv_zoo/tree/main/models/face_recognition_sface | Apache-2.0 | Permitted by the licence | Graph inputs cleaned, converted ONNX → TFLite float32 |
| liveness.tflite | MiniFASNetV2 (2.7_80x80), Minivision AI – https://github.com/minivision-ai/Silent-Face-Anti-Spoofing | Apache-2.0 | Permitted by the licence | Rebuilt as ONNX from the published weights, softmax added, converted to TFLite float32 |

The Apache-2.0 text and these attributions are shipped in the APK at `assets/models/LICENSES.txt`.
Training-data licences are not stated by either project; see `docs/MODELS.md`.

The full text of the Apache License 2.0 is at https://www.apache.org/licenses/LICENSE-2.0.
