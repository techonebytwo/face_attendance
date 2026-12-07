package com.faceattendance.kiosk.kiosk

import android.app.Activity
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.faceattendance.kiosk.MainActivity
import com.faceattendance.kiosk.core.log.SafeLog
import com.faceattendance.kiosk.data.repo.ClockMonitor
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Device-owner receiver. Provisioned with `adb shell dpm set-device-owner` (see docs/KIOSK_SETUP.md). */
class KioskDeviceAdminReceiver : DeviceAdminReceiver() {
    companion object {
        fun component(context: Context) = ComponentName(context, KioskDeviceAdminReceiver::class.java)
    }
}

object KioskMode {
    fun isDeviceOwner(context: Context): Boolean =
        context.getSystemService(DevicePolicyManager::class.java).isDeviceOwnerApp(context.packageName)

    /** As device owner: allow lock task for this app and make it the persistent HOME activity. */
    fun configureAsDeviceOwner(context: Context) {
        if (!isDeviceOwner(context)) return
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        val admin = KioskDeviceAdminReceiver.component(context)
        try {
            dpm.setLockTaskPackages(admin, arrayOf(context.packageName))
            val home = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT)
            }
            dpm.addPersistentPreferredActivity(admin, home, ComponentName(context, MainActivity::class.java))
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_NONE)
            }
        } catch (e: SecurityException) {
            SafeLog.w("device owner configuration failed", e)
        }
    }

    fun enterLockTaskIfPermitted(activity: Activity) {
        val dpm = activity.getSystemService(DevicePolicyManager::class.java)
        if (dpm.isLockTaskPermitted(activity.packageName)) {
            try { activity.startLockTask() } catch (e: Exception) { SafeLog.w("startLockTask failed", e) }
        }
    }

    fun exitLockTask(activity: Activity) {
        try { activity.stopLockTask() } catch (_: Exception) {}
    }
}

/** Starts the kiosk after boot (allowed for device-owner apps; otherwise the HOME role does it). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_LOCKED_BOOT_COMPLETED) return
        try {
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            SafeLog.w("auto-start after boot was blocked", e)
        }
    }
}

/** Re-checks clock integrity whenever the user or network changes time or time zone. */
@AndroidEntryPoint
class TimeChangeReceiver : BroadcastReceiver() {
    @Inject lateinit var clockMonitor: ClockMonitor
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_TIME_CHANGED && intent.action != Intent.ACTION_TIMEZONE_CHANGED) return
        val pending = goAsync()
        scope.launch {
            try { clockMonitor.check() } finally { pending.finish() }
        }
    }
}
