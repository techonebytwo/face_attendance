package com.faceattendance.kiosk.domain.enrolment

import com.faceattendance.kiosk.core.math.VectorMath
import com.faceattendance.kiosk.domain.model.FaceObservation
import com.faceattendance.kiosk.domain.model.ImageMetrics
import com.faceattendance.kiosk.domain.model.KioskSettings
import com.faceattendance.kiosk.domain.model.PoseTag
import com.faceattendance.kiosk.domain.quality.QualityGate
import com.faceattendance.kiosk.domain.quality.QualityIssue
import com.faceattendance.kiosk.domain.recognition.GalleryEntry
import com.faceattendance.kiosk.domain.recognition.MatchDecision
import com.faceattendance.kiosk.domain.recognition.TemplateMatcher
import kotlin.math.abs

data class EnrolSample(val embedding: FloatArray, val pose: PoseTag, val quality: Float)

sealed interface EnrolState {
    data class CollectingPose(val index: Int, val total: Int, val pose: PoseTag, val progress: Float, val issue: String?) : EnrolState
    data class SelfTest(val progress: Float) : EnrolState
    data class Completed(val samples: List<EnrolSample>, val selfTestScore: Float) : EnrolState
    data class DuplicateFound(val otherEmployeeId: Long, val score: Float) : EnrolState
    data class Failed(val reason: FailReason) : EnrolState
}

enum class FailReason { SELF_TEST_FAILED, SELF_TEST_OTHER_PERSON, INCONSISTENT_PERSON, TIMEOUT }

/**
 * Guided enrolment. For each of the 8 poses it waits for [framesPerPose] consecutive frames that pass the
 * quality gates *and* match the requested pose, keeps the best, checks it against everybody else (duplicate
 * person) and against the first frontal sample (same person throughout), then runs a self-test with the
 * kiosk's real thresholds. Nothing is persisted here; images are never kept — only embeddings in memory.
 */
class EnrolmentSession(
    private val employeeId: Long,
    private val existingGallery: List<GalleryEntry>,
    private val existingOwnTemplates: List<FloatArray>,
    private val settings: KioskSettings,
    private val poses: List<PoseTag> = PoseTag.ENROLMENT_SEQUENCE,
    private val framesPerPose: Int = 3,
    private val selfTestFrames: Int = 5,
    private val selfTestRequired: Int = 3,
) {
    private val others = TemplateMatcher().apply { setGallery(existingGallery.filter { it.employeeId != employeeId }) }
    private val samples = ArrayList<EnrolSample>()
    private var poseIndex = 0
    private val streak = ArrayList<EnrolSample>()
    private var selfTestMatcher: TemplateMatcher? = null
    private var selfTestDone = 0
    private var selfTestOk = 0
    private var selfTestScoreSum = 0f
    var state: EnrolState = EnrolState.CollectingPose(0, poses.size, poses[0], 0f, null)
        private set

    fun onFrame(face: FaceObservation?, metrics: ImageMetrics?, embedding: FloatArray?): EnrolState {
        when (val st = state) {
            is EnrolState.CollectingPose -> collect(face, metrics, embedding, st)
            is EnrolState.SelfTest -> selfTest(face, metrics, embedding)
            else -> {}
        }
        return state
    }

    private fun collect(face: FaceObservation?, metrics: ImageMetrics?, embedding: FloatArray?, st: EnrolState.CollectingPose) {
        val pose = poses[poseIndex]
        val issue = issueFor(face, metrics, embedding, pose)
        if (issue != null) {
            streak.clear()
            state = st.copy(progress = 0f, issue = issue)
            return
        }
        val q = QualityGate.score(face!!, metrics!!, settings)
        if (q < settings.minEnrolQuality) {
            streak.clear(); state = st.copy(progress = 0f, issue = "LOW_QUALITY"); return
        }
        streak += EnrolSample(VectorMath.l2Normalize(embedding!!), pose, q)
        if (streak.size < framesPerPose) {
            state = st.copy(progress = streak.size.toFloat() / framesPerPose, issue = null); return
        }
        val best = streak.maxBy { it.quality }
        streak.clear()
        // Duplicate-person check against every other enrolled employee.
        val top = others.rank(best.embedding, settings.matchStrategy).firstOrNull()
        if (top != null && top.score >= settings.duplicateThreshold) {
            state = EnrolState.DuplicateFound(top.employeeId, top.score); return
        }
        // Same person throughout: compare with the first sample (frontal) and existing own templates.
        val anchor = samples.firstOrNull()?.embedding ?: existingOwnTemplates.firstOrNull()?.let { VectorMath.l2Normalize(it) }
        if (anchor != null && VectorMath.dot(anchor, best.embedding) < CONSISTENCY_MIN) {
            state = EnrolState.Failed(FailReason.INCONSISTENT_PERSON); return
        }
        samples += best
        poseIndex++
        state = if (poseIndex < poses.size) EnrolState.CollectingPose(poseIndex, poses.size, poses[poseIndex], 0f, null)
        else startSelfTest()
    }

    private fun startSelfTest(): EnrolState {
        val own = GalleryEntry(employeeId, existingOwnTemplates + samples.map { it.embedding })
        selfTestMatcher = TemplateMatcher().apply { setGallery(existingGallery.filter { it.employeeId != employeeId } + own) }
        return EnrolState.SelfTest(0f)
    }

    private fun selfTest(face: FaceObservation?, metrics: ImageMetrics?, embedding: FloatArray?) {
        if (issueFor(face, metrics, embedding, PoseTag.FRONT) != null) return
        val d = selfTestMatcher!!.match(embedding!!, settings)
        selfTestDone++
        when (d) {
            is MatchDecision.Accepted -> if (d.employeeId == employeeId) { selfTestOk++; selfTestScoreSum += d.score } else {
                state = EnrolState.Failed(FailReason.SELF_TEST_OTHER_PERSON); return
            }
            else -> {}
        }
        state = when {
            selfTestOk >= selfTestRequired -> EnrolState.Completed(samples.toList(), selfTestScoreSum / selfTestOk)
            selfTestDone >= selfTestFrames + 3 -> EnrolState.Failed(FailReason.SELF_TEST_FAILED)
            else -> EnrolState.SelfTest(selfTestDone.toFloat() / selfTestFrames)
        }
    }

    /** @return a reason string if the frame is unusable for [pose], else null. */
    private fun issueFor(face: FaceObservation?, metrics: ImageMetrics?, embedding: FloatArray?, pose: PoseTag): String? {
        if (face == null) return QualityIssue.NO_FACE.name
        // Pose-specific geometry: yaw/pitch limits are replaced by the pose's own ranges.
        val relaxed = settings.copy(maxYawDeg = 45f, maxPitchDeg = 35f)
        val geo = QualityGate.checkGeometry(face, relaxed)
        if (geo.isNotEmpty()) return geo.first().name
        if (!poseMatches(face, pose)) return "WRONG_POSE"
        if (metrics == null) return "NO_METRICS"
        val px = QualityGate.checkPixels(metrics, settings)
        if (px.isNotEmpty()) return px.first().name
        if (embedding == null) return "NO_EMBEDDING"
        return null
    }

    companion object {
        /** Minimum cosine between any new sample and the anchor sample of the same session. */
        const val CONSISTENCY_MIN = 0.35f

        fun poseMatches(f: FaceObservation, pose: PoseTag): Boolean {
            val frontal = abs(f.yaw) < 10f && abs(f.pitch) < 10f
            val ratio = f.box.height / f.frameHeight
            return when (pose) {
                PoseTag.FRONT, PoseTag.FRONT_SMILE -> frontal
                PoseTag.LEFT -> f.yaw in 10f..35f && abs(f.pitch) < 15f
                PoseTag.RIGHT -> f.yaw in -35f..-10f && abs(f.pitch) < 15f
                PoseTag.UP -> f.pitch in 7f..25f && abs(f.yaw) < 15f
                PoseTag.DOWN -> f.pitch in -25f..-7f && abs(f.yaw) < 15f
                PoseTag.FRONT_NEAR -> frontal && ratio >= 0.42f
                PoseTag.FRONT_FAR -> frontal && ratio in 0.25f..0.38f
            }
        }
    }
}
