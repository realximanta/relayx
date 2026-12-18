package com.relayx.app.ui.settings

import org.junit.Assert.*
import org.junit.Test

class QuickGlyphTest {
    @Test fun shortcutUnicodeIsIndependentOfRenderer() {
        val expected = listOf(listOf(0x1f642), listOf(0x2764, 0xfe0f), listOf(0x1f44d), listOf(0x1f389), listOf(0x1f64f))
        assertEquals(expected, QuickGlyph.entries.map { it.text.codePoints().toArray().toList() })
    }
    @Test fun everyShortcutHasAnUnambiguousSpokenName() {
        assertTrue(QuickGlyph.entries.all { it.description.isNotBlank() && it.description != it.text })
        assertEquals(QuickGlyph.entries.size, QuickGlyph.entries.map { it.description }.toSet().size)
    }
}
