package com.faceattendance.kiosk.app

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class DeviceHealth(
    val batteryPercent: Int = 100,
    val charging: Boolean = true,
    /** PowerManager.THERMAL_STATUS_* (0 = none). */
    val thermalStatus: Int = 0,
    val freeStorageMb: Long = Long.MAX_VALUE,
    val rootSuspected: Boolean = false,
    val debuggerAttached: Boolean = false,
) {
    val lowBattery get() = !charging && batteryPercent in 0..15
    /** THERMAL_STATUS_SEVERE = 3 */
    val hot get() = thermalStatus >= 3
}

@Singleton
class DeviceHealthMonitor @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val _health = MutableStateFlow(DeviceHealth())
    val health: StateFlow<DeviceHealth> = _health

    fun refresh(): DeviceHealth {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else 100
        val thermal = if (Build.VERSION.SDK_INT >= 29) context.getSystemService(PowerManager::class.java).currentThermalStatus else 0
        val free = runCatching { StatFs(context.filesDir.path).availableBytes / (1024 * 1024) }.getOrDefault(Long.MAX_VALUE)
        val h = DeviceHealth(pct, plugged, thermal, free, isRootSuspected(), Debug.isDebuggerConnected())
        _health.value = h
        return h
    }

    /** Heuristic only; it informs the admin and never blocks or crashes the app. */
    private fun isRootSuspected(): Boolean {
        val paths = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/system/app/Superuser.apk", "/data/adb/magisk")
        if (paths.any { runCatching { File(it).exists() }.getOrDefault(false) }) return true
        return Build.TAGS?.contains("test-keys") == true
    }
}
