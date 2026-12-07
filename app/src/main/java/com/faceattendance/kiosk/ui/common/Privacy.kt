package com.faceattendance.kiosk.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.faceattendance.kiosk.R
import com.faceattendance.kiosk.domain.model.KioskSettings

/**
 * The face-data notice (Google Play "prominent disclosure" + DPDP-style notice). Shown in full before any
 * face data is collected, and available to anyone from the kiosk screen.
 */
@Composable
fun FaceDataNotice(s: KioskSettings, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.privacy_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        if (s.organizationName.isNotBlank()) Text(stringResource(R.string.privacy_controller, s.organizationName))
        listOf(R.string.privacy_what, R.string.privacy_why, R.string.privacy_where).forEach { Text(stringResource(it), fontSize = 17.sp) }
        Text(stringResource(R.string.privacy_retention, s.dataRetentionYears, s.attemptRetentionDays), fontSize = 17.sp)
        Text(stringResource(R.string.privacy_choice), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.privacy_rights, s.privacyContact.ifBlank { stringResource(R.string.privacy_ask_admin) }), fontSize = 17.sp)
        if (s.privacyPolicyUrl.isNotBlank()) Text(stringResource(R.string.privacy_policy_link, s.privacyPolicyUrl), fontSize = 15.sp)
    }
}

/** Full-screen consent step at enrolment: the employee chooses; nothing is captured before "agree". */
@Composable
fun FaceDataConsentScreen(s: KioskSettings, onAgree: () -> Unit, onDecline: () -> Unit) {
    Surface(Modifier.fillMaxSize().testTag("consentScreen")) {
        Column(Modifier.fillMaxSize().padding(20.dp)) {
            Text(stringResource(R.string.privacy_enrol_hint), color = MaterialTheme.colorScheme.secondary)
            FaceDataNotice(s, Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onDecline, modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("consentDecline")) {
                    Text(stringResource(R.string.privacy_decline))
                }
                Button(onClick = onAgree, modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("consentAgree")) {
                    Text(stringResource(R.string.privacy_agree))
                }
            }
        }
    }
}

/** Read-only notice for anyone at the kiosk. */
@Composable
fun PrivacyInfoDialog(s: KioskSettings, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { FaceDataNotice(s, Modifier.verticalScroll(rememberScrollState()).testTag("privacyDialog")) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.privacy_close)) } },
    )
}
