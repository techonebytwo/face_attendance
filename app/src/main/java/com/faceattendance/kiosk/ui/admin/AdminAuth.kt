package com.faceattendance.kiosk.ui.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.faceattendance.kiosk.R
import com.faceattendance.kiosk.app.AdminLoginResult
import com.faceattendance.kiosk.app.AdminSession
import com.faceattendance.kiosk.core.crypto.PinHasher
import com.faceattendance.kiosk.ui.common.AdminScaffold
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface AuthUi {
    data object Loading : AuthUi
    data object NeedsSetup : AuthUi
    data object NeedsLogin : AuthUi
    data object Busy : AuthUi
    data object LoggedIn : AuthUi
    data class Error(val msgRes: Int, val arg: Int = 0, val setup: Boolean) : AuthUi
}

@HiltViewModel
class AdminAuthViewModel @Inject constructor(private val session: AdminSession) : ViewModel() {
    private val _ui = MutableStateFlow<AuthUi>(AuthUi.Loading)
    val ui: StateFlow<AuthUi> = _ui

    init { viewModelScope.launch { _ui.value = if (session.isPinSet()) AuthUi.NeedsLogin else AuthUi.NeedsSetup } }

    fun setup(pin: String, confirm: String) {
        if (pin != confirm) { _ui.value = AuthUi.Error(R.string.admin_pin_mismatch, setup = true); return }
        if (!PinHasher.isValidAdminPin(pin)) { _ui.value = AuthUi.Error(R.string.admin_pin_weak, setup = true); return }
        _ui.value = AuthUi.Busy
        viewModelScope.launch { _ui.value = if (session.setInitialPin(pin)) AuthUi.LoggedIn else AuthUi.Error(R.string.admin_pin_weak, setup = true) }
    }

    fun login(pin: String) {
        _ui.value = AuthUi.Busy
        viewModelScope.launch {
            _ui.value = when (val r = session.login(pin)) {
                AdminLoginResult.Success -> AuthUi.LoggedIn
                AdminLoginResult.Wrong -> AuthUi.Error(R.string.admin_pin_wrong, setup = false)
                is AdminLoginResult.Locked -> AuthUi.Error(R.string.admin_locked, (r.remainingMs / 1000).toInt() + 1, setup = false)
            }
        }
    }

    private val _changeResult = MutableStateFlow<Boolean?>(null)
    val changeResult: StateFlow<Boolean?> = _changeResult
    fun changePin(old: String, new: String, confirm: String) {
        if (new != confirm) { _changeResult.value = false; return }
        viewModelScope.launch { _changeResult.value = session.changePin(old, new) }
    }
}

@Composable
fun AdminLoginScreen(onLoggedIn: () -> Unit, onCancel: () -> Unit, vm: AdminAuthViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    LaunchedEffect(ui) { if (ui == AuthUi.LoggedIn) onLoggedIn() }
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val setup = ui == AuthUi.NeedsSetup || (ui as? AuthUi.Error)?.setup == true
    AdminScaffold(stringResource(R.string.admin_login), onBack = onCancel) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(if (setup) R.string.admin_set_pin else R.string.admin_enter_pin), style = MaterialTheme.typography.titleLarge)
            PinField(pin, { pin = it }, stringResource(R.string.pin_pin), "adminPin")
            if (setup) PinField(confirm, { confirm = it }, stringResource(R.string.admin_confirm_pin), "adminPinConfirm")
            (ui as? AuthUi.Error)?.let { Text(stringResource(it.msgRes, it.arg), color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = { if (setup) vm.setup(pin, confirm) else vm.login(pin); pin = ""; confirm = "" },
                enabled = ui != AuthUi.Busy && pin.length >= 6, modifier = Modifier.testTag("adminSubmit"),
            ) { Text(stringResource(R.string.confirm)) }
        }
    }
}

@Composable
fun PinField(v: String, onChange: (String) -> Unit, label: String, tag: String) {
    OutlinedTextField(
        v, { onChange(it.filter(Char::isDigit).take(16)) }, label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.widthIn(max = 360.dp).testTag(tag),
    )
}

@Composable
fun ChangePinScreen(onBack: () -> Unit, vm: AdminAuthViewModel = hiltViewModel()) {
    var old by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val result by vm.changeResult.collectAsState()
    AdminScaffold(stringResource(R.string.menu_change_pin), onBack) { pad ->
        Column(Modifier.padding(pad).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PinField(old, { old = it }, stringResource(R.string.admin_enter_pin), "oldPin")
            PinField(new, { new = it }, stringResource(R.string.admin_set_pin), "newPin")
            PinField(confirm, { confirm = it }, stringResource(R.string.admin_confirm_pin), "confirmPin")
            Button(onClick = { vm.changePin(old, new, confirm) }) { Text(stringResource(R.string.save)) }
            when (result) {
                true -> Text(stringResource(R.string.settings_saved))
                false -> Text(stringResource(R.string.admin_pin_weak) + " / " + stringResource(R.string.admin_pin_wrong), color = MaterialTheme.colorScheme.error)
                null -> {}
            }
        }
    }
}
