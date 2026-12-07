package com.faceattendance.kiosk.domain

import com.faceattendance.kiosk.data.db.AttendanceEventEntity
import com.faceattendance.kiosk.data.db.EmployeeEntity
import com.faceattendance.kiosk.data.db.ShiftEntity
import com.faceattendance.kiosk.domain.reports.CsvExporter
import com.faceattendance.kiosk.domain.reports.DayStatus
import com.faceattendance.kiosk.domain.reports.ReportGenerator
import com.faceattendance.kiosk.domain.reports.ReportTable
import com.faceattendance.kiosk.domain.reports.ReportType
import com.faceattendance.kiosk.domain.reports.XlsxExporter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.zip.ZipInputStream

class ReportsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val shift = ShiftEntity(1, "Day", 540, 1080, 10, 10, 0b0111111)
    private val created = LocalDateTime.parse("2026-01-01T00:00").atZone(zone).toInstant().toEpochMilli()
    private val asha = EmployeeEntity(1, "E001", "Asha", "Ops", 1, true, null, 0, created, created)
    private val ravi = EmployeeEntity(2, "E002", "Ravi", "Ops", 1, true, null, 0, created, created)
    private var nextId = 1L
    private fun ev(emp: Long, type: String, t: String, voided: Boolean = false) = AttendanceEventEntity(
        nextId++, emp, type, LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli(), t.substring(0, 10), "FACE", voided = voided)

    private val events = listOf(
        ev(1, "IN", "2026-03-02T09:20"), ev(1, "OUT", "2026-03-02T17:00"),          // late 20, early 60, 7h40
        ev(1, "IN", "2026-03-03T08:55"), ev(1, "OUT", "2026-03-03T18:05"),          // on time, 9h10
        ev(1, "IN", "2026-03-04T09:00"),                                            // incomplete
        ev(2, "IN", "2026-03-02T09:00"), ev(2, "OUT", "2026-03-02T13:00"), ev(2, "IN", "2026-03-02T14:00"), ev(2, "OUT", "2026-03-02T18:00"),
        ev(2, "IN", "2026-03-03T09:00", voided = true),                             // voided -> absent
    )
    private val gen = ReportGenerator(listOf(asha, ravi), mapOf(1L to shift), events, setOf(LocalDate.parse("2026-03-05")), zone, LocalDate.parse("2026-03-07"))

    @Test fun dailyRows() {
        val d = gen.daily(LocalDate.parse("2026-03-02")).associateBy { it.employee.id }
        assertEquals(460, d[1]!!.workedMinutes); assertEquals(20, d[1]!!.lateMinutes); assertEquals(60, d[1]!!.earlyMinutes)
        assertEquals(DayStatus.PRESENT, d[1]!!.status)
        assertEquals(480, d[2]!!.workedMinutes, "two sessions summed"); assertEquals(0, d[2]!!.lateMinutes)
        val d3 = gen.daily(LocalDate.parse("2026-03-03")).associateBy { it.employee.id }
        assertEquals(DayStatus.ABSENT, d3[2]!!.status, "voided events do not count")
        assertEquals(DayStatus.INCOMPLETE, gen.daily(LocalDate.parse("2026-03-04"))[0].status)
        assertEquals(DayStatus.HOLIDAY, gen.daily(LocalDate.parse("2026-03-05"))[0].status)
        assertEquals(DayStatus.HOLIDAY, gen.daily(LocalDate.parse("2026-03-08"))[0].status, "Sunday off")
        assertEquals(DayStatus.NOT_EMPLOYED, gen.daily(LocalDate.parse("2026-03-09"))[0].status, "future")
    }

    @Test fun monthlyAndTables() {
        val m = gen.monthly(YearMonth.of(2026, 3)).associateBy { it.employee.id }
        assertEquals(2, m[1]!!.presentDays); assertEquals(1, m[1]!!.incompleteDays); assertEquals(1, m[1]!!.lateCount); assertEquals(1, m[1]!!.earlyCount)
        assertEquals(460L + 550L, m[1]!!.totalMinutes)
        val from = LocalDate.parse("2026-03-02"); val to = LocalDate.parse("2026-03-06")
        assertEquals(1, gen.table(ReportType.LATE, from, to).rows.size)
        assertEquals(1, gen.table(ReportType.EARLY, from, to).rows.size)
        // Absent: Asha 6th; Ravi 3rd,4th,6th (5th is a holiday)
        assertEquals(4, gen.table(ReportType.ABSENT, from, to).rows.size)
        val hours = gen.table(ReportType.HOURS, from, to).rows.associateBy { it[0] }
        assertEquals("16:50", hours["E001"]!![4])
        assertEquals(8.0, hours["E002"]!![5])
        assertTrue(gen.table(ReportType.MONTHLY, from, to).rows.isNotEmpty())
        assertEquals(10, gen.table(ReportType.DAILY, from, to).rows.size)
    }

    @Test fun csvEscapingAndFormulaInjection() {
        assertEquals("\"a,b\"", CsvExporter.cell("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", CsvExporter.cell("say \"hi\""))
        assertEquals("'=HYPERLINK(1)", CsvExporter.cell("=HYPERLINK(1)"))
        assertEquals("'+1", CsvExporter.cell("+1"))
        assertEquals("-5", CsvExporter.cell(-5), "numbers are not prefixed")
        val out = ByteArrayOutputStream()
        CsvExporter.write(ReportTable("t", listOf("A", "B"), listOf(listOf("x", 1), listOf(null, "y"))), out)
        assertEquals("﻿A,B\r\nx,1\r\n,y\r\n", out.toString(Charsets.UTF_8))
    }

    @Test fun xlsxIsValidZipWithSheet() {
        val out = ByteArrayOutputStream()
        XlsxExporter.write(ReportTable("Daily: 1/2", listOf("Name", "Hours"), listOf(listOf("A & <B>", 7.5))), out)
        val entries = mutableMapOf<String, String>()
        ZipInputStream(out.toByteArray().inputStream()).use { z ->
            var e = z.nextEntry
            while (e != null) { entries[e.name] = z.readBytes().decodeToString(); e = z.nextEntry }
        }
        assertTrue(entries.keys.containsAll(listOf("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/worksheets/sheet1.xml", "xl/styles.xml")))
        val sheet = entries["xl/worksheets/sheet1.xml"]!!
        assertTrue(sheet.contains("A &amp; &lt;B&gt;"))
        assertTrue(sheet.contains("<c r=\"B2\"><v>7.5</v></c>"))
        assertTrue(entries["xl/workbook.xml"]!!.contains("name=\"Daily  1 2\""))
        assertEquals("AA", XlsxExporter.col(26)); assertEquals("Z", XlsxExporter.col(25))
    }
}
