package com.faceattendance.kiosk.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import com.faceattendance.kiosk.app.AdminSession
import com.faceattendance.kiosk.ui.admin.AdminHomeScreen
import com.faceattendance.kiosk.ui.admin.AdminLoginScreen
import com.faceattendance.kiosk.ui.admin.AttemptsScreen
import com.faceattendance.kiosk.ui.admin.AttendanceScreen
import com.faceattendance.kiosk.ui.admin.AuditScreen
import com.faceattendance.kiosk.ui.admin.BackupScreen
import com.faceattendance.kiosk.ui.admin.ChangePinScreen
import com.faceattendance.kiosk.ui.admin.DiagnosticsScreen
import com.faceattendance.kiosk.ui.admin.EmployeeEditScreen
import com.faceattendance.kiosk.ui.admin.EmployeesScreen
import com.faceattendance.kiosk.ui.admin.EnrolScreen
import com.faceattendance.kiosk.ui.admin.ReportsScreen
import com.faceattendance.kiosk.ui.admin.Routes
import com.faceattendance.kiosk.ui.admin.SettingsScreen
import com.faceattendance.kiosk.ui.admin.ShiftsScreen
import com.faceattendance.kiosk.ui.kiosk.KioskRoute
import kotlinx.coroutines.delay

/** Routes under "admin/" (except login) require an active admin session. */
fun isProtected(route: String?) = route != null && route.startsWith("admin/") && route != Routes.LOGIN
fun isAdmin(route: String?) = route != null && route.startsWith("admin/")

@Composable
fun AppNav(nav: NavHostController, session: AdminSession) {
    val loggedIn by session.loggedIn.collectAsState()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route

    fun toKiosk() { session.logout(); nav.navigate(Routes.KIOSK) { popUpTo(0) { inclusive = true } } }

    // Guard: never show an admin screen without a session (also after process death / timeout).
    LaunchedEffect(route, loggedIn) {
        if (isProtected(route) && !loggedIn) nav.navigate(Routes.KIOSK) { popUpTo(0) { inclusive = true } }
    }
    LaunchedEffect(route) {
        while (isProtected(route)) { delay(15_000); if (!session.checkTimeout()) break }
    }
    LaunchedEffect(entry) { if (isAdmin(route)) session.touch() }

    val back: () -> Unit = { if (!nav.popBackStack()) toKiosk() }
    NavHost(nav, startDestination = Routes.KIOSK) {
        composable(Routes.KIOSK) { KioskRoute(onAdmin = { nav.navigate(Routes.LOGIN) }) }
        composable(Routes.LOGIN) {
            AdminLoginScreen(onLoggedIn = { nav.navigate(Routes.HOME) { popUpTo(Routes.KIOSK) } }, onCancel = back)
        }
        composable(Routes.HOME) { AdminHomeScreen(navigate = { nav.navigate(it) }, onLock = ::toKiosk) }
        composable(Routes.EMPLOYEES) { EmployeesScreen(back, onOpen = { nav.navigate(Routes.employee(it)) }) }
        composable(Routes.EMPLOYEE) {
            EmployeeEditScreen(back, onEnrol = { id, mode -> nav.navigate(Routes.enrol(id, mode)) },
                onCreated = { id -> nav.navigate(Routes.employee(id)) { popUpTo(Routes.EMPLOYEES) } })
        }
        composable(Routes.ENROL) { EnrolScreen(back) }
        composable(Routes.ATTENDANCE) { AttendanceScreen(back) }
        composable(Routes.REPORTS) { ReportsScreen(back) }
        composable(Routes.SHIFTS) { ShiftsScreen(back) }
        composable(Routes.BACKUP) { BackupScreen(back) }
        composable(Routes.SETTINGS) { SettingsScreen(back) }
        composable(Routes.AUDIT) { AuditScreen(back) }
        composable(Routes.ATTEMPTS) { AttemptsScreen(back) }
        composable(Routes.DIAGNOSTICS) { DiagnosticsScreen(back) }
        composable(Routes.CHANGE_PIN) { ChangePinScreen(back) }
        composable(Routes.PRIVACY) { com.faceattendance.kiosk.ui.admin.PrivacyScreen(back) }
    }
}
