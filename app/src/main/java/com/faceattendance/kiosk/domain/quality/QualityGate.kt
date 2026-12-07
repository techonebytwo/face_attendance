package com.faceattendance.kiosk.domain.quality

import com.faceattendance.kiosk.domain.model.FaceObservation
import com.faceattendance.kiosk.domain.model.ImageMetrics
import com.faceattendance.kiosk.domain.model.KioskSettings
import kotlin.math.abs

enum class QualityIssue {
    NO_FACE, TOO_SMALL, NOT_CENTERED, TOO_DARK, TOO_BRIGHT, BLURRY,
    TURN_STRAIGHT, TILT_STRAIGHT, HEAD_LEVEL, EYES_CLOSED, NO_LANDMARKS,
}

/** Pure quality gates. Geometric gates run before alignment, pixel gates after. */
object QualityGate {

    fun checkGeometry(face: FaceObservation?, s: KioskSettings): List<QualityIssue> {
        if (face == null) return listOf(QualityIssue.NO_FACE)
        val issues = mutableListOf<QualityIssue>()
        if (face.leftEye == null || face.rightEye == null) issues += QualityIssue.NO_LANDMARKS
        if (face.box.height / face.frameHeight < s.minFaceHeightRatio) issues += QualityIssue.TOO_SMALL
        val cx = face.box.centerX / face.frameWidth
        val cy = face.box.centerY / face.frameHeight
        if (cx !in 0.2f..0.8f || cy !in 0.15f..0.85f) issues += QualityIssue.NOT_CENTERED
        if (abs(face.yaw) > s.maxYawDeg) issues += QualityIssue.TURN_STRAIGHT
        if (abs(face.pitch) > s.maxPitchDeg) issues += QualityIssue.HEAD_LEVEL
        if (abs(face.roll) > s.maxRollDeg) issues += QualityIssue.TILT_STRAIGHT
        val l = face.leftEyeOpen; val r = face.rightEyeOpen
        if (l != null && r != null && (l < s.minEyeOpenProb || r < s.minEyeOpenProb)) issues += QualityIssue.EYES_CLOSED
        return issues
    }

    fun checkPixels(m: ImageMetrics, s: KioskSettings): List<QualityIssue> {
        val issues = mutableListOf<QualityIssue>()
        if (m.brightness < s.minBrightness) issues += QualityIssue.TOO_DARK
        if (m.brightness > s.maxBrightness) issues += QualityIssue.TOO_BRIGHT
        if (m.blurVariance < s.minBlurVariance) issues += QualityIssue.BLURRY
        return issues
    }

    /** 0..1 score used to rank enrolment samples (higher is better). */
    fun score(face: FaceObservation, m: ImageMetrics, s: KioskSettings): Float {
        val size = (face.box.height / face.frameHeight / 0.5f).coerceIn(0f, 1f)
        val sharp = (m.blurVariance / (s.minBlurVariance * 4f)).coerceIn(0f, 1f)
        val light = 1f - (abs(m.brightness - 128f) / 128f).coerceIn(0f, 1f)
        val pose = 1f - ((abs(face.yaw) + abs(face.pitch) + abs(face.roll)) / 90f).coerceIn(0f, 1f)
        return (0.25f * size + 0.35f * sharp + 0.2f * light + 0.2f * pose).coerceIn(0f, 1f)
    }
}
