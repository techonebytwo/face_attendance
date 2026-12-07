package com.faceattendance.kiosk.domain

import com.faceattendance.kiosk.Fixtures
import com.faceattendance.kiosk.domain.model.ImageMetrics
import com.faceattendance.kiosk.domain.model.KioskSettings
import com.faceattendance.kiosk.domain.model.PointF
import com.faceattendance.kiosk.domain.quality.FaceAligner
import com.faceattendance.kiosk.domain.quality.ImageMetricsCalculator
import com.faceattendance.kiosk.domain.quality.QualityGate
import com.faceattendance.kiosk.domain.quality.QualityIssue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class QualityAndAlignmentTest {
    private val s = KioskSettings()

    @Test fun goodFacePasses() {
        assertEquals(emptyList<QualityIssue>(), QualityGate.checkGeometry(Fixtures.face(), s))
        assertEquals(emptyList<QualityIssue>(), QualityGate.checkPixels(Fixtures.goodMetrics, s))
    }

    @Test fun geometryGates() {
        assertEquals(listOf(QualityIssue.NO_FACE), QualityGate.checkGeometry(null, s))
        assertTrue(QualityIssue.TOO_SMALL in QualityGate.checkGeometry(Fixtures.face(heightRatio = 0.2f), s))
        assertTrue(QualityIssue.TOO_SMALL !in QualityGate.checkGeometry(Fixtures.face(heightRatio = 0.26f), s))
        assertTrue(QualityIssue.TURN_STRAIGHT in QualityGate.checkGeometry(Fixtures.face(yaw = 25f), s))
        assertTrue(QualityIssue.HEAD_LEVEL in QualityGate.checkGeometry(Fixtures.face(pitch = -25f), s))
        assertTrue(QualityIssue.TILT_STRAIGHT in QualityGate.checkGeometry(Fixtures.face(roll = 16f), s))
        assertTrue(QualityIssue.EYES_CLOSED in QualityGate.checkGeometry(Fixtures.face(eyes = 0.2f), s))
    }

    @Test fun pixelGates() {
        assertTrue(QualityIssue.TOO_DARK in QualityGate.checkPixels(ImageMetrics(20f, 300f), s))
        assertTrue(QualityIssue.TOO_BRIGHT in QualityGate.checkPixels(ImageMetrics(240f, 300f), s))
        assertTrue(QualityIssue.BLURRY in QualityGate.checkPixels(ImageMetrics(128f, 5f), s))
    }

    private fun texture(w: Int, h: Int): FloatArray {
        val r = Random(1)
        return FloatArray(w * h) { i -> val x = i % w; val y = i / w; (128 + 60 * kotlin.math.sin(x / 3.0) * kotlin.math.cos(y / 4.0) + r.nextInt(20)).toFloat() }
    }

    private fun boxBlur(g: FloatArray, w: Int, h: Int, k: Int = 3): FloatArray = FloatArray(w * h) { i ->
        val x = i % w; val y = i / w; var s = 0f; var n = 0
        for (dy in -k..k) for (dx in -k..k) { val xx = x + dx; val yy = y + dy
            if (xx in 0 until w && yy in 0 until h) { s += g[yy * w + xx]; n++ } }
        s / n
    }

    @Test fun laplacianSeparatesSharpFromBlurred() {
        val calc = ImageMetricsCalculator()
        val sharp = texture(112, 112)
        val blurred = boxBlur(sharp, 112, 112)
        val vs = calc.laplacianVariance(sharp, 112, 112)
        val vb = calc.laplacianVariance(blurred, 112, 112)
        assertTrue(vs > 4 * vb, "sharp=$vs blurred=$vb")
        assertEquals(0f, calc.laplacianVariance(FloatArray(112 * 112) { 100f }, 112, 112), 1e-3f)
    }

    @Test fun brightnessAndScreenCue() {
        val calc = ImageMetricsCalculator()
        assertEquals(77f, calc.compute(FloatArray(64 * 64) { 77f }, 64, 64).brightness, 1e-3f)
        val checker = FloatArray(64 * 64) { i -> if ((i % 64 + i / 64) % 2 == 0) 40f else 220f }
        val smooth = FloatArray(64 * 64) { i -> (i % 64) * 3f }
        assertTrue(calc.screenCue(checker, 64, 64) > 0.8f)
        assertTrue(calc.screenCue(smooth, 64, 64) < 0.05f)
    }

    @Test fun eyeTransformMapsCanonicalEyesOntoDetectedEyes() {
        val a = FaceAligner()
        val le = PointF(200f, 300f); val re = PointF(280f, 310f)
        val t = a.eyeTransform(le, re, 112, 112)
        assertEquals(le.x, t.mapX(FaceAligner.CANON_LEFT.x, FaceAligner.CANON_LEFT.y), 1e-3f)
        assertEquals(le.y, t.mapY(FaceAligner.CANON_LEFT.x, FaceAligner.CANON_LEFT.y), 1e-3f)
        assertEquals(re.x, t.mapX(FaceAligner.CANON_RIGHT.x, FaceAligner.CANON_RIGHT.y), 1e-3f)
        assertEquals(re.y, t.mapY(FaceAligner.CANON_RIGHT.x, FaceAligner.CANON_RIGHT.y), 1e-3f)
    }

    @Test fun rawIndexRotationsAreConsistent() {
        // 4x2 raw buffer; check every upright pixel maps to a unique raw pixel for each rotation.
        for (rot in listOf(0, 90, 180, 270)) {
            val upW = if (rot % 180 == 0) 4 else 2; val upH = if (rot % 180 == 0) 2 else 4
            val seen = HashSet<Int>()
            for (y in 0 until upH) for (x in 0 until upW) seen += FaceAligner.rawIndex(x, y, 4, 2, rot)
            assertEquals(8, seen.size, "rotation $rot")
            assertTrue(seen.all { it in 0 until 8 })
        }
        // 90° CW: the raw top-left pixel (0,0) becomes the upright top-right pixel.
        assertEquals(0, FaceAligner.rawIndex(1, 0, 4, 2, 90))
    }

    @Test fun sampleProducesUprightCropFromRotatedBuffer() {
        val a = FaceAligner()
        // raw 4x2, rotation 90 => upright 2x4. Fill raw with distinct red values.
        val raw = IntArray(8) { (0xFF shl 24) or ((it * 10) shl 16) }
        val out = FloatArray(2 * 4 * 3)
        a.sample(raw, 4, 2, 90, FaceAligner.Affine(1f, 0f, 0f, 0f, 1f, 0f), 2, 4, out, null)
        for (y in 0 until 4) for (x in 0 until 2) {
            assertEquals((FaceAligner.rawIndex(x, y, 4, 2, 90) * 10).toFloat(), out[(y * 2 + x) * 3], 1e-3f)
        }
    }
}
