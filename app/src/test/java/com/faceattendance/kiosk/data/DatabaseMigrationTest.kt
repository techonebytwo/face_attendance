package com.faceattendance.kiosk.data

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.faceattendance.kiosk.data.db.AppDatabase
import com.faceattendance.kiosk.data.db.Migrations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DatabaseMigrationTest {
    private val dbFile = File.createTempFile("mig", ".db").also { it.delete() }

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        dbFile,
        AndroidSQLiteDriver(),
        AppDatabase::class,
    )

    @Test
    fun migrate1To2KeepsDataAndAddsConsentColumn() {
        helper.createDatabase(1).apply {
            execSQL("INSERT INTO employee (id, employeeCode, name, department, shiftId, active, fallbackPinHash, pinFailures, createdAtUtc, updatedAtUtc, deactivatedAtUtc) VALUES (1,'E1','Asha','',NULL,1,NULL,0,1,1,NULL)")
            execSQL("INSERT INTO attendance_event (employeeId, type, timestampUtc, localDate, method, flags, elapsedRealtime, voided, createdBy) VALUES (1,'IN',1000,'2026-01-01','FACE',0,0,0,'KIOSK')")
            close()
        }
        val conn = helper.runMigrationsAndValidate(2, Migrations.ALL.toList())
        conn.prepare("SELECT name, consentAtUtc FROM employee WHERE id = 1").use { st ->
            assertTrue(st.step())
            assertEquals("Asha", st.getText(0))
            assertTrue(st.isNull(1))
        }
        conn.prepare("SELECT COUNT(*) FROM attendance_event").use { st -> st.step(); assertEquals(1L, st.getLong(0)) }
        conn.close()
    }

    @Test
    fun everyVersionHasAMigrationPath() {
        for (v in 1 until AppDatabase.VERSION) {
            assertTrue("missing migration $v -> ${v + 1}", Migrations.ALL.any { it.startVersion == v && it.endVersion == v + 1 })
        }
    }
}
