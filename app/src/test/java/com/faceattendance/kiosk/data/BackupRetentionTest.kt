package com.faceattendance.kiosk.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.faceattendance.kiosk.Fixtures
import com.faceattendance.kiosk.TestEnv
import com.faceattendance.kiosk.core.time.FakeClock
import com.faceattendance.kiosk.data.db.RecognitionAttemptEntity
import com.faceattendance.kiosk.data.repo.BackupManager
import com.faceattendance.kiosk.data.repo.NewTemplate
import com.faceattendance.kiosk.data.repo.RetentionManager
import com.faceattendance.kiosk.domain.model.PunchMethod
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupRetentionTest {
    private val src = TestEnv()
    private val dst = TestEnv()
    @After fun tearDown() { src.close(); dst.close() }

    private fun manager(env: TestEnv) = BackupManager(env.db, env.cipher, env.clock, env.audit)

    @Test fun backupRoundTripRestoresEverythingOnADeviceWithADifferentKey() = runTest {
        src.settings.load()
        val id = src.employees.create("E1", "Asha", "Ops", null, true, "ADMIN")
        val emb = Fixtures.identity(3)
        src.employees.addTemplates(id, listOf(NewTemplate(emb, "front", 0.9f)), "m1", "ADMIN")
        src.attendance.punch(id, PunchMethod.FACE, 0.9f, 0.9f)
        src.settings.put("admin_pin_hash", "pbkdf2\$1\$AA==\$AA==")
        val bytes = manager(src).create("backup-pass-123".toCharArray(), "test")
        assertFalse("backup must not contain names in clear", String(bytes, Charsets.ISO_8859_1).contains("Asha"))

        // Wrong password: dry run fails and nothing changes
        val (bad, _) = manager(dst).dryRun(bytes, "nope-nope-nope".toCharArray())
        assertFalse(bad.ok)
        val existing = dst.employees.create("X9", "Existing", "", null, true, "ADMIN")
        assertFalse(manager(dst).restore(bytes, "nope-nope-nope".toCharArray(), "ADMIN").ok)
        assertEquals(existing, dst.employees.getAll().single().id)

        val (dry, payload) = manager(dst).dryRun(bytes, "backup-pass-123".toCharArray())
        assertTrue(dry.problems.toString(), dry.ok)
        assertEquals(1, dry.employees); assertEquals(1, dry.templates); assertEquals(1, dry.events)
        assertTrue(payload != null)
        assertEquals("dry run must not touch data", "Existing", dst.employees.getAll().single().name)

        assertTrue(manager(dst).restore(bytes, "backup-pass-123".toCharArray(), "ADMIN").ok)
        assertEquals(listOf("Asha"), dst.employees.getAll().map { it.name })
        val g = dst.employees.loadGallery("m1")
        assertEquals(1f, com.faceattendance.kiosk.core.math.VectorMath.cosine(g.single().templates.single(), emb), 1e-5f)
        assertEquals(1, dst.db.attendanceDao().count())
        assertEquals("pbkdf2\$1\$AA==\$AA==", dst.settings.get("admin_pin_hash"))
        assertTrue(dst.db.auditDao().getAll().any { it.action == "BACKUP_RESTORED" })
        // Different device key: the restored ciphertext differs from the source ciphertext
        assertFalse(src.db.templateDao().getAll()[0].embeddingCipher.contentEquals(dst.db.templateDao().getAll()[0].embeddingCipher))
    }

    @Test fun corruptedBackupRejected() = runTest {
        src.settings.load()
        src.employees.create("E1", "Asha", "", null, true, "ADMIN")
        val bytes = manager(src).create("backup-pass-123".toCharArray(), "test")
        bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 0x55).toByte()
        assertFalse(manager(dst).dryRun(bytes, "backup-pass-123".toCharArray()).first.ok)
        assertFalse(manager(dst).dryRun(ByteArray(10), "backup-pass-123".toCharArray()).first.ok)
    }

    @Test fun pruneKeepsNewest() {
        val names = (1..20).map { BackupManager.fileName(1_700_000_000_000L + it * 86_400_000L) } + "other.txt"
        val del = BackupManager.toPrune(names, 14)
        assertEquals(6, del.size)
        assertTrue(del.all { it < names.sorted().takeLast(15).first { n -> n.startsWith("attendance") } || it in names.take(6) })
        assertFalse("other.txt" in del)
    }

    @Test fun retentionPurgesOldData() = runTest {
        val env = TestEnv(FakeClock(wallMillis = 1_800_000_000_000L))
        env.settings.load()
        val id = env.employees.create("E1", "A", "", null, true, "ADMIN")
        val day = 86_400_000L
        env.attendance.logAttempt(RecognitionAttemptEntity(timestampUtc = env.clock.wallMillis - 31 * day, outcome = "OLD"))
        env.attendance.logAttempt(RecognitionAttemptEntity(timestampUtc = env.clock.wallMillis - 1 * day, outcome = "NEW"))
        env.clock.wallMillis -= 4 * 365 * day
        env.attendance.punch(id, PunchMethod.FACE, 0.9f, 0.9f)
        env.clock.wallMillis += 4 * 365 * day
        env.attendance.punch(id, PunchMethod.FACE, 0.9f, 0.9f)
        val r = RetentionManager(env.db, env.clock, env.settings, env.audit).purge()
        assertEquals(1, r.attempts); assertEquals(1, r.events)
        assertEquals(listOf("NEW"), env.db.attemptDao().since(0).map { it.outcome })
        assertEquals(1, env.db.attendanceDao().count())
        env.close()
    }

}
