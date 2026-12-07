package com.faceattendance.kiosk.ui.admin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.faceattendance.kiosk.R
import com.faceattendance.kiosk.ui.common.AdminScaffold

object Routes {
    const val KIOSK = "kiosk"
    const val LOGIN = "admin/login"
    const val HOME = "admin/home"
    const val EMPLOYEES = "admin/employees"
    const val EMPLOYEE = "admin/employee/{id}"
    const val ENROL = "admin/enrol/{id}/{mode}"
    const val ATTENDANCE = "admin/attendance"
    const val REPORTS = "admin/reports"
    const val SHIFTS = "admin/shifts"
    const val BACKUP = "admin/backup"
    const val SETTINGS = "admin/settings"
    const val AUDIT = "admin/audit"
    const val ATTEMPTS = "admin/attempts"
    const val DIAGNOSTICS = "admin/diagnostics"
    const val CHANGE_PIN = "admin/changepin"
    const val PRIVACY = "admin/privacy"
    fun employee(id: Long) = "admin/employee/$id"
    fun enrol(id: Long, mode: String) = "admin/enrol/$id/$mode"
}

@Composable
fun AdminHomeScreen(navigate: (String) -> Unit, onLock: () -> Unit) {
    val items = listOf(
        R.string.menu_employees to Routes.EMPLOYEES,
        R.string.menu_attendance to Routes.ATTENDANCE,
        R.string.menu_reports to Routes.REPORTS,
        R.string.menu_shifts to Routes.SHIFTS,
        R.string.menu_backup to Routes.BACKUP,
        R.string.menu_settings to Routes.SETTINGS,
        R.string.menu_audit to Routes.AUDIT,
        R.string.menu_attempts to Routes.ATTEMPTS,
        R.string.menu_diagnostics to Routes.DIAGNOSTICS,
        R.string.menu_change_pin to Routes.CHANGE_PIN,
        R.string.menu_privacy to Routes.PRIVACY,
    )
    AdminScaffold(stringResource(R.string.admin), onBack = null, actions = {
        androidx.compose.material3.TextButton(onClick = onLock, modifier = Modifier.testTag("adminLock")) { Text(stringResource(R.string.admin_logout)) }
    }) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            items(items) { (label, route) ->
                Text(
                    stringResource(label), style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.fillMaxWidth().clickable { navigate(route) }.padding(20.dp).testTag("menu_$route"),
                )
                HorizontalDivider()
            }
            item {
                Text(stringResource(R.string.menu_kiosk), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onLock).padding(20.dp))
            }
        }
    }
}
