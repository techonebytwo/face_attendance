# Rebuilding the bundled models

Run on a desktop (not part of the app build). Python 3.11+.

```bash
python3 -m venv .venv && . .venv/bin/activate
pip install tensorflow onnx onnxruntime onnx2tf onnx_graphsurgeon sng4onnx psutil opencv-python-headless numpy
```

## face_embedding.tflite – SFace (OpenCV Zoo, Apache-2.0)
```bash
curl -L -o sface.onnx https://media.githubusercontent.com/media/opencv/opencv_zoo/main/models/face_recognition_sface/face_recognition_sface_2021dec.onnx
sha256sum sface.onnx   # 0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79
python clean_sface.py sface.onnx sface_clean.onnx
onnx2tf -i sface_clean.onnx -o out_sface -osd -nuo
cp out_sface/sface_clean_float32.tflite ../../app/src/main/assets/models/face_embedding.tflite
```
Verified: cosine(ONNX, TFLite) = 1.000000 on 4 inputs (max abs diff < 2e-5).

## liveness.tflite – MiniFASNetV2 80×80, crop scale 2.7 (Minivision Silent-Face-Anti-Spoofing, Apache-2.0)
The weights are a legacy PyTorch `.pth`; `build_minifasnet.py` reads it **without PyTorch** and rebuilds the
network as ONNX (all 334 tensors used; architecture copied from `src/model_lib/MiniFASNet.py`, with a
Softmax added at the end).
```bash
git clone --depth 1 https://github.com/minivision-ai/Silent-Face-Anti-Spoofing.git sfas
python build_minifasnet.py sfas/resources/anti_spoof_models/2.7_80x80_MiniFASNetV2.pth minifasnet_v2.onnx
onnx2tf -i minifasnet_v2.onnx -o out_fas -osd -nuo
cp out_fas/minifasnet_v2_float32.tflite ../../app/src/main/assets/models/liveness.tflite
```
Check against the repository's sample images, using its own RetinaFace detector and crop code
(`check_minifasnet.py` expects the clone in `dl/sfas`):

| Image | Expected | Rebuilt model (fake, real, other) | TFLite vs ONNX max diff |
|---|---|---|---|
| image_T1.jpg | real | 0.0001, **0.9902**, 0.0097 → live | 1.2e-7 |
| image_F1.jpg | fake | 0.0837, 0.0013, 0.9150 → spoof | 6.4e-7 |
| image_F2.jpg | fake | 0.0002, 0.0006, 0.9992 → spoof | 3.7e-9 |

Tools used: tensorflow 2.22.0, onnx 1.20.1, onnxruntime 1.26.0, onnx2tf 2.6.9, opencv 4.13.0.
