package com.relayx.app.profiles

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.relayx.app.auth.AccountSessionPort
import org.drinkless.tdlib.TdApi
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ProfileScreenTest {
    @get:Rule val compose = createComposeRule()
    private class Port : AccountSessionPort {
        override val accountId = "synthetic"
        val writes = mutableListOf<TdApi.Function<*>>()
        override fun send(request: TdApi.Function<*>, receive: (TdApi.Object) -> Unit) {
            receive(when (request) {
                is TdApi.GetMe -> TdApi.User().also { it.id=27; it.firstName="Example"; it.haveAccess=true }
                is TdApi.GetUserFullInfo -> TdApi.UserFullInfo()
                is TdApi.CreatePrivateChat -> TdApi.Chat().also { it.id=81; it.type=TdApi.ChatTypePrivate(27) }
                is TdApi.GetUserPrivacySettingRules -> TdApi.UserPrivacySettingRules(arrayOf(TdApi.UserPrivacySettingRuleAllowUsers(longArrayOf(999)),TdApi.UserPrivacySettingRuleRestrictAll()))
                else -> { writes += request; TdApi.Error(403,"synthetic") }
            })
        }
        override fun observe(observer: (TdApi.Object) -> Unit) = AutoCloseable {}
    }
    @Test fun openSavedNavigatesToResolvedSelfChat() {
        val port=Port()
        var result: Long?=null
        compose.setContent { MaterialTheme { ProfileScreen(port,null,{ id,_->result=id },{}) } }
        compose.onNodeWithText("User ID: 27").assertExists()
        compose.onNodeWithText("Open Saved Messages").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(81L,result); assertTrue(port.writes.isEmpty()) }
    }
    @Test fun customTelegramPrivacyRulesCannotBeReplacedFromEditor() {
        val port=Port()
        compose.setContent { MaterialTheme { ProfileScreen(port,null,{ _,_-> },{}) } }
        compose.onNodeWithText("Last seen and online").performScrollTo().performClick()
        compose.onNodeWithText("These rules include exceptions. This editor leaves them unchanged.").assertExists()
        compose.onNodeWithText("Everybody").assertDoesNotExist()
        compose.onNodeWithText("Close").performClick()
        compose.runOnIdle { assertTrue(port.writes.isEmpty()) }
    }
}
