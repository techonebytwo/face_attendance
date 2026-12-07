package com.faceattendance.kiosk.domain.liveness

import com.faceattendance.kiosk.domain.model.FaceObservation
import com.faceattendance.kiosk.domain.model.KioskSettings
import kotlin.math.abs
import kotlin.random.Random

enum class LivenessVerdict { PASS, CHALLENGE, REJECT }

object LivenessPolicy {
    /**
     * @param passiveScore mean passive liveness probability (1 = live) over the confirmation frames
     * @param screenCue mean screen/print cue 0..1 (higher = more screen-like)
     * @param staticSuspect true if the tracked face showed no natural micro-motion
     */
    fun evaluate(passiveScore: Float, screenCue: Float, staticSuspect: Boolean, s: KioskSettings): LivenessVerdict {
        if (passiveScore.isNaN() || passiveScore < s.livenessRejectThreshold) return LivenessVerdict.REJECT
        if (screenCue >= s.screenCueThreshold * 1.5f) return LivenessVerdict.REJECT
        val borderline = passiveScore < s.livenessPassThreshold
        if (s.strictLiveness || borderline || staticSuspect || screenCue >= s.screenCueThreshold) return LivenessVerdict.CHALLENGE
        return LivenessVerdict.PASS
    }
}

enum class ChallengeType { BLINK, TURN_LEFT, TURN_RIGHT }

enum class ChallengeStatus { IN_PROGRESS, PASSED, FAILED }

/**
 * Active challenge state machine, fed with every frame of the same tracked face.
 * BLINK: eyes open -> both closed -> open again.
 * TURN_x: |yaw| beyond threshold in the requested direction, then back near frontal.
 *
 * Yaw sign: ML Kit reports headEulerAngleY; [YAW_SIGN_LEFT] maps "user turns to their left" to the sign
 * seen on a front camera. It must be verified on the target device during the field test (FIELD_TEST.md).
 */
class ActiveChallenge(
    val type: ChallengeType,
    private val startedAt: Long,
    private val timeoutMs: Long,
    private val yawThreshold: Float,
) {
    private var stage = 0
    var status = ChallengeStatus.IN_PROGRESS
        private set

    fun onFrame(f: FaceObservation): ChallengeStatus {
        if (status != ChallengeStatus.IN_PROGRESS) return status
        if (f.timestampMs - startedAt > timeoutMs) { status = ChallengeStatus.FAILED; return status }
        when (type) {
            ChallengeType.BLINK -> {
                val l = f.leftEyeOpen ?: return status
                val r = f.rightEyeOpen ?: return status
                when (stage) {
                    0 -> if (l > OPEN && r > OPEN) stage = 1
                    1 -> if (l < CLOSED && r < CLOSED) stage = 2
                    2 -> if (l > OPEN && r > OPEN) status = ChallengeStatus.PASSED
                }
            }
            ChallengeType.TURN_LEFT, ChallengeType.TURN_RIGHT -> {
                val wanted = if (type == ChallengeType.TURN_LEFT) YAW_SIGN_LEFT else -YAW_SIGN_LEFT
                when (stage) {
                    0 -> if (abs(f.yaw) < FRONTAL) stage = 1
                    1 -> {
                        if (f.yaw * wanted > yawThreshold) stage = 2
                        // turning the wrong way clearly = fail (replayed video rarely matches a random direction)
                        else if (f.yaw * wanted < -yawThreshold) status = ChallengeStatus.FAILED
                    }
                    2 -> if (abs(f.yaw) < FRONTAL) status = ChallengeStatus.PASSED
                }
            }
        }
        return status
    }

    companion object {
        const val OPEN = 0.6f
        const val CLOSED = 0.25f
        const val FRONTAL = 10f
        const val YAW_SIGN_LEFT = 1f

        fun random(rng: Random, now: Long, s: KioskSettings): ActiveChallenge =
            ActiveChallenge(ChallengeType.entries[rng.nextInt(ChallengeType.entries.size)], now, s.challengeTimeoutMs, s.challengeYawDeg)
    }
}

/**
 * Detects a suspiciously rigid face track (photo on a stand / held very still): real faces show small
 * natural changes in eye openness and landmark geometry over a second.
 */
class MotionCueTracker {
    private val eyeSamples = ArrayList<Float>()
    private val ratioSamples = ArrayList<Float>()

    fun reset() { eyeSamples.clear(); ratioSamples.clear() }

    fun add(f: FaceObservation) {
        val l = f.leftEyeOpen; val r = f.rightEyeOpen
        if (l != null && r != null) eyeSamples += (l + r) / 2f
        val le = f.leftEye; val re = f.rightEye; val n = f.nose
        if (le != null && re != null && n != null && f.box.width > 0) {
            val eyeDist = kotlin.math.hypot(re.x - le.x, re.y - le.y)
            val noseToEyes = abs(n.y - (le.y + re.y) / 2f)
            if (eyeDist > 0) ratioSamples += noseToEyes / eyeDist
        }
        if (eyeSamples.size > 60) eyeSamples.removeAt(0)
        if (ratioSamples.size > 60) ratioSamples.removeAt(0)
    }

    /** True if, over at least [minSamples] frames, both signals are almost perfectly constant. */
    fun isStaticSuspect(minSamples: Int = 8): Boolean {
        if (eyeSamples.size < minSamples || ratioSamples.size < minSamples) return false
        return std(eyeSamples) < 0.005f && std(ratioSamples) < 0.002f
    }

    private fun std(v: List<Float>): Float {
        val m = v.average()
        return kotlin.math.sqrt(v.sumOf { (it - m) * (it - m) } / v.size).toFloat()
    }
}
