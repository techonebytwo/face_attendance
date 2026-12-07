package com.faceattendance.kiosk.domain

import com.faceattendance.kiosk.Fixtures
import com.faceattendance.kiosk.domain.liveness.ActiveChallenge
import com.faceattendance.kiosk.domain.liveness.ChallengeStatus
import com.faceattendance.kiosk.domain.liveness.ChallengeType
import com.faceattendance.kiosk.domain.liveness.LivenessPolicy
import com.faceattendance.kiosk.domain.liveness.LivenessVerdict
import com.faceattendance.kiosk.domain.liveness.MotionCueTracker
import com.faceattendance.kiosk.domain.model.KioskSettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class LivenessTest {
    private val s = KioskSettings()

    @Test fun policy() {
        assertEquals(LivenessVerdict.PASS, LivenessPolicy.evaluate(0.95f, 0.05f, false, s))
        assertEquals(LivenessVerdict.CHALLENGE, LivenessPolicy.evaluate(0.7f, 0.05f, false, s), "borderline")
        assertEquals(LivenessVerdict.REJECT, LivenessPolicy.evaluate(0.3f, 0.05f, false, s))
        assertEquals(LivenessVerdict.REJECT, LivenessPolicy.evaluate(Float.NaN, 0.05f, false, s), "no liveness score = reject")
        assertEquals(LivenessVerdict.CHALLENGE, LivenessPolicy.evaluate(0.95f, 0.05f, false, s.copy(strictLiveness = true)))
        assertEquals(LivenessVerdict.CHALLENGE, LivenessPolicy.evaluate(0.95f, 0.05f, true, s), "static track")
        assertEquals(LivenessVerdict.CHALLENGE, LivenessPolicy.evaluate(0.95f, s.screenCueThreshold, false, s), "screen cue")
        assertEquals(LivenessVerdict.REJECT, LivenessPolicy.evaluate(0.95f, s.screenCueThreshold * 2, false, s), "strong screen cue")
    }

    @Test fun blinkChallenge() {
        val c = ActiveChallenge(ChallengeType.BLINK, 0, 6_000, 18f)
        assertEquals(ChallengeStatus.IN_PROGRESS, c.onFrame(Fixtures.face(t = 100, eyes = 0.9f)))
        assertEquals(ChallengeStatus.IN_PROGRESS, c.onFrame(Fixtures.face(t = 200, eyes = 0.1f)))
        assertEquals(ChallengeStatus.PASSED, c.onFrame(Fixtures.face(t = 300, eyes = 0.9f)))
    }

    @Test fun photoNeverBlinksAndTimesOut() {
        val c = ActiveChallenge(ChallengeType.BLINK, 0, 6_000, 18f)
        var st = ChallengeStatus.IN_PROGRESS
        for (t in 0..7_000 step 100) st = c.onFrame(Fixtures.face(t = t.toLong(), eyes = 0.9f))
        assertEquals(ChallengeStatus.FAILED, st)
    }

    @Test fun turnChallengeRequiresRequestedDirectionAndReturn() {
        val sign = ActiveChallenge.YAW_SIGN_LEFT
        val c = ActiveChallenge(ChallengeType.TURN_LEFT, 0, 6_000, 18f)
        c.onFrame(Fixtures.face(t = 10, yaw = 0f))
        assertEquals(ChallengeStatus.IN_PROGRESS, c.onFrame(Fixtures.face(t = 20, yaw = 25f * sign)))
        assertEquals(ChallengeStatus.PASSED, c.onFrame(Fixtures.face(t = 30, yaw = 2f)))
    }

    @Test fun turnWrongWayFails() {
        val c = ActiveChallenge(ChallengeType.TURN_RIGHT, 0, 6_000, 18f)
        c.onFrame(Fixtures.face(t = 10, yaw = 0f))
        assertEquals(ChallengeStatus.FAILED, c.onFrame(Fixtures.face(t = 20, yaw = 25f * ActiveChallenge.YAW_SIGN_LEFT)))
    }

    @Test fun randomChallengeCoversAllTypes() {
        val r = Random(3)
        val types = (0 until 100).map { ActiveChallenge.random(r, 0, s).type }.toSet()
        assertEquals(ChallengeType.entries.toSet(), types)
    }

    @Test fun motionCue() {
        val still = MotionCueTracker()
        repeat(20) { still.add(Fixtures.face(t = it * 50L)) }
        assertTrue(still.isStaticSuspect(), "perfectly rigid track is suspicious")
        val live = MotionCueTracker()
        val r = Random(4)
        repeat(20) { live.add(Fixtures.face(t = it * 50L, eyes = 0.85f + r.nextFloat() * 0.1f, jitter = r.nextFloat() * 4)) }
        assertFalse(live.isStaticSuspect())
        val few = MotionCueTracker(); repeat(3) { few.add(Fixtures.face()) }
        assertFalse(few.isStaticSuspect(), "not enough evidence")
    }
}
