package com.faceattendance.kiosk.domain.attendance

import com.faceattendance.kiosk.data.db.AttendanceEventEntity
import com.faceattendance.kiosk.data.db.EventFlags
import com.faceattendance.kiosk.data.db.ShiftEntity
import com.faceattendance.kiosk.domain.model.PunchType
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

sealed interface PunchDecision {
    data class Record(
        val type: PunchType,
        val shiftDate: LocalDate,
        val flags: Int,
        val lateMinutes: Int,
        val earlyMinutes: Int,
    ) : PunchDecision

    /** A punch already exists within the minimum gap; nothing is written. */
    data class Duplicate(val previous: AttendanceEventEntity) : PunchDecision
}

/**
 * Pure IN/OUT rules.
 *  - All times are stored as UTC instants; the *shift date* (local) is derived with the device zone.
 *  - A punch less than [minGapMinutes] after the previous one is a duplicate and ignored.
 *  - If the previous non-voided punch for the same shift date is IN, this punch is OUT; otherwise IN.
 *  - Midnight-crossing shifts (end <= start): punches in the off-duty half before the midpoint of the
 *    off-duty gap belong to the previous day's shift.
 */
object AttendanceRules {

    fun shiftDate(now: Instant, zone: ZoneId, shift: ShiftEntity?): LocalDate {
        val local = now.atZone(zone)
        if (shift == null || !crossesMidnight(shift)) return local.toLocalDate()
        val minute = local.hour * 60 + local.minute
        // off-duty gap runs from end -> start (same calendar day); its midpoint splits the day.
        val midpoint = (shift.endMinute + shift.startMinute) / 2
        return if (minute < midpoint) local.toLocalDate().minusDays(1) else local.toLocalDate()
    }

    fun crossesMidnight(s: ShiftEntity) = s.endMinute <= s.startMinute

    fun shiftStart(date: LocalDate, zone: ZoneId, s: ShiftEntity): ZonedDateTime =
        date.atStartOfDay(zone).plusMinutes(s.startMinute.toLong())

    fun shiftEnd(date: LocalDate, zone: ZoneId, s: ShiftEntity): ZonedDateTime {
        val endDay = if (crossesMidnight(s)) date.plusDays(1) else date
        return endDay.atStartOfDay(zone).plusMinutes(s.endMinute.toLong())
    }

    fun isWorkingDay(date: LocalDate, s: ShiftEntity?, holidays: Set<LocalDate>): Boolean {
        if (date in holidays) return false
        if (s == null) return date.dayOfWeek != DayOfWeek.SUNDAY
        return (s.workingDaysMask shr (date.dayOfWeek.value - 1)) and 1 == 1
    }

    fun decide(
        now: Instant,
        zone: ZoneId,
        shift: ShiftEntity?,
        lastEvent: AttendanceEventEntity?,
        eventsToday: List<AttendanceEventEntity>,
        holidays: Set<LocalDate>,
        minGapMinutes: Int,
    ): PunchDecision {
        var clockFlag = 0
        if (lastEvent != null) {
            val gap = Duration.between(Instant.ofEpochMilli(lastEvent.timestampUtc), now)
            // A negative gap means the wall clock is now earlier than a stored punch: record, but flag it.
            if (gap.isNegative) clockFlag = EventFlags.CLOCK_SUSPECT
            else if (gap.toMinutes() < minGapMinutes) return PunchDecision.Duplicate(lastEvent)
        }
        val date = shiftDate(now, zone, shift)
        val dateStr = date.toString()
        val todays = eventsToday.filter { it.localDate == dateStr && !it.voided }.sortedBy { it.timestampUtc }
        val type = if (todays.lastOrNull()?.type == PunchType.IN.name) PunchType.OUT else PunchType.IN
        var flags = clockFlag
        var late = 0
        var early = 0
        val working = isWorkingDay(date, shift, holidays)
        if (!working) flags = flags or EventFlags.HOLIDAY
        if (shift != null && working) {
            if (type == PunchType.IN && todays.none { it.type == PunchType.IN.name }) {
                val lateAfter = shiftStart(date, zone, shift).plusMinutes(shift.graceMinutes.toLong())
                if (now.isAfter(lateAfter.toInstant())) {
                    flags = flags or EventFlags.LATE
                    late = Duration.between(shiftStart(date, zone, shift).toInstant(), now).toMinutes().toInt()
                }
            }
            if (type == PunchType.OUT) {
                val earlyBefore = shiftEnd(date, zone, shift).minusMinutes(shift.earlyExitGraceMinutes.toLong())
                if (now.isBefore(earlyBefore.toInstant())) {
                    flags = flags or EventFlags.EARLY_EXIT
                    early = Duration.between(now, shiftEnd(date, zone, shift).toInstant()).toMinutes().toInt()
                }
            }
        }
        return PunchDecision.Record(type, date, flags, late, early)
    }
}
