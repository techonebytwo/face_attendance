package com.faceattendance.kiosk.ui.admin

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.faceattendance.kiosk.R
import com.faceattendance.kiosk.app.GalleryManager
import com.faceattendance.kiosk.core.crypto.BackupCrypto
import com.faceattendance.kiosk.data.repo.BackupManager
import com.faceattendance.kiosk.data.repo.DryRunReport
import com.faceattendance.kiosk.data.repo.SettingsRepository
import com.faceattendance.kiosk.ui.common.AdminScaffold
import com.faceattendance.kiosk.ui.common.KeyValue
import com.faceattendance.kiosk.ui.common.Section
import com.faceattendance.kiosk.work.BackupStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject

data class BackupUi(val busy: Boolean = false, val message: String? = null, val lastBackup: String = "-", val lastError: String? = null,
                    val folder: String? = null, val hasPassword: Boolean = false, val dryRun: DryRunReport? = null, val pendingRestore: Uri? = null)

@HiltViewModel
class BackupViewModel @Inject constructor(
    private val store: BackupStore,
    private val manager: BackupManager,
    private val settings: SettingsRepository,
    private val gallery: GalleryManager,
) : ViewModel() {
    val ui = MutableStateFlow(BackupUi())

    init { refresh() }

    fun refresh() = viewModelScope.launch {
        ui.value = ui.value.copy(
            lastBackup = settings.get(SettingsRepository.KEY_LAST_BACKUP)?.toLongOrNull()?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toString() } ?: "-",
            lastError = settings.get(SettingsRepository.KEY_LAST_BACKUP_ERROR), folder = store.treeUri()?.toString(), hasPassword = store.hasPassword(),
        )
    }

    fun setFolder(context: Context, uri: Uri) = viewModelScope.launch {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        store.setTreeUri(uri); refresh()
    }

    fun savePassword(pw: String) = viewModelScope.launch {
        if (pw.length < BackupCrypto.MIN_PASSWORD) { ui.value = ui.value.copy(message = "Password too short"); return@launch }
        store.savePassword(pw.toCharArray()); refresh()
    }

    fun backupNow(pw: String) = viewModelScope.launch {
        if (pw.length < BackupCrypto.MIN_PASSWORD) { ui.value = ui.value.copy(message = "Password too short"); return@launch }
        ui.value = ui.value.copy(busy = true)
        val msg = runCatching { "Saved ${store.writeBackup(pw.toCharArray())}" }.getOrElse { "Backup failed: ${it.javaClass.simpleName} ${it.message ?: ""}" }
        ui.value = ui.value.copy(busy = false, message = msg); refresh()
    }

    private suspend fun read(context: Context, uri: Uri) = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }

    fun dryRun(context: Context, uri: Uri, pw: String) = viewModelScope.launch {
        ui.value = ui.value.copy(busy = true, dryRun = null)
        val (report, _) = manager.dryRun(read(context, uri), pw.toCharArray())
        ui.value = ui.value.copy(busy = false, dryRun = report, pendingRestore = if (report.ok) uri else null)
    }

    fun restore(context: Context, pw: String) = viewModelScope.launch {
        val uri = ui.value.pendingRestore ?: return@launch
        ui.value = ui.value.copy(busy = true)
        val r = manager.restore(read(context, uri), pw.toCharArray(), "ADMIN")
        settings.load(); gallery.reload()
        ui.value = ui.value.copy(busy = false, pendingRestore = null, dryRun = r, message = if (r.ok) "Restore complete" else "Restore refused")
    }
}

@Composable
fun BackupScreen(onBack: () -> Unit, vm: BackupViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val ui by vm.ui.collectAsState()
    var pw by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let { u -> vm.setFolder(context, u) } }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> vm.dryRun(context, u, pw) } }

    AdminScaffold(stringResource(R.string.menu_backup), onBack) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyValue("Last backup", ui.lastBackup)
            ui.lastError?.let { KeyValue("Last error", it) }
            KeyValue("Folder", ui.folder ?: "App storage (choose an SD card / USB folder!)")
            KeyValue("Automatic daily 02:00", if (ui.hasPassword) "Password saved" else "No password saved – automatic backup disabled")
            OutlinedButton(onClick = { folder.launch(null) }) { Text(stringResource(R.string.backup_folder)) }
            OutlinedTextField(pw, { pw = it }, label = { Text(stringResource(R.string.backup_password)) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.backupNow(pw) }, enabled = !ui.busy && pw.length >= 8) { Text(stringResource(R.string.backup_now)) }
                OutlinedButton(onClick = { vm.savePassword(pw) }, enabled = pw.length >= 8) { Text(stringResource(R.string.backup_password_set)) }
            }
            Section(stringResource(R.string.backup_restore)) {
                Text("1. Enter the backup's password above. 2. Pick the file: it is validated without changing anything (dry run). 3. Confirm to replace all data.")
                OutlinedButton(onClick = { open.launch(arrayOf("*/*")) }, enabled = !ui.busy && pw.length >= 8) { Text(stringResource(R.string.backup_dry_run)) }
                ui.dryRun?.let { r ->
                    KeyValue("Valid", if (r.ok) "YES" else "NO")
                    r.problems.forEach { Text("• $it", color = MaterialTheme.colorScheme.error) }
                    if (r.ok) {
                        KeyValue("Created", Instant.ofEpochMilli(r.createdAtUtc).toString())
                        KeyValue("Employees / samples", "${r.employees} / ${r.templates}")
                        KeyValue("Events / shifts / holidays", "${r.events} / ${r.shifts} / ${r.holidays}")
                    }
                }
                if (ui.pendingRestore != null) Button(onClick = { confirm = true }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                    Text(stringResource(R.string.backup_restore))
                }
            }
            ui.message?.let { Text(it) }
        }
    }
    if (confirm) AlertDialog({ confirm = false }, title = { Text(stringResource(R.string.backup_restore)) }, text = { Text(stringResource(R.string.backup_restore_confirm)) },
        confirmButton = { Button(onClick = { vm.restore(context, pw); confirm = false }) { Text(stringResource(R.string.confirm)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } })
}
