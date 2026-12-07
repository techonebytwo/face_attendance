package com.faceattendance.kiosk.domain.attendance

import kotlin.math.abs

/** Last trusted pairing of wall clock and monotonic clock. */
data class ClockCheckpoint(val wallMillis: Long, val elapsedMillis: Long, val bootCount: Int)

sealed interface ClockVerdict {
    data object Ok : ClockVerdict
    /** Wall clock moved relative to the monotonic clock within one boot. */
    data class Jumped(val driftMillis: Long) : ClockVerdict
    /** After a reboot the wall clock is earlier than the last trusted time. */
    data class WentBackwardsAcrossBoot(val byMillis: Long) : ClockVerdict
}

/**
 * Clock-tamper detection. Within a boot, wall - elapsed must stay constant (± tolerance). Across boots,
 * wall time must not go backwards beyond the tolerance. A suspicious verdict flags subsequent events
 * (EventFlags.CLOCK_SUSPECT) until an admin acknowledges it.
 */
object ClockIntegrity {
    fun check(previous: ClockCheckpoint?, wallNow: Long, elapsedNow: Long, bootCount: Int, toleranceMs: Long): ClockVerdict {
        if (previous == null) return ClockVerdict.Ok
        val sameBoot = bootCount == previous.bootCount && elapsedNow >= previous.elapsedMillis
        return if (sameBoot) {
            val expectedWall = previous.wallMillis + (elapsedNow - previous.elapsedMillis)
            val drift = wallNow - expectedWall
            if (abs(drift) > toleranceMs) ClockVerdict.Jumped(drift) else ClockVerdict.Ok
        } else {
            val back = previous.wallMillis - wallNow
            if (back > toleranceMs) ClockVerdict.WentBackwardsAcrossBoot(back) else ClockVerdict.Ok
        }
    }
}
