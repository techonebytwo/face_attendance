package com.faceattendance.kiosk.app

import com.faceattendance.kiosk.core.crypto.LockoutPolicy
import com.faceattendance.kiosk.core.crypto.PinHasher
import com.faceattendance.kiosk.core.time.AppClock
import com.faceattendance.kiosk.data.db.RecognitionAttemptEntity
import com.faceattendance.kiosk.data.repo.AttendanceRepository
import com.faceattendance.kiosk.data.repo.EmployeeRepository
import com.faceattendance.kiosk.data.repo.PunchOutcome
import com.faceattendance.kiosk.data.repo.SettingsRepository
import com.faceattendance.kiosk.domain.model.PunchMethod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

sealed interface PinPunchResult {
    data class Done(val outcome: PunchOutcome) : PinPunchResult
    data object Wrong : PinPunchResult
    data class Locked(val remainingMs: Long) : PinPunchResult
    data object Disabled : PinPunchResult
}

/**
 * Fallback for people the camera cannot recognise. Per-employee salted PIN with growing lockout; unknown
 * codes are indistinguishable from wrong PINs and still cost a (global) failure.
 */
@Singleton
class PinPunchUseCase @Inject constructor(
    private val employees: EmployeeRepository,
    private val attendance: AttendanceRepository,
    private val settings: SettingsRepository,
    private val clock: AppClock,
) {
    private val hasher = PinHasher()
    private val policy = LockoutPolicy()
    private val lockedUntil = HashMap<String, Long>()
    private var unknownFailures = 0

    suspend fun punch(code: String, pin: String): PinPunchResult {
        if (!settings.settings.value.pinFallbackEnabled) return PinPunchResult.Disabled
        val now = clock.elapsedRealtimeMillis()
        val key = code.trim().lowercase()
        lockedUntil[key]?.let { if (now < it) return PinPunchResult.Locked(it - now) }
        lockedUntil[GLOBAL]?.let { if (now < it) return PinPunchResult.Locked(it - now) }
        val emp = employees.getByCode(code)
        val hash = emp?.fallbackPinHash
        val ok = if (emp != null && emp.active && hash != null) withContext(Dispatchers.Default) { hasher.verify(pin, hash) } else {
            // Spend comparable time to avoid revealing whether the code exists.
            withContext(Dispatchers.Default) { hasher.verify(pin, DUMMY) }; false
        }
        if (!ok) {
            if (emp != null) {
                val f = emp.pinFailures + 1
                employees.setPinFailures(emp.id, f)
                val d = policy.lockDurationMs(f)
                if (d > 0) lockedUntil[key] = now + d
            } else {
                unknownFailures++
                val d = policy.lockDurationMs(unknownFailures)
                if (d > 0) lockedUntil[GLOBAL] = now + d
            }
            attendance.logAttempt(RecognitionAttemptEntity(timestampUtc = clock.nowUtcMillis(), outcome = "PIN_FAILED", bestEmployeeId = emp?.id))
            return PinPunchResult.Wrong
        }
        employees.setPinFailures(emp!!.id, 0)
        lockedUntil.remove(key)
        val outcome = attendance.punch(emp.id, PunchMethod.PIN, null, null)
        attendance.logAttempt(RecognitionAttemptEntity(timestampUtc = clock.nowUtcMillis(), outcome = "PIN_OK", bestEmployeeId = emp.id))
        return PinPunchResult.Done(outcome)
    }

    companion object {
        private const val GLOBAL = "\u0000global"
        private val DUMMY by lazy { PinHasher(iterations = PinHasher.DEFAULT_ITERATIONS).hash("000000-dummy") }
    }
}
