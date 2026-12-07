package com.faceattendance.kiosk.ui.kiosk

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.faceattendance.kiosk.BuildConfig
import com.faceattendance.kiosk.app.AppBootstrap
import com.faceattendance.kiosk.app.DeviceHealth
import com.faceattendance.kiosk.app.DeviceHealthMonitor
import com.faceattendance.kiosk.app.Feedback
import com.faceattendance.kiosk.app.GalleryManager
import com.faceattendance.kiosk.app.PinPunchResult
import com.faceattendance.kiosk.app.PinPunchUseCase
import com.faceattendance.kiosk.camera.FramePipeline
import com.faceattendance.kiosk.camera.FrameResult
import com.faceattendance.kiosk.core.time.AppClock
import com.faceattendance.kiosk.data.db.RecognitionAttemptEntity
import com.faceattendance.kiosk.data.repo.AttendanceRepository
import com.faceattendance.kiosk.data.repo.ClockMonitor
import com.faceattendance.kiosk.data.repo.EmployeeRepository
import com.faceattendance.kiosk.data.repo.PunchOutcome
import com.faceattendance.kiosk.data.repo.SettingsRepository
import com.faceattendance.kiosk.domain.model.PunchMethod
import com.faceattendance.kiosk.domain.model.PunchType
import com.faceattendance.kiosk.domain.recognition.FrameInput
import com.faceattendance.kiosk.domain.recognition.KioskEngine
import com.faceattendance.kiosk.domain.recognition.KioskPorts
import com.faceattendance.kiosk.domain.recognition.KioskUiState
import com.faceattendance.kiosk.domain.recognition.RecordResult
import com.faceattendance.kiosk.ml.ModelProvider
import com.faceattendance.kiosk.ml.ModelState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import javax.inject.Inject

data class KioskBanners(
    val fakeModel: Boolean = false,
    val devMode: Boolean = false,
    val clockSuspect: Boolean = false,
    val health: DeviceHealth = DeviceHealth(),
    val lowStorage: Boolean = false,
    val cameraError: String? = null,
)

@HiltViewModel
class KioskViewModel @Inject constructor(
    private val bootstrap: AppBootstrap,
    private val models: ModelProvider,
    private val gallery: GalleryManager,
    private val attendance: AttendanceRepository,
    private val employees: EmployeeRepository,
    private val settingsRepo: SettingsRepository,
    private val clockMonitor: ClockMonitor,
    private val healthMonitor: DeviceHealthMonitor,
    private val pinPunch: PinPunchUseCase,
    private val clock: AppClock,
    private val feedback: Feedback,
) : ViewModel(), KioskPorts {

    private val engine = KioskEngine(gallery.matcher, this)
    private val _state = MutableStateFlow<KioskUiState>(KioskUiState.Idle)
    val state: StateFlow<KioskUiState> = _state
    private val _banners = MutableStateFlow(KioskBanners())
    val banners: StateFlow<KioskBanners> = _banners
    val settings get() = settingsRepo.settings
    private var pipeline: FramePipeline? = null
    private val names = HashMap<Long, String>()

    init {
        viewModelScope.launch {
            while (isActive) {
                val h = healthMonitor.refresh()
                val s = settingsRepo.settings.value
                val st = models.status.value
                engine.fakeModels = st.state == ModelState.FAKE
                _banners.value = _banners.value.copy(
                    fakeModel = st.state == ModelState.FAKE, devMode = s.devSpoofTestMode && BuildConfig.DEV_TOOLS,
                    clockSuspect = clockMonitor.suspect.value, health = h, lowStorage = h.freeStorageMb < s.lowStorageMb,
                )
                // Thermal / battery throttling: analyse fewer frames when the device is hot or on low battery.
                pipeline?.minFrameIntervalMs = when {
                    h.thermalStatus >= 4 -> 1_000L
                    h.hot -> 400L
                    !h.charging && h.batteryPercent <= s.lowBatteryPercent -> 250L
                    else -> 0L
                }
                delay(15_000)
            }
        }
    }

    /** Called when the kiosk becomes visible (e.g. after returning from admin): refresh gallery and names. */
    fun onResume() {
        engine.reset()
        names.clear()
        viewModelScope.launch(Dispatchers.Default) { if (bootstrap.ready.value) gallery.reload() }
    }

    fun createPipeline(): FramePipeline = FramePipeline(
        embeddingModel = { models.embedding },
        livenessModel = { models.liveness },
        settings = { settingsRepo.settings.value },
        elapsedClock = { clock.elapsedRealtimeMillis() },
        relaxedPose = { false },
        onResult = ::onFrame,
    ).also { pipeline = it }

    /** Runs on the camera analysis thread. */
    private fun onFrame(r: FrameResult) {
        val s = settingsRepo.settings.value
        val status = models.status.value
        val next = when {
            !bootstrap.ready.value -> KioskUiState.NotReady("starting")
            !status.canRecognize -> KioskUiState.NotReady(status.state.name)
            else -> runBlocking { engine.onFrame(FrameInput(r.face, r.metrics, r.embedding, r.liveScore, r.elapsedRealtime), s) }
        }
        val prev = _state.value
        if (next != prev) {
            _state.value = next
            onTransition(next)
        }
    }

    private fun onTransition(st: KioskUiState) {
        val s = settingsRepo.settings.value
        when (st) {
            is KioskUiState.Marked -> {
                if (s.beepEnabled) feedback.beep(true)
                if (s.ttsEnabled) feedback.speak(st.name)
            }
            is KioskUiState.SpoofRejected, is KioskUiState.NotRecognized -> if (s.beepEnabled) feedback.beep(false)
            else -> {}
        }
    }

    fun onCameraError(code: String?) { _banners.value = _banners.value.copy(cameraError = code) }

    // --- KioskPorts (called from the analysis thread inside runBlocking) ---
    override suspend fun record(employeeId: Long, score: Float, live: Float, flags: Int): RecordResult =
        when (val o = attendance.punch(employeeId, PunchMethod.FACE, score, live, flags)) {
            is PunchOutcome.Recorded -> RecordResult.Marked(o.employeeName, PunchType.valueOf(o.event.type), o.event.timestampUtc, o.lateMinutes, o.earlyMinutes, o.event.flags)
            is PunchOutcome.Duplicate -> RecordResult.Duplicate(o.employeeName, o.previous.timestampUtc, PunchType.valueOf(o.previous.type))
            is PunchOutcome.Rejected -> RecordResult.Refused(o.reason)
        }

    override suspend fun logAttempt(outcome: String, bestId: Long?, best: Float?, second: Float?, live: Float?, note: String?, flags: Int) {
        attendance.logAttempt(RecognitionAttemptEntity(timestampUtc = clock.nowUtcMillis(), outcome = outcome, bestEmployeeId = bestId,
            bestScore = best, secondScore = second, livenessScore = live, qualityNote = note, flags = flags))
    }

    override suspend fun employeeName(employeeId: Long): String =
        names.getOrPut(employeeId) { employees.get(employeeId)?.name ?: "?" }

    // --- PIN fallback ---
    private val _pinMessage = MutableStateFlow<PinPunchResult?>(null)
    val pinMessage: StateFlow<PinPunchResult?> = _pinMessage

    fun submitPin(code: String, pin: String) {
        viewModelScope.launch {
            val r = pinPunch.punch(code, pin)
            _pinMessage.value = r
            if (r is PinPunchResult.Done) {
                val st = when (val o = r.outcome) {
                    is PunchOutcome.Recorded -> KioskUiState.Marked(o.employeeName, PunchType.valueOf(o.event.type), o.event.timestampUtc, o.lateMinutes, o.earlyMinutes, false)
                    is PunchOutcome.Duplicate -> KioskUiState.AlreadyMarked(o.employeeName, o.previous.timestampUtc, PunchType.valueOf(o.previous.type))
                    is PunchOutcome.Rejected -> KioskUiState.NotRecognized(o.reason)
                }
                _state.value = st
                onTransition(st)
                delay(settingsRepo.settings.value.resultDisplayMs)
                if (_state.value == st) _state.value = KioskUiState.Idle
            }
        }
    }

    fun clearPinMessage() { _pinMessage.value = null }

    override fun onCleared() { feedback.release() }
}
