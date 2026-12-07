package com.faceattendance.kiosk.ui.admin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.faceattendance.kiosk.R
import com.faceattendance.kiosk.data.db.HolidayEntity
import com.faceattendance.kiosk.data.db.ShiftEntity
import com.faceattendance.kiosk.data.repo.AttendanceRepository
import com.faceattendance.kiosk.ui.common.AdminScaffold
import com.faceattendance.kiosk.ui.common.Field
import com.faceattendance.kiosk.ui.common.Parse
import com.faceattendance.kiosk.ui.common.Section
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ShiftsViewModel @Inject constructor(private val repo: AttendanceRepository) : ViewModel() {
    val shifts: StateFlow<List<ShiftEntity>> = repo.observeShifts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val holidays: StateFlow<List<HolidayEntity>> = repo.observeHolidays().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    fun save(s: ShiftEntity) = viewModelScope.launch { repo.saveShift(s, "ADMIN") }
    fun delete(id: Long) = viewModelScope.launch { repo.deleteShift(id, "ADMIN") }
    fun addHoliday(date: String, name: String) = viewModelScope.launch { Parse.date(date)?.let { repo.addHoliday(it, name, "ADMIN") } }
    fun deleteHoliday(id: Long) = viewModelScope.launch { repo.deleteHoliday(id, "ADMIN") }
}

fun maskToString(mask: Int) = (0 until 7).joinToString("") { if ((mask shr it) and 1 == 1) "1" else "0" }
fun stringToMask(s: String): Int? = if (s.length == 7 && s.all { it == '0' || it == '1' }) s.foldIndexed(0) { i, acc, c -> if (c == '1') acc or (1 shl i) else acc } else null

@Composable
fun ShiftsScreen(onBack: () -> Unit, vm: ShiftsViewModel = hiltViewModel()) {
    val shifts by vm.shifts.collectAsState()
    val holidays by vm.holidays.collectAsState()
    var editing by remember { mutableStateOf<ShiftEntity?>(null) }
    var hDate by remember { mutableStateOf("") }
    var hName by remember { mutableStateOf("") }
    AdminScaffold(stringResource(R.string.menu_shifts), onBack, actions = {
        TextButton(onClick = { editing = ShiftEntity(name = "", startMinute = 540, endMinute = 1080) }) { Text(stringResource(R.string.shift_add)) }
    }) { pad ->
        LazyColumn(Modifier.padding(pad).padding(12.dp)) {
            item { Section(stringResource(R.string.menu_shifts)) {} }
            items(shifts, key = { it.id }) { s ->
                Row(Modifier.fillMaxWidth().clickable { editing = s }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${s.name}: ${Parse.hhmm(s.startMinute)}–${Parse.hhmm(s.endMinute)}  grace ${s.graceMinutes}/${s.earlyExitGraceMinutes}  days ${maskToString(s.workingDaysMask)}", Modifier.weight(1f))
                    TextButton(onClick = { vm.delete(s.id) }) { Text(stringResource(R.string.delete)) }
                }
                HorizontalDivider()
            }
            item {
                Section(stringResource(R.string.holiday_add)) {
                    Field(stringResource(R.string.holiday_date), hDate, { hDate = it })
                    Field(stringResource(R.string.holiday_name), hName, { hName = it })
                    Button(onClick = { vm.addHoliday(hDate, hName); hDate = ""; hName = "" }, enabled = Parse.date(hDate) != null && hName.isNotBlank()) { Text(stringResource(R.string.save)) }
                }
            }
            items(holidays, key = { "h${it.id}" }) { h ->
                Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${h.date}  ${h.name}", Modifier.weight(1f))
                    TextButton(onClick = { vm.deleteHoliday(h.id) }) { Text(stringResource(R.string.delete)) }
                }
            }
        }
    }
    editing?.let { s ->
        var name by remember(s) { mutableStateOf(s.name) }
        var start by remember(s) { mutableStateOf(Parse.hhmm(s.startMinute)) }
        var end by remember(s) { mutableStateOf(Parse.hhmm(s.endMinute)) }
        var grace by remember(s) { mutableStateOf(s.graceMinutes.toString()) }
        var early by remember(s) { mutableStateOf(s.earlyExitGraceMinutes.toString()) }
        var days by remember(s) { mutableStateOf(maskToString(s.workingDaysMask)) }
        val valid = name.isNotBlank() && Parse.minutes(start) != null && Parse.minutes(end) != null && grace.toIntOrNull() != null && early.toIntOrNull() != null && stringToMask(days) != null
        AlertDialog({ editing = null }, title = { Text(stringResource(R.string.shift_add)) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Field(stringResource(R.string.shift_name), name, { name = it })
                Field(stringResource(R.string.shift_start), start, { start = it })
                Field(stringResource(R.string.shift_end), end, { end = it })
                Field(stringResource(R.string.shift_grace), grace, { grace = it }, number = true)
                Field(stringResource(R.string.shift_early_grace), early, { early = it }, number = true)
                Field(stringResource(R.string.shift_days), days, { days = it })
                if (Parse.minutes(end) != null && Parse.minutes(start) != null && Parse.minutes(end)!! <= Parse.minutes(start)!!)
                    Text("Crosses midnight", color = MaterialTheme.colorScheme.secondary)
            }
        }, confirmButton = {
            Button(onClick = {
                vm.save(s.copy(name = name.trim(), startMinute = Parse.minutes(start)!!, endMinute = Parse.minutes(end)!!,
                    graceMinutes = grace.toInt().coerceIn(0, 240), earlyExitGraceMinutes = early.toInt().coerceIn(0, 240), workingDaysMask = stringToMask(days)!!))
                editing = null
            }, enabled = valid) { Text(stringResource(R.string.save)) }
        }, dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) } })
    }
}
