package com.faceattendance.kiosk.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.faceattendance.kiosk.TestEnv
import com.faceattendance.kiosk.core.crypto.PinHasher
import com.faceattendance.kiosk.data.repo.AuditRepository
import com.faceattendance.kiosk.data.repo.PunchOutcome
import com.faceattendance.kiosk.work.WorkScheduler
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(AndroidJUnit4::class)
class AdminAndPinTest {
    private val env = TestEnv()
    @After fun tearDown() = env.close()

    @Test fun adminPinRulesLockoutAndTimeout() = runTest {
        val s = AdminSession(env.settings, env.clock, env.audit)
        assertFalse("too short", s.setInitialPin("12345"))
        assertFalse("trivial", s.setInitialPin("111111"))
        assertTrue(s.setInitialPin("482915"))
        assertFalse("cannot overwrite an existing PIN", s.setInitialPin("739120"))
        s.logout()
        repeat(4) { assertEquals(AdminLoginResult.Wrong, s.login("000000")) }
        assertTrue(s.login("000001") is AdminLoginResult.Locked)
        assertTrue("correct PIN refused while locked", s.login("482915") is AdminLoginResult.Locked)
        // Moving the wall clock does not help; only monotonic time does
        env.clock.wallMillis += 3_600_000
        assertTrue(s.login("482915") is AdminLoginResult.Locked)
        env.clock.elapsedMillis += 31_000
        assertEquals(AdminLoginResult.Success, s.login("482915"))
        assertTrue(s.checkTimeout())
        env.clock.elapsedMillis += s.idleTimeoutMs + 1
        assertFalse(s.checkTimeout())
    }

    @Test fun lockoutSurvivesProcessRestart() = runTest {
        AdminSession(env.settings, env.clock, env.audit).apply { setInitialPin("482915"); logout(); repeat(6) { login("000000") } }
        val fresh = AdminSession(env.settings, env.clock, env.audit)
        assertTrue(fresh.login("482915") is AdminLoginResult.Locked)
    }

    @Test fun failedLoginsAreAudited() = runTest {
        val audit = mockk<AuditRepository>(relaxed = true)
        val s = AdminSession(env.settings, env.clock, audit)
        s.setInitialPin("482915"); s.logout()
        s.login("999999")
        coVerify { audit.log("ADMIN", "ADMIN_LOGIN_FAILED", "admin", null, "failures=1") }
    }

    @Test fun employeePinFallbackPunchesAndLocksOut() = runTest {
        env.settings.load()
        val id = env.employees.create("E7", "Ravi", "", null, true, "ADMIN")
        env.employees.setFallbackPinHash(id, PinHasher().hash("4321"), "ADMIN")
        val uc = PinPunchUseCase(env.employees, env.attendance, env.settings, env.clock)
        val ok = uc.punch(" E7 ", "4321") as PinPunchResult.Done
        assertTrue(ok.outcome is PunchOutcome.Recorded)
        repeat(4) { assertEquals(PinPunchResult.Wrong, uc.punch("E7", "0000")) }
        assertEquals(PinPunchResult.Wrong, uc.punch("E7", "0001"))
        assertTrue(uc.punch("E7", "4321") is PinPunchResult.Locked)
        // unknown codes look like wrong PINs
        assertEquals(PinPunchResult.Wrong, uc.punch("NOPE", "1234"))
        env.settings.save(env.settings.settings.value.copy(pinFallbackEnabled = false))
        assertEquals(PinPunchResult.Disabled, uc.punch("E7", "4321"))
    }

    @Test fun dailyJobsAreScheduledForTheNextOccurrence() {
        val z = ZoneId.of("Asia/Kolkata")
        assertEquals(Duration.ofHours(1), WorkScheduler.initialDelayUntil(ZonedDateTime.of(2026, 3, 2, 1, 0, 0, 0, z), 2))
        assertEquals(Duration.ofHours(23), WorkScheduler.initialDelayUntil(ZonedDateTime.of(2026, 3, 2, 3, 0, 0, 0, z), 2))
        assertEquals(Duration.ofHours(24), WorkScheduler.initialDelayUntil(ZonedDateTime.of(2026, 3, 2, 2, 0, 0, 0, z), 2))
    }
}
