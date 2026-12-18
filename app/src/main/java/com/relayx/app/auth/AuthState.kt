package com.relayx.app.auth

import org.drinkless.tdlib.TdApi

internal enum class AuthStep { STARTING, PHONE, CODE, EMAIL, EMAIL_CODE, PASSWORD, READY, REMOVING, CLOSED, UNSUPPORTED }
internal data class Country(val name: String, val iso: String, val code: String)
internal data class AuthView(
    val id: String,
    val step: AuthStep = AuthStep.STARTING,
    val title: String = "Telegram account",
    val detail: String = "",
    val busy: Boolean = false,
    val removing: Boolean = false,
    val connection: String = "Connecting",
    val error: String? = null,
    val retryAt: Long = 0,
    val resendAt: Long = 0,
    val canResend: Boolean = false,
    val canRecover: Boolean = false,
    val recoveryRequested: Boolean = false,
    val canResetEmail: Boolean = false
)
internal data class AccountsView(
    val configured: Boolean,
    val accounts: List<AuthView> = emptyList(),
    val active: String? = null,
    val countries: List<Country> = emptyList()
)

internal fun delivery(type: TdApi.AuthenticationCodeType?): String = when (type) {
    is TdApi.AuthenticationCodeTypeTelegramMessage -> "Telegram message on another device"
    is TdApi.AuthenticationCodeTypeSms -> "SMS"
    is TdApi.AuthenticationCodeTypeSmsWord -> "SMS word"
    is TdApi.AuthenticationCodeTypeSmsPhrase -> "SMS phrase"
    is TdApi.AuthenticationCodeTypeCall -> "Phone call"
    is TdApi.AuthenticationCodeTypeFlashCall -> "Flash call"
    is TdApi.AuthenticationCodeTypeMissedCall -> "Missed call"
    is TdApi.AuthenticationCodeTypeFragment -> "Fragment"
    is TdApi.AuthenticationCodeTypeFirebaseAndroid -> "Android device verification (not configured)"
    else -> "Telegram-selected delivery"
}

internal fun reduceAuth(previous: AuthView, state: TdApi.AuthorizationState, now: Long): AuthView {
    val view = previous.copy(detail = "", error = null, canResend = false, resendAt = 0,
        canRecover = false, recoveryRequested = false, canResetEmail = false)
    return when (state) {
        is TdApi.AuthorizationStateWaitTdlibParameters -> view.copy(step = AuthStep.STARTING)
        is TdApi.AuthorizationStateWaitPhoneNumber -> view.copy(step = AuthStep.PHONE)
        is TdApi.AuthorizationStateWaitCode -> view.copy(step = AuthStep.CODE,
            detail = delivery(state.codeInfo.type), canResend = state.codeInfo.nextType != null,
            resendAt = now + state.codeInfo.timeout.coerceAtLeast(0) * 1000L)
        is TdApi.AuthorizationStateWaitEmailAddress -> view.copy(step = AuthStep.EMAIL)
        is TdApi.AuthorizationStateWaitEmailCode -> view.copy(step = AuthStep.EMAIL_CODE,
            detail = state.codeInfo.emailAddressPattern, canResend = true,
            canResetEmail = state.emailAddressResetState != null)
        is TdApi.AuthorizationStateWaitPassword -> view.copy(step = AuthStep.PASSWORD,
            detail = state.passwordHint, canRecover = state.hasRecoveryEmailAddress,
            recoveryRequested = previous.recoveryRequested && previous.step == AuthStep.PASSWORD)
        is TdApi.AuthorizationStateReady -> view.copy(step = AuthStep.READY, retryAt = 0)
        is TdApi.AuthorizationStateLoggingOut, is TdApi.AuthorizationStateClosing -> view.copy(step = AuthStep.REMOVING)
        is TdApi.AuthorizationStateClosed -> view.copy(step = AuthStep.CLOSED, busy = false)
        is TdApi.AuthorizationStateWaitRegistration -> view.copy(step = AuthStep.UNSUPPORTED,
            detail = "New account registration requires Telegram terms acceptance. Use an existing account.")
        is TdApi.AuthorizationStateWaitPremiumPurchase -> view.copy(step = AuthStep.UNSUPPORTED,
            detail = "Telegram requires a purchase for this login. RelayX cannot process it.")
        is TdApi.AuthorizationStateWaitOtherDeviceConfirmation -> view.copy(step = AuthStep.UNSUPPORTED,
            detail = "QR login is not available in this build. Use phone login.")
        else -> view.copy(step = AuthStep.UNSUPPORTED, detail = "This Telegram authorization method is not available.")
    }
}

internal fun authError(view: AuthView, code: Int, message: String, now: Long): AuthView {
    val wait = Regex("FLOOD_WAIT_([0-9]+)").find(message)?.groupValues?.get(1)?.toLongOrNull()
    val seconds = (wait ?: 60).coerceIn(1, 86400 * 30L)
    return view.copy(busy = false, error = when {
        code == 429 || wait != null -> "Telegram rate limit. Try again after the countdown."
        message.startsWith("PHONE_NUMBER_INVALID") -> "Invalid phone number."
        message.startsWith("PHONE_CODE_INVALID") || message.startsWith("EMAIL_CODE_INVALID") -> "Incorrect verification code."
        message.startsWith("PHONE_CODE_EXPIRED") -> "Code expired. Request another code or start again."
        message.startsWith("PASSWORD_HASH_INVALID") -> "Incorrect two-step verification password."
        message.startsWith("PASSWORD_RECOVERY") -> "Password recovery was rejected or expired."
        code >= 500 -> "Telegram service or connection error. Try again."
        else -> "Telegram rejected this request (error $code)."
    }, retryAt = if (code == 429 || wait != null) now + seconds * 1000 else view.retryAt)
}

/** Responses from superseded clients or cancelled login requests cannot update the current UI. */
internal fun acceptAuthResponse(current: Boolean, removing: Boolean, initialization: Boolean): Boolean =
    current && (!removing || initialization)

internal enum class RemovalMode { WAIT, CLOSE_FRESH, LOG_OUT }

/** Never locally close-and-delete a session which may contain restored authorization. */
internal fun removalMode(initialized: Boolean, safeLocalClose: Boolean, paramsSent: Boolean): RemovalMode =
    when {
        initialized -> RemovalMode.LOG_OUT
        safeLocalClose && !paramsSent -> RemovalMode.CLOSE_FRESH
        else -> RemovalMode.WAIT
    }

internal fun canCleanup(removing: Boolean, accepted: Boolean, closed: Boolean): Boolean =
    removing && accepted && closed
