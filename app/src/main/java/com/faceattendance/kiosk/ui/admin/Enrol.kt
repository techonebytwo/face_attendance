package com.faceattendance.kiosk.ui.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.faceattendance.kiosk.R
import com.faceattendance.kiosk.app.AdminSession
import com.faceattendance.kiosk.app.GalleryManager
import com.faceattendance.kiosk.camera.FramePipeline
import com.faceattendance.kiosk.camera.FrameResult
import com.faceattendance.kiosk.core.time.AppClock
import com.faceattendance.kiosk.data.repo.EmployeeRepository
import com.faceattendance.kiosk.data.repo.NewTemplate
import com.faceattendance.kiosk.data.repo.SettingsRepository
import com.faceattendance.kiosk.domain.enrolment.EnrolState
import com.faceattendance.kiosk.domain.enrolment.EnrolmentSession
import com.faceattendance.kiosk.domain.enrolment.FailReason
import com.faceattendance.kiosk.domain.model.PoseTag
import com.faceattendance.kiosk.ml.ModelProvider
import com.faceattendance.kiosk.ui.Bad
import com.faceattendance.kiosk.ui.Ok
import com.faceattendance.kiosk.ui.common.AdminScaffold
import com.faceattendance.kiosk.ui.common.CameraPreview
import com.faceattendance.kiosk.ui.common.FaceDataConsentScreen
import com.faceattendance.kiosk.ui.common.OvalGuide
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import javax.inject.Inject

sealed interface EnrolUi {
    data object Loading : EnrolUi
    data object ModelsMissing : EnrolUi
    /** Prominent disclosure: the employee must choose before any frame is analysed. */
    data object Disclosure : EnrolUi
    data object Declined : EnrolUi
    data class Running(val state: EnrolState) : EnrolUi
    data class Saved(val score: Float) : EnrolUi
    data class Duplicate(val otherName: String) : EnrolUi
    data class Failed(val reason: FailReason) : EnrolUi
}

@HiltViewModel
class EnrolViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val employees: EmployeeRepository,
    private val gallery: GalleryManager,
    private val models: ModelProvider,
    private val settings: SettingsRepository,
    private val session: AdminSession,
    private val clock: AppClock,
) : ViewModel() {
    val employeeId: Long = savedState.get<String>("id")!!.toLong()
    private val mode: String = savedState.get<String>("mode") ?: "new"
    private val _ui = MutableStateFlow<EnrolUi>(EnrolUi.Loading)
    val ui: StateFlow<EnrolUi> = _ui
    val name = MutableStateFlow("")
    @Volatile private var enrol: EnrolmentSession? = null

    init { start() }

    fun start() {
        _ui.value = EnrolUi.Loading
        viewModelScope.launch {
            val emp = employees.get(employeeId)
            name.value = emp?.name ?: ""
            val version = models.embedding?.version
            if (!models.status.value.canRecognize || version == null) { _ui.value = EnrolUi.ModelsMissing; return@launch }
            _ui.value = EnrolUi.Disclosure
        }
    }

    val settingsFlow get() = settings.settings

    fun decline() = viewModelScope.launch {
        employees.logConsentDeclined(employeeId, "ADMIN")
        _ui.value = EnrolUi.Declined
    }

    fun agree() = viewModelScope.launch {
        employees.recordConsent(employeeId, "ADMIN", onScreen = true)
        beginCapture()
    }

    /** Retry after a failed attempt: consent was already given in this session. */
    fun retry() = viewModelScope.launch { beginCapture() }

    private suspend fun beginCapture() {
        val version = models.embedding?.version ?: run { _ui.value = EnrolUi.ModelsMissing; return }
        gallery.reload()
        val own = if (mode == "add") employees.templatesFor(employeeId, version) else emptyList()
        val poses = if (mode == "add") listOf(PoseTag.FRONT, PoseTag.LEFT, PoseTag.RIGHT, PoseTag.FRONT_SMILE) else PoseTag.ENROLMENT_SEQUENCE
        enrol = EnrolmentSession(employeeId, gallery.matcher.entries(), own, settings.settings.value, poses)
        _ui.value = EnrolUi.Running(enrol!!.state)
    }

    fun createPipeline() = FramePipeline(
        embeddingModel = { models.embedding }, livenessModel = { null }, settings = { settings.settings.value },
        elapsedClock = { clock.elapsedRealtimeMillis() }, relaxedPose = { true }, onResult = ::onFrame,
    )

    /** Analysis thread. Only embeddings are handled; frames are never stored. */
    private fun onFrame(r: FrameResult) {
        val s = enrol ?: return
        if (_ui.value !is EnrolUi.Running) return
        session.touch()
        when (val st = s.onFrame(r.face, r.metrics, r.embedding)) {
            is EnrolState.Completed -> { enrol = null; runBlocking { save(st) } }
            is EnrolState.DuplicateFound -> { enrol = null; _ui.value = EnrolUi.Duplicate(runBlocking { employees.get(st.otherEmployeeId)?.let { "${it.name} (${it.employeeCode})" } ?: "?" }) }
            is EnrolState.Failed -> { enrol = null; _ui.value = EnrolUi.Failed(st.reason) }
            else -> _ui.value = EnrolUi.Running(st)
        }
    }

    private suspend fun save(done: EnrolState.Completed) {
        val version = models.embedding?.version ?: return
        val list = done.samples.map { NewTemplate(it.embedding, it.pose.label, it.quality) }
        if (mode == "add") employees.addTemplates(employeeId, list, version, "ADMIN")
        else employees.replaceTemplates(employeeId, list, version, "ADMIN")
        gallery.reload()
        _ui.value = EnrolUi.Saved(done.selfTestScore)
    }
}

@Composable
fun EnrolScreen(onBack: () -> Unit, vm: EnrolViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    val name by vm.name.collectAsState()
    val s by vm.settingsFlow.collectAsState()
    if (ui == EnrolUi.Disclosure) {
        AdminScaffold(stringResource(R.string.enrol_title, name), onBack) { pad ->
            Box(Modifier.padding(pad)) { FaceDataConsentScreen(s, onAgree = vm::agree, onDecline = vm::decline) }
        }
        return
    }
    AdminScaffold(stringResource(R.string.enrol_title, name), onBack) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).background(Color.Black)) {
            if (ui is EnrolUi.Running) {
                CameraPreview(vm::createPipeline, { 10_000L }, onError = {})
                OvalGuide(Color.White)
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.7f)).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                @Composable fun msg(t: String, c: Color = Color.White) = Text(t, color = c, fontSize = 22.sp, textAlign = TextAlign.Center)
                when (val u = ui) {
                    EnrolUi.Loading -> msg("…")
                    EnrolUi.ModelsMissing -> msg(stringResource(R.string.enrol_models_missing), Bad)
                    EnrolUi.Disclosure -> {}
                    EnrolUi.Declined -> { msg(stringResource(R.string.privacy_declined, name)); Button(onClick = onBack) { Text(stringResource(R.string.back)) } }
                    is EnrolUi.Running -> when (val st = u.state) {
                        is EnrolState.CollectingPose -> {
                            msg(stringResource(R.string.enrol_step, st.index + 1, st.total))
                            msg(stringResource(poseText(st.pose)))
                            LinearProgressIndicator(progress = { st.progress }, Modifier.fillMaxWidth(0.6f))
                            st.issue?.let { msg(stringResource(R.string.enrol_rejected, it), Bad) }
                        }
                        is EnrolState.SelfTest -> { msg(stringResource(R.string.enrol_selftest)); LinearProgressIndicator(progress = { st.progress }, Modifier.fillMaxWidth(0.6f)) }
                        else -> msg("…")
                    }
                    is EnrolUi.Saved -> { msg(stringResource(R.string.enrol_selftest_ok, "%.2f".format(u.score)), Ok); Button(onClick = onBack) { Text(stringResource(R.string.enrol_done)) } }
                    is EnrolUi.Duplicate -> { msg(stringResource(R.string.enrol_duplicate, u.otherName), Bad); Button(onClick = onBack) { Text(stringResource(R.string.back)) } }
                    is EnrolUi.Failed -> {
                        msg(stringResource(when (u.reason) {
                            FailReason.SELF_TEST_OTHER_PERSON -> R.string.enrol_selftest_confused
                            else -> R.string.enrol_selftest_fail
                        }), Bad)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { vm.retry() }) { Text(stringResource(R.string.enrol_retry)) }
                            OutlinedButton(onClick = onBack) { Text(stringResource(R.string.back)) }
                        }
                    }
                }
            }
        }
    }
}

private fun poseText(p: PoseTag) = when (p) {
    PoseTag.FRONT -> R.string.enrol_pose_front
    PoseTag.LEFT -> R.string.enrol_pose_left
    PoseTag.RIGHT -> R.string.enrol_pose_right
    PoseTag.UP -> R.string.enrol_pose_up
    PoseTag.DOWN -> R.string.enrol_pose_down
    PoseTag.FRONT_NEAR -> R.string.enrol_pose_near
    PoseTag.FRONT_FAR -> R.string.enrol_pose_far
    PoseTag.FRONT_SMILE -> R.string.enrol_pose_smile
}
