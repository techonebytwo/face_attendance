package com.faceattendance.kiosk.camera

import android.graphics.Bitmap
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.faceattendance.kiosk.core.log.SafeLog
import com.faceattendance.kiosk.domain.model.FaceObservation
import com.faceattendance.kiosk.domain.model.ImageMetrics
import com.faceattendance.kiosk.domain.model.KioskSettings
import com.faceattendance.kiosk.domain.model.PointF
import com.faceattendance.kiosk.domain.model.RectF
import com.faceattendance.kiosk.domain.quality.FaceAligner
import com.faceattendance.kiosk.domain.quality.ImageMetricsCalculator
import com.faceattendance.kiosk.domain.quality.QualityGate
import com.faceattendance.kiosk.ml.EmbeddingModel
import com.faceattendance.kiosk.ml.LivenessModel
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import java.util.concurrent.TimeUnit
import kotlin.math.max

/** Output of one analysed frame. Contains no pixels: only geometry, metrics and the embedding vector. */
class FrameResult(
    val face: FaceObservation?,
    val metrics: ImageMetrics?,
    val embedding: FloatArray?,
    val liveScore: Float?,
    val quality: Float,
    val elapsedRealtime: Long,
)

/**
 * CameraX analyzer: front camera frames (RGBA_8888, KEEP_ONLY_LATEST) -> ML Kit largest face ->
 * geometry gates -> eye alignment -> pixel gates -> embedding + passive liveness.
 * All bitmaps/arrays are reused between frames; nothing is ever written to disk.
 */
class FramePipeline(
    private val embeddingModel: () -> EmbeddingModel?,
    private val livenessModel: () -> LivenessModel?,
    private val settings: () -> KioskSettings,
    private val elapsedClock: () -> Long,
    /** When true, embeddings are computed even if the head pose is outside kiosk limits (enrolment poses, challenges). */
    private val relaxedPose: () -> Boolean,
    private val onResult: (FrameResult) -> Unit,
) : ImageAnalysis.Analyzer, AutoCloseable {

    private val detector: FaceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.15f)
            .enableTracking()
            .build()
    )
    private val aligner = FaceAligner()
    private val metricsCalc = ImageMetricsCalculator()

    // Reused buffers
    private var bitmap: Bitmap? = null
    private var pixels = IntArray(0)
    private var embRgb = FloatArray(0)
    private var embGray = FloatArray(0)
    private var liveRgb = FloatArray(0)

    @Volatile var lastFrameElapsed: Long = 0L
        private set
    @Volatile var minFrameIntervalMs: Long = 0L
    private var lastProcessed = 0L
    @Volatile private var closed = false

    override fun analyze(image: ImageProxy) {
        try {
            val now = elapsedClock()
            lastFrameElapsed = now
            if (closed || now - lastProcessed < minFrameIntervalMs) return
            lastProcessed = now
            process(image, now)
        } catch (t: Throwable) {
            SafeLog.e("frame analysis failed", t)
        } finally {
            image.close()
        }
    }

    private fun process(image: ImageProxy, now: Long) {
        val w = image.width; val h = image.height
        val rotation = image.imageInfo.rotationDegrees
        val bmp = bitmap?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            bitmap?.recycle(); bitmap = it; pixels = IntArray(w * h)
        }
        val plane = image.planes[0]
        val buf = plane.buffer
        buf.rewind()
        if (plane.rowStride == w * 4) {
            bmp.copyPixelsFromBuffer(buf)
        } else {
            // Copy row by row, dropping padding.
            val row = ByteArray(w * 4)
            val tight = java.nio.ByteBuffer.allocate(w * h * 4)
            for (y in 0 until h) { buf.position(y * plane.rowStride); buf.get(row); tight.put(row) }
            tight.rewind(); bmp.copyPixelsFromBuffer(tight)
        }
        val faces = Tasks.await(detector.process(InputImage.fromBitmap(bmp, rotation)), 2, TimeUnit.SECONDS)
        val upW = if (rotation % 180 == 0) w else h
        val upH = if (rotation % 180 == 0) h else w
        val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
        if (face == null) { onResult(FrameResult(null, null, null, null, 0f, now)); return }
        val obs = toObservation(face, upW, upH, now)
        val s = settings()
        val geo = QualityGate.checkGeometry(obs, s)
        val poseOnly = setOf(
            com.faceattendance.kiosk.domain.quality.QualityIssue.TURN_STRAIGHT,
            com.faceattendance.kiosk.domain.quality.QualityIssue.HEAD_LEVEL,
            com.faceattendance.kiosk.domain.quality.QualityIssue.EYES_CLOSED,
        )
        val blocking = if (relaxedPose()) geo.filterNot { it in poseOnly } else geo
        val emb = embeddingModel()
        if (blocking.isNotEmpty() || emb == null || obs.leftEye == null || obs.rightEye == null) {
            onResult(FrameResult(obs, null, null, null, 0f, now)); return
        }
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val ew = emb.inputWidth; val eh = emb.inputHeight
        if (embRgb.size != ew * eh * 3) { embRgb = FloatArray(ew * eh * 3); embGray = FloatArray(ew * eh) }
        val t = aligner.eyeTransform(obs.leftEye, obs.rightEye, ew, eh)
        aligner.sample(pixels, w, h, rotation, t, ew, eh, embRgb, embGray)
        val metrics = metricsCalc.compute(embGray, ew, eh)
        if (QualityGate.checkPixels(metrics, s).isNotEmpty()) {
            onResult(FrameResult(obs, metrics, null, null, 0f, now)); return
        }
        val embedding = emb.embed(embRgb)
        var live: Float? = null
        livenessModel()?.let { lm ->
            val lw = lm.inputWidth; val lh = lm.inputHeight
            if (liveRgb.size != lw * lh * 3) liveRgb = FloatArray(lw * lh * 3)
            val side = max(obs.box.width, obs.box.height) * lm.cropScale
            aligner.sample(pixels, w, h, rotation, aligner.boxTransform(obs.box.centerX, obs.box.centerY, side, lw, lh), lw, lh, liveRgb, null)
            live = lm.liveProbability(liveRgb)
        }
        onResult(FrameResult(obs, metrics, embedding, live, QualityGate.score(obs, metrics, s), now))
    }

    private fun toObservation(f: Face, upW: Int, upH: Int, now: Long): FaceObservation {
        fun lm(type: Int) = f.getLandmark(type)?.position?.let { PointF(it.x, it.y) }
        // ML Kit LEFT_EYE is the subject's left eye, which appears on the RIGHT of a non-mirrored image.
        val subjectLeft = lm(FaceLandmark.LEFT_EYE); val subjectRight = lm(FaceLandmark.RIGHT_EYE)
        val (imgLeft, imgRight) = if (subjectLeft != null && subjectRight != null && subjectLeft.x > subjectRight.x)
            subjectRight to subjectLeft else subjectLeft to subjectRight
        val b = f.boundingBox
        return FaceObservation(
            trackingId = f.trackingId,
            box = RectF(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat()),
            frameWidth = upW, frameHeight = upH,
            yaw = f.headEulerAngleY, pitch = f.headEulerAngleX, roll = f.headEulerAngleZ,
            leftEyeOpen = f.leftEyeOpenProbability, rightEyeOpen = f.rightEyeOpenProbability,
            leftEye = imgLeft, rightEye = imgRight, nose = lm(FaceLandmark.NOSE_BASE),
            timestampMs = now,
        )
    }

    override fun close() {
        closed = true
        detector.close()
        bitmap?.recycle(); bitmap = null
        pixels = IntArray(0); embRgb = FloatArray(0); embGray = FloatArray(0); liveRgb = FloatArray(0)
    }
}
