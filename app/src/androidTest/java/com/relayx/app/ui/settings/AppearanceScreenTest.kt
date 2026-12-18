package com.relayx.app.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.relayx.app.appearance.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Production UI and store; an isolated in-memory preference backend leaves real settings untouched. */
class AppearanceScreenTest {
    @get:Rule val compose = createComposeRule()
    @Test fun controlsAreSelectableAndResetRestoresDefaults() {
        val store = AppearanceStore(object : AppearancePersistence {
            private var saved: Map<String, String> = emptyMap()
            override fun read(): Map<String, *> = saved
            override fun write(values: Map<String, String>) { saved = values }
        })
        var backedOut = false
        compose.setContent { MaterialTheme { AppearanceContent(store, { backedOut = true }) {} } }
        compose.onNodeWithTag("appearance:mode:AMOLED").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag("appearance:accent:PLUM").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag("appearance:text:LARGER").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Reduce motion").performScrollTo().performClick().assertIsOn()
        compose.onNodeWithText("Use Twemoji artwork").performScrollTo().performClick().assertIsOn()
        compose.runOnIdle {
            assertEquals(AppearanceSettings(AppearanceMode.AMOLED, AccentPalette.PLUM, TextSize.LARGER, true, true), store.settings.value)
        }
        compose.onNodeWithText("Reset appearance").performScrollTo().performClick().assertIsNotEnabled()
        compose.runOnIdle { assertEquals(AppearanceSettings(), store.settings.value) }
        compose.onNodeWithText("Back").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(true, backedOut) }
    }

    @Test fun systemAndLicensedGlyphInsertIdenticalUnicodeAndHonorDisabledState() {
        val artwork = mutableStateOf(false)
        val enabled = mutableStateOf(true)
        var output = ""
        compose.setContent { MaterialTheme { ShortcutButtons(artwork.value, enabled.value) { output += it } } }
        compose.onNodeWithContentDescription("Red heart").performClick()
        compose.runOnIdle { artwork.value = true }
        compose.onNodeWithContentDescription("Red heart").assertHasClickAction().performClick()
        compose.runOnIdle { assertEquals("❤️❤️", output); enabled.value = false }
        compose.onNodeWithContentDescription("Red heart").assertIsNotEnabled()
    }
}
