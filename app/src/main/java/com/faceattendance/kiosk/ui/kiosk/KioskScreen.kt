package com.faceattendance.kiosk.ui.kiosk

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
import com.faceattendance.kiosk.R
import com.faceattendance.kiosk.app.PinPunchResult
import com.faceattendance.kiosk.domain.liveness.ChallengeType
import com.faceattendance.kiosk.domain.model.PunchType
import com.faceattendance.kiosk.domain.quality.QualityIssue
import com.faceattendance.kiosk.domain.recognition.KioskUiState
import com.faceattendance.kiosk.ui.Bad
import com.faceattendance.kiosk.ui.Ok
import com.faceattendance.kiosk.ui.Warn
import com.faceattendance.kiosk.ui.common.PrivacyInfoDialog
import com.faceattendance.kiosk.ui.common.CameraPreview
import com.faceattendance.kiosk.ui.common.OvalGuide
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun KioskRoute(onAdmin: () -> Unit, vm: KioskViewModel = hiltViewModel()) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) vm.onResume() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    val state by vm.state.collectAsState()
    val banners by vm.banners.collectAsState()
    val pinMsg by vm.pinMessage.collectAsState()
    var showPin by remember { mutableStateOf(false) }
    val settings by vm.settings.collectAsState()
    var showPrivacy by remember { mutableStateOf(false) }

    IdleDimmer(active = state == KioskUiState.Idle, dimAfterSeconds = settings.idleDimSeconds)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            CameraPreview(
                pipelineFactory = vm::createPipeline,
                watchdogMs = { vm.settings.value.watchdogSeconds * 1000L },
                onError = vm::onCameraError,
            )
        } else {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.kiosk_camera_permission), color = Color.White)
                Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text(stringResource(R.string.grant)) }
            }
        }
        OvalGuide(color = ovalColor(state))
        if (state is KioskUiState.Challenge) ChallengeArrow((state as KioskUiState.Challenge).type, Modifier.align(Alignment.Center))
        Column(Modifier.fillMaxWidth().align(Alignment.TopCenter)) {
            Header(onAdmin, onPrivacy = { showPrivacy = true })
            Banners(banners)
        }
        StatusPanel(state, Modifier.align(Alignment.BottomCenter), onPin = { showPin = true }, pinEnabled = settings.pinFallbackEnabled)
    }

    if (showPrivacy) PrivacyInfoDialog(settings, onDismiss = { showPrivacy = false })
    if (showPin) PinDialog(
        message = pinMsg,
        onSubmit = vm::submitPin,
        onDismiss = { showPin = false; vm.clearPinMessage() },
    )
    LaunchedEffect(pinMsg) { if (pinMsg is PinPunchResult.Done) { showPin = false; vm.clearPinMessage() } }
}

@Composable
private fun Header(onAdmin: () -> Unit, onPrivacy: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }
    Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.5f)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEE d MMM  HH:mm:ss")),
            color = Color.White, fontSize = 22.sp, modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onPrivacy, modifier = Modifier.testTag("privacyLink")) {
            Text(stringResource(R.string.privacy_kiosk_link), color = Color.White.copy(alpha = 0.8f))
        }
        // Long-press to open admin (avoids accidental taps); admin is PIN protected anyway.
        Text(
            stringResource(R.string.admin), color = Color.White.copy(alpha = 0.6f),
            modifier = Modifier.testTag("adminEntry").combinedClickable(onClick = {}, onLongClick = onAdmin).padding(8.dp),
        )
    }
}

@Composable
private fun Banners(b: KioskBanners) {
    @Composable fun banner(text: String, color: Color) =
        Text(text, color = Color.White, modifier = Modifier.fillMaxWidth().background(color).padding(8.dp), textAlign = TextAlign.Center)
    if (b.fakeModel) banner(stringResource(R.string.kiosk_fake_model), Bad)
    if (b.devMode) banner(stringResource(R.string.kiosk_dev_mode), Bad)
    if (b.clockSuspect) banner(stringResource(R.string.kiosk_clock_warning), Warn)
    if (b.health.lowBattery) banner(stringResource(R.string.kiosk_low_battery), Warn)
    if (b.health.hot) banner(stringResource(R.string.kiosk_hot), Warn)
    if (b.lowStorage) banner(stringResource(R.string.kiosk_low_storage), Warn)
    if (b.cameraError != null) banner(stringResource(R.string.kiosk_camera_error), Warn)
}

private fun ovalColor(s: KioskUiState) = when (s) {
    is KioskUiState.Marked, is KioskUiState.AlreadyMarked -> Ok
    is KioskUiState.SpoofRejected, is KioskUiState.NotRecognized -> Bad
    is KioskUiState.Guidance, is KioskUiState.Challenge -> Warn
    else -> Color.White
}

@Composable
private fun ChallengeArrow(type: ChallengeType, modifier: Modifier) {
    val arrow = when (type) { ChallengeType.TURN_LEFT -> "⬅"; ChallengeType.TURN_RIGHT -> "➡"; ChallengeType.BLINK -> "👁" }
    Text(arrow, fontSize = 96.sp, color = Warn, modifier = modifier)
}

private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
private fun hhmm(utc: Long) = Instant.ofEpochMilli(utc).atZone(ZoneId.systemDefault()).format(timeFmt)

@Composable
fun StatusPanel(state: KioskUiState, modifier: Modifier, onPin: () -> Unit, pinEnabled: Boolean) {
    Column(
        modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.7f)).padding(20.dp).testTag("kioskStatus"),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        @Composable fun big(t: String, c: Color = Color.White) = Text(t, color = c, fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        @Composable fun small(t: String) = Text(t, color = Color.White, fontSize = 20.sp, textAlign = TextAlign.Center)
        when (state) {
            KioskUiState.Idle -> { big(stringResource(R.string.kiosk_idle)); small(stringResource(R.string.kiosk_idle_sub)) }
            is KioskUiState.NotReady -> big(stringResource(R.string.kiosk_not_ready), Bad)
            is KioskUiState.Guidance -> big(stringResource(guidance(state.issue)), Warn)
            is KioskUiState.Verifying -> { big(stringResource(R.string.kiosk_verifying)); LinearProgressIndicator(progress = { state.progress }, Modifier.fillMaxWidth(0.6f)) }
            is KioskUiState.Challenge -> big(stringResource(when (state.type) {
                ChallengeType.BLINK -> R.string.kiosk_challenge_blink
                ChallengeType.TURN_LEFT -> R.string.kiosk_challenge_left
                ChallengeType.TURN_RIGHT -> R.string.kiosk_challenge_right
            }), Warn)
            is KioskUiState.Marked -> {
                big(stringResource(if (state.type == PunchType.IN) R.string.kiosk_marked_in else R.string.kiosk_marked_out), Ok)
                big(stringResource(if (state.type == PunchType.IN) R.string.kiosk_welcome else R.string.kiosk_goodbye, state.name))
                small(stringResource(R.string.kiosk_time, hhmm(state.timeUtc)))
                if (state.lateMinutes > 0) small(stringResource(R.string.kiosk_late, state.lateMinutes))
                if (state.earlyMinutes > 0) small(stringResource(R.string.kiosk_early, state.earlyMinutes))
            }
            is KioskUiState.AlreadyMarked -> {
                big(stringResource(R.string.kiosk_already, state.name), Ok)
                if (state.previousUtc > 0) small(stringResource(R.string.kiosk_already_at, state.previousType.name, hhmm(state.previousUtc)))
            }
            is KioskUiState.NotRecognized -> {
                big(stringResource(if (state.reason == "no_enrolled") R.string.kiosk_no_enrolled else R.string.kiosk_not_recognized), Bad)
                small(stringResource(R.string.kiosk_not_recognized_sub))
            }
            KioskUiState.SpoofRejected -> { big(stringResource(R.string.kiosk_spoof), Bad); small(stringResource(R.string.kiosk_spoof_sub)) }
            is KioskUiState.DevTestResult -> {
                big("${state.verdict}: ${state.employeeName}", Warn)
                small("score=%.3f live=%.3f screenCue=%.3f".format(state.score, state.live, state.screenCue))
            }
        }
        if (pinEnabled) TextButton(onClick = onPin, modifier = Modifier.testTag("usePin")) { Text(stringResource(R.string.kiosk_use_pin), fontSize = 18.sp) }
    }
}

fun guidance(i: QualityIssue): Int = when (i) {
    QualityIssue.NO_FACE -> R.string.kiosk_idle
    QualityIssue.TOO_SMALL -> R.string.kiosk_move_closer
    QualityIssue.NOT_CENTERED, QualityIssue.NO_LANDMARKS -> R.string.kiosk_center
    QualityIssue.TOO_DARK -> R.string.kiosk_too_dark
    QualityIssue.TOO_BRIGHT -> R.string.kiosk_too_bright
    QualityIssue.BLURRY -> R.string.kiosk_blurry
    QualityIssue.TURN_STRAIGHT -> R.string.kiosk_look_straight
    QualityIssue.HEAD_LEVEL -> R.string.kiosk_head_level
    QualityIssue.TILT_STRAIGHT -> R.string.kiosk_no_tilt
    QualityIssue.EYES_CLOSED -> R.string.kiosk_eyes_closed
}

@Composable
fun PinDialog(message: PinPunchResult?, onSubmit: (String, String) -> Unit, onDismiss: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pin_title)) },
        text = {
            Column {
                OutlinedTextField(code, { code = it.take(20) }, label = { Text(stringResource(R.string.pin_employee_code)) }, singleLine = true, modifier = Modifier.testTag("pinCode"))
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(12) }, label = { Text(stringResource(R.string.pin_pin)) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.testTag("pinPin"))
                when (message) {
                    PinPunchResult.Wrong -> Text(stringResource(R.string.pin_wrong), color = MaterialTheme.colorScheme.error)
                    is PinPunchResult.Locked -> Text(stringResource(R.string.pin_locked, (message.remainingMs / 1000).toInt()), color = MaterialTheme.colorScheme.error)
                    else -> {}
                }
            }
        },
        confirmButton = { Button(onClick = { onSubmit(code, pin); pin = "" }, enabled = code.isNotBlank() && pin.length >= 4) { Text(stringResource(R.string.pin_submit)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Dims the screen after [dimAfterSeconds] of idle; restores brightness as soon as someone appears. */
@Composable
private fun IdleDimmer(active: Boolean, dimAfterSeconds: Int) {
    val activity = LocalActivity.current ?: return
    LaunchedEffect(active) {
        val w = activity.window
        if (active) {
            delay(dimAfterSeconds * 1000L)
            w.attributes = w.attributes.apply { screenBrightness = 0.05f }
        } else {
            w.attributes = w.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
}
