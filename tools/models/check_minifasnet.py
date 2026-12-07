import sys, math, numpy as np, cv2, onnxruntime as ort
sys.path.insert(0, 'dl/sfas')  # only for their numpy/cv2 crop helper (no torch import)
from src.generate_patches import CropImage
det = cv2.dnn.readNetFromCaffe('dl/sfas/resources/detection_model/deploy.prototxt', 'dl/sfas/resources/detection_model/Widerface-RetinaFace.caffemodel')
def bbox(img):
    h, w = img.shape[:2]; ar = w / h; im = img
    if w * h >= 192 * 192: im = cv2.resize(img, (int(192 * math.sqrt(ar)), int(192 / math.sqrt(ar))))
    det.setInput(cv2.dnn.blobFromImage(im, 1, mean=(104, 117, 123)), 'data')
    o = det.forward('detection_out').squeeze(); i = np.argmax(o[:, 2])
    l, t, r, b = o[i, 3] * w, o[i, 4] * h, o[i, 5] * w, o[i, 6] * h
    return [int(l), int(t), int(r - l + 1), int(b - t + 1)]
sess = ort.InferenceSession(sys.argv[1])
for n in ['image_T1.jpg', 'image_F1.jpg', 'image_F2.jpg']:
    img = cv2.imread(f'dl/sfas/images/sample/{n}')
    patch = CropImage().crop(img, bbox(img), 2.7, 80, 80, True).astype(np.float32)  # BGR, 0..255
    p = sess.run(None, {'input': patch.transpose(2, 0, 1)[None]})[0][0]
    print(n, 'probs', np.round(p, 4), '-> live' if np.argmax(p) == 1 else '-> spoof')
