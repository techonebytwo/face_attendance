package com.faceattendance.kiosk.data.repo

import androidx.room.withTransaction
import com.faceattendance.kiosk.core.time.AppClock
import com.faceattendance.kiosk.data.db.AppDatabase
import com.faceattendance.kiosk.data.db.AttendanceEventEntity
import com.faceattendance.kiosk.data.db.EventFlags
import com.faceattendance.kiosk.data.db.HolidayEntity
import com.faceattendance.kiosk.data.db.RecognitionAttemptEntity
import com.faceattendance.kiosk.data.db.ShiftEntity
import com.faceattendance.kiosk.domain.attendance.AttendanceRules
import com.faceattendance.kiosk.domain.attendance.PunchDecision
import com.faceattendance.kiosk.domain.model.PunchMethod
import com.faceattendance.kiosk.domain.model.PunchType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

sealed interface PunchOutcome {
    data class Recorded(val event: AttendanceEventEntity, val employeeName: String, val lateMinutes: Int, val earlyMinutes: Int) : PunchOutcome
    data class Duplicate(val previous: AttendanceEventEntity, val employeeName: String) : PunchOutcome
    data class Rejected(val reason: String) : PunchOutcome
}

@Singleton
class AttendanceRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: AppClock,
    private val settings: SettingsRepository,
    private val clockMonitor: ClockMonitor,
    private val audit: AuditRepository,
) {
    private val dao = db.attendanceDao()
    private val writeLock = Mutex()

    /** Records a kiosk punch (FACE or PIN). Serialised so two quick punches cannot both become IN. */
    suspend fun punch(
        employeeId: Long, method: PunchMethod, matchScore: Float?, livenessScore: Float?, extraFlags: Int = 0,
    ): PunchOutcome = writeLock.withLock {
        val emp = db.employeeDao().getById(employeeId) ?: return PunchOutcome.Rejected("unknown employee")
        if (!emp.active) return PunchOutcome.Rejected("employee inactive")
        clockMonitor.check()
        val shift = emp.shiftId?.let { db.shiftDao().getById(it) }
        val now = Instant.ofEpochMilli(clock.nowUtcMillis())
        val zone = clock.zone()
        val date = AttendanceRules.shiftDate(now, zone, shift)
        val decision = AttendanceRules.decide(
            now, zone, shift,
            lastEvent = dao.lastForEmployee(employeeId),
            eventsToday = dao.forEmployeeOnDate(employeeId, date.toString()),
            holidays = holidays(),
            minGapMinutes = settings.settings.value.minGapMinutes,
        )
        when (decision) {
            is PunchDecision.Duplicate -> PunchOutcome.Duplicate(decision.previous, emp.name)
            is PunchDecision.Record -> {
                var flags = decision.flags or extraFlags
                if (clockMonitor.suspect.value) flags = flags or EventFlags.CLOCK_SUSPECT
                val e = AttendanceEventEntity(
                    employeeId = employeeId, type = decision.type.name, timestampUtc = now.toEpochMilli(),
                    localDate = decision.shiftDate.toString(), method = method.name, matchScore = matchScore,
                    livenessScore = livenessScore, flags = flags, elapsedRealtime = clock.elapsedRealtimeMillis(),
                )
                val id = dao.insert(e)
                PunchOutcome.Recorded(e.copy(id = id), emp.name, decision.lateMinutes, decision.earlyMinutes)
            }
        }
    }

    /** Admin manual add. A reason is mandatory and the action is audited. */
    suspend fun addManual(employeeId: Long, type: PunchType, at: Instant, reason: String, actor: String): Long {
        require(reason.isNotBlank()) { "A reason is required for manual entries" }
        val emp = db.employeeDao().getById(employeeId) ?: error("unknown employee")
        val shift = emp.shiftId?.let { db.shiftDao().getById(it) }
        val date = AttendanceRules.shiftDate(at, clock.zone(), shift)
        val e = AttendanceEventEntity(
            employeeId = employeeId, type = type.name, timestampUtc = at.toEpochMilli(), localDate = date.toString(),
            method = PunchMethod.MANUAL.name, reason = reason.trim(), flags = EventFlags.MANUAL or lateEarlyFlags(type, at, shift, date),
            elapsedRealtime = clock.elapsedRealtimeMillis(), createdBy = actor,
        )
        val id = dao.insert(e)
        audit.log(actor, "ATTENDANCE_MANUAL_ADD", "attendance_event", id, "employee=$employeeId type=$type at=$at reason=${reason.trim()}")
        return id
    }

    /**
     * Admin edit. The original row is never modified except to be voided; a new row supersedes it.
     */
    suspend fun edit(eventId: Long, type: PunchType, at: Instant, reason: String, actor: String): Long {
        require(reason.isNotBlank()) { "A reason is required for edits" }
        return db.withTransaction {
            val old = dao.getById(eventId) ?: error("event not found")
            require(!old.voided) { "event already voided" }
            dao.update(old.copy(voided = true))
            val emp = db.employeeDao().getById(old.employeeId)
            val shift = emp?.shiftId?.let { db.shiftDao().getById(it) }
            val date = AttendanceRules.shiftDate(at, clock.zone(), shift)
            val keep = old.flags and (EventFlags.CLOCK_SUSPECT or EventFlags.FAKE_MODEL or EventFlags.LIVENESS_CHALLENGED)
            val e = old.copy(
                id = 0, type = type.name, timestampUtc = at.toEpochMilli(), localDate = date.toString(), reason = reason.trim(),
                flags = keep or EventFlags.EDITED or lateEarlyFlags(type, at, shift, date), voided = false,
                supersedesId = old.id, createdBy = actor,
            )
            val id = dao.insert(e)
            audit.log(actor, "ATTENDANCE_EDIT", "attendance_event", id, "replaces=${old.id} type=${old.type}->$type at=${Instant.ofEpochMilli(old.timestampUtc)}->$at reason=${reason.trim()}")
            id
        }
    }

    suspend fun void(eventId: Long, reason: String, actor: String) {
        require(reason.isNotBlank()) { "A reason is required" }
        val old = dao.getById(eventId) ?: return
        dao.update(old.copy(voided = true, reason = reason.trim()))
        audit.log(actor, "ATTENDANCE_VOID", "attendance_event", eventId, "reason=${reason.trim()}")
    }

    private suspend fun lateEarlyFlags(type: PunchType, at: Instant, shift: ShiftEntity?, date: LocalDate): Int {
        if (shift == null) return 0
        val zone = clock.zone()
        if (!AttendanceRules.isWorkingDay(date, shift, holidays())) return EventFlags.HOLIDAY
        return when (type) {
            PunchType.IN -> if (at.isAfter(AttendanceRules.shiftStart(date, zone, shift).plusMinutes(shift.graceMinutes.toLong()).toInstant())) EventFlags.LATE else 0
            PunchType.OUT -> if (at.isBefore(AttendanceRules.shiftEnd(date, zone, shift).minusMinutes(shift.earlyExitGraceMinutes.toLong()).toInstant())) EventFlags.EARLY_EXIT else 0
        }
    }

    suspend fun holidays(): Set<LocalDate> = db.holidayDao().getAll().mapNotNull { runCatching { LocalDate.parse(it.date) }.getOrNull() }.toSet()

    fun observeRange(from: LocalDate, to: LocalDate, employeeId: Long?, includeVoided: Boolean) =
        dao.observeRange(from.toString(), to.toString(), employeeId, includeVoided)

    suspend fun getRange(from: LocalDate, to: LocalDate) = dao.getRange(from.toString(), to.toString())

    suspend fun logAttempt(a: RecognitionAttemptEntity) { db.attemptDao().insert(a) }

    fun observeAttempts(limit: Int = 300) = db.attemptDao().observeRecent(limit)

    // Shifts & holidays
    fun observeShifts() = db.shiftDao().observeAll()
    suspend fun shifts() = db.shiftDao().getAll()
    suspend fun saveShift(s: ShiftEntity, actor: String): Long {
        val id = db.shiftDao().upsert(s)
        val realId = if (s.id != 0L) s.id else id
        audit.log(actor, "SHIFT_SAVE", "shift", realId, "${s.name} ${s.startMinute}-${s.endMinute} grace=${s.graceMinutes}")
        return realId
    }
    suspend fun deleteShift(id: Long, actor: String) { db.shiftDao().deleteById(id); audit.log(actor, "SHIFT_DELETE", "shift", id) }
    fun observeHolidays() = db.holidayDao().observeAll()
    suspend fun addHoliday(date: LocalDate, name: String, actor: String) {
        val id = db.holidayDao().insert(HolidayEntity(date = date.toString(), name = name.trim()))
        audit.log(actor, "HOLIDAY_ADD", "holiday", id, "$date $name")
    }
    suspend fun deleteHoliday(id: Long, actor: String) { db.holidayDao().deleteById(id); audit.log(actor, "HOLIDAY_DELETE", "holiday", id) }
}
