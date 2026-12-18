package com.relayx.app.ui

import com.relayx.app.ui.settings.PreferenceMotion
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.relayx.app.auth.*
import android.os.SystemClock
import kotlinx.coroutines.delay

@Composable
internal fun AccountsPanel(manager: TelegramAccounts) {
    val state by manager.state.collectAsState()
    val appearance by LocalAppearanceStore.current.settings.collectAsState()
    val active = state.accounts.firstOrNull { it.id == state.active }
    var menu by remember { mutableStateOf(false) }
    Text("Accounts", style = MaterialTheme.typography.headlineSmall)
    if (!state.configured) {
        Text("Telegram app credentials are not configured in this build. See the owner setup guide.")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box {
            OutlinedButton(onClick = { menu = true }, enabled = state.accounts.isNotEmpty()) {
                Text("Switch account")
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                state.accounts.forEachIndexed { index, account ->
                    DropdownMenuItem(
                        text = { Text("${index + 1}. ${account.title} · ${if (account.step == AuthStep.READY) "Signed in" else "Setup"}") },
                        onClick = { menu = false; manager.select(account.id) }
                    )
                }
            }
        }
        Button(onClick = manager::add, enabled = state.configured) { Text("Add account") }
    }
    PreferenceMotion(active?.id, appearance.reduceMotion) { id ->
        val account = state.accounts.firstOrNull { it.id == id }
        if (account == null) {
            Text("Connect your Telegram account to get started.")
        } else {
            key(account.id) { AccountCard(account, state.countries, manager, appearance.reduceMotion) }
        }
    }
}

@Composable
private fun AccountCard(account: AuthView, countries: List<Country>, manager: TelegramAccounts, reduced: Boolean) {
    val id = account.id
    var clock by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(id) {
        while (true) {
            clock = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    val retrySeconds = ((account.retryAt - clock + 999) / 1000).coerceAtLeast(0)
    val resendSeconds = ((account.resendAt - clock + 999) / 1000).coerceAtLeast(0)
    val enabled = !account.removing && !account.busy && retrySeconds == 0L
    var confirm by remember { mutableStateOf(false) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(account.title, style = MaterialTheme.typography.titleLarge)
            Text(account.connection, style = MaterialTheme.typography.labelMedium)
            if (reduced) {
                if (account.busy) Text("Working…")
            } else AnimatedVisibility(account.busy) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            account.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (retrySeconds > 0) Text("Retry in $retrySeconds seconds")
            PreferenceMotion(if (account.removing && account.step != AuthStep.CLOSED) AuthStep.REMOVING else account.step, reduced) { step ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    key(step) {
                        when (step) {
                            AuthStep.STARTING -> Text("Opening protected Telegram session…")
                            AuthStep.PHONE -> PhoneForm(countries, enabled, { manager.refreshCountries(id) }) { manager.phone(id, it) }
                            AuthStep.CODE -> {
                                Text("Verification code")
                                Text("Delivery: ${account.detail}")
                                SecretForm("Code or phrase", enabled, KeyboardType.Text) { manager.code(id, it) }
                                if (account.canResend) OutlinedButton(
                                    onClick = { manager.resend(id) }, enabled = enabled && resendSeconds == 0L
                                ) { Text(if (resendSeconds > 0) "Resend in $resendSeconds s" else "Resend code") }
                            }
                            AuthStep.EMAIL -> {
                                Text("Telegram requires a login email address.")
                                SecretForm("Email address", enabled, KeyboardType.Email, false) { manager.email(id, it) }
                            }
                            AuthStep.EMAIL_CODE -> {
                                Text("Email verification · ${account.detail}")
                                SecretForm("Email code", enabled, KeyboardType.Text) { manager.emailCode(id, it) }
                                OutlinedButton(onClick = { manager.resend(id) }, enabled = enabled) { Text("Resend code") }
                                if (account.canResetEmail) {
                                    var reset by remember { mutableStateOf(false) }
                                    OutlinedButton(onClick = { reset = true }, enabled = enabled) { Text("Reset login email") }
                                    if (reset) AlertDialog(onDismissRequest = { reset = false },
                                        title = { Text("Reset login email?") },
                                        text = { Text("Telegram may impose a waiting period. This affects your Telegram login email.") },
                                        confirmButton = { TextButton(onClick = { reset = false; manager.resetEmail(id) }) { Text("Request reset") } },
                                        dismissButton = { TextButton(onClick = { reset = false }) { Text("Keep email") } })
                                }
                            }
                            AuthStep.PASSWORD -> {
                                Text("Two-step verification")
                                if (account.detail.isNotBlank()) Text("Hint: ${account.detail}")
                                SecretForm("Password", enabled, KeyboardType.Password) { manager.password(id, it) }
                                if (account.canRecover) TextButton(onClick = { manager.requestRecovery(id) }, enabled = enabled) {
                                    Text("Send recovery email")
                                }
                                if (account.recoveryRequested) RecoveryForm(enabled) { code, password, hint ->
                                    manager.recover(id, code, password, hint)
                                }
                                if (!account.canRecover) Text("No recovery email is available. Use Telegram's official recovery options.")
                            }
                            AuthStep.READY -> {
                                Text("Signed in", style = MaterialTheme.typography.headlineSmall)
                                Text("Your Telegram session is restored from protected local storage.")
                            }
                            AuthStep.REMOVING -> {
                                Text("Waiting for Telegram to close the session…")
                                if (!account.busy && account.error != null) OutlinedButton(onClick = { manager.remove(id) }, enabled = retrySeconds == 0L) { Text("Retry removal") }
                            }
                            AuthStep.CLOSED -> {
                                Text("Session closed")
                                OutlinedButton(onClick = { manager.reopen(id) }) { Text("Reopen session") }
                            }
                            AuthStep.UNSUPPORTED -> Text(account.detail)
                        }
                    }
                }
            }
            if (!account.removing || account.step == AuthStep.CLOSED) TextButton(
                onClick = { confirm = true }, enabled = retrySeconds == 0L
            ) { Text(if (account.step == AuthStep.READY) "Log out" else "Cancel / remove session") }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Remove this session?") },
        text = { Text("RelayX will ask Telegram to close this session and remove its local database and key. Other accounts remain unchanged.") },
        confirmButton = { TextButton(onClick = { confirm = false; manager.remove(id) }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep session") } })
}

@Composable
private fun PhoneForm(countries: List<Country>, enabled: Boolean, refresh: () -> Unit, submit: (String) -> Unit) {
    var country by remember { mutableStateOf<Country?>(null) }
    var calling by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    Text("Sign in with your phone number", style = MaterialTheme.typography.titleMedium)
    Box {
        OutlinedButton(onClick = { expanded = true; refresh() }, enabled = enabled) {
            Text(country?.let { "${it.name} +${it.code}" } ?: "Select country")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 360.dp)) {
            OutlinedTextField(search, { search = it }, label = { Text("Search countries") }, singleLine = true, modifier = Modifier.padding(8.dp))
            if (countries.isEmpty()) DropdownMenuItem(text = { Text("Country list unavailable; enter calling code manually.") }, onClick = { expanded = false })
            countries.filter { it.name.contains(search, true) || it.iso.contains(search, true) || it.code.contains(search.trimStart('+')) }
                .forEach { item ->
                    DropdownMenuItem(text = { Text("${item.name} (+${item.code})") }, onClick = {
                        country = item; calling = item.code; expanded = false; search = ""
                    })
                }
        }
    }
    OutlinedTextField(calling, { calling = it.filter(Char::isDigit).take(4); country = null },
        label = { Text("Country calling code (+)") }, singleLine = true, enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
    OutlinedTextField(phone, { phone = it.filter(Char::isDigit).take(15) }, label = { Text("Phone number") },
        singleLine = true, enabled = enabled, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
    val number = "+$calling$phone"
    Button(onClick = { submit(number); phone = "" }, enabled = enabled && calling.isNotEmpty() && phone.isNotEmpty() &&
        number.matches(Regex("[+][1-9][0-9]{5,14}")), modifier = Modifier.fillMaxWidth()) { Text("Continue") }
}

@Composable
private fun SecretForm(label: String, enabled: Boolean, type: KeyboardType, masked: Boolean = true, submit: (String) -> Unit) {
    var value by remember { mutableStateOf("") }
    OutlinedTextField(value, { value = it }, label = { Text(label) }, singleLine = true,
        visualTransformation = if (masked) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = type, autoCorrectEnabled = false),
        enabled = enabled, modifier = Modifier.fillMaxWidth())
    Button(onClick = { submit(value); value = "" }, enabled = enabled && value.isNotBlank(),
        modifier = Modifier.fillMaxWidth()) { Text("Verify") }
}

@Composable
private fun RecoveryForm(enabled: Boolean, submit: (String, String, String) -> Unit) {
    var code by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf("") }
    Text("Enter the recovery code and choose a new two-step password.")
    OutlinedTextField(code, { code = it }, label = { Text("Recovery code") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), enabled = enabled)
    OutlinedTextField(password, { password = it }, label = { Text("New password") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), enabled = enabled)
    OutlinedTextField(hint, { hint = it }, label = { Text("New password hint (optional)") }, singleLine = true, enabled = enabled)
    Button(onClick = { submit(code, password, hint); code = ""; password = ""; hint = "" },
        enabled = enabled && code.isNotBlank() && password.isNotBlank()) { Text("Recover account") }
}
