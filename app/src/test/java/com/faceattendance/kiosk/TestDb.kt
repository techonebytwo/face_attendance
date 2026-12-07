package com.faceattendance.kiosk

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.faceattendance.kiosk.core.crypto.SoftwareBlobCipher
import com.faceattendance.kiosk.core.time.FakeClock
import com.faceattendance.kiosk.data.db.AppDatabase
import com.faceattendance.kiosk.data.repo.AttendanceRepository
import com.faceattendance.kiosk.data.repo.AuditRepository
import com.faceattendance.kiosk.data.repo.BootCountSource
import com.faceattendance.kiosk.data.repo.ClockMonitor
import com.faceattendance.kiosk.data.repo.EmployeeRepository
import com.faceattendance.kiosk.data.repo.SettingsRepository

/**
 * In-memory Room database + real repositories for Robolectric tests. Uses the framework SQLite
 * (SQLCipher's native library is Android-only); encryption-at-rest is covered by device tests.
 */
class TestEnv(val clock: FakeClock = FakeClock()) {
    val db: AppDatabase = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
        .allowMainThreadQueries().build()
    var bootCount = 1
    val cipher = SoftwareBlobCipher()
    val settings = SettingsRepository(db.settingDao())
    val audit = AuditRepository(db.auditDao(), clock)
    val clockMonitor = ClockMonitor(settings, clock, BootCountSource { bootCount }, audit)
    val employees = EmployeeRepository(db, cipher, clock, audit)
    val attendance = AttendanceRepository(db, clock, settings, clockMonitor, audit)
    fun close() = db.close()
}
