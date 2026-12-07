package com.faceattendance.kiosk.ui.admin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.faceattendance.kiosk.R
import com.faceattendance.kiosk.core.time.AppClock
import com.faceattendance.kiosk.data.db.AttendanceEventEntity
import com.faceattendance.kiosk.data.db.EmployeeEntity
import com.faceattendance.kiosk.data.db.EventFlags
import com.faceattendance.kiosk.data.repo.AttendanceRepository
import com.faceattendance.kiosk.data.repo.EmployeeRepository
import com.faceattendance.kiosk.domain.model.PunchType
import com.faceattendance.kiosk.ui.common.AdminScaffold
import com.faceattendance.kiosk.ui.common.Field
import com.faceattendance.kiosk.ui.common.Parse
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.inject.Inject

data class LogFilter(val from: LocalDate, val to: LocalDate, val employeeId: Long?, val showVoided: Boolean)

@HiltViewModel
class AttendanceViewModel @Inject constructor(
    private val repo: AttendanceRepository,
    employeesRepo: EmployeeRepository,
    private val clock: AppClock,
) : ViewModel() {
    private val today = Instant.ofEpochMilli(clock.nowUtcMillis()).atZone(clock.zone()).toLocalDate()
    val filter = MutableStateFlow(LogFilter(today.minusDays(7), today, null, false))
    val events: StateFlow<List<AttendanceEventEntity>> = filter.flatMapLatest { f -> repo.observeRange(f.from, f.to, f.employeeId, f.showVoided) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val employees: StateFlow<List<EmployeeEntity>> = employeesRepo.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val error = MutableStateFlow<String?>(null)
    val zone get() = clock.zone()

    fun addManual(employeeId: Long, type: PunchType, at: String, reason: String) = viewModelScope.launch {
        val ldt = Parse.dateTime(at) ?: run { error.value = "Bad date/time"; return@launch }
        runCatching { repo.addManual(employeeId, type, ldt.atZone(clock.zone()).toInstant(), reason, "ADMIN") }.onFailure { error.value = it.message }.onSuccess { error.value = null }
    }

    fun edit(eventId: Long, type: PunchType, at: String, reason: String) = viewModelScope.launch {
        val ldt = Parse.dateTime(at) ?: run { error.value = "Bad date/time"; return@launch }
        runCatching { repo.edit(eventId, type, ldt.atZone(clock.zone()).toInstant(), reason, "ADMIN") }.onFailure { error.value = it.message }.onSuccess { error.value = null }
    }

    fun void(eventId: Long, reason: String) = viewModelScope.launch {
        runCatching { repo.void(eventId, reason, "ADMIN") }.onFailure { error.value = it.message }
    }
}

private val rowFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

@Composable
fun AttendanceScreen(onBack: () -> Unit, vm: AttendanceViewModel = hiltViewModel()) {
    val f by vm.filter.collectAsState()
    val events by vm.events.collectAsState()
    val emps by vm.employees.collectAsState()
    val err by vm.error.collectAsState()
    val names = emps.associate { it.id to "${it.name} (${it.employeeCode})" }
    var fromText by remember { mutableStateOf(f.from.toString()) }
    var toText by remember { mutableStateOf(f.to.toString()) }
    var empMenu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<AttendanceEventEntity?>(null) }
    var adding by remember { mutableStateOf(false) }
    var voiding by remember { mutableStateOf<AttendanceEventEntity?>(null) }

    AdminScaffold(stringResource(R.string.menu_attendance), onBack, actions = {
        TextButton(onClick = { adding = true }, modifier = Modifier.testTag("addManual")) { Text(stringResource(R.string.att_add_manual)) }
    }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(stringResource(R.string.att_from), fromText, { fromText = it; Parse.date(it)?.let { d -> vm.filter.value = f.copy(from = d) } }, Modifier.width(150.dp))
                Field(stringResource(R.string.att_to), toText, { toText = it; Parse.date(it)?.let { d -> vm.filter.value = f.copy(to = d) } }, Modifier.width(150.dp))
                OutlinedButton(onClick = { empMenu = true }) { Text(f.employeeId?.let { names[it] } ?: stringResource(R.string.att_all)) }
                DropdownMenu(empMenu, { empMenu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.att_all)) }, { vm.filter.value = f.copy(employeeId = null); empMenu = false })
                    emps.forEach { e -> DropdownMenuItem({ Text(names[e.id]!!) }, { vm.filter.value = f.copy(employeeId = e.id); empMenu = false }) }
                }
                FilterChip(f.showVoided, { vm.filter.value = f.copy(showVoided = !f.showVoided) }, { Text(stringResource(R.string.att_show_voided)) })
            }
            err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (events.isEmpty()) Text(stringResource(R.string.att_none), Modifier.padding(16.dp))
            LazyColumn {
                items(events, key = { it.id }) { e ->
                    Row(Modifier.fillMaxWidth().clickable(enabled = !e.voided) { editing = e }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${e.type}  ${Instant.ofEpochMilli(e.timestampUtc).atZone(vm.zone).format(rowFmt)}  ·  ${names[e.employeeId] ?: e.employeeId}",
                                style = MaterialTheme.typography.bodyLarge, color = if (e.voided) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface)
                            val details = buildList {
                                add(e.method)
                                e.matchScore?.let { add("match %.2f".format(it)) }
                                e.livenessScore?.let { add("live %.2f".format(it)) }
                                addAll(EventFlags.describe(e.flags))
                                if (e.voided) add("VOIDED")
                                e.reason?.let { add("“$it”") }
                            }
                            Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        }
                        if (!e.voided) TextButton(onClick = { voiding = e }) { Text(stringResource(R.string.att_void)) }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    if (adding) EventDialog(null, emps, vm.zone, onDismiss = { adding = false }) { emp, type, at, reason -> vm.addManual(emp!!, type, at, reason); adding = false }
    editing?.let { ev -> EventDialog(ev, emps, vm.zone, onDismiss = { editing = null }) { _, type, at, reason -> vm.edit(ev.id, type, at, reason); editing = null } }
    voiding?.let { ev ->
        var reason by remember { mutableStateOf("") }
        AlertDialog({ voiding = null }, title = { Text(stringResource(R.string.att_void)) },
            text = { Field(stringResource(R.string.reason), reason, { reason = it }) },
            confirmButton = { Button(onClick = { vm.void(ev.id, reason); voiding = null }, enabled = reason.isNotBlank()) { Text(stringResource(R.string.confirm)) } },
            dismissButton = { TextButton(onClick = { voiding = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun EventDialog(
    existing: AttendanceEventEntity?, emps: List<EmployeeEntity>, zone: java.time.ZoneId,
    onDismiss: () -> Unit, onSave: (Long?, PunchType, String, String) -> Unit,
) {
    var empId by remember { mutableStateOf(existing?.employeeId ?: emps.firstOrNull()?.id) }
    var type by remember { mutableStateOf(existing?.let { PunchType.valueOf(it.type) } ?: PunchType.IN) }
    var at by remember { mutableStateOf(existing?.let { Instant.ofEpochMilli(it.timestampUtc).atZone(zone).format(rowFmt) } ?: java.time.LocalDateTime.now(zone).format(rowFmt)) }
    var reason by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (existing == null) R.string.att_add_manual else R.string.att_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (existing == null) {
                    OutlinedButton(onClick = { menu = true }) { Text(emps.firstOrNull { it.id == empId }?.name ?: stringResource(R.string.att_employee)) }
                    DropdownMenu(menu, { menu = false }) { emps.filter { it.active }.forEach { e -> DropdownMenuItem({ Text("${e.name} (${e.employeeCode})") }, { empId = e.id; menu = false }) } }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(type == PunchType.IN, { type = PunchType.IN }); Text(stringResource(R.string.att_type_in))
                    Checkbox(type == PunchType.OUT, { type = PunchType.OUT }); Text(stringResource(R.string.att_type_out))
                }
                Field(stringResource(R.string.att_datetime), at, { at = it })
                Field(stringResource(R.string.reason), reason, { reason = it }, tag = "manualReason")
                if (reason.isBlank()) Text(stringResource(R.string.reason_required), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(onClick = { onSave(empId, type, at, reason) }, enabled = reason.isNotBlank() && empId != null && Parse.dateTime(at) != null) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
