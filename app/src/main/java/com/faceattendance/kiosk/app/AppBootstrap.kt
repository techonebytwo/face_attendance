package com.faceattendance.kiosk.app

import android.content.Context
import com.faceattendance.kiosk.core.log.SafeLog
import com.faceattendance.kiosk.data.repo.ClockMonitor
import com.faceattendance.kiosk.data.repo.SettingsRepository
import com.faceattendance.kiosk.kiosk.KioskMode
import com.faceattendance.kiosk.ml.ModelProvider
import com.faceattendance.kiosk.work.WorkScheduler
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Process-wide start-up: settings, clock check, models, gallery, schedules, kiosk policy. Idempotent. */
@Singleton
class AppBootstrap @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val clockMonitor: ClockMonitor,
    private val models: ModelProvider,
    private val gallery: GalleryManager,
    private val health: DeviceHealthMonitor,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error
    @Volatile private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            try {
                settings.load()
                clockMonitor.init()
                models.load()
                gallery.reload()
                health.refresh()
                WorkScheduler.schedule(context)
                KioskMode.configureAsDeviceOwner(context)
                _ready.value = true
            } catch (e: Exception) {
                SafeLog.e("startup failed", e)
                _error.value = e.javaClass.simpleName
            }
        }
    }
}
