package com.faceattendance.kiosk.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.faceattendance.kiosk.app.PinPunchResult
import com.faceattendance.kiosk.domain.model.PunchType
import com.faceattendance.kiosk.domain.recognition.KioskUiState
import com.faceattendance.kiosk.ui.kiosk.PinDialog
import com.faceattendance.kiosk.ui.kiosk.StatusPanel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KioskUiTest {
    @get:Rule val rule = createComposeRule()

    @Test fun markedStateShowsNameAndLateness() {
        rule.setContent {
            AppTheme { StatusPanel(KioskUiState.Marked("Asha", PunchType.IN, 0L, 12, 0, false), Modifier, onPin = {}, pinEnabled = true) }
        }
        rule.onNodeWithText("IN marked", substring = true).assertExists()
        rule.onNodeWithText("Asha", substring = true).assertExists()
        rule.onNodeWithText("12", substring = true).assertExists()
        rule.onNodeWithTag("usePin").assertExists()
    }

    @Test fun spoofAndUnknownStatesAreExplicit() {
        val stateHolder = androidx.compose.runtime.mutableStateOf<KioskUiState>(KioskUiState.SpoofRejected)
        rule.setContent { AppTheme { StatusPanel(stateHolder.value, Modifier, onPin = {}, pinEnabled = false) } }
        rule.onNodeWithTag("usePin").assertDoesNotExist()
        rule.onNodeWithTag("kioskStatus").assertExists()
        stateHolder.value = KioskUiState.NotRecognized("no_match")
        rule.onNodeWithText("Not recognised", substring = true, ignoreCase = true).assertExists()
    }

    @Test fun consentScreenShowsNoticeAndReportsTheChoice() {
        var agreed = 0; var declined = 0
        val s = com.faceattendance.kiosk.domain.model.KioskSettings(organizationName = "Acme Pvt Ltd", privacyContact = "hr@acme.example", privacyPolicyUrl = "https://acme.example/privacy")
        rule.setContent { AppTheme { com.faceattendance.kiosk.ui.common.FaceDataConsentScreen(s, onAgree = { agreed++ }, onDecline = { declined++ }) } }
        rule.onNodeWithText("Acme Pvt Ltd", substring = true).assertExists()
        rule.onNodeWithText("Photos and video are never saved", substring = true).assertExists()
        rule.onNodeWithText("no internet access", substring = true).assertExists()
        rule.onNodeWithText("personal PIN", substring = true).assertExists()
        rule.onNodeWithText("hr@acme.example", substring = true).assertExists()
        rule.onNodeWithText("https://acme.example/privacy", substring = true).assertExists()
        rule.onNodeWithTag("consentDecline").performClick()
        rule.onNodeWithTag("consentAgree").performClick()
        assertEquals(1, agreed); assertEquals(1, declined)
    }

    @Test fun pinDialogRequiresCodeAndFourDigits() {
        var submitted: Pair<String, String>? = null
        rule.setContent { AppTheme { PinDialog(PinPunchResult.Wrong, onSubmit = { c, p -> submitted = c to p }, onDismiss = {}) } }
        rule.onNodeWithText("Submit", ignoreCase = true).assertIsNotEnabled()
        rule.onNodeWithTag("pinCode").performTextInput("E7")
        rule.onNodeWithTag("pinPin").performTextInput("12a3")
        rule.onNodeWithText("Submit", ignoreCase = true).assertIsNotEnabled()
        rule.onNodeWithTag("pinPin").performTextInput("4")
        rule.onNodeWithText("Submit", ignoreCase = true).assertIsEnabled().performClick()
        assertEquals("E7" to "1234", submitted)
    }
}
