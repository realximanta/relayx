package com.relayx.app.tools

import android.Manifest

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.relayx.app.auth.AccountSessionPort
import kotlinx.coroutines.launch

@Composable
internal fun DeveloperToolsScreen(port: AccountSessionPort, onBack: () -> Unit) = key(port) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(AlertConsent.enabled(context, port.accountId)) }
    var alertMessage by remember { mutableStateOf("") }
    fun set(on: Boolean) {
        val saved = AlertConsent.set(context, port.accountId, on)
        enabled = AlertConsent.enabled(context, port.accountId)
        alertMessage = when {
            !saved -> "Could not update the setting."
            on && !systemAllowsAlerts(context) -> "Enable RelayX notifications in Android settings to see alerts."
            else -> ""
        }
    }
    val prompt = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) set(true) else alertMessage = "Permission denied. Android alerts are off."
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextButton(onClick = onBack) { Text("Back") }
        Text("Developer tools", style = MaterialTheme.typography.headlineMedium)
        Text("Private activity alerts", style = MaterialTheme.typography.titleMedium)
        Text("Silent alerts for new activity in the selected account while RelayX is running. No names, message previews, or push service.")
        OutlinedButton(onClick = {
            when {
                enabled -> set(false)
                Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ->
                    prompt.launch(Manifest.permission.POST_NOTIFICATIONS)
                else -> set(true)
            }
        }) { Text(if (enabled) "Turn alerts off" else "Enable alerts for this account") }
        if (alertMessage.isNotEmpty()) Text(alertMessage)
        HorizontalDivider()
        ReadOnlyChecks()
    }
}

@Composable
private fun ReadOnlyChecks() {
    var repo by remember { mutableStateOf("") }
    var gitToken by remember { mutableStateOf("") }
    var botToken by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun run(action: suspend () -> String) {
        if (busy) return
        busy = true
        result = ""
        scope.launch { try { result = action() } finally { busy = false } }
    }
    fun git(view: DeveloperChecks.GitView) {
        val selected = repo.trim()
        val once = gitToken
        gitToken = ""
        run { DeveloperChecks.github(selected, once, view) }
    }
    Text("GitHub · read once", style = MaterialTheme.typography.titleMedium)
    Text("Look up one repository on api.github.com. Public repositories need no token. For a private repository, use a fine-grained token for that repository with only Actions: read or Deployments: read. Tokens are never saved.")
    OutlinedTextField(repo, { repo = it.take(140) }, label = { Text("Owner/repository") },
        singleLine = true, modifier = Modifier.fillMaxWidth())
    SecretInput(gitToken, { gitToken = it.take(255) }, "Optional GitHub token")
    val canGit = !busy && DeveloperChecks.validRepo(repo.trim()) && DeveloperChecks.validGitToken(gitToken)
    OutlinedButton({ git(DeveloperChecks.GitView.RUN) }, enabled = canGit) { Text("Check latest workflow") }
    OutlinedButton({ git(DeveloperChecks.GitView.DEPLOYMENT) }, enabled = canGit) { Text("Check latest deployment") }
    Text("Telegram bot · identity only", style = MaterialTheme.typography.titleMedium)
    Text("For a bot you own. The button sends its token only to api.telegram.org for getMe. It never reads messages, polls updates, or touches your webhook.")
    SecretInput(botToken, { botToken = it.take(160) }, "Your bot token")
    OutlinedButton({
        val once = botToken
        botToken = ""
        run { DeveloperChecks.bot(once) }
    }, enabled = !busy && DeveloperChecks.validBot(botToken)) { Text("Verify bot identity") }
    if (busy) Text("Contacting service…")
    if (result.isNotEmpty()) Text(result)
}

@Composable
private fun SecretInput(value: String, change: (String) -> Unit, title: String) {
    OutlinedTextField(value, change, label = { Text(title) }, singleLine = true,
        modifier = Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
}
