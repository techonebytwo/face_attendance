package com.faceattendance.kiosk.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface EmployeeDao {
    @Query("SELECT * FROM employee ORDER BY active DESC, name COLLATE NOCASE")
    fun observeAll(): Flow<List<EmployeeEntity>>

    @Query("SELECT * FROM employee ORDER BY name COLLATE NOCASE")
    suspend fun getAll(): List<EmployeeEntity>

    @Query("SELECT * FROM employee WHERE active = 1 ORDER BY name COLLATE NOCASE")
    suspend fun getActive(): List<EmployeeEntity>

    @Query("SELECT * FROM employee WHERE id = :id")
    suspend fun getById(id: Long): EmployeeEntity?

    @Query("SELECT * FROM employee WHERE employeeCode = :code")
    suspend fun getByCode(code: String): EmployeeEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(e: EmployeeEntity): Long

    @Update
    suspend fun update(e: EmployeeEntity)

    @Query("DELETE FROM employee WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE employee SET pinFailures = :failures WHERE id = :id")
    suspend fun setPinFailures(id: Long, failures: Int)

    @Query("SELECT COUNT(*) FROM employee")
    suspend fun count(): Int
}

@Dao
interface FaceTemplateDao {
    @Query("SELECT * FROM face_template")
    suspend fun getAll(): List<FaceTemplateEntity>

    @Query("SELECT * FROM face_template WHERE employeeId = :employeeId")
    suspend fun getForEmployee(employeeId: Long): List<FaceTemplateEntity>

    @Query("SELECT employeeId, COUNT(*) AS n FROM face_template GROUP BY employeeId")
    fun observeCounts(): Flow<List<TemplateCount>>

    @Insert
    suspend fun insertAll(t: List<FaceTemplateEntity>): List<Long>

    @Query("DELETE FROM face_template WHERE employeeId = :employeeId")
    suspend fun deleteForEmployee(employeeId: Long)

    @Query("SELECT COUNT(*) FROM face_template")
    suspend fun count(): Int
}

data class TemplateCount(val employeeId: Long, val n: Int)

@Dao
interface ShiftDao {
    @Query("SELECT * FROM shift ORDER BY name")
    fun observeAll(): Flow<List<ShiftEntity>>

    @Query("SELECT * FROM shift ORDER BY name")
    suspend fun getAll(): List<ShiftEntity>

    @Query("SELECT * FROM shift WHERE id = :id")
    suspend fun getById(id: Long): ShiftEntity?

    @Upsert
    suspend fun upsert(s: ShiftEntity): Long

    @Query("DELETE FROM shift WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface AttendanceDao {
    @Insert
    suspend fun insert(e: AttendanceEventEntity): Long

    @Update
    suspend fun update(e: AttendanceEventEntity)

    @Query("SELECT * FROM attendance_event WHERE id = :id")
    suspend fun getById(id: Long): AttendanceEventEntity?

    @Query("SELECT * FROM attendance_event WHERE employeeId = :employeeId AND voided = 0 ORDER BY timestampUtc DESC LIMIT 1")
    suspend fun lastForEmployee(employeeId: Long): AttendanceEventEntity?

    @Query("SELECT * FROM attendance_event WHERE employeeId = :employeeId AND localDate = :localDate AND voided = 0 ORDER BY timestampUtc")
    suspend fun forEmployeeOnDate(employeeId: Long, localDate: String): List<AttendanceEventEntity>

    @Query(
        """SELECT * FROM attendance_event
           WHERE localDate >= :fromDate AND localDate <= :toDate
             AND (:employeeId IS NULL OR employeeId = :employeeId)
             AND (:includeVoided = 1 OR voided = 0)
           ORDER BY timestampUtc DESC"""
    )
    fun observeRange(fromDate: String, toDate: String, employeeId: Long?, includeVoided: Boolean): Flow<List<AttendanceEventEntity>>

    @Query(
        """SELECT * FROM attendance_event
           WHERE localDate >= :fromDate AND localDate <= :toDate AND voided = 0
           ORDER BY employeeId, timestampUtc"""
    )
    suspend fun getRange(fromDate: String, toDate: String): List<AttendanceEventEntity>

    @Query("SELECT * FROM attendance_event ORDER BY id")
    suspend fun getAll(): List<AttendanceEventEntity>

    @Query("SELECT COUNT(*) FROM attendance_event WHERE employeeId = :employeeId")
    suspend fun countForEmployee(employeeId: Long): Int

    @Query("DELETE FROM attendance_event WHERE employeeId = :employeeId")
    suspend fun deleteForEmployee(employeeId: Long)

    @Query("DELETE FROM attendance_event WHERE timestampUtc < :cutoffUtc")
    suspend fun deleteOlderThan(cutoffUtc: Long): Int

    @Query("SELECT COUNT(*) FROM attendance_event")
    suspend fun count(): Int
}

@Dao
interface AuditDao {
    @Insert
    suspend fun insert(a: AuditLogEntity): Long

    @Query("SELECT * FROM audit_log ORDER BY timestampUtc DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<AuditLogEntity>>

    @Query("SELECT * FROM audit_log ORDER BY id")
    suspend fun getAll(): List<AuditLogEntity>

    @Query("DELETE FROM audit_log WHERE timestampUtc < :cutoffUtc")
    suspend fun deleteOlderThan(cutoffUtc: Long): Int
}

@Dao
interface HolidayDao {
    @Query("SELECT * FROM holiday ORDER BY date")
    fun observeAll(): Flow<List<HolidayEntity>>

    @Query("SELECT * FROM holiday ORDER BY date")
    suspend fun getAll(): List<HolidayEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(h: HolidayEntity): Long

    @Query("DELETE FROM holiday WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface SettingDao {
    @Query("SELECT * FROM app_setting")
    suspend fun getAll(): List<AppSettingEntity>

    @Query("SELECT * FROM app_setting")
    fun observeAll(): Flow<List<AppSettingEntity>>

    @Query("SELECT value FROM app_setting WHERE `key` = :key")
    suspend fun get(key: String): String?

    @Upsert
    suspend fun put(s: AppSettingEntity)

    @Query("DELETE FROM app_setting WHERE `key` = :key")
    suspend fun delete(key: String)
}

@Dao
interface AttemptDao {
    @Insert
    suspend fun insert(a: RecognitionAttemptEntity): Long

    @Query("SELECT * FROM recognition_attempt ORDER BY timestampUtc DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<RecognitionAttemptEntity>>

    @Query("SELECT * FROM recognition_attempt WHERE timestampUtc >= :fromUtc ORDER BY timestampUtc")
    suspend fun since(fromUtc: Long): List<RecognitionAttemptEntity>

    @Query("DELETE FROM recognition_attempt WHERE timestampUtc < :cutoffUtc")
    suspend fun deleteOlderThan(cutoffUtc: Long): Int

    @Query("DELETE FROM recognition_attempt WHERE bestEmployeeId = :employeeId")
    suspend fun deleteForEmployee(employeeId: Long)
}
