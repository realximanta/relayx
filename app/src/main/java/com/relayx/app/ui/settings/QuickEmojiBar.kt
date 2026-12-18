package com.relayx.app.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.relayx.app.R
import com.relayx.app.ui.LocalAppearanceStore

@Composable
internal fun QuickEmojiBar(enabled: Boolean, insert: (String) -> Unit) {
    val s by LocalAppearanceStore.current.settings.collectAsState()
    ShortcutButtons(s.useTwemojiShortcuts, enabled, insert)
}

@Composable
internal fun ShortcutButtons(useArtwork: Boolean, enabled: Boolean, insert: (String) -> Unit) {
    // Keep 48dp targets. A narrow window can scroll instead of shrinking buttons.
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        QuickGlyph.entries.forEach { glyph ->
            TextButton(onClick = { insert(glyph.text) }, enabled = enabled,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp), contentPadding = PaddingValues(4.dp)) {
                ShortcutGlyph(glyph, useArtwork)
            }
        }
    }
}

@Composable
internal fun ShortcutGlyph(glyph: QuickGlyph, useArtwork: Boolean) {
    if (!useArtwork) {
        Text(glyph.text, Modifier.clearAndSetSemantics { contentDescription = glyph.description })
        return
    }
    val id = when(glyph) {
        QuickGlyph.SMILE -> R.drawable.relay_emoji_1f642
        QuickGlyph.HEART -> R.drawable.relay_emoji_2764
        QuickGlyph.THUMBS_UP -> R.drawable.relay_emoji_1f44d
        QuickGlyph.PARTY -> R.drawable.relay_emoji_1f389
        QuickGlyph.THANKS -> R.drawable.relay_emoji_1f64f
    }
    Image(painterResource(id), glyph.description, Modifier.size(24.dp))
}
