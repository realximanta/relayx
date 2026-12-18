package com.relayx.app.appearance

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.relayx.app.ui.LocalAppearanceStore
import com.relayx.app.ui.RelayTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AppearanceThemeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun changingAppearanceRecomposesMaterialRolesAndRespectsDeviceTextSize() {
        lateinit var store: AppearanceStore
        var baseScale = 0f
        var observedScale = 0f
        compose.setContent {
            val outerScale = LocalDensity.current.fontScale
            RelayTheme {
                val currentStore = LocalAppearanceStore.current
                val innerScale = LocalDensity.current.fontScale
                SideEffect { store = currentStore; baseScale = outerScale; observedScale = innerScale }
                val colors = MaterialTheme.colorScheme
                Text("background=${colors.background.toArgb()} primary=${colors.primary.toArgb()}")
            }
        }
        val before = compose.runOnIdle { store.settings.value }
        try {
            compose.runOnIdle {
                store.setMode(AppearanceMode.AMOLED)
                store.setAccent(AccentPalette.BLUE)
                store.setTextSize(TextSize.LARGER)
            }
            val blue = Color(AccentPalette.BLUE.darkRgb or 0xFF000000.toInt()).toArgb()
            compose.onNodeWithText("background=${Color.Black.toArgb()} primary=$blue").assertExists()
            compose.runOnIdle { assertEquals(baseScale * TextSize.LARGER.multiplier, observedScale, .001f) }
            compose.runOnIdle {
                store.setMode(AppearanceMode.LIGHT)
                store.setTextSize(TextSize.SYSTEM)
            }
            val lightBg = Color(0xFFFBFAF9).toArgb()
            val blueLight = Color(AccentPalette.BLUE.lightRgb or 0xFF000000.toInt()).toArgb()
            compose.onNodeWithText("background=$lightBg primary=$blueLight").assertExists()
            compose.runOnIdle { assertEquals(baseScale, observedScale, .001f) }
        } finally {
            compose.runOnIdle {
                store.setMode(before.mode)
                store.setAccent(before.accent)
                store.setTextSize(before.textSize)
            }
        }
    }
}
