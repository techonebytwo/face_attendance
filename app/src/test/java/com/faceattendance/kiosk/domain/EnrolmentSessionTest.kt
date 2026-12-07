package com.faceattendance.kiosk.domain

import com.faceattendance.kiosk.Fixtures
import com.faceattendance.kiosk.domain.enrolment.EnrolState
import com.faceattendance.kiosk.domain.enrolment.EnrolmentSession
import com.faceattendance.kiosk.domain.enrolment.FailReason
import com.faceattendance.kiosk.domain.model.FaceObservation
import com.faceattendance.kiosk.domain.model.ImageMetrics
import com.faceattendance.kiosk.domain.model.KioskSettings
import com.faceattendance.kiosk.domain.model.PoseTag
import com.faceattendance.kiosk.domain.recognition.GalleryEntry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EnrolmentSessionTest {
    private val s = KioskSettings()
    private val alice = Fixtures.identity(1)
    private val bob = Fixtures.identity(2)
    private val m = ImageMetrics(128f, 300f)

    private fun poseFace(p: PoseTag): FaceObservation = when (p) {
        PoseTag.FRONT, PoseTag.FRONT_SMILE -> Fixtures.face()
        PoseTag.LEFT -> Fixtures.face(yaw = 20f)
        PoseTag.RIGHT -> Fixtures.face(yaw = -20f)
        PoseTag.UP -> Fixtures.face(pitch = 12f)
        PoseTag.DOWN -> Fixtures.face(pitch = -12f)
        PoseTag.FRONT_NEAR -> Fixtures.face(heightRatio = 0.5f)
        PoseTag.FRONT_FAR -> Fixtures.face(heightRatio = 0.3f)
    }

    private fun drive(session: EnrolmentSession, person: FloatArray, maxFrames: Int = 200): EnrolState {
        var i = 0
        while (i < maxFrames) {
            val st = session.state
            val face = when (st) {
                is EnrolState.CollectingPose -> poseFace(st.pose)
                is EnrolState.SelfTest -> Fixtures.face()
                else -> return st
            }
            session.onFrame(face, m, Fixtures.sample(person, 0.25f, i))
            i++
        }
        return session.state
    }

    @Test fun fullEnrolmentCollectsEightPosesAndPassesSelfTest() {
        val session = EnrolmentSession(5, listOf(GalleryEntry(2, (0 until 8).map { Fixtures.sample(bob, 0.3f, it) })), emptyList(), s)
        val st = drive(session, alice)
        assertInstanceOf(EnrolState.Completed::class.java, st)
        val done = st as EnrolState.Completed
        assertEquals(8, done.samples.size)
        assertEquals(PoseTag.ENROLMENT_SEQUENCE, done.samples.map { it.pose })
        assertTrue(done.selfTestScore >= s.matchThreshold)
    }

    @Test fun wrongPoseIsRejectedWithReason() {
        val session = EnrolmentSession(5, emptyList(), emptyList(), s)
        drive(session, alice, maxFrames = 3) // front pose done
        val st = session.onFrame(Fixtures.face(), m, alice) // LEFT pose requested but frontal face
        assertEquals("WRONG_POSE", (st as EnrolState.CollectingPose).issue)
    }

    @Test fun poorQualityRejected() {
        val session = EnrolmentSession(5, emptyList(), emptyList(), s)
        val st = session.onFrame(Fixtures.face(), ImageMetrics(128f, 2f), alice)
        assertEquals("BLURRY", (st as EnrolState.CollectingPose).issue)
        assertEquals(0f, st.progress)
    }

    @Test fun duplicatePersonDetected() {
        val existing = listOf(GalleryEntry(2, (0 until 8).map { Fixtures.sample(alice, 0.3f, it) }))
        val st = drive(EnrolmentSession(5, existing, emptyList(), s), alice)
        assertInstanceOf(EnrolState.DuplicateFound::class.java, st)
        assertEquals(2L, (st as EnrolState.DuplicateFound).otherEmployeeId)
    }

    @Test fun personSwapMidEnrolmentFails() {
        val session = EnrolmentSession(5, emptyList(), emptyList(), s)
        drive(session, alice, maxFrames = 3)
        val st = drive(session, bob)
        assertEquals(EnrolState.Failed(FailReason.INCONSISTENT_PERSON), st)
    }

    @Test fun selfTestFailsIfSomeoneElseStandsInFront() {
        val session = EnrolmentSession(5, emptyList(), emptyList(), s)
        var i = 0
        while (session.state is EnrolState.CollectingPose) { val p = (session.state as EnrolState.CollectingPose).pose; session.onFrame(poseFace(p), m, Fixtures.sample(alice, 0.25f, i++)) }
        assertInstanceOf(EnrolState.SelfTest::class.java, session.state)
        repeat(10) { session.onFrame(Fixtures.face(), m, Fixtures.sample(Fixtures.identity(77), 0.2f, it)) }
        assertEquals(EnrolState.Failed(FailReason.SELF_TEST_FAILED), session.state)
    }

    @Test fun addMoreSamplesUsesExistingTemplatesAsAnchorAndIgnoresSelfForDuplicates() {
        val own = (0 until 8).map { Fixtures.sample(alice, 0.3f, it) }
        val gallery = listOf(GalleryEntry(5, own), GalleryEntry(2, (0 until 8).map { Fixtures.sample(bob, 0.3f, it) }))
        val st = drive(EnrolmentSession(5, gallery, own, s, poses = listOf(PoseTag.FRONT, PoseTag.FRONT_SMILE)), alice)
        assertInstanceOf(EnrolState.Completed::class.java, st)
        // anchor = own templates, so a different person is refused right away
        val st2 = drive(EnrolmentSession(5, gallery, own, s, poses = listOf(PoseTag.FRONT)), Fixtures.identity(42))
        assertEquals(EnrolState.Failed(FailReason.INCONSISTENT_PERSON), st2)
    }
}
