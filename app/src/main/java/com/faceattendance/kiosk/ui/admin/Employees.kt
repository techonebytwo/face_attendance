package com.faceattendance.kiosk.ui.admin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.faceattendance.kiosk.R
import com.faceattendance.kiosk.app.AdminSession
import com.faceattendance.kiosk.app.GalleryManager
import com.faceattendance.kiosk.core.crypto.PinHasher
import com.faceattendance.kiosk.data.db.EmployeeEntity
import com.faceattendance.kiosk.data.db.ShiftEntity
import com.faceattendance.kiosk.data.repo.AttendanceRepository
import com.faceattendance.kiosk.data.repo.EmployeeRepository
import com.faceattendance.kiosk.ui.common.AdminScaffold
import com.faceattendance.kiosk.ui.common.Field
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class EmployeeRow(val e: EmployeeEntity, val templates: Int)

@HiltViewModel
class EmployeesViewModel @Inject constructor(
    private val repo: EmployeeRepository,
    private val attendance: AttendanceRepository,
    private val gallery: GalleryManager,
    private val session: AdminSession,
    savedState: SavedStateHandle,
) : ViewModel() {
    val rows: StateFlow<List<EmployeeRow>> = combine(repo.observeAll(), repo.observeTemplateCounts()) { es, counts ->
        val m = counts.associate { it.employeeId to it.n }
        es.map { EmployeeRow(it, m[it.id] ?: 0) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val shifts: StateFlow<List<ShiftEntity>> = attendance.observeShifts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val id: Long = savedState.get<String>("id")?.toLongOrNull() ?: 0L
    private val _current = MutableStateFlow<EmployeeEntity?>(null)
    val current: StateFlow<EmployeeEntity?> = _current
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    private val _savedId = MutableStateFlow<Long?>(null)
    val savedId: StateFlow<Long?> = _savedId

    init { if (id > 0) viewModelScope.launch { _current.value = repo.get(id) } }

    private fun refresh() = viewModelScope.launch { _current.value = repo.get(id); gallery.reload() }

    fun save(code: String, name: String, dept: String, shiftId: Long?, consent: Boolean) = viewModelScope.launch {
        session.touch()
        try {
            val cur = _current.value
            if (cur == null) {
                _savedId.value = repo.create(code, name, dept, shiftId, consent, ADMIN)
            } else {
                repo.update(cur.copy(employeeCode = code.trim(), name = name.trim(), department = dept.trim(), shiftId = shiftId), ADMIN)
                if (consent && cur.consentAtUtc == null) repo.recordConsent(cur.id, ADMIN)
                refresh()
                _message.value = "saved"
            }
        } catch (e: Exception) {
            _message.value = "Error: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun setActive(active: Boolean) = viewModelScope.launch { repo.setActive(id, active, ADMIN); refresh() }

    fun setPin(pin: String) = viewModelScope.launch {
        if (!PinHasher.isValidEmployeePin(pin)) { _message.value = "PIN must be 4+ digits and not a simple sequence"; return@launch }
        val h = withContext(Dispatchers.Default) { PinHasher().hash(pin) }
        repo.setFallbackPinHash(id, h, ADMIN); refresh(); _message.value = "PIN set"
    }

    fun clearPin() = viewModelScope.launch { repo.setFallbackPinHash(id, null, ADMIN); refresh() }

    fun withdrawConsent(done: String) = viewModelScope.launch {
        repo.withdrawConsent(id, ADMIN); gallery.reload(); refresh(); _message.value = done
    }

    fun erase(reason: String, onDone: () -> Unit) = viewModelScope.launch {
        if (reason.isBlank()) { _message.value = "A reason is required"; return@launch }
        repo.eraseAllData(id, ADMIN, reason); gallery.reload(); onDone()
    }

    companion object { const val ADMIN = "ADMIN" }
}

@Composable
fun EmployeesScreen(onBack: () -> Unit, onOpen: (Long) -> Unit, vm: EmployeesViewModel = hiltViewModel()) {
    val rows by vm.rows.collectAsState()
    AdminScaffold(stringResource(R.string.menu_employees), onBack, actions = {
        TextButton(onClick = { onOpen(0) }, modifier = Modifier.testTag("addEmployee")) { Text(stringResource(R.string.emp_add)) }
    }) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            items(rows, key = { it.e.id }) { r ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(r.e.id) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${r.e.name}  (${r.e.employeeCode})", style = MaterialTheme.typography.titleMedium)
                        Text(listOf(r.e.department, stringResource(R.string.emp_templates, r.templates)).filter { it.isNotBlank() }.joinToString(" · "))
                    }
                    Text(stringResource(if (r.e.active) R.string.emp_active else R.string.emp_inactive),
                        color = if (r.e.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
fun EmployeeEditScreen(onBack: () -> Unit, onEnrol: (Long, String) -> Unit, onCreated: (Long) -> Unit, vm: EmployeesViewModel = hiltViewModel()) {
    val cur by vm.current.collectAsState()
    val shifts by vm.shifts.collectAsState()
    val msg by vm.message.collectAsState()
    val savedId by vm.savedId.collectAsState()
    val templates = vm.rows.collectAsState().value.firstOrNull { it.e.id == cur?.id }?.templates ?: 0
    LaunchedEffect(savedId) { savedId?.let(onCreated) }
    var code by remember(cur) { mutableStateOf(cur?.employeeCode ?: "") }
    var name by remember(cur) { mutableStateOf(cur?.name ?: "") }
    var dept by remember(cur) { mutableStateOf(cur?.department ?: "") }
    var shiftId by remember(cur) { mutableStateOf(cur?.shiftId) }
    var consent by remember(cur) { mutableStateOf(cur?.consentAtUtc != null) }
    var pin by remember { mutableStateOf("") }
    var shiftMenu by remember { mutableStateOf(false) }
    var eraseDialog by remember { mutableStateOf(false) }
    var withdrawDialog by remember { mutableStateOf(false) }
    val withdrawnMsg = stringResource(R.string.emp_withdrawn)

    AdminScaffold(cur?.name ?: stringResource(R.string.emp_add), onBack) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(stringResource(R.string.emp_code), code, { code = it }, tag = "empCode")
            Field(stringResource(R.string.emp_name), name, { name = it }, tag = "empName")
            Field(stringResource(R.string.emp_department), dept, { dept = it })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.emp_shift) + ": ")
                OutlinedButton(onClick = { shiftMenu = true }) { Text(shifts.firstOrNull { it.id == shiftId }?.name ?: stringResource(R.string.emp_no_shift)) }
                DropdownMenu(shiftMenu, { shiftMenu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.emp_no_shift)) }, { shiftId = null; shiftMenu = false })
                    shifts.forEach { s -> DropdownMenuItem({ Text(s.name) }, { shiftId = s.id; shiftMenu = false }) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(consent, { consent = it }, modifier = Modifier.testTag("empConsent"))
                Text(stringResource(R.string.emp_consent))
            }
            Button(onClick = { vm.save(code, name, dept, shiftId, consent) }, enabled = code.isNotBlank() && name.isNotBlank(), modifier = Modifier.testTag("empSave")) {
                Text(stringResource(R.string.save))
            }
            msg?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
            val e = cur ?: return@Column
            HorizontalDivider()
            Text(stringResource(R.string.emp_templates, templates), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onEnrol(e.id, if (templates == 0) "new" else "replace") }, enabled = e.active) {
                    Text(stringResource(if (templates == 0) R.string.emp_enrol else R.string.emp_reenrol))
                }
                if (templates > 0) OutlinedButton(onClick = { onEnrol(e.id, "add") }, enabled = e.active) { Text(stringResource(R.string.emp_add_samples)) }
            }
            if (templates > 0 || e.consentAtUtc != null) OutlinedButton(onClick = { withdrawDialog = true }, modifier = Modifier.testTag("empWithdraw")) {
                Text(stringResource(R.string.emp_withdraw))
            }
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.faceattendance.kiosk.ui.admin.PinField(pin, { pin = it }, stringResource(R.string.emp_set_pin), "empPin")
                Button(onClick = { vm.setPin(pin); pin = "" }, enabled = pin.length >= 4) { Text(stringResource(R.string.save)) }
            }
            if (e.fallbackPinHash != null) OutlinedButton(onClick = vm::clearPin) { Text(stringResource(R.string.emp_clear_pin)) }
            HorizontalDivider()
            OutlinedButton(onClick = { vm.setActive(!e.active) }) { Text(stringResource(if (e.active) R.string.emp_deactivate else R.string.emp_reactivate)) }
            Button(onClick = { eraseDialog = true }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                Text(stringResource(R.string.emp_erase))
            }
        }
    }
    if (withdrawDialog) AlertDialog(
        onDismissRequest = { withdrawDialog = false },
        title = { Text(stringResource(R.string.emp_withdraw)) },
        text = { Text(stringResource(R.string.emp_withdraw_confirm)) },
        confirmButton = { Button(onClick = { vm.withdrawConsent(withdrawnMsg); withdrawDialog = false }) { Text(stringResource(R.string.confirm)) } },
        dismissButton = { TextButton(onClick = { withdrawDialog = false }) { Text(stringResource(R.string.cancel)) } },
    )
    if (eraseDialog) {
        var reason by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { eraseDialog = false },
            title = { Text(stringResource(R.string.emp_erase)) },
            text = { Column { Text(stringResource(R.string.emp_erase_warning)); Field(stringResource(R.string.reason), reason, { reason = it }) } },
            confirmButton = { Button(onClick = { vm.erase(reason) { eraseDialog = false; onBack() } }, enabled = reason.isNotBlank()) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton(onClick = { eraseDialog = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
