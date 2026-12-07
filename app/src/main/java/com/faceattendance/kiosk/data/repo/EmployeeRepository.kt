package com.faceattendance.kiosk.data.repo

import androidx.room.withTransaction
import com.faceattendance.kiosk.core.crypto.BlobCipher
import com.faceattendance.kiosk.core.math.VectorMath
import com.faceattendance.kiosk.core.time.AppClock
import com.faceattendance.kiosk.data.db.AppDatabase
import com.faceattendance.kiosk.data.db.EmployeeEntity
import com.faceattendance.kiosk.data.db.FaceTemplateEntity
import com.faceattendance.kiosk.domain.recognition.GalleryEntry
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

data class NewTemplate(val embedding: FloatArray, val poseTag: String, val quality: Float)

@Singleton
class EmployeeRepository @Inject constructor(
    private val db: AppDatabase,
    @param:Named("template") private val cipher: BlobCipher,
    private val clock: AppClock,
    private val audit: AuditRepository,
) {
    private val employees = db.employeeDao()
    private val templates = db.templateDao()

    fun observeAll() = employees.observeAll()
    fun observeTemplateCounts() = templates.observeCounts()
    suspend fun getAll() = employees.getAll()
    suspend fun get(id: Long) = employees.getById(id)
    suspend fun getByCode(code: String) = employees.getByCode(code.trim())

    suspend fun create(code: String, name: String, department: String, shiftId: Long?, consent: Boolean, actor: String): Long {
        require(code.isNotBlank() && name.isNotBlank()) { "code and name are required" }
        val now = clock.nowUtcMillis()
        val id = employees.insert(
            EmployeeEntity(
                employeeCode = code.trim(), name = name.trim(), department = department.trim(), shiftId = shiftId,
                createdAtUtc = now, updatedAtUtc = now, consentAtUtc = if (consent) now else null,
            )
        )
        audit.log(actor, "EMPLOYEE_CREATE", "employee", id, "code=${code.trim()}")
        return id
    }

    suspend fun update(e: EmployeeEntity, actor: String) {
        employees.update(e.copy(updatedAtUtc = clock.nowUtcMillis()))
        audit.log(actor, "EMPLOYEE_UPDATE", "employee", e.id, "code=${e.employeeCode} active=${e.active}")
    }

    suspend fun setActive(id: Long, active: Boolean, actor: String) {
        val e = employees.getById(id) ?: return
        val now = clock.nowUtcMillis()
        employees.update(e.copy(active = active, updatedAtUtc = now, deactivatedAtUtc = if (active) null else now))
        audit.log(actor, if (active) "EMPLOYEE_REACTIVATE" else "EMPLOYEE_DEACTIVATE", "employee", id)
    }

    suspend fun setFallbackPinHash(id: Long, hash: String?, actor: String) {
        val e = employees.getById(id) ?: return
        employees.update(e.copy(fallbackPinHash = hash, pinFailures = 0, updatedAtUtc = clock.nowUtcMillis()))
        audit.log(actor, if (hash == null) "PIN_CLEARED" else "PIN_SET", "employee", id)
    }

    suspend fun setPinFailures(id: Long, n: Int) = employees.setPinFailures(id, n)

    /** @param onScreen true when the employee agreed on the in-app notice (logged separately from paper forms). */
    suspend fun recordConsent(id: Long, actor: String, onScreen: Boolean = false) {
        val e = employees.getById(id) ?: return
        employees.update(e.copy(consentAtUtc = clock.nowUtcMillis(), updatedAtUtc = clock.nowUtcMillis()))
        audit.log(actor, if (onScreen) "CONSENT_GIVEN_ON_SCREEN" else "CONSENT_RECORDED", "employee", id)
    }

    suspend fun logConsentDeclined(id: Long, actor: String) = audit.log(actor, "CONSENT_DECLINED_ON_SCREEN", "employee", id)

    /** Consent withdrawn: delete every face template and clear the consent date. Attendance history is kept. */
    suspend fun withdrawConsent(id: Long, actor: String) {
        val e = employees.getById(id) ?: return
        db.withTransaction {
            templates.deleteForEmployee(id)
            employees.update(e.copy(consentAtUtc = null, updatedAtUtc = clock.nowUtcMillis()))
        }
        audit.log(actor, "CONSENT_WITHDRAWN", "employee", id, "face templates deleted")
    }

    /** Hard delete is only allowed for people without any attendance history. */
    suspend fun deleteIfNoHistory(id: Long, actor: String): Boolean {
        if (db.attendanceDao().countForEmployee(id) > 0) return false
        db.withTransaction {
            templates.deleteForEmployee(id)
            db.attemptDao().deleteForEmployee(id)
            employees.deleteById(id)
        }
        audit.log(actor, "EMPLOYEE_DELETE", "employee", id)
        return true
    }

    /**
     * "Delete all data for this person" (erasure request): removes templates, attendance, attempts and the
     * employee row. The audit log keeps only a pseudonymous record that an erasure happened.
     */
    suspend fun eraseAllData(id: Long, actor: String, reason: String) {
        require(reason.isNotBlank()) { "a reason is required" }
        db.withTransaction {
            templates.deleteForEmployee(id)
            db.attemptDao().deleteForEmployee(id)
            db.attendanceDao().deleteForEmployee(id)
            employees.deleteById(id)
        }
        audit.log(actor, "PERSON_ERASED", "employee", id, "reason=$reason")
    }

    suspend fun addTemplates(employeeId: Long, list: List<NewTemplate>, modelVersion: String, actor: String) {
        val now = clock.nowUtcMillis()
        templates.insertAll(list.map {
            FaceTemplateEntity(
                employeeId = employeeId,
                embeddingCipher = cipher.encrypt(VectorMath.toBytes(VectorMath.l2Normalize(it.embedding)), aad(employeeId)),
                poseTag = it.poseTag, modelVersion = modelVersion, quality = it.quality, createdAtUtc = now,
            )
        })
        audit.log(actor, "TEMPLATES_ADDED", "employee", employeeId, "count=${list.size} model=$modelVersion")
    }

    /** Atomically replaces all of an employee's templates (re-enrolment). */
    suspend fun replaceTemplates(employeeId: Long, list: List<NewTemplate>, modelVersion: String, actor: String) {
        db.withTransaction {
            templates.deleteForEmployee(employeeId)
            addTemplates(employeeId, list, modelVersion, actor)
        }
    }

    /** Decrypted templates of one employee for [modelVersion] (in memory only). */
    suspend fun templatesFor(employeeId: Long, modelVersion: String): List<FloatArray> =
        templates.getForEmployee(employeeId).filter { it.modelVersion == modelVersion }.map { decrypt(it) }

    suspend fun deleteTemplates(employeeId: Long, actor: String) {
        templates.deleteForEmployee(employeeId)
        audit.log(actor, "TEMPLATES_DELETED", "employee", employeeId)
    }

    suspend fun templateCount(employeeId: Long) = templates.getForEmployee(employeeId).size

    /** Decrypts templates of active employees for [modelVersion] into an in-memory gallery. */
    suspend fun loadGallery(modelVersion: String): List<GalleryEntry> {
        val active = employees.getActive().map { it.id }.toSet()
        return templates.getAll()
            .filter { it.employeeId in active && it.modelVersion == modelVersion }
            .groupBy { it.employeeId }
            .map { (id, ts) -> GalleryEntry(id, ts.map { decrypt(it) }) }
    }

    /** Number of templates that were created with a different model version (need re-enrolment). */
    suspend fun staleTemplateCount(modelVersion: String) = templates.getAll().count { it.modelVersion != modelVersion }

    fun decrypt(t: FaceTemplateEntity): FloatArray = VectorMath.fromBytes(cipher.decrypt(t.embeddingCipher, aad(t.employeeId)))

    /** Binds each ciphertext to its employee id, so swapping blobs between rows fails decryption. */
    private fun aad(employeeId: Long) = "tmpl:$employeeId".toByteArray()
}
