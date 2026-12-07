package com.faceattendance.kiosk.ui.admin

import androidx.activity.compose.LocalActivity
import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.faceattendance.kiosk.BuildConfig
import com.faceattendance.kiosk.R
import com.faceattendance.kiosk.app.DeviceHealthMonitor
import com.faceattendance.kiosk.app.GalleryManager
import com.faceattendance.kiosk.data.db.AppDatabase
import com.faceattendance.kiosk.data.db.AuditLogEntity
import com.faceattendance.kiosk.data.db.RecognitionAttemptEntity
import com.faceattendance.kiosk.data.repo.AttendanceRepository
import com.faceattendance.kiosk.data.repo.AuditRepository
import com.faceattendance.kiosk.data.repo.ClockMonitor
import com.faceattendance.kiosk.data.repo.RetentionManager
import com.faceattendance.kiosk.data.repo.SettingsRepository
import com.faceattendance.kiosk.kiosk.KioskMode
import com.faceattendance.kiosk.ml.ModelProvider
import com.faceattendance.kiosk.ui.common.AdminScaffold
import com.faceattendance.kiosk.ui.common.KeyValue
import com.faceattendance.kiosk.ui.common.Section
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject

@HiltViewModel
class DiagnosticsViewModel @Inject constructor(
    val models: ModelProvider,
    val gallery: GalleryManager,
    val health: DeviceHealthMonitor,
    val clockMonitor: ClockMonitor,
    private val settings: SettingsRepository,
    private val retention: RetentionManager,
    private val db: AppDatabase,
    audit: AuditRepository,
    attendance: AttendanceRepository,
) : ViewModel() {
    val counts = MutableStateFlow<Map<String, String>>(emptyMap())
    val auditLog: StateFlow<List<AuditLogEntity>> = audit.observeRecent(500).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val attempts: StateFlow<List<RecognitionAttemptEntity>> = attendance.observeAttempts(500).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init { refresh() }

    fun refresh() = viewModelScope.launch {
        health.refresh()
        fun ts(k: String?) = k?.toLongOrNull()?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toString() } ?: "-"
        counts.value = linkedMapOf(
            "App version" to "${BuildConfig.VERSION_NAME} (${if (BuildConfig.DEBUG) "debug" else "release"})",
            "Employees" to db.employeeDao().count().toString(),
            "Face samples" to db.templateDao().count().toString(),
            "Attendance events" to db.attendanceDao().count().toString(),
            "DB schema version" to AppDatabase.VERSION.toString(),
            "Last backup" to ts(settings.get(SettingsRepository.KEY_LAST_BACKUP)),
            "Last backup error" to (settings.get(SettingsRepository.KEY_LAST_BACKUP_ERROR) ?: "-"),
            "Last retention purge" to ts(settings.get(SettingsRepository.KEY_LAST_PURGE)),
            "Clock suspect since" to ts(settings.get(SettingsRepository.KEY_CLOCK_SUSPECT)),
        )
    }

    fun acknowledgeClock() = viewModelScope.launch { clockMonitor.acknowledge("ADMIN"); refresh() }
    fun purgeNow() = viewModelScope.launch { retention.purge(); refresh() }
    fun reloadGallery() = viewModelScope.launch { gallery.reload(); refresh() }
}

@Composable
fun DiagnosticsScreen(onBack: () -> Unit, vm: DiagnosticsViewModel = hiltViewModel()) {
    val activity = LocalActivity.current
    val status by vm.models.status.collectAsState()
    val g by vm.gallery.info.collectAsState()
    val h by vm.health.health.collectAsState()
    val suspect by vm.clockMonitor.suspect.collectAsState()
    val counts by vm.counts.collectAsState()
    AdminScaffold(stringResource(R.string.menu_diagnostics), onBack) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (h.rootSuspected || h.debuggerAttached) Text(stringResource(R.string.warn_root), color = MaterialTheme.colorScheme.error)
            Section("Models") {
                KeyValue("State", status.state.name)
                KeyValue("Embedding", status.embeddingMessage)
                KeyValue("Liveness", status.livenessMessage)
                KeyValue("Embedding version", status.embeddingVersion)
                KeyValue("Can recognise", status.canRecognize.toString())
            }
            Section("Gallery (in memory)") {
                KeyValue("Employees with samples", g.employees.toString())
                KeyValue("Samples loaded", g.templates.toString())
                KeyValue("Samples from another model version (re-enrol)", g.staleTemplates.toString())
                OutlinedButton(onClick = vm::reloadGallery) { Text("Reload gallery") }
            }
            Section("Device") {
                KeyValue("Battery", "${h.batteryPercent}% ${if (h.charging) "(charging)" else ""}")
                KeyValue("Thermal status", h.thermalStatus.toString())
                KeyValue("Free storage", "${h.freeStorageMb} MB")
                KeyValue("Root suspected", h.rootSuspected.toString())
                KeyValue("Debugger attached", h.debuggerAttached.toString())
                KeyValue("Device owner (kiosk)", activity?.let { KioskMode.isDeviceOwner(it).toString() } ?: "-")
            }
            Section("Clock") {
                KeyValue("Clock tamper suspected", suspect.toString())
                if (suspect) Button(onClick = vm::acknowledgeClock) { Text(stringResource(R.string.diag_ack_clock)) }
            }
            Section("Data") {
                counts.forEach { (k, v) -> KeyValue(k, v) }
                OutlinedButton(onClick = vm::purgeNow) { Text("Run retention purge now") }
            }
            Section("Kiosk mode") {
                if (activity != null) {
                    OutlinedButton(onClick = { KioskMode.exitLockTask(activity) }) { Text("Exit lock-task (maintenance)") }
                    OutlinedButton(onClick = { KioskMode.enterLockTaskIfPermitted(activity) }) { Text("Enter lock-task") }
                }
            }
        }
    }
}

private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
private fun t(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(fmt)

@Composable
fun AuditScreen(onBack: () -> Unit, vm: DiagnosticsViewModel = hiltViewModel()) {
    val list by vm.auditLog.collectAsState()
    AdminScaffold(stringResource(R.string.menu_audit), onBack) { pad ->
        LazyColumn(Modifier.padding(pad).padding(horizontal = 12.dp)) {
            items(list, key = { it.id }) { a ->
                Column(Modifier.padding(vertical = 6.dp)) {
                    Text("${t(a.timestampUtc)}  ${a.actor}  ${a.action}", style = MaterialTheme.typography.bodyLarge)
                    Text("${a.entityType}${a.entityId?.let { " #$it" } ?: ""}  ${a.details}", style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
fun AttemptsScreen(onBack: () -> Unit, vm: DiagnosticsViewModel = hiltViewModel()) {
    val list by vm.attempts.collectAsState()
    AdminScaffold(stringResource(R.string.menu_attempts), onBack) { pad ->
        LazyColumn(Modifier.padding(pad).padding(horizontal = 12.dp)) {
            item { Text("Kept for the configured retention (default 30 days). Scores only — no images are ever stored.", style = MaterialTheme.typography.bodySmall) }
            items(list, key = { it.id }) { a ->
                Text("${t(a.timestampUtc)}  ${a.outcome}  emp=${a.bestEmployeeId ?: "-"}  best=${a.bestScore?.let { "%.3f".format(it) } ?: "-"}  " +
                    "2nd=${a.secondScore?.let { "%.3f".format(it) } ?: "-"}  live=${a.livenessScore?.let { "%.3f".format(it) } ?: "-"}",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp))
                HorizontalDivider()
            }
        }
    }
}

