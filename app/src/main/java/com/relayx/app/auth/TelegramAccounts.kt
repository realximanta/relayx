package com.relayx.app.auth

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
        var view = AuthView(id)
        var requestedRemoval = false
        var paramsSent = false
        var removalAccepted = false
    }
    private val sessions = linkedMapOf<String, Session>()
    private var active = vault.active()
    private var countries = emptyList<Country>()
    private var loggingReady = false
    private fun now() = SystemClock.elapsedRealtime()
    private fun publish() {
        if (active !in sessions.keys) active = sessions.keys.firstOrNull()
        mutable.value = AccountsView(configured, sessions.values.map { it.view.copy(removing = it.removing) }, active, countries)
    }

    init {
        if (configured) {
            for (saved in vault.accounts()) {
                if (saved.closed) {
                    val s = Session(saved.id, true)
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
        sessions[id] = s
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
        s.view = s.view.copy(busy = false, error = "Telegram client or protected storage unavailable.")
        publish()
    }

    private fun onUpdate(s: Session, event: TdApi.Object) {
        when (event) {
            is TdApi.UpdateAuthorizationState -> {
                val auth = event.authorizationState
                s.view = reduceAuth(s.view, auth, now())
                when (auth) {
                    is TdApi.AuthorizationStateWaitTdlibParameters -> {
                        if (!s.paramsSent) {
                            s.paramsSent = true
                            if (s.removing && !File(vault.directory(s.id), "db").exists()) {
                                requestRemoval(s, true)
                            } else initialize(s)
                        }
                    }
                    is TdApi.AuthorizationStateWaitPhoneNumber -> {
                        if (s.removing) requestRemoval(s, false) else loadCountries(s)
                    }
                    is TdApi.AuthorizationStateReady -> {
                        if (s.removing) requestRemoval(s, false) else {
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
                        s.client = null
                        if (s.removing || s.removalAccepted) cleanup(s)
                        else s.view = s.view.copy(error = "Session closed. Reopen to reconnect.")
                    }
                    is TdApi.AuthorizationStateClosing, is TdApi.AuthorizationStateLoggingOut -> Unit
                    else -> if (s.removing) requestRemoval(s, false)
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
        }
        publish()
    }

    private fun initialize(s: Session) {
        try {
            val key = vault.databaseKey(s.id)
            try {
                val dir = vault.directory(s.id)
                send(s, TdApi.SetTdlibParameters(false, File(dir, "db").absolutePath,
                    File(dir, "media").absolutePath, key, true, true, true, false,
                    BuildConfig.TELEGRAM_API_ID, BuildConfig.TELEGRAM_API_HASH,
                    Locale.getDefault().toLanguageTag(), Build.MODEL.ifBlank { "Android" },
                    Build.VERSION.RELEASE.orEmpty(), BuildConfig.VERSION_NAME))
            } finally { key.fill(0) }
        } catch (_: Exception) { fail(s) }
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
                        if (s.removing && request is TdApi.SetTdlibParameters) s.view = s.view.copy(error = "Could not initialize session for logout. Restart and retry.")
                    } else {
                        s.view = s.view.copy(busy = false)
                        onSuccess()
                    }
                    publish()
                }
            }
        } catch (_: Exception) { fail(s) }
    }

    private fun act(id: String, step: AuthStep, request: TdApi.Function<*>, success: () -> Unit = {}) {
        val s = sessions[id] ?: return
        if (s.removing || s.view.step != step || s.view.busy || now() < s.view.retryAt) return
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
        if (s.client == null && s.view.step == AuthStep.CLOSED && s.removing) { cleanup(s); return }
        if (s.client == null) { reopen(id); return }
        try { vault.markRemoving(id, true) } catch (_: Exception) { fail(s); return }
        s.removing = true
        if (s.view.step != AuthStep.STARTING || !s.view.busy) requestRemoval(s, !s.paramsSent)
        publish()
    }

    private fun requestRemoval(s: Session, localOnly: Boolean) {
        if (s.requestedRemoval || s.client == null) return
        s.requestedRemoval = true
        val client = s.client ?: return
        s.view = s.view.copy(busy = true, error = null)
        val request: TdApi.Function<TdApi.Ok> = if (localOnly) TdApi.Destroy() else TdApi.LogOut()
        try {
            client.send(request) { result ->
                handler.post {
                    if (sessions[s.id] !== s || s.client !== client) return@post
                    if (result is TdApi.Error) {
                        s.requestedRemoval = false
                        s.view = authError(s.view, result.code, result.message, now())
                    } else {
                        s.removalAccepted = true
                        s.view = s.view.copy(step = AuthStep.REMOVING, busy = true)
                    }
                    publish()
                }
            }
        } catch (_: Exception) { s.requestedRemoval = false; fail(s) }
    }

    private fun cleanup(s: Session) {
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
        if (s.client == null) open(id, s.removing)
    }

    companion object {
        private var instance: TelegramAccounts? = null
        fun get(context: Context): TelegramAccounts =
            instance ?: TelegramAccounts(context.applicationContext).also { instance = it }
    }
}
