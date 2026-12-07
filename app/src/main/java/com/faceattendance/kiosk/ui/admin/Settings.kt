package com.faceattendance.kiosk.ui.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.faceattendance.kiosk.BuildConfig
import com.faceattendance.kiosk.R
import com.faceattendance.kiosk.data.repo.AuditRepository
import com.faceattendance.kiosk.data.repo.SettingsRepository
import com.faceattendance.kiosk.domain.model.KioskSettings
import com.faceattendance.kiosk.domain.model.MatchStrategy
import com.faceattendance.kiosk.ui.common.AdminScaffold
import com.faceattendance.kiosk.ui.common.Field
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One editable setting. [set] returns null for unparsable input. */
class SettingField(val key: String, val label: String, val get: (KioskSettings) -> String, val set: (KioskSettings, String) -> KioskSettings?, val bool: Boolean = false)

private fun f(key: String, label: String, get: (KioskSettings) -> Float, set: KioskSettings.(Float) -> KioskSettings) =
    SettingField(key, label, { get(it).toString() }, { s, v -> v.toFloatOrNull()?.let { s.set(it) } })
private fun i(key: String, label: String, get: (KioskSettings) -> Int, set: KioskSettings.(Int) -> KioskSettings) =
    SettingField(key, label, { get(it).toString() }, { s, v -> v.toIntOrNull()?.let { s.set(it) } })
private fun l(key: String, label: String, get: (KioskSettings) -> Long, set: KioskSettings.(Long) -> KioskSettings) =
    SettingField(key, label, { get(it).toString() }, { s, v -> v.toLongOrNull()?.let { s.set(it) } })
private fun t(key: String, label: String, get: (KioskSettings) -> String, set: KioskSettings.(String) -> KioskSettings) =
    SettingField(key, label, get, { s, v -> s.set(v) })
private fun b(key: String, label: String, get: (KioskSettings) -> Boolean, set: KioskSettings.(Boolean) -> KioskSettings) =
    SettingField(key, label, { get(it).toString() }, { s, v -> v.toBooleanStrictOrNull()?.let { s.set(it) } }, bool = true)

val SETTING_FIELDS: List<Pair<String, List<SettingField>>> = listOf(
    "Recognition" to listOf(
        f("matchThreshold", "Match threshold (cosine, min 0.40)", { it.matchThreshold }) { copy(matchThreshold = it) },
        f("marginThreshold", "Margin over 2nd best", { it.marginThreshold }) { copy(marginThreshold = it) },
        SettingField("matchStrategy", "Strategy (BEST or MEAN_TOP3)", { it.matchStrategy.name }, { s, v -> runCatching { s.copy(matchStrategy = MatchStrategy.valueOf(v.trim().uppercase())) }.getOrNull() }),
        i("confirmWindow", "Temporal window (frames)", { it.confirmWindow }) { copy(confirmWindow = it) },
        i("confirmRequired", "Frames required in window", { it.confirmRequired }) { copy(confirmRequired = it) },
        i("cooldownSeconds", "Cooldown (s)", { it.cooldownSeconds }) { copy(cooldownSeconds = it) },
        i("notRecognizedAfterFrames", "'Not recognised' after N frames", { it.notRecognizedAfterFrames }) { copy(notRecognizedAfterFrames = it) },
        i("minGapMinutes", "Minimum gap between punches (min)", { it.minGapMinutes }) { copy(minGapMinutes = it) },
    ),
    "Quality gates" to listOf(
        f("minFaceHeightRatio", "Min face height / frame", { it.minFaceHeightRatio }) { copy(minFaceHeightRatio = it) },
        f("minBlurVariance", "Min sharpness (Laplacian var.)", { it.minBlurVariance }) { copy(minBlurVariance = it) },
        f("minBrightness", "Min brightness (0-255)", { it.minBrightness }) { copy(minBrightness = it) },
        f("maxBrightness", "Max brightness (0-255)", { it.maxBrightness }) { copy(maxBrightness = it) },
        f("maxYawDeg", "Max yaw (°)", { it.maxYawDeg }) { copy(maxYawDeg = it) },
        f("maxPitchDeg", "Max pitch (°)", { it.maxPitchDeg }) { copy(maxPitchDeg = it) },
        f("maxRollDeg", "Max roll (°)", { it.maxRollDeg }) { copy(maxRollDeg = it) },
        f("minEyeOpenProb", "Min eye-open probability", { it.minEyeOpenProb }) { copy(minEyeOpenProb = it) },
    ),
    "Liveness" to listOf(
        f("livenessPassThreshold", "Passive pass threshold", { it.livenessPassThreshold }) { copy(livenessPassThreshold = it) },
        f("livenessRejectThreshold", "Passive reject threshold", { it.livenessRejectThreshold }) { copy(livenessRejectThreshold = it) },
        b("strictLiveness", "Strict mode (always challenge)", { it.strictLiveness }) { copy(strictLiveness = it) },
        l("minTrackingMs", "Min continuous tracking (ms)", { it.minTrackingMs }) { copy(minTrackingMs = it) },
        l("challengeTimeoutMs", "Challenge timeout (ms)", { it.challengeTimeoutMs }) { copy(challengeTimeoutMs = it) },
        f("challengeYawDeg", "Head-turn angle (°)", { it.challengeYawDeg }) { copy(challengeYawDeg = it) },
        f("screenCueThreshold", "Screen cue threshold", { it.screenCueThreshold }) { copy(screenCueThreshold = it) },
    ),
    "Enrolment" to listOf(
        f("duplicateThreshold", "Duplicate-person threshold", { it.duplicateThreshold }) { copy(duplicateThreshold = it) },
        f("minEnrolQuality", "Min sample quality (0-1)", { it.minEnrolQuality }) { copy(minEnrolQuality = it) },
    ),
    "Privacy notice" to listOf(
        t("organizationName", "Organisation name", { it.organizationName }) { copy(organizationName = it) },
        t("privacyContact", "Privacy contact (name, phone or e-mail)", { it.privacyContact }) { copy(privacyContact = it) },
        SettingField("privacyPolicyUrl", "Privacy policy URL (https://…)", { it.privacyPolicyUrl },
            { s, v -> v.trim().let { u -> if (u.isEmpty() || KioskSettings.isHttpsUrl(u)) s.copy(privacyPolicyUrl = u) else null } }),
    ),
    "Data & backup" to listOf(
        i("attemptRetentionDays", "Attempt log retention (days)", { it.attemptRetentionDays }) { copy(attemptRetentionDays = it) },
        i("dataRetentionYears", "Attendance retention (years)", { it.dataRetentionYears }) { copy(dataRetentionYears = it) },
        i("backupKeepCount", "Backups to keep", { it.backupKeepCount }) { copy(backupKeepCount = it) },
        b("autoBackupEnabled", "Automatic daily backup", { it.autoBackupEnabled }) { copy(autoBackupEnabled = it) },
        i("clockToleranceSec", "Clock-tamper tolerance (s)", { it.clockToleranceSec }) { copy(clockToleranceSec = it) },
    ),
    "Device" to listOfNotNull(
        i("idleDimSeconds", "Dim screen after idle (s)", { it.idleDimSeconds }) { copy(idleDimSeconds = it) },
        b("beepEnabled", "Beep", { it.beepEnabled }) { copy(beepEnabled = it) },
        b("ttsEnabled", "Speak name (offline TTS only)", { it.ttsEnabled }) { copy(ttsEnabled = it) },
        i("watchdogSeconds", "Camera watchdog (s)", { it.watchdogSeconds }) { copy(watchdogSeconds = it) },
        i("lowBatteryPercent", "Low battery warning (%)", { it.lowBatteryPercent }) { copy(lowBatteryPercent = it) },
        i("lowStorageMb", "Low storage warning (MB)", { it.lowStorageMb }) { copy(lowStorageMb = it) },
        l("resultDisplayMs", "Result display time (ms)", { it.resultDisplayMs }) { copy(resultDisplayMs = it) },
        b("pinFallbackEnabled", "Allow PIN fallback", { it.pinFallbackEnabled }) { copy(pinFallbackEnabled = it) },
        if (BuildConfig.DEV_TOOLS) b("devSpoofTestMode", "DEV: spoof-test mode (records nothing)", { it.devSpoofTestMode }) { copy(devSpoofTestMode = it) } else null,
    ),
)

@HiltViewModel
class SettingsViewModel @Inject constructor(private val repo: SettingsRepository, private val audit: AuditRepository) : ViewModel() {
    val settings = repo.settings
    val message = MutableStateFlow<String?>(null)

    fun save(edits: Map<String, String>) = viewModelScope.launch {
        val old = repo.settings.value
        var s = old
        val bad = mutableListOf<String>()
        for ((_, fields) in SETTING_FIELDS) for (fld in fields) {
            val v = edits[fld.key] ?: continue
            s = fld.set(s, v) ?: run { bad += fld.label; s }
        }
        if (bad.isNotEmpty()) { message.value = "Invalid: ${bad.joinToString()}"; return@launch }
        val saved = repo.save(s)
        val changes = SETTING_FIELDS.flatMap { it.second }.filter { it.get(old) != it.get(saved) }.joinToString { "${it.key}: ${it.get(old)} -> ${it.get(saved)}" }
        if (changes.isNotEmpty()) audit.log("ADMIN", "SETTINGS_CHANGED", "settings", details = changes)
        message.value = "saved"
    }
}

@Composable
fun SettingsScreen(onBack: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsState()
    val msg by vm.message.collectAsState()
    val edits = remember(s) { mutableStateMapOf<String, String>() }
    AdminScaffold(stringResource(R.string.menu_settings), onBack, actions = {
        Button(onClick = { vm.save(edits.toMap()) }) { Text(stringResource(R.string.save)) }
    }) { pad ->
        LazyColumn(Modifier.padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { msg?.let { Text(if (it == "saved") stringResource(R.string.settings_saved) else it, color = MaterialTheme.colorScheme.secondary) } }
            for ((group, fields) in SETTING_FIELDS) {
                item { Text(group, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 12.dp)) }
                items(fields, key = { it.key }) { fld ->
                    val value = edits[fld.key] ?: fld.get(s)
                    if (fld.bool) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(fld.label, Modifier.weight(1f)); Switch(value.toBoolean(), { edits[fld.key] = it.toString() })
                    } else Field(fld.label, value, { edits[fld.key] = it })
                }
            }
        }
    }
}
