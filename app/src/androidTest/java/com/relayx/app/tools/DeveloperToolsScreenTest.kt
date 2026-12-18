package com.relayx.app.tools

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.relayx.app.auth.AccountSessionPort
import com.relayx.app.auth.AccountVault
import org.drinkless.tdlib.TdApi
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class DeveloperToolsScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun manualChecksAreDisabledAndOptInIsOffAtEntry() {
        val port = object : AccountSessionPort {
            override val accountId = UUID.randomUUID().toString()
            override fun send(request: TdApi.Function<*>, receive: (TdApi.Object) -> Unit) =
                error("Opening settings must not contact Telegram")
            override fun observe(observer: (TdApi.Object) -> Unit) = AutoCloseable { }
        }
        compose.setContent { MaterialTheme { DeveloperToolsScreen(port) {} } }
        compose.onNodeWithText("Enable alerts for this account").assertExists()
        compose.onNodeWithText("Check latest workflow").assertIsNotEnabled()
        compose.onNodeWithText("Check latest deployment").assertIsNotEnabled()
        compose.onNodeWithText("Verify bot identity").assertIsNotEnabled()
    }

    @Test fun notificationConsentIsLocalAndRemovedByLogout() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = AccountVault(context)
        val a = vault.create()
        val b = vault.create()
        try {
            assertTrue(vault.directory(a).mkdirs())
            assertTrue(vault.directory(b).mkdirs())
            assertTrue(AlertConsent.set(context, a, true))
            assertTrue(AlertConsent.enabled(context, a))
            assertFalse(AlertConsent.enabled(context, b))
            vault.removeClosed(a)
            assertFalse(AlertConsent.enabled(context, a))
        } finally {
            vault.removeClosed(a)
            vault.removeClosed(b)
        }
    }
}
