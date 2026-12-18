package com.relayx.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.relayx.app.auth.AccountSessionPort
import org.drinkless.tdlib.TdApi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** No credentials or real messages: TDLib callbacks are supplied by the test, UI is production. */
class ConversationScreenTest {
    @get:Rule val compose = createComposeRule()
    private class LocalPort(override val accountId: String, val blockedAd: Boolean = false) : AccountSessionPort {
        val events = mutableListOf<String>()
        val chat = TdApi.Chat().apply {
            id = 10; title = "Synthetic test chat"
            type = if (blockedAd) TdApi.ChatTypeSupergroup(1, true) else TdApi.ChatTypePrivate(1)
            permissions = TdApi.ChatPermissions().apply { canSendBasicMessages = true }
        }
        override fun send(request: TdApi.Function<*>, receive: (TdApi.Object) -> Unit) {
            events += request.javaClass.simpleName
            receive(when (request) {
                is TdApi.GetChat -> chat
                is TdApi.GetUser -> TdApi.User().apply { type = TdApi.UserTypeRegular() }
                is TdApi.GetChatHistory -> TdApi.Messages(0, emptyArray())
                is TdApi.GetChatSponsoredMessages -> TdApi.Error(503, "synthetic failure")
                else -> TdApi.Ok()
            })
        }
        override fun observe(observer: (TdApi.Object) -> Unit): AutoCloseable = AutoCloseable {}
    }
    @Test fun switchingAccountsDoesNotLeakTheComposerAndClosesOldChat() {
        val a = LocalPort("A")
        val b = LocalPort("B")
        val port = mutableStateOf(a)
        compose.setContent { MaterialTheme { ConversationScreen(port.value.accountId, port.value, 10, "Test", onBack = {}) } }
        compose.onNode(hasSetTextAction()).performTextInput("Only account A sees this")
        compose.onNodeWithText("Send").assertIsEnabled()
        compose.runOnIdle { port.value = b }
        compose.onNodeWithText("Only account A sees this").assertDoesNotExist()
        compose.onNodeWithText("Send").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(1, a.events.count { it == "CloseChat" }) }
    }
    @Test fun missingRequiredSponsorDataDoesNotExposeTimelineOrSendActions() {
        val a = LocalPort("A", true)
        compose.setContent { MaterialTheme { ConversationScreen(a.accountId, a, 10, "Test channel", onBack = {}) } }
        compose.onNodeWithText("Sponsored content is unavailable.", substring = true).assertExists()
        compose.onNodeWithText("Retry").assertHasClickAction()
        compose.onNodeWithText("Send").assertDoesNotExist()
        compose.onNodeWithText("Search").assertDoesNotExist()
    }
}
