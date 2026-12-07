package com.faceattendance.kiosk.core.crypto

/**
 * Growing lockout: the first [freeAttempts] failures are free; afterwards every further failure locks
 * the PIN for baseLockMs * 2^(failures - freeAttempts), capped at [maxLockMs].
 * Lockout is measured on the monotonic clock so that changing the wall clock cannot shorten it.
 */
class LockoutPolicy(
    val freeAttempts: Int = 5,
    val baseLockMs: Long = 30_000L,
    val maxLockMs: Long = 60 * 60_000L,
) {
    fun lockDurationMs(consecutiveFailures: Int): Long {
        if (consecutiveFailures < freeAttempts) return 0
        val exp = (consecutiveFailures - freeAttempts).coerceAtMost(20)
        return (baseLockMs shl exp).coerceAtMost(maxLockMs)
    }
}

data class LockoutState(val failures: Int = 0, val lockedUntilElapsed: Long = 0L) {
    fun isLocked(nowElapsed: Long) = nowElapsed < lockedUntilElapsed
    fun remainingMs(nowElapsed: Long) = (lockedUntilElapsed - nowElapsed).coerceAtLeast(0)
    fun onFailure(policy: LockoutPolicy, nowElapsed: Long): LockoutState {
        val f = failures + 1
        val d = policy.lockDurationMs(f)
        return LockoutState(f, if (d > 0) nowElapsed + d else 0L)
    }
    fun onSuccess() = LockoutState()
}
