package com.faceattendance.kiosk.data.repo

import com.faceattendance.kiosk.core.time.AppClock
import com.faceattendance.kiosk.data.db.AuditDao
import com.faceattendance.kiosk.data.db.AuditLogEntity
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuditRepository @Inject constructor(private val dao: AuditDao, private val clock: AppClock) {
    suspend fun log(actor: String, action: String, entityType: String, entityId: Long? = null, details: String = "") {
        dao.insert(AuditLogEntity(timestampUtc = clock.nowUtcMillis(), actor = actor, action = action, entityType = entityType, entityId = entityId, details = details))
    }
    fun observeRecent(limit: Int = 500) = dao.observeRecent(limit)
}
