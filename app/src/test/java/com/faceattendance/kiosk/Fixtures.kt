package com.faceattendance.kiosk

import com.faceattendance.kiosk.core.math.VectorMath
import com.faceattendance.kiosk.domain.model.FaceObservation
import com.faceattendance.kiosk.domain.model.ImageMetrics
import com.faceattendance.kiosk.domain.model.PointF
import com.faceattendance.kiosk.domain.model.RectF
import kotlin.random.Random

object Fixtures {
    fun face(
        trackingId: Int? = 1, t: Long = 0, yaw: Float = 0f, pitch: Float = 0f, roll: Float = 0f,
        eyes: Float = 0.95f, heightRatio: Float = 0.45f, frameW: Int = 480, frameH: Int = 640, jitter: Float = 0f,
    ): FaceObservation {
        val h = frameH * heightRatio
        val cx = frameW / 2f + jitter; val cy = frameH / 2f
        val box = RectF(cx - h / 2.4f, cy - h / 2, cx + h / 2.4f, cy + h / 2)
        val eyeY = cy - h * 0.1f + jitter * 0.3f
        return FaceObservation(
            trackingId, box, frameW, frameH, yaw, pitch, roll, eyes + jitter * 0.001f, eyes - jitter * 0.001f,
            PointF(cx - h * 0.18f, eyeY), PointF(cx + h * 0.18f, eyeY), PointF(cx, cy + h * 0.08f + jitter * 0.5f), t,
        )
    }

    val goodMetrics = ImageMetrics(brightness = 128f, blurVariance = 300f, screenCue = 0.05f)

    /** A random unit "identity" vector. */
    fun identity(seed: Int, dim: Int = 128): FloatArray {
        val r = Random(seed)
        return VectorMath.l2Normalize(FloatArray(dim) { r.nextFloat() * 2 - 1 })
    }

    /** A noisy sample of [base] with approximate cosine similarity controlled by [noise]. */
    fun sample(base: FloatArray, noise: Float, seed: Int): FloatArray {
        val r = Random(seed)
        val n = VectorMath.l2Normalize(FloatArray(base.size) { r.nextFloat() * 2 - 1 })
        return VectorMath.l2Normalize(FloatArray(base.size) { base[it] + noise * n[it] })
    }
}
