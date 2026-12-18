package com.relayx.app.releaseqa

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.relayx.app.appearance.AccentPalette
import com.relayx.app.appearance.AndroidAppearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * Launch the app's real exported launcher on the disposable test install.
 * No account is created, no credentials are entered and no Telegram request is issued.
 * Refuse to open an existing session rather than clearing or altering anyone's account.
 */
class ReleaseNavigationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    private fun launch(): ActivityScenario<Activity> {
        val index = context.getSharedPreferences("relayx-account-index", Context.MODE_PRIVATE)
        val privateAccounts = File(context.noBackupFilesDir, "telegram-accounts")
        check(index.getStringSet("ids", emptySet()).isNullOrEmpty() &&
            (!privateAccounts.exists() || privateAccounts.listFiles()?.isEmpty() == true)) {
            "Run on a fresh disposable test install; existing session storage was not touched."
        }
        val intent = requireNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        return ActivityScenario.launch(intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun assertSignedOutHome() {
        compose.onNodeWithText("Open chats").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Switch account").assertIsNotEnabled()
        compose.onNodeWithText("My profile").assertDoesNotExist()
        compose.onNodeWithText("Developer tools").assertDoesNotExist()
    }

    @Test fun signedOutHomeAndWallpaperRemainGatedAfterSystemBackAndRecreation() {
        launch().use { scenario ->
            assertSignedOutHome()
            compose.onNodeWithText("Appearance").performScrollTo().performClick()
            compose.onNodeWithText("Sign in to choose a wallpaper for your chats.").performScrollTo().assertIsDisplayed()
            scenario.recreate()
            compose.onNodeWithText("Sign in to choose a wallpaper for your chats.").performScrollTo().assertIsDisplayed()
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            assertSignedOutHome()
        }
    }

    @Test fun selectedAccentSurvivesClosingAndRelaunchingTheActualApp() {
        val store = AndroidAppearance.store(context)
        val old = store.settings.value.accent
        val next = if (old == AccentPalette.BLUE) AccentPalette.PLUM else AccentPalette.BLUE
        val selection = "appearance:accent:" + next.name
        try {
            launch().use {
                compose.onNodeWithText("Appearance").performScrollTo().performClick()
                compose.onNodeWithTag(selection).performScrollTo().performClick().assertIsSelected()
                assertEquals(next, store.settings.value.accent)
            }
            // A new launcher task, not Activity.recreate and not a claim of process-death coverage.
            launch().use {
                assertSignedOutHome()
                compose.onNodeWithText("Appearance").performScrollTo().performClick()
                compose.onNodeWithTag(selection).performScrollTo().assertIsSelected()
                assertTrue(context.getSharedPreferences("relayx.appearance.v1", Context.MODE_PRIVATE)
                    .getString("accent", null) == next.id)
            }
        } finally {
            store.setAccent(old)
        }
    }
}
