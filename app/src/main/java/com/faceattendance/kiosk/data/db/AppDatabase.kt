package com.faceattendance.kiosk.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.execSQL

@Database(
    entities = [
        EmployeeEntity::class, FaceTemplateEntity::class, ShiftEntity::class, AttendanceEventEntity::class,
        AuditLogEntity::class, HolidayEntity::class, AppSettingEntity::class, RecognitionAttemptEntity::class,
    ],
    version = AppDatabase.VERSION,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun employeeDao(): EmployeeDao
    abstract fun templateDao(): FaceTemplateDao
    abstract fun shiftDao(): ShiftDao
    abstract fun attendanceDao(): AttendanceDao
    abstract fun auditDao(): AuditDao
    abstract fun holidayDao(): HolidayDao
    abstract fun settingDao(): SettingDao
    abstract fun attemptDao(): AttemptDao

    companion object {
        const val VERSION = 2
        const val NAME = "attendance.db"
    }
}

/**
 * All schema migrations. Destructive migration is never enabled: attendance data must survive upgrades.
 * Add a Migration here and a test in DatabaseMigrationTest for every version bump.
 */
object Migrations {
    /** v2: record when written consent for face processing was captured (DPDP-style consent tracking). */
    val MIGRATION_1_2 = object : Migration(1, 2) {
        val SQL = "ALTER TABLE employee ADD COLUMN consentAtUtc INTEGER DEFAULT NULL"
        override fun migrate(db: SupportSQLiteDatabase) = db.execSQL(SQL)
        override fun migrate(connection: SQLiteConnection) = connection.execSQL(SQL)
    }

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2)
}
