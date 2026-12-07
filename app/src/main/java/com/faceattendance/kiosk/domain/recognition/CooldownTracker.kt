package com.faceattendance.kiosk.domain.recognition

/** Per-employee cooldown measured on the monotonic clock (immune to wall-clock changes). */
class CooldownTracker {
    private val last = HashMap<Long, Long>()

    @Synchronized fun isCoolingDown(employeeId: Long, nowElapsed: Long, cooldownMs: Long): Boolean {
        val t = last[employeeId] ?: return false
        return nowElapsed - t in 0 until cooldownMs
    }

    @Synchronized fun mark(employeeId: Long, nowElapsed: Long) { last[employeeId] = nowElapsed }

    @Synchronized fun clear() = last.clear()
}
