package com.relayx.app.ui.settings

/** Strictly a composer shortcut, never a message parser or an entity rewrite. */
internal enum class QuickGlyph(val text: String, val description: String) {
    SMILE("🙂", "Slightly smiling face"), HEART("❤️", "Red heart"), THUMBS_UP("👍", "Thumbs up"),
    PARTY("🎉", "Party popper"), THANKS("🙏", "Folded hands")
}
