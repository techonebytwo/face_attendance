package com.faceattendance.kiosk.domain.reports

import com.faceattendance.kiosk.data.db.AttendanceEventEntity
import com.faceattendance.kiosk.data.db.EmployeeEntity
import com.faceattendance.kiosk.data.db.EventFlags
import com.faceattendance.kiosk.data.db.ShiftEntity
import com.faceattendance.kiosk.domain.attendance.AttendanceRules
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class DayStatus { PRESENT, INCOMPLETE, ABSENT, HOLIDAY, NOT_EMPLOYED }

data class DailyRow(
    val date: LocalDate,
    val employee: EmployeeEntity,
    val firstIn: Instant?,
    val lastOut: Instant?,
    val workedMinutes: Long,
    val lateMinutes: Int,
    val earlyMinutes: Int,
    val status: DayStatus,
    val methods: Set<String>,
    val flags: Int,
)

data class MonthlyRow(
    val employee: EmployeeEntity,
    val presentDays: Int,
    val incompleteDays: Int,
    val absentDays: Int,
    val lateCount: Int,
    val earlyCount: Int,
    val totalMinutes: Long,
)

/** A rendered table, ready for CSV/XLSX export or on-screen display. */
data class ReportTable(val title: String, val headers: List<String>, val rows: List<List<Any?>>)

enum class ReportType { DAILY, MONTHLY, LATE, EARLY, ABSENT, HOURS }

/** Pure report computations over non-voided events. */
class ReportGenerator(
    private val employees: List<EmployeeEntity>,
    private val shifts: Map<Long, ShiftEntity>,
    events: List<AttendanceEventEntity>,
    private val holidays: Set<LocalDate>,
    private val zone: ZoneId,
    private val today: LocalDate,
) {
    private val byEmpDate: Map<Pair<Long, String>, List<AttendanceEventEntity>> =
        events.filter { !it.voided }.sortedBy { it.timestampUtc }.groupBy { it.employeeId to it.localDate }

    fun daily(date: LocalDate): List<DailyRow> = employees.map { rowFor(it, date) }

    fun rowFor(e: EmployeeEntity, date: LocalDate): DailyRow {
        val evs = byEmpDate[e.id to date.toString()].orEmpty()
        val shift = e.shiftId?.let { shifts[it] }
        val created = Instant.ofEpochMilli(e.createdAtUtc).atZone(zone).toLocalDate()
        val deactivated = e.deactivatedAtUtc?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val employed = !date.isBefore(created) && (deactivated == null || date.isBefore(deactivated))
        val working = AttendanceRules.isWorkingDay(date, shift, holidays)
        if (evs.isEmpty()) {
            val status = when {
                !employed -> DayStatus.NOT_EMPLOYED
                !working -> DayStatus.HOLIDAY
                date.isAfter(today) -> DayStatus.NOT_EMPLOYED
                else -> DayStatus.ABSENT
            }
            return DailyRow(date, e, null, null, 0, 0, 0, status, emptySet(), 0)
        }
        var worked = 0L
        var openIn: AttendanceEventEntity? = null
        for (ev in evs) {
            if (ev.type == "IN") { if (openIn == null) openIn = ev }
            else if (openIn != null) { worked += (ev.timestampUtc - openIn.timestampUtc) / 60_000; openIn = null }
        }
        val firstIn = evs.firstOrNull { it.type == "IN" }
        val lastOut = evs.lastOrNull { it.type == "OUT" }
        var late = 0; var early = 0
        if (shift != null && working) {
            if (firstIn != null) {
                val start = AttendanceRules.shiftStart(date, zone, shift).toInstant()
                val lateAfter = start.plusSeconds(shift.graceMinutes * 60L)
                if (Instant.ofEpochMilli(firstIn.timestampUtc).isAfter(lateAfter)) late = ((firstIn.timestampUtc - start.toEpochMilli()) / 60_000).toInt()
            }
            if (lastOut != null && evs.last().type == "OUT") {
                val end = AttendanceRules.shiftEnd(date, zone, shift).toInstant()
                val earlyBefore = end.minusSeconds(shift.earlyExitGraceMinutes * 60L)
                if (Instant.ofEpochMilli(lastOut.timestampUtc).isBefore(earlyBefore)) early = ((end.toEpochMilli() - lastOut.timestampUtc) / 60_000).toInt()
            }
        }
        val status = if (openIn != null || lastOut == null) DayStatus.INCOMPLETE else DayStatus.PRESENT
        return DailyRow(
            date, e, firstIn?.let { Instant.ofEpochMilli(it.timestampUtc) }, lastOut?.let { Instant.ofEpochMilli(it.timestampUtc) },
            worked, late, early, status, evs.map { it.method }.toSet(), evs.fold(0) { a, ev -> a or ev.flags },
        )
    }

    fun range(from: LocalDate, to: LocalDate): List<DailyRow> {
        val out = ArrayList<DailyRow>()
        var d = from
        while (!d.isAfter(to)) { out += daily(d); d = d.plusDays(1) }
        return out
    }

    fun monthly(month: YearMonth): List<MonthlyRow> {
        val rows = range(month.atDay(1), month.atEndOfMonth())
        return rows.groupBy { it.employee.id }.map { (_, rs) ->
            MonthlyRow(
                rs.first().employee,
                presentDays = rs.count { it.status == DayStatus.PRESENT },
                incompleteDays = rs.count { it.status == DayStatus.INCOMPLETE },
                absentDays = rs.count { it.status == DayStatus.ABSENT },
                lateCount = rs.count { it.lateMinutes > 0 },
                earlyCount = rs.count { it.earlyMinutes > 0 },
                totalMinutes = rs.sumOf { it.workedMinutes },
            )
        }.sortedBy { it.employee.name.lowercase() }
    }

    fun table(type: ReportType, from: LocalDate, to: LocalDate): ReportTable {
        val t = DateTimeFormatter.ofPattern("HH:mm")
        fun time(i: Instant?) = i?.atZone(zone)?.format(t) ?: ""
        fun hours(m: Long) = "%d:%02d".format(m / 60, m % 60)
        val dailyHeaders = listOf("Date", "Code", "Name", "Department", "First IN", "Last OUT", "Worked (h:mm)", "Late (min)", "Early exit (min)", "Status", "Methods", "Flags")
        fun dailyRow(r: DailyRow) = listOf(
            r.date.toString(), r.employee.employeeCode, r.employee.name, r.employee.department, time(r.firstIn), time(r.lastOut),
            hours(r.workedMinutes), r.lateMinutes, r.earlyMinutes, r.status.name, r.methods.sorted().joinToString("+"),
            EventFlags.describe(r.flags).joinToString(" "),
        )
        val period = if (from == to) "$from" else "$from to $to"
        return when (type) {
            ReportType.DAILY -> ReportTable("Daily attendance $period", dailyHeaders,
                range(from, to).filter { it.status != DayStatus.NOT_EMPLOYED }.map(::dailyRow))
            ReportType.LATE -> ReportTable("Late arrivals $period", dailyHeaders, range(from, to).filter { it.lateMinutes > 0 }.map(::dailyRow))
            ReportType.EARLY -> ReportTable("Early exits $period", dailyHeaders, range(from, to).filter { it.earlyMinutes > 0 }.map(::dailyRow))
            ReportType.ABSENT -> ReportTable("Absent $period", listOf("Date", "Code", "Name", "Department"),
                range(from, to).filter { it.status == DayStatus.ABSENT }.map { listOf(it.date.toString(), it.employee.employeeCode, it.employee.name, it.employee.department) })
            ReportType.HOURS -> ReportTable("Total hours $period", listOf("Code", "Name", "Department", "Days present", "Total (h:mm)", "Total hours (decimal)"),
                range(from, to).groupBy { it.employee.id }.map { (_, rs) ->
                    val m = rs.sumOf { it.workedMinutes }
                    listOf(rs[0].employee.employeeCode, rs[0].employee.name, rs[0].employee.department,
                        rs.count { it.status == DayStatus.PRESENT || it.status == DayStatus.INCOMPLETE }, hours(m), "%.2f".format(m / 60.0).toDouble())
                })
            ReportType.MONTHLY -> {
                val ym = YearMonth.from(from)
                ReportTable("Monthly summary $ym", listOf("Code", "Name", "Department", "Present", "Incomplete", "Absent", "Late", "Early exit", "Total (h:mm)"),
                    monthly(ym).map { listOf(it.employee.employeeCode, it.employee.name, it.employee.department, it.presentDays, it.incompleteDays, it.absentDays, it.lateCount, it.earlyCount, hours(it.totalMinutes)) })
            }
        }
    }
}
