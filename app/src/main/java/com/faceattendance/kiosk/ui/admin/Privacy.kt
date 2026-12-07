package com.faceattendance.kiosk.ui.admin

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.faceattendance.kiosk.R
import com.faceattendance.kiosk.data.repo.SettingsRepository
import com.faceattendance.kiosk.ui.common.AdminScaffold
import com.faceattendance.kiosk.ui.common.FaceDataNotice
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class PrivacyViewModel @Inject constructor(repo: SettingsRepository) : ViewModel() {
    val settings = repo.settings
}

/** Libraries in the APK (see THIRD_PARTY_LICENSES.md); model licences are read from the bundled asset. */
private val LIBRARY_NOTICES = """
AndroidX, Jetpack Compose, Material 3, Room, WorkManager, CameraX, Hilt/Dagger, Kotlin, kotlinx.coroutines,
kotlinx.serialization, LiteRT – Apache License 2.0
ML Kit Face Detection – ML Kit Terms of Service (https://developers.google.com/ml-kit/terms)
SQLCipher for Android – BSD-style licence, Copyright (c) Zetetic LLC
SQLite – public domain
""".trimIndent()

private fun readAsset(ctx: Context, path: String) = runCatching { ctx.assets.open(path).bufferedReader().use { it.readText() } }.getOrDefault("")

@Composable
fun PrivacyScreen(onBack: () -> Unit, vm: PrivacyViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsState()
    val ctx = LocalContext.current
    val models = remember { readAsset(ctx, "models/LICENSES.txt") }
    AdminScaffold(stringResource(R.string.menu_privacy), onBack) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FaceDataNotice(s)
            HorizontalDivider()
            Text(stringResource(R.string.privacy_licences_title), style = MaterialTheme.typography.titleMedium)
            Text(LIBRARY_NOTICES, fontSize = 13.sp)
            Text(models, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
    }
}
