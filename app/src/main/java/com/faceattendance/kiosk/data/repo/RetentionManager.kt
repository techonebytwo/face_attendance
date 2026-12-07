package com.faceattendance.kiosk.data.repo

import com.faceattendance.kiosk.core.time.AppClock
import com.faceattendance.kiosk.data.db.AppDatabase
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

data class PurgeResult(val attempts: Int, val events: Int, val audit: Int)

/**
 * Retention: recognition attempts are kept for attemptRetentionDays (default 30); attendance events and audit
 * entries for dataRetentionYears (default 3). Employees and face templates are not purged automatically:
 * deactivated people are removed via "delete all data for this person".
 */
@Singleton
class RetentionManager @Inject constructor(
    private val db: AppDatabase,
    private val clock: AppClock,
    private val settings: SettingsRepository,
    private val audit: AuditRepository,
) {
    suspend fun purge(): PurgeResult {
        val s = settings.settings.value
        val now = Instant.ofEpochMilli(clock.nowUtcMillis()).atZone(clock.zone())
        val attemptCutoff = now.minusDays(s.attemptRetentionDays.toLong()).toInstant().toEpochMilli()
        val dataCutoff = now.minusYears(s.dataRetentionYears.toLong()).toInstant().toEpochMilli()
        val r = PurgeResult(
            attempts = db.attemptDao().deleteOlderThan(attemptCutoff),
            events = db.attendanceDao().deleteOlderThan(dataCutoff),
            audit = db.auditDao().deleteOlderThan(dataCutoff),
        )
        settings.put(SettingsRepository.KEY_LAST_PURGE, clock.nowUtcMillis().toString())
        if (r.events > 0 || r.audit > 0) audit.log("SYSTEM", "RETENTION_PURGE", "retention", details = "events=${r.events} audit=${r.audit} attempts=${r.attempts}")
        return r
    }
}
