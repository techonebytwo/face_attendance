package com.faceattendance.kiosk.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "employee",
    indices = [Index(value = ["employeeCode"], unique = true), Index("shiftId")],
)
data class EmployeeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val employeeCode: String,
    val name: String,
    val department: String = "",
    val shiftId: Long? = null,
    val active: Boolean = true,
    /** Salted slow hash of the per-employee fallback PIN (PinHasher format); null = PIN fallback disabled. */
    val fallbackPinHash: String? = null,
    val pinFailures: Int = 0,
    val createdAtUtc: Long,
    val updatedAtUtc: Long,
    val deactivatedAtUtc: Long? = null,
    /** When written consent for face processing was recorded (null = not recorded; enrolment is blocked). */
    val consentAtUtc: Long? = null,
)

@Entity(
    tableName = "face_template",
    foreignKeys = [ForeignKey(
        entity = EmployeeEntity::class,
        parentColumns = ["id"], childColumns = ["employeeId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("employeeId")],
)
data class FaceTemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val employeeId: Long,
    /** AES-GCM encrypted (Keystore key) little-endian float32 embedding. Never stored in plain text. */
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val embeddingCipher: ByteArray,
    val poseTag: String,
    val modelVersion: String,
    val quality: Float,
    val createdAtUtc: Long,
) {
    override fun equals(other: Any?) = other is FaceTemplateEntity && other.id == id && other.embeddingCipher.contentEquals(embeddingCipher)
    override fun hashCode() = id.hashCode()
}

@Entity(tableName = "shift")
data class ShiftEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Minutes since local midnight. If endMinute <= startMinute the shift crosses midnight. */
    val startMinute: Int,
    val endMinute: Int,
    val graceMinutes: Int = 10,
    val earlyExitGraceMinutes: Int = 10,
    /** Bit 0 = Monday ... bit 6 = Sunday. Default Mon–Sat. */
    val workingDaysMask: Int = 0b0111111,
    val active: Boolean = true,
)

@Entity(
    tableName = "attendance_event",
    indices = [Index(value = ["employeeId", "localDate"]), Index("timestampUtc")],
    foreignKeys = [ForeignKey(
        entity = EmployeeEntity::class,
        parentColumns = ["id"], childColumns = ["employeeId"],
        onDelete = ForeignKey.RESTRICT,
    )],
)
data class AttendanceEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val employeeId: Long,
    /** "IN" or "OUT". */
    val type: String,
    /** UTC epoch millis of the punch. */
    val timestampUtc: Long,
    /** Local *shift* date (ISO yyyy-MM-dd). For midnight-crossing shifts the OUT keeps the start date. */
    val localDate: String,
    /** "FACE", "PIN" or "MANUAL". */
    val method: String,
    val matchScore: Float? = null,
    val livenessScore: Float? = null,
    /** Mandatory for MANUAL/edited events. */
    val reason: String? = null,
    /** Bit flags, see [EventFlags]. */
    val flags: Int = 0,
    /** Monotonic clock at punch time, for clock-tamper analysis. */
    val elapsedRealtime: Long = 0,
    /** Soft delete for edits: the old row is kept and marked, the new row references it. */
    val voided: Boolean = false,
    val supersedesId: Long? = null,
    val createdBy: String = "KIOSK",
)

object EventFlags {
    const val LATE = 1
    const val EARLY_EXIT = 1 shl 1
    const val CLOCK_SUSPECT = 1 shl 2
    const val EDITED = 1 shl 3
    const val MANUAL = 1 shl 4
    const val LIVENESS_CHALLENGED = 1 shl 5
    const val FAKE_MODEL = 1 shl 6
    const val HOLIDAY = 1 shl 7

    fun describe(flags: Int): List<String> = buildList {
        if (flags and LATE != 0) add("LATE")
        if (flags and EARLY_EXIT != 0) add("EARLY_EXIT")
        if (flags and CLOCK_SUSPECT != 0) add("CLOCK_SUSPECT")
        if (flags and EDITED != 0) add("EDITED")
        if (flags and MANUAL != 0) add("MANUAL")
        if (flags and LIVENESS_CHALLENGED != 0) add("CHALLENGED")
        if (flags and FAKE_MODEL != 0) add("FAKE_MODEL")
        if (flags and HOLIDAY != 0) add("HOLIDAY")
    }
}

@Entity(tableName = "audit_log", indices = [Index("timestampUtc")])
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampUtc: Long,
    val actor: String,
    val action: String,
    val entityType: String,
    val entityId: Long? = null,
    /** Free text without biometric data. */
    val details: String = "",
)

@Entity(tableName = "holiday", indices = [Index(value = ["date"], unique = true)])
data class HolidayEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** ISO yyyy-MM-dd */
    val date: String,
    val name: String,
)

@Entity(tableName = "app_setting")
data class AppSettingEntity(
    @PrimaryKey val key: String,
    val value: String,
)

@Entity(tableName = "recognition_attempt", indices = [Index("timestampUtc")])
data class RecognitionAttemptEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampUtc: Long,
    /** ACCEPTED, REJECTED_LOW_SCORE, REJECTED_MARGIN, REJECTED_LIVENESS, CHALLENGE_FAILED, DUPLICATE, COOLDOWN, PIN_OK, PIN_FAILED ... */
    val outcome: String,
    val bestEmployeeId: Long? = null,
    val bestScore: Float? = null,
    val secondScore: Float? = null,
    val livenessScore: Float? = null,
    val qualityNote: String? = null,
    val flags: Int = 0,
)
