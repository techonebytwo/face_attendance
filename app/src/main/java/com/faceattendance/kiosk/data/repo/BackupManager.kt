package com.faceattendance.kiosk.data.repo

import androidx.room.withTransaction
import com.faceattendance.kiosk.core.crypto.BackupCrypto
import com.faceattendance.kiosk.core.crypto.BlobCipher
import com.faceattendance.kiosk.core.math.VectorMath
import com.faceattendance.kiosk.core.time.AppClock
import com.faceattendance.kiosk.data.db.AppDatabase
import com.faceattendance.kiosk.data.db.AppSettingEntity
import com.faceattendance.kiosk.data.db.AttendanceEventEntity
import com.faceattendance.kiosk.data.db.AuditLogEntity
import com.faceattendance.kiosk.data.db.EmployeeEntity
import com.faceattendance.kiosk.data.db.FaceTemplateEntity
import com.faceattendance.kiosk.data.db.HolidayEntity
import com.faceattendance.kiosk.data.db.ShiftEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

@Serializable data class BkEmployee(val id: Long, val code: String, val name: String, val department: String, val shiftId: Long?, val active: Boolean,
    val pinHash: String?, val createdAtUtc: Long, val updatedAtUtc: Long, val deactivatedAtUtc: Long?, val consentAtUtc: Long?)
@Serializable data class BkTemplate(val employeeId: Long, val embeddingB64: String, val poseTag: String, val modelVersion: String, val quality: Float, val createdAtUtc: Long)
@Serializable data class BkShift(val id: Long, val name: String, val startMinute: Int, val endMinute: Int, val grace: Int, val earlyGrace: Int, val daysMask: Int, val active: Boolean)
@Serializable data class BkEvent(val id: Long, val employeeId: Long, val type: String, val timestampUtc: Long, val localDate: String, val method: String,
    val matchScore: Float?, val livenessScore: Float?, val reason: String?, val flags: Int, val voided: Boolean, val supersedesId: Long?, val createdBy: String)
@Serializable data class BkAudit(val timestampUtc: Long, val actor: String, val action: String, val entityType: String, val entityId: Long?, val details: String)
@Serializable data class BkHoliday(val date: String, val name: String)
@Serializable data class BkSetting(val key: String, val value: String)

@Serializable
data class BackupPayload(
    val format: Int = 1,
    val dbVersion: Int,
    val createdAtUtc: Long,
    val appVersion: String,
    val employees: List<BkEmployee>,
    val templates: List<BkTemplate>,
    val shifts: List<BkShift>,
    val events: List<BkEvent>,
    val audit: List<BkAudit>,
    val holidays: List<BkHoliday>,
    val settings: List<BkSetting>,
)

data class DryRunReport(
    val ok: Boolean,
    val problems: List<String>,
    val createdAtUtc: Long = 0,
    val employees: Int = 0,
    val templates: Int = 0,
    val events: Int = 0,
    val shifts: Int = 0,
    val holidays: Int = 0,
    val auditEntries: Int = 0,
)

/**
 * Logical, password-encrypted backup of the whole database. Embeddings are decrypted with this device's
 * Keystore key only in memory and are written exclusively inside the AES-GCM container, so a backup can be
 * restored onto a replacement device (whose Keystore key is different).
 * Recognition attempts are not backed up (short-lived diagnostic data).
 */
@Singleton
class BackupManager @Inject constructor(
    private val db: AppDatabase,
    @param:Named("template") private val cipher: BlobCipher,
    private val clock: AppClock,
    private val audit: AuditRepository,
) {
    private val crypto = BackupCrypto()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun create(password: CharArray, appVersion: String): ByteArray {
        val payload = db.withTransaction {
            BackupPayload(
                dbVersion = AppDatabase.VERSION, createdAtUtc = clock.nowUtcMillis(), appVersion = appVersion,
                employees = db.employeeDao().getAll().map { BkEmployee(it.id, it.employeeCode, it.name, it.department, it.shiftId, it.active, it.fallbackPinHash, it.createdAtUtc, it.updatedAtUtc, it.deactivatedAtUtc, it.consentAtUtc) },
                templates = db.templateDao().getAll().map {
                    val plain = cipher.decrypt(it.embeddingCipher, "tmpl:${it.employeeId}".toByteArray())
                    BkTemplate(it.employeeId, Base64.getEncoder().encodeToString(plain), it.poseTag, it.modelVersion, it.quality, it.createdAtUtc)
                },
                shifts = db.shiftDao().getAll().map { BkShift(it.id, it.name, it.startMinute, it.endMinute, it.graceMinutes, it.earlyExitGraceMinutes, it.workingDaysMask, it.active) },
                events = db.attendanceDao().getAll().map { BkEvent(it.id, it.employeeId, it.type, it.timestampUtc, it.localDate, it.method, it.matchScore, it.livenessScore, it.reason, it.flags, it.voided, it.supersedesId, it.createdBy) },
                audit = db.auditDao().getAll().map { BkAudit(it.timestampUtc, it.actor, it.action, it.entityType, it.entityId, it.details) },
                holidays = db.holidayDao().getAll().map { BkHoliday(it.date, it.name) },
                settings = db.settingDao().getAll().filter { it.key in PORTABLE_SETTINGS }.map { BkSetting(it.key, it.value) },
            )
        }
        val bytes = withContext(Dispatchers.Default) {
            val raw = json.encodeToString(BackupPayload.serializer(), payload).toByteArray()
            crypto.encrypt(gzip(raw), password)
        }
        audit.log("ADMIN", "BACKUP_CREATED", "backup", details = "employees=${payload.employees.size} events=${payload.events.size}")
        return bytes
    }

    /** Decrypts and fully validates a backup without touching the database. */
    suspend fun dryRun(data: ByteArray, password: CharArray): Pair<DryRunReport, BackupPayload?> = withContext(Dispatchers.Default) {
        val payload = try {
            json.decodeFromString(BackupPayload.serializer(), gunzip(crypto.decrypt(data, password)).decodeToString())
        } catch (e: BackupCrypto.WrongPasswordOrCorrupt) {
            return@withContext DryRunReport(false, listOf("Wrong password or the file is corrupted")) to null
        } catch (e: BackupCrypto.NotABackup) {
            return@withContext DryRunReport(false, listOf(e.message ?: "Not a backup file")) to null
        } catch (e: Exception) {
            return@withContext DryRunReport(false, listOf("Unreadable backup: ${e.javaClass.simpleName}")) to null
        }
        val problems = mutableListOf<String>()
        if (payload.format != 1) problems += "Unsupported backup format ${payload.format}"
        if (payload.dbVersion > AppDatabase.VERSION) problems += "Backup is from a newer app version (db ${payload.dbVersion}); update the app first"
        val empIds = payload.employees.map { it.id }.toSet()
        if (empIds.size != payload.employees.size) problems += "Duplicate employee ids"
        if (payload.employees.map { it.code }.toSet().size != payload.employees.size) problems += "Duplicate employee codes"
        val orphanT = payload.templates.count { it.employeeId !in empIds }
        if (orphanT > 0) problems += "$orphanT face samples reference missing employees"
        val orphanE = payload.events.count { it.employeeId !in empIds }
        if (orphanE > 0) problems += "$orphanE attendance events reference missing employees"
        val badT = payload.templates.count { t -> runCatching { Base64.getDecoder().decode(t.embeddingB64).size % 4 != 0 }.getOrDefault(true) }
        if (badT > 0) problems += "$badT face samples are malformed"
        if (payload.events.any { it.type != "IN" && it.type != "OUT" }) problems += "Invalid event types"
        DryRunReport(problems.isEmpty(), problems, payload.createdAtUtc, payload.employees.size, payload.templates.size,
            payload.events.size, payload.shifts.size, payload.holidays.size, payload.audit.size) to payload
    }

    /** Replaces all data with the backup after a successful dry run. Atomic: on any error nothing changes. */
    suspend fun restore(data: ByteArray, password: CharArray, actor: String): DryRunReport {
        val (report, payload) = dryRun(data, password)
        if (!report.ok || payload == null) return report
        db.withTransaction {
            db.clearAllTables()
            payload.shifts.forEach { db.shiftDao().upsert(ShiftEntity(it.id, it.name, it.startMinute, it.endMinute, it.grace, it.earlyGrace, it.daysMask, it.active)) }
            payload.employees.forEach {
                db.employeeDao().insert(EmployeeEntity(it.id, it.code, it.name, it.department, it.shiftId, it.active, it.pinHash, 0, it.createdAtUtc, it.updatedAtUtc, it.deactivatedAtUtc, it.consentAtUtc))
            }
            db.templateDao().insertAll(payload.templates.map {
                val plain = Base64.getDecoder().decode(it.embeddingB64)
                FaceTemplateEntity(employeeId = it.employeeId, embeddingCipher = cipher.encrypt(plain, "tmpl:${it.employeeId}".toByteArray()),
                    poseTag = it.poseTag, modelVersion = it.modelVersion, quality = it.quality, createdAtUtc = it.createdAtUtc)
            })
            payload.events.forEach {
                db.attendanceDao().insert(AttendanceEventEntity(it.id, it.employeeId, it.type, it.timestampUtc, it.localDate, it.method, it.matchScore,
                    it.livenessScore, it.reason, it.flags, 0, it.voided, it.supersedesId, it.createdBy))
            }
            payload.audit.forEach { db.auditDao().insert(AuditLogEntity(0, it.timestampUtc, it.actor, it.action, it.entityType, it.entityId, it.details)) }
            payload.holidays.forEach { db.holidayDao().insert(HolidayEntity(date = it.date, name = it.name)) }
            payload.settings.forEach { db.settingDao().put(AppSettingEntity(it.key, it.value)) }
        }
        audit.log(actor, "BACKUP_RESTORED", "backup", details = "from=${payload.createdAtUtc} employees=${payload.employees.size} events=${payload.events.size}")
        return report
    }

    private fun gzip(b: ByteArray): ByteArray = java.io.ByteArrayOutputStream().also { bos -> GZIPOutputStream(bos).use { it.write(b) } }.toByteArray()
    private fun gunzip(b: ByteArray): ByteArray = GZIPInputStream(b.inputStream()).use { it.readBytes() }

    companion object {
        val PORTABLE_SETTINGS = setOf(SettingsRepository.KEY_SETTINGS, SettingsRepository.KEY_ADMIN_PIN)

        /** Keeps the newest [keep] names (names embed a sortable UTC timestamp); returns the ones to delete. */
        fun toPrune(names: List<String>, keep: Int): List<String> =
            names.filter { it.startsWith("attendance-backup-") && it.endsWith(".fabk") }.sortedDescending().drop(keep)

        fun fileName(utcMillis: Long): String {
            val t = java.time.Instant.ofEpochMilli(utcMillis).atZone(java.time.ZoneOffset.UTC)
            return "attendance-backup-%04d%02d%02d-%02d%02d%02d.fabk".format(t.year, t.monthValue, t.dayOfMonth, t.hour, t.minute, t.second)
        }
    }
}
