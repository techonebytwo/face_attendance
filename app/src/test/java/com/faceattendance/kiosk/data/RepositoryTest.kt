package com.faceattendance.kiosk.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import com.faceattendance.kiosk.Fixtures
import com.faceattendance.kiosk.TestEnv
import com.faceattendance.kiosk.core.time.FakeClock
import com.faceattendance.kiosk.data.db.EventFlags
import com.faceattendance.kiosk.data.db.ShiftEntity
import com.faceattendance.kiosk.data.repo.NewTemplate
import com.faceattendance.kiosk.data.repo.PunchOutcome
import com.faceattendance.kiosk.domain.model.PunchMethod
import com.faceattendance.kiosk.domain.model.PunchType
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class RepositoryTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun ms(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private val env = TestEnv(FakeClock(wallMillis = ms("2026-03-02T08:00"), zoneId = zone))
    @After fun tearDown() = env.close()

    private suspend fun employee(code: String = "E1", shift: Long? = null): Long {
        env.settings.load()
        return env.employees.create(code, "Asha", "Ops", shift, consent = true, actor = "ADMIN")
    }

    @Test fun punchInOutDuplicateAndLate() = runTest {
        val shiftId = env.attendance.saveShift(ShiftEntity(name = "Day", startMinute = 540, endMinute = 1080), "ADMIN")
        val id = employee(shift = shiftId)
        env.clock.wallMillis = ms("2026-03-02T09:20")
        val r1 = env.attendance.punch(id, PunchMethod.FACE, 0.8f, 0.95f) as PunchOutcome.Recorded
        assertEquals("IN", r1.event.type); assertEquals("2026-03-02", r1.event.localDate)
        assertTrue(r1.event.flags and EventFlags.LATE != 0); assertEquals(20, r1.lateMinutes)
        env.clock.advance(10 * 60_000)
        assertTrue(env.attendance.punch(id, PunchMethod.FACE, 0.8f, 0.95f) is PunchOutcome.Duplicate)
        env.clock.wallMillis = ms("2026-03-02T18:05")
        val r2 = env.attendance.punch(id, PunchMethod.PIN, null, null) as PunchOutcome.Recorded
        assertEquals("OUT", r2.event.type); assertEquals("PIN", r2.event.method)
    }

    @Test fun inactiveEmployeeCannotPunch() = runTest {
        val id = employee()
        env.employees.setActive(id, false, "ADMIN")
        assertTrue(env.attendance.punch(id, PunchMethod.FACE, 0.9f, 0.9f) is PunchOutcome.Rejected)
    }

    @Test fun manualEntriesRequireReasonAndEditsKeepHistory() = runTest {
        val id = employee()
        val at = LocalDateTime.parse("2026-03-02T09:00").atZone(zone).toInstant()
        val thrown = runCatching { env.attendance.addManual(id, PunchType.IN, at, "  ", "ADMIN") }.exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException)
        val evId = env.attendance.addManual(id, PunchType.IN, at, "forgot to punch", "ADMIN")
        val newId = env.attendance.edit(evId, PunchType.IN, at.plusSeconds(600), "wrong time", "ADMIN")
        val old = env.db.attendanceDao().getById(evId)!!
        val new = env.db.attendanceDao().getById(newId)!!
        assertTrue(old.voided)
        assertEquals(evId, new.supersedesId)
        assertTrue(new.flags and EventFlags.EDITED != 0)
        assertEquals("wrong time", new.reason)
        val actions = env.db.auditDao().getAll().map { it.action }
        assertTrue(actions.containsAll(listOf("ATTENDANCE_MANUAL_ADD", "ATTENDANCE_EDIT")))
        // edits are visible in the filtered log flow (Turbine)
        env.attendance.observeRange(LocalDate.parse("2026-03-01"), LocalDate.parse("2026-03-03"), id, includeVoided = false).test {
            assertEquals(listOf(newId), awaitItem().map { it.id })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test fun templatesAreEncryptedAndGalleryLoads() = runTest {
        val id = employee()
        val emb = Fixtures.identity(5)
        env.employees.addTemplates(id, listOf(NewTemplate(emb, "front", 0.9f)), "m1", "ADMIN")
        val row = env.db.templateDao().getAll().single()
        val plainBytes = com.faceattendance.kiosk.core.math.VectorMath.toBytes(emb)
        assertFalse("stored blob must not contain the plain embedding", row.embeddingCipher.toList().windowed(16).any { it == plainBytes.take(16) })
        val g = env.employees.loadGallery("m1")
        assertEquals(1, g.size)
        assertEquals(1f, com.faceattendance.kiosk.core.math.VectorMath.cosine(g[0].templates[0], emb), 1e-5f)
        assertTrue("other model versions are ignored", env.employees.loadGallery("m2").isEmpty())
        assertEquals(1, env.employees.staleTemplateCount("m2"))
        env.employees.setActive(id, false, "ADMIN")
        assertTrue("inactive employees are not matched", env.employees.loadGallery("m1").isEmpty())
    }

    @Test fun peopleWithHistoryCannotBeHardDeletedButCanBeErased() = runTest {
        val id = employee()
        env.clock.wallMillis = ms("2026-03-02T09:00")
        env.attendance.punch(id, PunchMethod.FACE, 0.9f, 0.9f)
        assertFalse(env.employees.deleteIfNoHistory(id, "ADMIN"))
        assertNotNull(env.employees.get(id))
        env.employees.addTemplates(id, listOf(NewTemplate(Fixtures.identity(1), "front", 0.9f)), "m1", "ADMIN")
        env.employees.eraseAllData(id, "ADMIN", "left company, erasure request")
        assertNull(env.employees.get(id))
        assertEquals(0, env.db.templateDao().count())
        assertEquals(0, env.db.attendanceDao().count())
        assertTrue(env.db.auditDao().getAll().any { it.action == "PERSON_ERASED" && !it.details.contains("Asha") })
    }

    @Test fun clockTamperFlagsSubsequentEventsUntilAcknowledged() = runTest {
        val id = employee()
        env.clockMonitor.init()
        // wall clock jumps 2 hours forward while monotonic time advances 1 minute
        env.clock.elapsedMillis += 60_000
        env.clock.wallMillis += 2 * 3_600_000
        val r = env.attendance.punch(id, PunchMethod.FACE, 0.9f, 0.9f) as PunchOutcome.Recorded
        assertTrue(r.event.flags and EventFlags.CLOCK_SUSPECT != 0)
        assertTrue(env.clockMonitor.suspect.value)
        assertTrue(env.db.auditDao().getAll().any { it.action == "CLOCK_TAMPER_SUSPECTED" })
        env.clockMonitor.acknowledge("ADMIN")
        env.clock.advance(3_600_000)
        val r2 = env.attendance.punch(id, PunchMethod.FACE, 0.9f, 0.9f) as PunchOutcome.Recorded
        assertEquals(0, r2.event.flags and EventFlags.CLOCK_SUSPECT)
    }

    @Test fun clockBackwardsAcrossRebootDetected() = runTest {
        employee()
        env.clockMonitor.init()
        env.bootCount = 2
        env.clock.elapsedMillis = 5_000
        env.clock.wallMillis -= 24 * 3_600_000
        env.clockMonitor.check()
        assertTrue(env.clockMonitor.suspect.value)
    }

    @Test fun withdrawingConsentDeletesFaceDataButKeepsAttendance() = runTest {
        val id = employee()
        env.employees.recordConsent(id, "ADMIN", onScreen = true)
        env.employees.addTemplates(id, listOf(NewTemplate(Fixtures.identity(2), "front", 0.9f)), "m1", "ADMIN")
        env.clock.wallMillis = ms("2026-03-02T09:00")
        env.attendance.punch(id, PunchMethod.FACE, 0.9f, 0.9f)
        env.employees.withdrawConsent(id, "ADMIN")
        assertEquals(0, env.db.templateDao().count())
        assertNull(env.employees.get(id)!!.consentAtUtc)
        assertEquals(1, env.db.attendanceDao().count())
        assertTrue(env.employees.loadGallery("m1").isEmpty())
        val actions = env.db.auditDao().getAll().map { it.action }
        assertTrue(actions.containsAll(listOf("CONSENT_GIVEN_ON_SCREEN", "CONSENT_WITHDRAWN")))
    }

    @Test fun privacyPolicyUrlMustBeHttps() = runTest {
        val base = com.faceattendance.kiosk.domain.model.KioskSettings()
        assertEquals("https://example.org/privacy", env.settings.save(base.copy(privacyPolicyUrl = " https://example.org/privacy ")).privacyPolicyUrl)
        assertEquals("", env.settings.save(base.copy(privacyPolicyUrl = "http://example.org/privacy")).privacyPolicyUrl)
        assertEquals("", env.settings.save(base.copy(privacyPolicyUrl = "javascript:alert(1)")).privacyPolicyUrl)
        assertEquals("Acme", env.settings.save(base.copy(organizationName = "  Acme  ")).organizationName)
    }

    @Test fun settingsFloorsAreEnforcedOnSave() = runTest {
        val saved = env.settings.save(com.faceattendance.kiosk.domain.model.KioskSettings(matchThreshold = 0.05f, confirmRequired = 9, confirmWindow = 5))
        assertEquals(0.40f, saved.matchThreshold)
        assertEquals(5, saved.confirmRequired)
        assertEquals(0.40f, env.settings.load().matchThreshold)
    }
}
