package com.faceattendance.kiosk.ui.admin

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.faceattendance.kiosk.R
import com.faceattendance.kiosk.core.time.AppClock
import com.faceattendance.kiosk.data.repo.AttendanceRepository
import com.faceattendance.kiosk.data.repo.AuditRepository
import com.faceattendance.kiosk.data.repo.EmployeeRepository
import com.faceattendance.kiosk.domain.reports.CsvExporter
import com.faceattendance.kiosk.domain.reports.ReportGenerator
import com.faceattendance.kiosk.domain.reports.ReportTable
import com.faceattendance.kiosk.domain.reports.ReportType
import com.faceattendance.kiosk.domain.reports.XlsxExporter
import com.faceattendance.kiosk.ui.common.AdminScaffold
import com.faceattendance.kiosk.ui.common.Field
import com.faceattendance.kiosk.ui.common.Parse
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

@HiltViewModel
class ReportsViewModel @Inject constructor(
    private val attendance: AttendanceRepository,
    private val employees: EmployeeRepository,
    private val audit: AuditRepository,
    private val clock: AppClock,
) : ViewModel() {
    val today: LocalDate = Instant.ofEpochMilli(clock.nowUtcMillis()).atZone(clock.zone()).toLocalDate()
    private val _table = MutableStateFlow<ReportTable?>(null)
    val table: StateFlow<ReportTable?> = _table
    val message = MutableStateFlow<String?>(null)

    suspend fun build(type: ReportType, from: LocalDate, to: LocalDate): ReportTable {
        val (f, t) = if (type == ReportType.MONTHLY) YearMonth.from(from).let { it.atDay(1) to it.atEndOfMonth() } else from to to
        val gen = ReportGenerator(employees.getAll(), attendance.shifts().associateBy { it.id }, attendance.getRange(f.minusDays(1), t.plusDays(1)),
            attendance.holidays(), clock.zone(), today)
        return withContext(Dispatchers.Default) { gen.table(type, f, t) }
    }

    fun preview(type: ReportType, from: LocalDate, to: LocalDate) = viewModelScope.launch { _table.value = build(type, from, to) }

    fun export(context: Context, uri: Uri, xlsx: Boolean) = viewModelScope.launch {
        val t = _table.value ?: return@launch
        try {
            withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri, "w")!!.use { if (xlsx) XlsxExporter.write(t, it) else CsvExporter.write(t, it) }
            }
            audit.log("ADMIN", "REPORT_EXPORTED", "report", details = "${t.title} rows=${t.rows.size} format=${if (xlsx) "xlsx" else "csv"}")
            message.value = "ok"
        } catch (e: Exception) {
            message.value = "Export failed: ${e.javaClass.simpleName}"
        }
    }
}

@Composable
fun ReportsScreen(onBack: () -> Unit, vm: ReportsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val table by vm.table.collectAsState()
    val msg by vm.message.collectAsState()
    var type by remember { mutableStateOf(ReportType.DAILY) }
    var from by remember { mutableStateOf(vm.today.toString()) }
    var to by remember { mutableStateOf(vm.today.toString()) }
    val base = table?.title?.replace(Regex("[^A-Za-z0-9-]+"), "_") ?: "report"
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let { u -> vm.export(context, u, false) } }
    val xlsx = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) { it?.let { u -> vm.export(context, u, true) } }

    AdminScaffold(stringResource(R.string.menu_reports), onBack) { pad ->
        Column(Modifier.padding(pad).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(ReportType.DAILY to R.string.rep_daily, ReportType.MONTHLY to R.string.rep_monthly, ReportType.LATE to R.string.rep_late,
                    ReportType.EARLY to R.string.rep_early, ReportType.ABSENT to R.string.rep_absent, ReportType.HOURS to R.string.rep_hours).forEach { (t, label) ->
                    FilterChip(type == t, { type = t }, { Text(stringResource(label)) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(stringResource(R.string.att_from), from, { from = it }, Modifier.width(160.dp))
                if (type != ReportType.MONTHLY) Field(stringResource(R.string.att_to), to, { to = it }, Modifier.width(160.dp))
                Button(onClick = {
                    val f = Parse.date(from); val t = Parse.date(to) ?: f
                    if (f != null && t != null && !t.isBefore(f) && t.toEpochDay() - f.toEpochDay() <= 366) vm.preview(type, f, t)
                    else vm.message.value = "Invalid date range (max 1 year)"
                }) { Text("OK") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { csv.launch("$base.csv") }, enabled = table != null) { Text(stringResource(R.string.rep_export_csv)) }
                OutlinedButton(onClick = { xlsx.launch("$base.xlsx") }, enabled = table != null) { Text(stringResource(R.string.rep_export_xlsx)) }
            }
            msg?.let { Text(if (it == "ok") stringResource(R.string.rep_exported) else it) }
            table?.let { t ->
                Text("${t.title} — ${t.rows.size} rows", style = MaterialTheme.typography.titleMedium)
                val scroll = rememberScrollState()
                LazyColumn(Modifier.horizontalScroll(scroll)) {
                    item { Text(t.headers.joinToString(" | "), fontWeight = FontWeight.Bold) }
                    items(t.rows.take(500)) { r -> Text(r.joinToString(" | ") { it?.toString() ?: "" }) }
                }
            }
        }
    }
}
