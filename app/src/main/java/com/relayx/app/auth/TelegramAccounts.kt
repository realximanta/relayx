package com.relayx.app.auth

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.relayx.app.chats.data.ChatDirectory
import com.relayx.app.chats.data.ChatDirectorySource
import com.relayx.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.Locale

/** App-process scoped. All account mutations and callbacks are serialized on the main looper. */
internal class TelegramAccounts private constructor(context: Context) {
    private val vault = AccountVault(context)
    private val handler = Handler(Looper.getMainLooper())
    private val configured = BuildConfig.TELEGRAM_API_ID > 0 && BuildConfig.TELEGRAM_API_HASH.isNotBlank()
    private val mutable = MutableStateFlow(AccountsView(configured))
    val state = mutable.asStateFlow()
    private class Session(val id: String, var removing: Boolean) {
        var client: Client? = null
        var directory: ChatDirectory? = null
        var view = AuthView(id)
        var requestedRemoval = false
        var paramsSent = false
        var removalAccepted = false
        var closedObserved = false
        var safeLocalClose = false
        var initialized = false
        var closingForRetry = false
        var retryCloseAcknowledged = false
    }
    private val sessions = linkedMapOf<String, Session>()
    private var active = vault.active()
    private class Selection(val session: Session, val port: ActiveAccountPort, val directory: FocusedDirectory)
    private var selection: Selection? = null

    private fun isSelected(s: Session) = active == s.id && sessions[s.id] === s &&
        s.view.step == AuthStep.READY && !s.removing && s.client != null

    private fun reconcileSelection() {
        val old = selection ?: return
        if (isSelected(old.session)) return
        selection = null
        old.directory.close()
        old.port.close()
    }

    private fun selectionFor(id: String): Selection? {
        reconcileSelection()
        selection?.let { return it.takeIf { current -> current.session.id == id } }
        val s = sessions[id]?.takeIf(::isSelected) ?: return null
        val source = s.directory ?: return null
        val port = ActiveAccountPort(id, { isSelected(s) }) { request, receive -> sendForSession(s, request, receive) }
        return Selection(s, port, FocusedDirectory(source, { isSelected(s) })).also { selection = it }
    }

    fun chatDirectory(id: String): ChatDirectorySource? = selectionFor(id)?.directory
    fun sessionPort(id: String): AccountSessionPort? = selectionFor(id)?.port

    private fun sendForSession(s: Session, request: TdApi.Function<*>, receive: (TdApi.Object) -> Unit) {
        val client = s.client
        if (client == null || sessions[s.id] !== s || s.removing || s.view.step != AuthStep.READY) {
            receive(TdApi.Error(499, "LOCAL_SESSION_NOT_READY")); return
        }
        try {
            client.send(request) { result ->
                handler.post {
                    val ready = sessions[s.id] === s && s.client === client && !s.removing && s.view.step == AuthStep.READY
                    receive(if (ready) result else TdApi.Error(499, "LOCAL_SESSION_NOT_READY"))
                }
            }
        } catch (_: RuntimeException) {
            receive(TdApi.Error(500, "LOCAL_CLIENT_UNAVAILABLE"))
        }
    }

    private var countries = emptyList<Country>()
    private var loggingReady = false
    private fun now() = SystemClock.elapsedRealtime()
    private fun publish() {
        if (active !in sessions.keys) active = sessions.keys.firstOrNull()
        reconcileSelection()
        mutable.value = AccountsView(configured, sessions.values.map { it.view.copy(removing = it.removing) }, active, countries)
    }

    init {
        if (configured) {
            for (saved in vault.accounts()) {
                if (saved.closed) {
                    val s = Session(saved.id, true)
                    s.closedObserved = true
                    s.removalAccepted = true
                    s.view = s.view.copy(step = AuthStep.CLOSED)
                    sessions[saved.id] = s
                    cleanup(s)
                } else open(saved.id, saved.removing)
            }
        }
        publish()
    }

    fun add() {
        if (!configured) return
        val id = try { vault.create() } catch (_: Exception) { return }
        open(id, false)
        select(id)
    }

    fun select(id: String) {
        if (id !in sessions) return
        try { vault.select(id) } catch (_: Exception) {
            sessions[id]?.let { it.view = it.view.copy(error = "Could not save selected account.") }
        }
        active = id
        publish()
    }

    private fun open(id: String, removing: Boolean) {
        val s = Session(id, removing)
        s.safeLocalClose = !vault.mayHaveSession(id)
        sessions[id]?.directory?.clear()
        sessions[id] = s
        s.directory = ChatDirectory(enqueueSnapshot = { task -> handler.post { task() } }) { request, receive ->
            sendForSession(s, request, receive)
        }
        try {
            if (!loggingReady) {
                Client.execute(TdApi.SetLogVerbosityLevel(0))
                Client.execute(TdApi.SetLogStream(TdApi.LogStreamEmpty()))
                loggingReady = true
            }
            s.client = Client.create({ event ->
                handler.post {
                    if (sessions[id] === s) onUpdate(s, event)
                }
            }, { handler.post { fail(s) } }, { handler.post { fail(s) } })
        } catch (_: Exception) { fail(s) } catch (_: LinkageError) { fail(s) }
        publish()
    }
    private fun fail(s: Session) {
        if (sessions[s.id] !== s) return
        s.view = s.view.copy(step = if (s.client == null) AuthStep.CLOSED else s.view.step, busy = false, error = "Telegram client or protected storage unavailable.")
        publish()
    }

    private fun onUpdate(s: Session, event: TdApi.Object) {
        // Attach before authorization so peer metadata that precedes a chat is not lost.
        // Session storage and row projections are separate for every account.
        if (!s.removing) s.directory?.onUpdate(event)
        when (event) {
            is TdApi.UpdateAuthorizationState -> {
                val auth = event.authorizationState
                s.view = reduceAuth(s.view, auth, now())
                if (auth is TdApi.AuthorizationStateClosing || auth is TdApi.AuthorizationStateLoggingOut ||
                    auth is TdApi.AuthorizationStateClosed) {
                    s.directory?.clear()
                    s.directory = null
                    reconcileSelection()
                }
                when (auth) {
                    is TdApi.AuthorizationStateWaitTdlibParameters -> {
                        if (!s.paramsSent && !s.requestedRemoval && !s.closingForRetry && !s.closedObserved) {
                            if (s.removing && s.safeLocalClose) requestRemoval(s)
                            else initialize(s)
                        }
                    }
                    is TdApi.AuthorizationStateWaitPhoneNumber -> {
                        s.initialized = true
                        if (s.removing) requestRemoval(s) else loadCountries(s)
                    }
                    is TdApi.AuthorizationStateReady -> {
                        s.initialized = true
                        if (s.removing) requestRemoval(s) else {
                            s.client?.send(TdApi.GetMe()) { result ->
                                handler.post {
                                    if (sessions[s.id] === s && !s.removing && s.view.step == AuthStep.READY && result is TdApi.User) {
                                        s.view = s.view.copy(title = listOf(result.firstName, result.lastName)
                                            .joinToString(" ").trim().ifBlank { "Telegram account" })
                                        publish()
                                    }
                                }
                            }
                        }
                    }
                    is TdApi.AuthorizationStateClosed -> {
                        s.closedObserved = true
                        finishClosed(s)
                    }
                    is TdApi.AuthorizationStateClosing, is TdApi.AuthorizationStateLoggingOut -> Unit
                    else -> {
                        s.initialized = true
                        if (s.removing) requestRemoval(s)
                    }
                }
            }
            is TdApi.UpdateConnectionState -> {
                s.view = s.view.copy(connection = when (event.state) {
                    is TdApi.ConnectionStateReady -> "Connected"
                    is TdApi.ConnectionStateWaitingForNetwork -> "Waiting for network"
                    is TdApi.ConnectionStateUpdating -> "Synchronizing"
                    is TdApi.ConnectionStateConnectingToProxy -> "Connecting to proxy"
                    else -> "Connecting"
                })
            }
            else -> {
                selection?.takeIf { it.session === s }?.port?.onUpdate(event)
                return // Ordinary chat events don't mutate account/auth state.
            }
        }
        selection?.takeIf { it.session === s }?.port?.onUpdate(event)
        publish()
    }

    private fun initialize(s: Session) {
        try {
            val key = vault.databaseKey(s.id)
            try {
                val dir = vault.directory(s.id)
                // Persist before handing parameters to JNI: a crash must not turn a restored session into a fresh one.
                vault.markInitializationStarted(s.id)
                s.safeLocalClose = false
                s.paramsSent = true
                send(s, TdApi.SetTdlibParameters(false, File(dir, "db").absolutePath,
                    File(dir, "media").absolutePath, key, true, true, true, false,
                    BuildConfig.TELEGRAM_API_ID, BuildConfig.TELEGRAM_API_HASH,
                    Locale.getDefault().toLanguageTag(), Build.MODEL.ifBlank { "Android" },
                    Build.VERSION.RELEASE.orEmpty(), BuildConfig.VERSION_NAME))
            } finally { key.fill(0) }
        } catch (_: Exception) { closeForRetry(s) }
    }

    private fun loadCountries(s: Session) {
        if (countries.isNotEmpty()) return
        s.client?.send(TdApi.GetCountries()) { result ->
            handler.post {
                if (sessions[s.id] === s && result is TdApi.Countries) {
                    countries = result.countries.filterNot { it.isHidden }.flatMap { country ->
                        country.callingCodes.map { Country(country.name, country.countryCode, it) }
                    }.sortedBy { it.name }
                    publish()
                }
            }
        }
    }

    private fun send(s: Session, request: TdApi.Function<*>, onSuccess: () -> Unit = {}) {
        val client = s.client ?: return
        s.view = s.view.copy(busy = true, error = null)
        publish()
        try {
            client.send(request) { result ->
                handler.post {
                    if (!acceptAuthResponse(sessions[s.id] === s && s.client === client, s.removing, request is TdApi.SetTdlibParameters)) return@post
                    if (result is TdApi.Error) {
                        s.view = authError(s.view, result.code, result.message, now())
                        if (request is TdApi.SetTdlibParameters) closeForRetry(s)
                    } else {
                        s.view = s.view.copy(busy = false)
                        onSuccess()
                    }
                    publish()
                }
            }
        } catch (_: Exception) {
            if (request is TdApi.SetTdlibParameters) closeForRetry(s) else fail(s)
        }
    }

    private fun act(id: String, step: AuthStep, request: TdApi.Function<*>, success: () -> Unit = {}) {
        val s = sessions[id] ?: return
        if (s.removing || s.closedObserved || s.closingForRetry || s.view.step != step || s.view.busy || now() < s.view.retryAt) return
        send(s, request, success)
    }
    fun phone(id: String, number: String) {
        if (!number.matches(Regex("[+][1-9][0-9]{5,14}"))) return
        act(id, AuthStep.PHONE, TdApi.SetAuthenticationPhoneNumber(number, null))
    }
    fun code(id: String, value: String) {
        if (value.isNotBlank()) act(id, AuthStep.CODE, TdApi.CheckAuthenticationCode(value.trim()))
    }
    fun email(id: String, value: String) {
        if (value.isNotBlank()) act(id, AuthStep.EMAIL, TdApi.SetAuthenticationEmailAddress(value.trim()))
    }
    fun emailCode(id: String, value: String) {
        if (value.isNotBlank()) act(id, AuthStep.EMAIL_CODE, TdApi.CheckAuthenticationEmailCode(TdApi.EmailAddressAuthenticationCode(value.trim())))
    }
    fun password(id: String, value: String) {
        if (value.isNotEmpty()) act(id, AuthStep.PASSWORD, TdApi.CheckAuthenticationPassword(value))
    }
    fun resend(id: String) {
        val v = sessions[id]?.view ?: return
        if (v.canResend && now() >= v.resendAt && v.step in listOf(AuthStep.CODE, AuthStep.EMAIL_CODE))
            act(id, v.step, TdApi.ResendAuthenticationCode(TdApi.ResendCodeReasonUserRequest()))
    }
    fun resetEmail(id: String) {
        if (sessions[id]?.view?.canResetEmail == true) act(id, AuthStep.EMAIL_CODE, TdApi.ResetAuthenticationEmailAddress())
    }
    fun requestRecovery(id: String) {
        val s = sessions[id] ?: return
        if (s.view.canRecover) act(id, AuthStep.PASSWORD, TdApi.RequestAuthenticationPasswordRecovery()) {
            if (s.view.step == AuthStep.PASSWORD) s.view = s.view.copy(recoveryRequested = true)
        }
    }
    fun recover(id: String, code: String, password: String, hint: String) {
        if (sessions[id]?.view?.recoveryRequested == true && code.isNotBlank() && password.isNotEmpty())
            act(id, AuthStep.PASSWORD, TdApi.RecoverAuthenticationPassword(code.trim(), password, hint))
    }

    fun remove(id: String) {
        val s = sessions[id] ?: return
        if (s.requestedRemoval || now() < s.view.retryAt) return
        if (s.closedObserved && s.removalAccepted) { cleanup(s); return }
        try { vault.markRemoving(id, true) } catch (_: Exception) { fail(s); return }
        s.removing = true
        if (s.client == null) { reopen(id); return }
        requestRemoval(s)
        publish()
    }

    private fun requestRemoval(s: Session) {
        if (!s.removing || s.requestedRemoval || s.closingForRetry || s.closedObserved || s.removalAccepted) return
        val client = s.client ?: return
        val mode = removalMode(s.initialized, s.safeLocalClose, s.paramsSent)
        if (mode == RemovalMode.WAIT) return
        s.requestedRemoval = true
        s.view = s.view.copy(busy = true, error = null)
        val request: TdApi.Function<TdApi.Ok> =
            if (mode == RemovalMode.CLOSE_FRESH) TdApi.Close() else TdApi.LogOut()
        try {
            client.send(request) { result ->
                handler.post {
                    if (sessions[s.id] !== s || s.client !== client) return@post
                    s.requestedRemoval = false
                    if (result is TdApi.Ok) {
                        s.removalAccepted = true
                        if (s.closedObserved) finishClosed(s)
                        else {
                            s.requestedRemoval = true
                            s.view = s.view.copy(step = AuthStep.REMOVING, busy = true)
                        }
                    } else {
                        s.view = if (result is TdApi.Error) authError(s.view, result.code, result.message, now())
                            else s.view.copy(busy = false, error = "Unexpected Telegram removal response.")
                        if (s.closedObserved) finishClosed(s)
                    }
                    publish()
                }
            }
        } catch (_: Exception) { s.requestedRemoval = false; fail(s) }
    }

    /** An initialization failure is not proof that the account is logged out. Close without deleting. */
    private fun closeForRetry(s: Session) {
        val client = s.client ?: return
        if (s.closingForRetry || s.closedObserved) return
        s.closingForRetry = true
        s.view = s.view.copy(busy = true, error = "Session initialization failed. Closing safely for retry.")
        try {
            client.send(TdApi.Close()) { result ->
                handler.post {
                    if (sessions[s.id] !== s || s.client !== client) return@post
                    if (result is TdApi.Ok) {
                        s.retryCloseAcknowledged = true
                    } else {
                        s.closingForRetry = false
                        s.view = if (result is TdApi.Error) authError(s.view, result.code, result.message, now())
                            else s.view.copy(busy = false, error = "Unexpected Telegram close response.")
                    }
                    if (s.closedObserved) finishClosed(s)
                    publish()
                }
            }
        } catch (_: Exception) { s.closingForRetry = false; fail(s) }
    }

    private fun finishClosed(s: Session) {
        if (!s.closedObserved) return
        if (canCleanup(s.removing, s.removalAccepted, s.closedObserved)) {
            s.client = null
            s.requestedRemoval = false
            cleanup(s)
        } else if (!s.requestedRemoval && (!s.closingForRetry || s.retryCloseAcknowledged)) {
            s.client = null
            s.view = s.view.copy(step = AuthStep.CLOSED, busy = false,
                error = "Session closed without confirmed removal. Reopen to retry; local data retained.")
        }
    }

    private fun cleanup(s: Session) {
        if (!canCleanup(s.removing, s.removalAccepted, s.closedObserved)) return
        try {
            vault.markClosed(s.id)
            vault.removeClosed(s.id)
            sessions.remove(s.id)
            if (active == s.id) {
                active = sessions.keys.firstOrNull()
                vault.select(active)
            }
        } catch (_: Exception) {
            s.view = s.view.copy(step = AuthStep.CLOSED, busy = false, error = "Local cleanup failed. Retry removal.")
        }
        publish()
    }

    fun refreshCountries(id: String) { sessions[id]?.let { if (it.view.step == AuthStep.PHONE) loadCountries(it) } }

    fun reopen(id: String) {
        val s = sessions[id] ?: return
        if (s.client == null && !s.removalAccepted) open(id, s.removing)
    }

    companion object {
        private var instance: TelegramAccounts? = null
        fun get(context: Context): TelegramAccounts =
            instance ?: TelegramAccounts(context.applicationContext).also { instance = it }
    }
}
