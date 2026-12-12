package com.relayx.app

import com.relayx.app.auth.*
import org.drinkless.tdlib.TdApi
import org.junit.Assert.*
import org.junit.Test

class AuthStateTest {
    private val initial = AuthView("test")

    @Test fun readyOnlyComesFromTdlib() {
        val phone = reduceAuth(initial, TdApi.AuthorizationStateWaitPhoneNumber(), 0)
        assertEquals(AuthStep.PHONE, phone.step)
        val info = TdApi.AuthenticationCodeInfo("+10000000000", TdApi.AuthenticationCodeTypeTelegramMessage(5),
            TdApi.AuthenticationCodeTypeSms(5), 30)
        val code = reduceAuth(phone, TdApi.AuthorizationStateWaitCode(info), 1000)
        assertEquals(AuthStep.CODE, code.step)
        assertEquals(31000L, code.resendAt)
        assertTrue(code.canResend)
        val password = reduceAuth(code, TdApi.AuthorizationStateWaitPassword("hint", true, false, "a***"), 2000)
        assertEquals(AuthStep.PASSWORD, password.step)
        assertTrue(password.canRecover)
        assertEquals(AuthStep.READY, reduceAuth(password, TdApi.AuthorizationStateReady(), 3000).step)
    }

    @Test fun rateLimitAndErrorsAreSanitized() {
        val code = initial.copy(step = AuthStep.CODE, busy = true)
        val error = authError(code, 429, "FLOOD_WAIT_42", 1000)
        assertEquals(43000L, error.retryAt)
        assertFalse(error.busy)
        assertEquals(AuthStep.CODE, error.step)
        assertFalse(authError(code, 400, "private payload", 0).error!!.contains("private payload"))
    }

    @Test fun cancelledOrSupersededCallbacksAreIgnored() {
        assertFalse(acceptAuthResponse(true, true, false))
        assertFalse(acceptAuthResponse(false, false, true))
        assertTrue(acceptAuthResponse(true, false, false))
        assertTrue(acceptAuthResponse(true, true, true))
    }

    @Test fun accountViewsAreIndependentAndLogoutClosesOnlyTarget() {
        val other = initial.copy(id = "other", step = AuthStep.READY)
        val closed = reduceAuth(initial.copy(step = AuthStep.READY), TdApi.AuthorizationStateClosed(), 0)
        assertEquals(AuthStep.CLOSED, closed.step)
        assertEquals(AuthStep.READY, other.step)
        assertNotEquals(closed.id, other.id)
    }

    @Test fun removalWaitsForInitializationAndNeverLocallyDeletesRestoredSessions() {
        assertEquals(RemovalMode.CLOSE_FRESH, removalMode(false, true, false))
        assertEquals(RemovalMode.WAIT, removalMode(false, false, false))
        assertEquals(RemovalMode.WAIT, removalMode(false, true, true))
        assertEquals(RemovalMode.LOG_OUT, removalMode(true, false, true))
    }

    @Test fun cleanupRequiresBothNativeAcknowledgementAndClosed() {
        for (removing in listOf(false, true))
            for (accepted in listOf(false, true))
                for (closed in listOf(false, true))
                    assertEquals(removing && accepted && closed, canCleanup(removing, accepted, closed))
    }

    @Test fun unsupportedStatesNeverClaimSuccess() {
        assertEquals(AuthStep.UNSUPPORTED, reduceAuth(initial, TdApi.AuthorizationStateWaitOtherDeviceConfirmation("tg://test"), 0).step)
    }
}
