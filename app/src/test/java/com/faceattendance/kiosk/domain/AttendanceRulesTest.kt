package com.faceattendance.kiosk.domain

import com.faceattendance.kiosk.data.db.AttendanceEventEntity
import com.faceattendance.kiosk.data.db.EventFlags
import com.faceattendance.kiosk.data.db.ShiftEntity
import com.faceattendance.kiosk.domain.attendance.AttendanceRules
import com.faceattendance.kiosk.domain.attendance.ClockCheckpoint
import com.faceattendance.kiosk.domain.attendance.ClockIntegrity
import com.faceattendance.kiosk.domain.attendance.ClockVerdict
import com.faceattendance.kiosk.domain.attendance.PunchDecision
import com.faceattendance.kiosk.domain.model.PunchType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class AttendanceRulesTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = ShiftEntity(id = 1, name = "Day", startMinute = 9 * 60, endMinute = 18 * 60, graceMinutes = 10, earlyExitGraceMinutes = 10, workingDaysMask = 0b0111111)
    private val night = ShiftEntity(id = 2, name = "Night", startMinute = 22 * 60, endMinute = 6 * 60, graceMinutes = 10, earlyExitGraceMinutes = 10, workingDaysMask = 0b1111111)

    private fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant()
    private fun ev(type: String, s: String, date: String) = AttendanceEventEntity(id = 1, employeeId = 1, type = type, timestampUtc = at(s).toEpochMilli(), localDate = date, method = "FACE")
    private fun decide(now: String, shift: ShiftEntity?, last: AttendanceEventEntity?, today: List<AttendanceEventEntity> = listOfNotNull(last), holidays: Set<LocalDate> = emptySet()) =
        AttendanceRules.decide(at(now), zone, shift, last, today, holidays, 30)

    @Test fun firstPunchIsIn_onTime() {
        val d = decide("2026-03-02T09:05", day, null) as PunchDecision.Record   // Monday
        assertEquals(PunchType.IN, d.type)
        assertEquals(LocalDate.parse("2026-03-02"), d.shiftDate)
        assertEquals(0, d.flags and EventFlags.LATE)
    }

    @Test fun lateAfterGrace() {
        val d = decide("2026-03-02T09:11", day, null) as PunchDecision.Record
        assertTrue(d.flags and EventFlags.LATE != 0)
        assertEquals(11, d.lateMinutes)
    }

    @Test fun duplicateWithinMinGap() {
        val last = ev("IN", "2026-03-02T09:00", "2026-03-02")
        assertInstanceOf(PunchDecision.Duplicate::class.java, decide("2026-03-02T09:29", day, last))
        val d = decide("2026-03-02T09:30", day, last) as PunchDecision.Record
        assertEquals(PunchType.OUT, d.type)
    }

    @Test fun earlyExitAndNormalOut() {
        val last = ev("IN", "2026-03-02T09:00", "2026-03-02")
        val early = decide("2026-03-02T17:00", day, last) as PunchDecision.Record
        assertEquals(PunchType.OUT, early.type)
        assertTrue(early.flags and EventFlags.EARLY_EXIT != 0)
        assertEquals(60, early.earlyMinutes)
        val normal = decide("2026-03-02T17:55", day, last) as PunchDecision.Record
        assertEquals(0, normal.flags and EventFlags.EARLY_EXIT)
    }

    @Test fun reEntryAfterOutIsInAndNotLate() {
        val inn = ev("IN", "2026-03-02T09:00", "2026-03-02")
        val out = ev("OUT", "2026-03-02T13:00", "2026-03-02")
        val d = decide("2026-03-02T14:00", day, out, listOf(inn, out)) as PunchDecision.Record
        assertEquals(PunchType.IN, d.type)
        assertEquals(0, d.flags and EventFlags.LATE, "only the first IN of the day can be late")
    }

    @Test fun forgottenOutYesterdayStartsFreshIn() {
        val last = ev("IN", "2026-03-02T09:00", "2026-03-02")
        val d = decide("2026-03-03T09:00", day, last, emptyList()) as PunchDecision.Record
        assertEquals(PunchType.IN, d.type)
        assertEquals(LocalDate.parse("2026-03-03"), d.shiftDate)
    }

    @Nested inner class MidnightCrossing {
        @Test fun inBeforeMidnightOutAfterMidnightSameShiftDate() {
            val inn = decide("2026-03-02T21:58", night, null) as PunchDecision.Record
            assertEquals(LocalDate.parse("2026-03-02"), inn.shiftDate)
            val last = ev("IN", "2026-03-02T21:58", "2026-03-02")
            val out = decide("2026-03-03T06:02", night, last) as PunchDecision.Record
            assertEquals(PunchType.OUT, out.type)
            assertEquals(LocalDate.parse("2026-03-02"), out.shiftDate, "OUT belongs to the shift that started yesterday")
            assertEquals(0, out.flags and EventFlags.EARLY_EXIT)
        }

        @Test fun lateNightIn() {
            val d = decide("2026-03-03T00:30", night, null) as PunchDecision.Record
            assertEquals(LocalDate.parse("2026-03-02"), d.shiftDate)
            assertTrue(d.flags and EventFlags.LATE != 0)
            assertEquals(150, d.lateMinutes)
        }

        @Test fun earlyOutAt3am() {
            val last = ev("IN", "2026-03-02T22:00", "2026-03-02")
            val d = decide("2026-03-03T03:00", night, last) as PunchDecision.Record
            assertTrue(d.flags and EventFlags.EARLY_EXIT != 0)
            assertEquals(180, d.earlyMinutes)
        }

        @Test fun midpointSplit() {
            assertEquals(LocalDate.parse("2026-03-02"), AttendanceRules.shiftDate(at("2026-03-03T13:59"), zone, night))
            assertEquals(LocalDate.parse("2026-03-03"), AttendanceRules.shiftDate(at("2026-03-03T14:00"), zone, night))
        }
    }

    @Test fun holidayAndWeeklyOffAreFlaggedNotLate() {
        val sunday = decide("2026-03-08T11:00", day, null) as PunchDecision.Record
        assertTrue(sunday.flags and EventFlags.HOLIDAY != 0)
        assertEquals(0, sunday.flags and EventFlags.LATE)
        val hol = decide("2026-03-04T11:00", day, null, holidays = setOf(LocalDate.parse("2026-03-04"))) as PunchDecision.Record
        assertTrue(hol.flags and EventFlags.HOLIDAY != 0)
    }

    @Test fun noShiftUsesCalendarDate() {
        val d = decide("2026-03-02T23:59", null, null) as PunchDecision.Record
        assertEquals(LocalDate.parse("2026-03-02"), d.shiftDate)
        assertEquals(0, d.flags)
    }

    @Test fun clockWentBackwardsIsRecordedButFlagged() {
        val last = ev("IN", "2026-03-02T12:00", "2026-03-02")
        val d = decide("2026-03-02T10:00", day, last) as PunchDecision.Record
        assertTrue(d.flags and EventFlags.CLOCK_SUSPECT != 0)
    }

    @Test fun utcStorageLocalDate() {
        // 00:30 IST on 3 March is 19:00 UTC on 2 March; the local date must be 3 March.
        val d = decide("2026-03-03T00:30", null, null) as PunchDecision.Record
        assertEquals(LocalDate.parse("2026-03-03"), d.shiftDate)
    }

    @Nested inner class ClockTamper {
        private val tol = 120_000L
        @Test fun firstRunOk() = assertEquals(ClockVerdict.Ok, ClockIntegrity.check(null, 1, 1, 1, tol))
        @Test fun normalProgressOk() {
            val cp = ClockCheckpoint(1_000_000, 10_000, 3)
            assertEquals(ClockVerdict.Ok, ClockIntegrity.check(cp, 1_000_000 + 3_600_000 + 5_000, 10_000 + 3_600_000, 3, tol))
        }
        @Test fun forwardJumpDetected() {
            val cp = ClockCheckpoint(1_000_000, 10_000, 3)
            val v = ClockIntegrity.check(cp, 1_000_000 + 3_600_000, 10_000 + 60_000, 3, tol)
            assertInstanceOf(ClockVerdict.Jumped::class.java, v)
        }
        @Test fun backwardJumpDetected() {
            val cp = ClockCheckpoint(10_000_000, 10_000, 3)
            assertInstanceOf(ClockVerdict.Jumped::class.java, ClockIntegrity.check(cp, 5_000_000, 70_000, 3, tol))
        }
        @Test fun backwardsAcrossRebootDetected() {
            val cp = ClockCheckpoint(10_000_000, 900_000, 3)
            assertInstanceOf(ClockVerdict.WentBackwardsAcrossBoot::class.java, ClockIntegrity.check(cp, 9_000_000, 5_000, 4, tol))
        }
        @Test fun rebootForwardOk() {
            val cp = ClockCheckpoint(10_000_000, 900_000, 3)
            assertEquals(ClockVerdict.Ok, ClockIntegrity.check(cp, 20_000_000, 5_000, 4, tol))
        }
    }
}
