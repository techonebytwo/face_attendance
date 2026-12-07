package com.faceattendance.kiosk.domain

import com.faceattendance.kiosk.Fixtures
import com.faceattendance.kiosk.data.db.EventFlags
import com.faceattendance.kiosk.domain.liveness.ActiveChallenge
import com.faceattendance.kiosk.domain.liveness.ChallengeType
import com.faceattendance.kiosk.domain.model.ImageMetrics
import com.faceattendance.kiosk.domain.model.KioskSettings
import com.faceattendance.kiosk.domain.model.PunchType
import com.faceattendance.kiosk.domain.quality.QualityIssue
import com.faceattendance.kiosk.domain.recognition.FrameInput
import com.faceattendance.kiosk.domain.recognition.GalleryEntry
import com.faceattendance.kiosk.domain.recognition.KioskEngine
import com.faceattendance.kiosk.domain.recognition.KioskPorts
import com.faceattendance.kiosk.domain.recognition.KioskUiState
import com.faceattendance.kiosk.domain.recognition.RecordResult
import com.faceattendance.kiosk.domain.recognition.TemplateMatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.random.Random

class KioskEngineTest {
    private val alice = Fixtures.identity(1)
    private val bob = Fixtures.identity(2)
    private val s = KioskSettings()

    private class FakePorts : KioskPorts {
        val records = mutableListOf<Triple<Long, Float, Int>>()
        val attempts = mutableListOf<String>()
        var duplicate = false
        override suspend fun record(employeeId: Long, score: Float, live: Float, flags: Int): RecordResult {
            if (duplicate) return RecordResult.Duplicate("Alice", 1L, PunchType.IN)
            records += Triple(employeeId, live, flags)
            return RecordResult.Marked(if (employeeId == 1L) "Alice" else "Bob", PunchType.IN, 1000L, 0, 0, flags)
        }
        override suspend fun logAttempt(outcome: String, bestId: Long?, best: Float?, second: Float?, live: Float?, note: String?, flags: Int) { attempts += outcome }
        override suspend fun employeeName(employeeId: Long) = if (employeeId == 1L) "Alice" else "Bob"
    }

    private lateinit var ports: FakePorts
    private lateinit var engine: KioskEngine
    private val metrics = ImageMetrics(128f, 300f, 0.05f)
    private val rnd = Random(7)

    @BeforeEach fun setUp() {
        ports = FakePorts()
        val m = TemplateMatcher().apply {
            setGallery(listOf(
                GalleryEntry(1, (0 until 8).map { Fixtures.sample(alice, 0.3f, it) }),
                GalleryEntry(2, (0 until 8).map { Fixtures.sample(bob, 0.3f, 100 + it) }),
            ))
        }
        engine = KioskEngine(m, ports, rng = Random(1))
    }

    /** Natural live face: small jitter so the motion cue sees a real person. */
    private fun frame(t: Long, emb: FloatArray?, live: Float = 0.97f, track: Int = 1, yaw: Float = 0f, eyes: Float = 0.9f, m: ImageMetrics = metrics) =
        FrameInput(Fixtures.face(trackingId = track, t = t, yaw = yaw, eyes = eyes + rnd.nextFloat() * 0.05f, jitter = rnd.nextFloat() * 3), m, emb, live, t)

    private suspend fun run(from: Long, to: Long, step: Long = 100, f: (Long) -> FrameInput): KioskUiState {
        var st: KioskUiState = KioskUiState.Idle
        var t = from
        while (t <= to) { st = engine.onFrame(f(t), s); t += step }
        return st
    }

    @Test fun genuineLiveFaceIsMarkedOnceAfterTrackingAndConfirmation() = runTest {
        val st = run(0, 1_500) { frame(it, Fixtures.sample(alice, 0.25f, it.toInt())) }
        assertInstanceOf(KioskUiState.Marked::class.java, st)
        assertEquals(1, ports.records.size)
        assertEquals(1L, ports.records[0].first)
        assertEquals(listOf("ACCEPTED"), ports.attempts)
    }

    @Test fun notMarkedBeforeOneSecondOfTracking() = runTest {
        // 3-of-5 is reached at ~300 ms; tracking must still reach 1 s.
        val st = run(0, 800) { frame(it, Fixtures.sample(alice, 0.25f, it.toInt())) }
        assertInstanceOf(KioskUiState.Verifying::class.java, st)
        assertTrue(ports.records.isEmpty())
    }

    @Test fun strangerIsNeverMarked() = runTest {
        val stranger = Fixtures.identity(99)
        val st = run(0, 3_000) { frame(it, Fixtures.sample(stranger, 0.2f, it.toInt())) }
        assertInstanceOf(KioskUiState.NotRecognized::class.java, st)
        assertTrue(ports.records.isEmpty())
        assertEquals(listOf("REJECTED_LOW_SCORE"), ports.attempts)
    }

    @Test fun alternatingIdentitiesNeverConfirm() = runTest {
        val st = run(0, 3_000) { t -> frame(t, if ((t / 100) % 2 == 0L) Fixtures.sample(alice, 0.25f, t.toInt()) else Fixtures.sample(bob, 0.25f, t.toInt())) }
        assertTrue(ports.records.isEmpty(), "conflicting identities must never be recorded (state=$st)")
    }

    @Test fun lowLivenessIsRejectedAsSpoof() = runTest {
        val st = run(0, 1_500) { frame(it, Fixtures.sample(alice, 0.25f, it.toInt()), live = 0.2f) }
        assertEquals(KioskUiState.SpoofRejected, st)
        assertTrue(ports.records.isEmpty())
        assertEquals(listOf("REJECTED_LIVENESS"), ports.attempts)
    }

    @Test fun missingLivenessScoreIsRejected() = runTest {
        val st = run(0, 1_500) { FrameInput(Fixtures.face(t = it, jitter = rnd.nextFloat() * 3, eyes = 0.9f + rnd.nextFloat() * 0.05f), metrics, Fixtures.sample(alice, 0.25f, it.toInt()), null, it) }
        assertEquals(KioskUiState.SpoofRejected, st)
        assertTrue(ports.records.isEmpty())
    }

    @Test fun borderlineLivenessTriggersChallengeAndBlinkPasses() = runTest {
        val st = run(0, 1_500) { frame(it, Fixtures.sample(alice, 0.25f, it.toInt()), live = 0.75f) }
        assertInstanceOf(KioskUiState.Challenge::class.java, st)
        val type = (st as KioskUiState.Challenge).type
        // Perform whichever challenge was asked.
        val script: List<Pair<Float, Float>> = when (type) { // yaw, eyes
            ChallengeType.BLINK -> listOf(0f to 0.9f, 0f to 0.1f, 0f to 0.9f)
            ChallengeType.TURN_LEFT -> listOf(0f to 0.9f, 25f * ActiveChallenge.YAW_SIGN_LEFT to 0.9f, 0f to 0.9f)
            ChallengeType.TURN_RIGHT -> listOf(0f to 0.9f, -25f * ActiveChallenge.YAW_SIGN_LEFT to 0.9f, 0f to 0.9f)
        }
        var out: KioskUiState = st
        script.forEachIndexed { i, (yaw, eyes) -> out = engine.onFrame(frame(1_600L + i * 100, null, live = 0.75f, yaw = yaw, eyes = eyes), s) }
        assertInstanceOf(KioskUiState.Marked::class.java, out)
        assertTrue(ports.records.single().third and EventFlags.LIVENESS_CHALLENGED != 0)
    }

    @Test fun failedChallengeIsRejected() = runTest {
        val st = run(0, 1_500) { frame(it, Fixtures.sample(alice, 0.25f, it.toInt()), live = 0.75f) }
        assertInstanceOf(KioskUiState.Challenge::class.java, st)
        // Photo-like: no blink, no turn, until timeout
        val end = run(1_600, 9_000) { FrameInput(Fixtures.face(t = it, eyes = 0.9f), metrics, null, 0.75f, it) }
        assertEquals(KioskUiState.SpoofRejected, end)
        assertTrue(ports.records.isEmpty())
        assertEquals(listOf("CHALLENGE_FAILED"), ports.attempts)
    }

    @Test fun identitySwapDuringChallengeIsRejected() = runTest {
        run(0, 1_500) { frame(it, Fixtures.sample(alice, 0.25f, it.toInt()), live = 0.75f) }
        val st = engine.onFrame(frame(1_600, Fixtures.sample(bob, 0.2f, 5), live = 0.75f), s)
        assertEquals(KioskUiState.SpoofRejected, st)
        assertTrue(ports.records.isEmpty())
    }

    @Test fun staticPhotoTrackGetsChallenged() = runTest {
        // Perfectly rigid frames (no jitter, constant eyes) with high passive score.
        val st = run(0, 1_500) { FrameInput(Fixtures.face(t = it, eyes = 0.9f), metrics, Fixtures.sample(alice, 0.25f, it.toInt()), 0.99f, it) }
        assertInstanceOf(KioskUiState.Challenge::class.java, st)
    }

    @Test fun cooldownPreventsSecondRecord() = runTest {
        run(0, 1_500) { frame(it, Fixtures.sample(alice, 0.25f, it.toInt())) }
        engine.onFrame(FrameInput(null, nowElapsed = 10_000), s)      // walks away, result times out
        val st = run(10_100, 12_000) { frame(it, Fixtures.sample(alice, 0.25f, it.toInt()), track = 2) }
        assertInstanceOf(KioskUiState.AlreadyMarked::class.java, st)
        assertEquals(1, ports.records.size)
    }

    @Test fun duplicateWithinMinGapIsShownAsAlreadyMarked() = runTest {
        ports.duplicate = true
        val st = run(0, 1_500) { frame(it, Fixtures.sample(alice, 0.25f, it.toInt())) }
        assertInstanceOf(KioskUiState.AlreadyMarked::class.java, st)
    }

    @Test fun qualityGuidanceShownAndNothingRecorded() = runTest {
        assertEquals(KioskUiState.Guidance(QualityIssue.TOO_SMALL), engine.onFrame(FrameInput(Fixtures.face(heightRatio = 0.1f), metrics, null, null, 0), s))
        assertEquals(KioskUiState.Guidance(QualityIssue.TOO_DARK), engine.onFrame(FrameInput(Fixtures.face(t = 100), ImageMetrics(10f, 300f), null, null, 100), s))
        assertEquals(KioskUiState.Idle, engine.onFrame(FrameInput(null, nowElapsed = 10_000), s))
        assertTrue(ports.records.isEmpty())
    }

    @Test fun devSpoofTestModeNeverWrites() = runTest {
        val e2Ports = FakePorts()
        val m = TemplateMatcher().apply { setGallery(listOf(GalleryEntry(1, (0 until 8).map { Fixtures.sample(alice, 0.3f, it) }))) }
        val e2 = KioskEngine(m, e2Ports, rng = Random(1))
        var out: KioskUiState = KioskUiState.Idle
        var t = 0L
        while (t <= 1_500) { out = e2.onFrame(frame(t, Fixtures.sample(alice, 0.25f, t.toInt())), s.copy(devSpoofTestMode = true)); t += 100 }
        assertInstanceOf(KioskUiState.DevTestResult::class.java, out)
        assertTrue(e2Ports.records.isEmpty())
        assertEquals(listOf("DEV_TEST_ACCEPT"), e2Ports.attempts)
    }

    @Test fun fakeModelFlagPropagates() = runTest {
        engine.fakeModels = true
        run(0, 1_500) { frame(it, Fixtures.sample(alice, 0.25f, it.toInt())) }
        assertTrue(ports.records.single().third and EventFlags.FAKE_MODEL != 0)
    }
}
