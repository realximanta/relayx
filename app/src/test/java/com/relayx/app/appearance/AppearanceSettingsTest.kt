package com.relayx.app.appearance

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.pow

class AppearanceSettingsTest {
    private class Memory : AppearancePersistence {
        var values: Map<String, *> = emptyMap<String, String>()
        var writes = 0
        override fun read() = values
        override fun write(values: Map<String, String>) { this.values = values; writes++ }
    }

    @Test fun defaultsFollowDeviceRatherThanOverrideIt() {
        val fresh = AppearanceStore(Memory()).settings.value
        assertEquals(AppearanceMode.SYSTEM, fresh.mode)
        assertFalse(fresh.mode.isDark(false))
        assertTrue(fresh.mode.isDark(true))
        assertEquals(1f, fresh.textSize.multiplier, 0f)
    }

    @Test fun explicitModesDoNotChangeWithSystem() {
        for (systemDark in listOf(true, false)) {
            assertFalse(AppearanceMode.LIGHT.isDark(systemDark))
            assertTrue(AppearanceMode.DARK.isDark(systemDark))
            assertTrue(AppearanceMode.AMOLED.isDark(systemDark))
        }
    }

    @Test fun eachFieldSurvivesStoreRecreation() {
        val storage = Memory()
        val store = AppearanceStore(storage)
        store.setMode(AppearanceMode.AMOLED)
        store.setAccent(AccentPalette.PLUM)
        store.setTextSize(TextSize.LARGER)
        store.setReduceMotion(true)
        store.setUseTwemojiShortcuts(true)
        assertEquals(AppearanceSettings(AppearanceMode.AMOLED, AccentPalette.PLUM, TextSize.LARGER, true, true),
            AppearanceStore(storage).settings.value)
        assertEquals(mapOf("mode" to "amoled", "accent" to "plum", "text" to "larger", "reduceMotion" to "true", "twemoji" to "true"), storage.values)
    }

    @Test fun corruptedOrFutureValuesFallBackIndependently() {
        val loaded = AppearanceSettings.decode(mapOf("mode" to 123, "accent" to "blue", "text" to "huge"))
        assertEquals(AppearanceSettings(accent = AccentPalette.BLUE), loaded)
        assertEquals(AppearanceSettings(), AppearanceSettings.decode(mapOf("unknown" to true)))
    }

    @Test fun resetAndUnchangedSelectionsAvoidExtraWrites() {
        val storage = Memory()
        val store = AppearanceStore(storage)
        store.reset()
        assertEquals(0, storage.writes)
        store.setAccent(AccentPalette.AMBER)
        store.setAccent(AccentPalette.AMBER)
        store.reset()
        assertEquals(2, storage.writes)
        assertEquals(AppearanceSettings(), AppearanceStore(storage).settings.value)
    }

    @Test fun storageRoundTripsAllAllowedCombinations() {
        for (mode in AppearanceMode.entries) for (accent in AccentPalette.entries) for (text in TextSize.entries) {
            for (reduceMotion in listOf(false, true)) for (twemoji in listOf(false, true)) {
                val selection = AppearanceSettings(mode, accent, text, reduceMotion, twemoji)
                assertEquals(selection, AppearanceSettings.decode(selection.encode()))
            }
        }
    }

    @Test fun allowedAccentTextPairsMeetContrastOnLightDarkAndBlack() {
        fun luminance(rgb: Int): Double {
            fun linear(shift: Int): Double {
                val s = ((rgb ushr shift) and 255) / 255.0
                return if (s <= .04045) s / 12.92 else ((s + .055) / 1.055).pow(2.4)
            }
            return .2126 * linear(16) + .7152 * linear(8) + .0722 * linear(0)
        }
        fun ratio(a: Int, b: Int): Double {
            val x = luminance(a); val y = luminance(b)
            return (maxOf(x, y) + .05) / (minOf(x, y) + .05)
        }
        for (accent in AccentPalette.entries) {
            assertTrue(accent.label, ratio(accent.lightRgb, 0xFFFFFF) >= 4.5)
            assertTrue(accent.label, ratio(accent.lightRgb, 0xFBFAF9) >= 4.5)
            assertTrue(accent.label, ratio(accent.darkRgb, 0x101314) >= 4.5)
            assertTrue(accent.label, ratio(accent.darkRgb, 0x121416) >= 4.5)
            assertTrue(accent.label, ratio(accent.darkRgb, 0x000000) >= 4.5)
        }
    }
}
