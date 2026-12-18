package com.relayx.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.relayx.app.R
import com.relayx.app.auth.AuthStep
import com.relayx.app.auth.TelegramAccounts
import com.relayx.app.ui.chats.ChatIndexController
import com.relayx.app.ui.chats.ChatIndexScreen
import com.relayx.app.transport.LibraryInfo
import com.relayx.app.transport.TelegramTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.Client

@Composable
internal fun RelayApp(transport: TelegramTransport, accounts: TelegramAccounts) {
    val nav = rememberNavController()
    val accountState by accounts.state.collectAsState()
    val active = accountState.accounts.firstOrNull { it.id == accountState.active && it.step == AuthStep.READY && !it.removing }
    Scaffold { insets ->
        NavHost(nav, startDestination = "home", modifier = Modifier.padding(insets)) {
            composable("home") {
                Page {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
                    Text(stringResource(R.string.introduction))
                    AccountsPanel(accounts)
                    Button(
                        onClick = { nav.navigate("inbox") { launchSingleTop = true } },
                        enabled = active != null
                    ) { Text(stringResource(R.string.relay_open_inbox)) }
                    Button(onClick = { nav.navigate("diagnostics") { launchSingleTop = true } }) {
                        Text(stringResource(R.string.diagnostics))
                    }
                }
            }
            composable("inbox") {
                val session = active
                val source = session?.id?.let(accounts::chatDirectory)
                if (session == null || source == null) {
                    Page {
                        Text(stringResource(R.string.relay_inbox_unavailable))
                        OutlinedButton(onClick = { nav.popBackStack() }) { Text(stringResource(R.string.back)) }
                    }
                } else key(session.id, source) {
                    val scope = rememberCoroutineScope()
                    val controller = remember { ChatIndexController(scope) }
                    DisposableEffect(controller, source) {
                        controller.bind(session.id, source)
                        onDispose { controller.close() }
                    }
                    SideEffect { controller.setOffline(session.connection == "Waiting for network") }
                    var selectedChat by remember { mutableStateOf<Long?>(null) }
                    val index by controller.state.collectAsState()
                    val selected = index.rows.firstOrNull { it.id == selectedChat }
                    Column(Modifier.fillMaxSize()) {
                        TextButton(onClick = { nav.popBackStack() }) { Text(stringResource(R.string.back)) }
                        ChatIndexScreen(controller, { selectedChat = it }, Modifier.weight(1f))
                    }
                    if (selected != null) AlertDialog(
                        onDismissRequest = { selectedChat = null },
                        title = { Text(selected.title) },
                        text = { Text(stringResource(R.string.relay_chat_engine_preview)) },
                        confirmButton = { TextButton(onClick = { selectedChat = null }) { Text(stringResource(R.string.back)) } }
                    )
                }
            }
            composable("diagnostics") {
                val state by produceState<Probe>(Probe.Loading, transport) {
                    value = withContext(Dispatchers.IO) {
                        try {
                            Probe.Ready(transport.libraryInfo())
                        } catch (_: LinkageError) {
                            Probe.Failed
                        } catch (_: Client.ExecutionException) {
                            Probe.Failed
                        } catch (_: IllegalStateException) {
                            Probe.Failed
                        } catch (_: IllegalArgumentException) {
                            Probe.Failed
                        }
                    }
                }
                Page {
                    Text(stringResource(R.string.diagnostics), style = MaterialTheme.typography.headlineMedium)
                    when (val probe = state) {
                        Probe.Loading -> CircularProgressIndicator()
                        Probe.Failed -> Text(stringResource(R.string.unavailable))
                        is Probe.Ready -> {
                            Text(stringResource(R.string.version, probe.info.version))
                            Text(probe.info.revision, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    OutlinedButton(onClick = { nav.popBackStack() }) { Text(stringResource(R.string.back)) }
                }
            }
        }
    }
}

private sealed interface Probe {
    data object Loading : Probe
    data object Failed : Probe
    data class Ready(val info: LibraryInfo) : Probe
}

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content
    )
}
