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
No model is bundled. When you add `face_embedding.tflite` and `liveness.tflite`, add their source,
licence and required attribution here (see the checklist in `docs/MODELS.md`).

| Model file | Source | Licence | Commercial use OK? | SHA-256 |
|---|---|---|---|---|
| face_embedding.tflite | _fill in_ | _fill in_ | _fill in_ | _fill in_ |
| liveness.tflite | _fill in_ | _fill in_ | _fill in_ | _fill in_ |

The full text of the Apache License 2.0 is at https://www.apache.org/licenses/LICENSE-2.0.
