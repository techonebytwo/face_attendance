package com.faceattendance.kiosk.domain.recognition

import com.faceattendance.kiosk.data.db.EventFlags
import com.faceattendance.kiosk.domain.liveness.ActiveChallenge
import com.faceattendance.kiosk.domain.liveness.ChallengeStatus
import com.faceattendance.kiosk.domain.liveness.ChallengeType
import com.faceattendance.kiosk.domain.liveness.LivenessPolicy
import com.faceattendance.kiosk.domain.liveness.LivenessVerdict
import com.faceattendance.kiosk.domain.liveness.MotionCueTracker
import com.faceattendance.kiosk.domain.model.FaceObservation
import com.faceattendance.kiosk.domain.model.ImageMetrics
import com.faceattendance.kiosk.domain.model.KioskSettings
import com.faceattendance.kiosk.domain.model.PunchType
import com.faceattendance.kiosk.domain.quality.QualityGate
import com.faceattendance.kiosk.domain.quality.QualityIssue
import kotlin.random.Random

/** Everything the camera pipeline extracted from one frame. Pixel data never reaches this class. */
class FrameInput(
    val face: FaceObservation?,
    val metrics: ImageMetrics? = null,
    /** Raw embedding; null when quality gates failed and no embedding was computed. */
    val embedding: FloatArray? = null,
    val liveScore: Float? = null,
    val nowElapsed: Long,
)

sealed interface KioskUiState {
    data object Idle : KioskUiState
    data class NotReady(val reason: String) : KioskUiState
    data class Guidance(val issue: QualityIssue) : KioskUiState
    data class Verifying(val progress: Float) : KioskUiState
    data class Challenge(val type: ChallengeType) : KioskUiState
    data class Marked(val name: String, val type: PunchType, val timeUtc: Long, val lateMinutes: Int, val earlyMinutes: Int, val clockSuspect: Boolean) : KioskUiState
    data class AlreadyMarked(val name: String, val previousUtc: Long, val previousType: PunchType) : KioskUiState
    data class NotRecognized(val reason: String) : KioskUiState
    data object SpoofRejected : KioskUiState
    data class DevTestResult(val employeeName: String, val score: Float, val live: Float, val screenCue: Float, val verdict: String) : KioskUiState
}

/** Result of asking the attendance layer to record a face punch. */
sealed interface RecordResult {
    data class Marked(val name: String, val type: PunchType, val timeUtc: Long, val late: Int, val early: Int, val flags: Int) : RecordResult
    data class Duplicate(val name: String, val previousUtc: Long, val previousType: PunchType) : RecordResult
    data class Refused(val reason: String) : RecordResult
}

/** Side-effect port implemented by the app layer (database + audit). */
interface KioskPorts {
    suspend fun record(employeeId: Long, score: Float, live: Float, flags: Int): RecordResult
    suspend fun logAttempt(outcome: String, bestId: Long?, best: Float?, second: Float?, live: Float?, note: String?, flags: Int)
    suspend fun employeeName(employeeId: Long): String
}

/**
 * Per-frame recognition state machine (single-threaded; call from the analysis thread).
 *
 * Order of checks for each tracked face: quality gates -> match (threshold + margin) -> k-of-n confirmation
 * -> continuous tracking >= minTrackingMs -> passive liveness / cues -> optional random active challenge
 * -> cooldown -> record. Any doubt results in a rejection, never an acceptance.
 */
class KioskEngine(
    private val matcher: TemplateMatcher,
    private val ports: KioskPorts,
    private val cooldown: CooldownTracker = CooldownTracker(),
    private val rng: Random = Random.Default,
) {
    private val confirmer = TemporalConfirmer()
    private val motion = MotionCueTracker()
    private var trackId: Int? = null
    private var hasTrack = false
    private var trackStart = 0L
    private var trackDone = false
    private var doneState: KioskUiState = KioskUiState.Idle
    private var holdUntil = 0L
    private var challenge: ActiveChallenge? = null
    private var candidate: Long? = null
    private var bestScore = 0f
    private var secondScore = 0f
    private var noMatchFrames = 0
    private val liveScores = ArrayList<Float>()
    private val screenCues = ArrayList<Float>()
    private var lastBest: Candidate? = null

    var fakeModels: Boolean = false

    fun reset() {
        confirmer.reset(); motion.reset(); trackId = null; hasTrack = false; trackDone = false
        doneState = KioskUiState.Idle; challenge = null; candidate = null; noMatchFrames = 0
        liveScores.clear(); screenCues.clear(); lastBest = null
    }

    private fun newTrack(id: Int?, now: Long) {
        reset(); trackId = id; hasTrack = true; trackStart = now
    }

    suspend fun onFrame(input: FrameInput, s: KioskSettings): KioskUiState {
        val now = input.nowElapsed
        confirmer.configure(s.confirmWindow, s.confirmRequired)
        val face = input.face
        if (face == null) {
            // Keep a result on screen for its display time even if the person walks away.
            if (trackDone && now < holdUntil) return doneState
            if (hasTrack) reset()
            return KioskUiState.Idle
        }
        if (!hasTrack || face.trackingId != trackId || face.trackingId == null && now - trackStart > 30_000) newTrack(face.trackingId, now)
        if (trackDone) return doneState

        motion.add(face)

        challenge?.let { ch -> return handleChallenge(ch, input, s) }

        val geo = QualityGate.checkGeometry(face, s)
        if (geo.isNotEmpty()) return KioskUiState.Guidance(geo.first())
        val metrics = input.metrics ?: return KioskUiState.Verifying(0f)
        val px = QualityGate.checkPixels(metrics, s)
        if (px.isNotEmpty()) return KioskUiState.Guidance(px.first())
        val emb = input.embedding ?: return KioskUiState.Verifying(0f)

        input.liveScore?.let { liveScores += it }
        screenCues += metrics.screenCue

        val decision = matcher.match(emb, s)
        val vote = (decision as? MatchDecision.Accepted)?.employeeId
        when (decision) {
            is MatchDecision.Accepted -> { lastBest = Candidate(decision.employeeId, decision.score); secondScore = decision.secondScore }
            is MatchDecision.RejectedLowScore -> { lastBest = decision.best; secondScore = 0f }
            is MatchDecision.RejectedMargin -> { lastBest = decision.best; secondScore = decision.second.score }
            MatchDecision.EmptyGallery -> return finish(KioskUiState.NotRecognized("no_enrolled"), now, s, logOutcome = "REJECTED_EMPTY_GALLERY")
        }
        if (vote == null) {
            noMatchFrames++
            if (noMatchFrames >= s.notRecognizedAfterFrames) {
                val outcome = if (decision is MatchDecision.RejectedMargin) "REJECTED_MARGIN" else "REJECTED_LOW_SCORE"
                return finish(KioskUiState.NotRecognized("not_recognized"), now, s, logOutcome = outcome)
            }
        } else {
            bestScore = (decision as MatchDecision.Accepted).score
        }
        val confirmed = confirmer.add(trackId, vote)
            ?: return KioskUiState.Verifying((confirmer.frameCount().toFloat() / s.confirmWindow).coerceIn(0f, 0.9f))

        candidate = confirmed
        if (cooldown.isCoolingDown(confirmed, now, s.cooldownSeconds * 1000L)) {
            return finish(KioskUiState.AlreadyMarked(ports.employeeName(confirmed), 0L, PunchType.IN), now, s, logOutcome = "COOLDOWN")
        }
        if (now - trackStart < s.minTrackingMs) return KioskUiState.Verifying(0.9f)

        val live = meanLive()
        val cue = if (screenCues.isEmpty()) 0f else screenCues.average().toFloat()
        val verdict = LivenessPolicy.evaluate(live, cue, motion.isStaticSuspect(), s)
        return when (verdict) {
            LivenessVerdict.REJECT -> finish(KioskUiState.SpoofRejected, now, s, logOutcome = "REJECTED_LIVENESS")
            LivenessVerdict.CHALLENGE -> {
                val ch = ActiveChallenge.random(rng, face.timestampMs, s)
                challenge = ch
                KioskUiState.Challenge(ch.type)
            }
            LivenessVerdict.PASS -> record(confirmed, 0, now, s, live, cue)
        }
    }

    private suspend fun handleChallenge(ch: ActiveChallenge, input: FrameInput, s: KioskSettings): KioskUiState {
        val now = input.nowElapsed
        // Identity must not change during the challenge.
        val emb = input.embedding
        if (emb != null) {
            val d = matcher.match(emb, s)
            if (d is MatchDecision.Accepted && d.employeeId != candidate) {
                return finish(KioskUiState.SpoofRejected, now, s, logOutcome = "CHALLENGE_IDENTITY_CHANGED")
            }
        }
        input.liveScore?.let { liveScores += it }
        return when (ch.onFrame(input.face!!)) {
            ChallengeStatus.IN_PROGRESS -> KioskUiState.Challenge(ch.type)
            ChallengeStatus.FAILED -> finish(KioskUiState.SpoofRejected, now, s, logOutcome = "CHALLENGE_FAILED")
            ChallengeStatus.PASSED -> {
                val live = meanLive()
                // A passed challenge never overrides a clear passive "spoof" verdict.
                if (live < s.livenessRejectThreshold) finish(KioskUiState.SpoofRejected, now, s, logOutcome = "REJECTED_LIVENESS")
                else record(candidate!!, EventFlags.LIVENESS_CHALLENGED, now, s, live, if (screenCues.isEmpty()) 0f else screenCues.average().toFloat())
            }
        }
    }

    private fun meanLive(): Float = if (liveScores.isEmpty()) Float.NaN else liveScores.takeLast(10).average().toFloat()

    private suspend fun record(employeeId: Long, flags: Int, now: Long, s: KioskSettings, live: Float, cue: Float): KioskUiState {
        val allFlags = flags or (if (fakeModels) EventFlags.FAKE_MODEL else 0)
        if (s.devSpoofTestMode) {
            val name = ports.employeeName(employeeId)
            return finish(KioskUiState.DevTestResult(name, bestScore, live, cue, "WOULD_ACCEPT"), now, s, logOutcome = "DEV_TEST_ACCEPT", flags = allFlags)
        }
        return when (val r = ports.record(employeeId, bestScore, live, allFlags)) {
            is RecordResult.Marked -> {
                cooldown.mark(employeeId, now)
                finish(KioskUiState.Marked(r.name, r.type, r.timeUtc, r.late, r.early, r.flags and EventFlags.CLOCK_SUSPECT != 0), now, s, logOutcome = "ACCEPTED", flags = allFlags)
            }
            is RecordResult.Duplicate -> {
                cooldown.mark(employeeId, now)
                finish(KioskUiState.AlreadyMarked(r.name, r.previousUtc, r.previousType), now, s, logOutcome = "DUPLICATE", flags = allFlags)
            }
            is RecordResult.Refused -> finish(KioskUiState.NotRecognized(r.reason), now, s, logOutcome = "REFUSED")
        }
    }

    private suspend fun finish(state: KioskUiState, now: Long, s: KioskSettings, logOutcome: String, flags: Int = 0): KioskUiState {
        trackDone = true
        doneState = state
        holdUntil = now + s.resultDisplayMs
        challenge = null
        val live = meanLive().takeUnless { it.isNaN() }
        val best = lastBest
        ports.logAttempt(logOutcome, best?.employeeId, best?.score, secondScore.takeIf { best != null }, live, null, flags)
        return state
    }
}
