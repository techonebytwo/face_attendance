package com.faceattendance.kiosk.domain.model

enum class PunchType { IN, OUT }
enum class PunchMethod { FACE, PIN, MANUAL }

enum class PoseTag(val label: String) {
    FRONT("front"), LEFT("left"), RIGHT("right"), UP("up"), DOWN("down"),
    FRONT_NEAR("front_near"), FRONT_FAR("front_far"), FRONT_SMILE("front_smile");

    companion object {
        /** The 8 guided enrolment poses, in order. */
        val ENROLMENT_SEQUENCE = entries.toList()
    }
}

/** Geometry is in "upright" image coordinates (after rotation), in pixels. */
data class PointF(val x: Float, val y: Float)

data class RectF(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2f
    val centerY get() = (top + bottom) / 2f
}

/** What the detector reports for the largest face in a frame. */
data class FaceObservation(
    val trackingId: Int?,
    val box: RectF,
    val frameWidth: Int,
    val frameHeight: Int,
    val yaw: Float,
    val pitch: Float,
    val roll: Float,
    val leftEyeOpen: Float?,
    val rightEyeOpen: Float?,
    val leftEye: PointF?,
    val rightEye: PointF?,
    val nose: PointF?,
    val timestampMs: Long,
)

data class ImageMetrics(val brightness: Float, val blurVariance: Float, val screenCue: Float = 0f)
