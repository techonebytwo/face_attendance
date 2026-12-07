package com.faceattendance.kiosk.app

import com.faceattendance.kiosk.core.crypto.LockoutPolicy
import com.faceattendance.kiosk.core.crypto.LockoutState
import com.faceattendance.kiosk.core.crypto.PinHasher
import com.faceattendance.kiosk.core.time.AppClock
import com.faceattendance.kiosk.data.repo.AuditRepository
import com.faceattendance.kiosk.data.repo.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

sealed interface AdminLoginResult {
    data object Success : AdminLoginResult
    data object Wrong : AdminLoginResult
    data class Locked(val remainingMs: Long) : AdminLoginResult
}

/**
 * Admin PIN (6+ digits, PBKDF2) with growing lockout after 5 failures. The failure count is persisted,
 * so killing the app does not reset it; the lock window is measured on the monotonic clock.
 * Sessions expire after [idleTimeoutMs] without interaction.
 */
@Singleton
class AdminSession @Inject constructor(
    private val settings: SettingsRepository,
    private val clock: AppClock,
    private val audit: AuditRepository,
) {
    private val hasher = PinHasher()
    private val policy = LockoutPolicy()
    private var lockout = LockoutState()
    private var lockoutLoaded = false
    private val _loggedIn = MutableStateFlow(false)
    val loggedIn: StateFlow<Boolean> = _loggedIn
    private var lastActivity = 0L
    val idleTimeoutMs = 5 * 60_000L

    suspend fun isPinSet() = settings.get(SettingsRepository.KEY_ADMIN_PIN) != null

    suspend fun setInitialPin(pin: String): Boolean {
        if (isPinSet() || !PinHasher.isValidAdminPin(pin)) return false
        val h = withContext(Dispatchers.Default) { hasher.hash(pin) }
        settings.put(SettingsRepository.KEY_ADMIN_PIN, h)
        audit.log("ADMIN", "ADMIN_PIN_SET", "admin")
        startSession()
        return true
    }

    suspend fun changePin(old: String, new: String): Boolean {
        val stored = settings.get(SettingsRepository.KEY_ADMIN_PIN) ?: return false
        if (!PinHasher.isValidAdminPin(new)) return false
        val ok = withContext(Dispatchers.Default) { hasher.verify(old, stored) }
        if (!ok) return false
        settings.put(SettingsRepository.KEY_ADMIN_PIN, withContext(Dispatchers.Default) { hasher.hash(new) })
        audit.log("ADMIN", "ADMIN_PIN_CHANGED", "admin")
        return true
    }

    private suspend fun loadLockout() {
        if (lockoutLoaded) return
        val failures = settings.get(SettingsRepository.KEY_ADMIN_FAILURES)?.toIntOrNull() ?: 0
        val d = policy.lockDurationMs(failures)
        lockout = LockoutState(failures, if (d > 0) clock.elapsedRealtimeMillis() + d else 0)
        lockoutLoaded = true
    }

    suspend fun login(pin: String): AdminLoginResult {
        loadLockout()
        val now = clock.elapsedRealtimeMillis()
        if (lockout.isLocked(now)) return AdminLoginResult.Locked(lockout.remainingMs(now))
        val stored = settings.get(SettingsRepository.KEY_ADMIN_PIN) ?: return AdminLoginResult.Wrong
        val ok = withContext(Dispatchers.Default) { hasher.verify(pin, stored) }
        return if (ok) {
            lockout = lockout.onSuccess()
            settings.put(SettingsRepository.KEY_ADMIN_FAILURES, "0")
            audit.log("ADMIN", "ADMIN_LOGIN", "admin")
            startSession()
            AdminLoginResult.Success
        } else {
            lockout = lockout.onFailure(policy, now)
            settings.put(SettingsRepository.KEY_ADMIN_FAILURES, lockout.failures.toString())
            audit.log("ADMIN", "ADMIN_LOGIN_FAILED", "admin", details = "failures=${lockout.failures}")
            if (lockout.isLocked(now)) AdminLoginResult.Locked(lockout.remainingMs(now)) else AdminLoginResult.Wrong
        }
    }

    private fun startSession() { _loggedIn.value = true; lastActivity = clock.elapsedRealtimeMillis() }

    fun touch() { lastActivity = clock.elapsedRealtimeMillis() }

    /** @return true if still logged in. */
    fun checkTimeout(): Boolean {
        if (_loggedIn.value && clock.elapsedRealtimeMillis() - lastActivity > idleTimeoutMs) _loggedIn.value = false
        return _loggedIn.value
    }

    fun logout() { _loggedIn.value = false }
}
