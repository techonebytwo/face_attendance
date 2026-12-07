package com.faceattendance.kiosk.domain.recognition

/**
 * k-of-n temporal confirmation over consecutive *quality-passing* frames of the same tracked face.
 * A frame votes for an employee id (accepted match) or null (no acceptable match).
 * Confirmation requires >= [required] votes for one employee in the last [window] frames AND no vote for
 * any other employee in that window (conflicting identities => no decision).
 */
class TemporalConfirmer(private var window: Int = 5, private var required: Int = 3) {
    private val votes = ArrayDeque<Long?>()
    private var trackId: Int? = null

    fun configure(window: Int, required: Int) {
        if (window != this.window || required != this.required) {
            this.window = window; this.required = required.coerceAtMost(window); reset()
        }
    }

    fun reset() { votes.clear(); trackId = null }

    /** @return the confirmed employee id, or null. */
    fun add(trackingId: Int?, vote: Long?): Long? {
        if (trackingId != trackId) { votes.clear(); trackId = trackingId }
        votes.addLast(vote)
        while (votes.size > window) votes.removeFirst()
        val ids = votes.filterNotNull()
        if (ids.isEmpty()) return null
        val distinct = ids.toSet()
        if (distinct.size > 1) return null
        val id = distinct.first()
        return if (ids.size >= required) id else null
    }

    fun frameCount() = votes.size
}
