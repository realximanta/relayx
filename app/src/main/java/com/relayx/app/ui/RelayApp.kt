package com.relayx.app.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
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
import com.relayx.app.ui.settings.AppearanceSettingsScreen
import com.relayx.app.profiles.ProfileScreen
import com.relayx.app.tools.ActiveTelegramAlerts
import com.relayx.app.tools.DeveloperToolsScreen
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
    var openedThread by remember(active?.id) { mutableStateOf<InboxThread?>(null) }
    val activePort = active?.id?.let(accounts::sessionPort)
    if (activePort != null) key(activePort) { ActiveTelegramAlerts(activePort) }
    var profileChat by remember(active?.id) { mutableStateOf<Long?>(null) }
    val appearance by LocalAppearanceStore.current.settings.collectAsState()
    Scaffold { insets ->
        NavHost(nav, startDestination = "home", modifier = Modifier.padding(insets),
            enterTransition = { if (appearance.reduceMotion) EnterTransition.None else androidx.compose.animation.fadeIn() },
            exitTransition = { if (appearance.reduceMotion) ExitTransition.None else androidx.compose.animation.fadeOut() }
        ) {
            composable("home") {
                Page {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
                    Text(stringResource(R.string.introduction))
                    AccountsPanel(accounts)
                    Button(
                        onClick = { openedThread = null; nav.navigate("inbox") { launchSingleTop = true } },
                        enabled = active != null
                    ) { Text(stringResource(R.string.relay_open_inbox)) }
                    if (activePort != null) {
                        OutlinedButton(onClick = { profileChat = null; nav.navigate("profile") }) { Text("My profile") }
                        OutlinedButton(onClick = { nav.navigate("developer-tools") }) { Text("Developer tools") }
                    }
                    OutlinedButton(onClick = { nav.navigate("appearance") { launchSingleTop = true } }) { Text("Appearance") }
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
                    val index by controller.state.collectAsState()
                    Column(Modifier.fillMaxSize()) {
                        TextButton(onClick = { openedThread = null; nav.popBackStack() }) { Text(stringResource(R.string.back)) }
                        ChatIndexScreen(controller, { chatId ->
                            val selected = index.rows.firstOrNull { it.id == chatId }
                            if (selected != null) {
                                openedThread = InboxThread(session.id, chatId, selected.title)
                                nav.navigate("conversation") { launchSingleTop = true }
                            }
                        }, Modifier.weight(1f))
                    }
                }
            }
            composable("conversation") {
                // Do not store a chat title, ID or thread draft in the navigation arguments.
                val selected = openedThread?.takeIf { it.accountId == active?.id }
                val port = selected?.accountId?.let(accounts::sessionPort)
                if (selected == null || port == null) {
                    Page {
                        Text(stringResource(R.string.relay_inbox_unavailable))
                        TextButton(onClick = { openedThread = null; nav.popBackStack() }) { Text(stringResource(R.string.back)) }
                    }
                } else {
                    ConversationScreen(selected.accountId, port, selected.chatId, selected.title,
                        initiallyOffline = active?.connection == "Waiting for network",
                        onProfile = { profileChat = selected.chatId; nav.navigate("profile") }) {
                        openedThread = null
                        nav.popBackStack()
                    }
                }
            }
            composable("profile") {
                if (activePort != null) key(activePort, profileChat) {
                    ProfileScreen(activePort, profileChat, onOpenChat = { id, title ->
                        openedThread = InboxThread(activePort.accountId, id, title)
                        nav.navigate("conversation") { popUpTo("profile") { inclusive = true }; launchSingleTop = true }
                    }, onBack = { nav.popBackStack() })
                } else Page { TextButton(onClick = { nav.popBackStack() }) { Text("Back") } }
            }
            composable("developer-tools") {
                if (activePort != null) DeveloperToolsScreen(activePort) { nav.popBackStack() }
                else Page { TextButton(onClick = { nav.popBackStack() }) { Text("Back") } }
            }
            composable("appearance") { AppearanceSettingsScreen(active?.id) { nav.popBackStack() } }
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

private data class InboxThread(val accountId: String, val chatId: Long, val title: String)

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
