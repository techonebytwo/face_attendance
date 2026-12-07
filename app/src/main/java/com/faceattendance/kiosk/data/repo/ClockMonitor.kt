package com.faceattendance.kiosk.data.repo

import android.content.Context
import android.provider.Settings
import com.faceattendance.kiosk.core.time.AppClock
import com.faceattendance.kiosk.domain.attendance.ClockCheckpoint
import com.faceattendance.kiosk.domain.attendance.ClockIntegrity
import com.faceattendance.kiosk.domain.attendance.ClockVerdict
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** Supplies the boot counter (Settings.Global.BOOT_COUNT); abstracted for tests. */
fun interface BootCountSource { fun bootCount(): Int }

class AndroidBootCountSource @Inject constructor(@param:ApplicationContext private val context: Context) : BootCountSource {
    override fun bootCount(): Int = runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT) }.getOrDefault(-1)
}

/**
 * Persists clock checkpoints and raises a "clock suspect" state that flags new attendance events until an
 * admin acknowledges it in Diagnostics.
 */
@Singleton
class ClockMonitor @Inject constructor(
    private val settings: SettingsRepository,
    private val clock: AppClock,
    private val boot: BootCountSource,
    private val audit: AuditRepository,
) {
    private val mutex = Mutex()
    private val _suspect = MutableStateFlow(false)
    val suspect: StateFlow<Boolean> = _suspect

    suspend fun init() {
        _suspect.value = settings.get(SettingsRepository.KEY_CLOCK_SUSPECT) != null
        check()
    }

    /** Runs the integrity check and stores a new checkpoint. Returns the verdict. */
    suspend fun check(): ClockVerdict = mutex.withLock {
        val prev = settings.get(SettingsRepository.KEY_CLOCK_CHECKPOINT)?.let(::parse)
        val wall = clock.nowUtcMillis(); val el = clock.elapsedRealtimeMillis(); val bc = boot.bootCount()
        val tolerance = settings.settings.value.clockToleranceSec * 1000L
        val verdict = ClockIntegrity.check(prev, wall, el, bc, tolerance)
        if (verdict != ClockVerdict.Ok) {
            if (settings.get(SettingsRepository.KEY_CLOCK_SUSPECT) == null) {
                settings.put(SettingsRepository.KEY_CLOCK_SUSPECT, wall.toString())
            }
            _suspect.value = true
            audit.log("SYSTEM", "CLOCK_TAMPER_SUSPECTED", "clock", null, verdict.toString())
        }
        settings.put(SettingsRepository.KEY_CLOCK_CHECKPOINT, "$wall,$el,$bc")
        verdict
    }

    suspend fun acknowledge(actor: String) {
        settings.remove(SettingsRepository.KEY_CLOCK_SUSPECT)
        _suspect.value = false
        audit.log(actor, "CLOCK_ACKNOWLEDGED", "clock")
    }

    private fun parse(s: String): ClockCheckpoint? {
        val p = s.split(',')
        if (p.size != 3) return null
        return ClockCheckpoint(p[0].toLongOrNull() ?: return null, p[1].toLongOrNull() ?: return null, p[2].toIntOrNull() ?: return null)
    }
}
