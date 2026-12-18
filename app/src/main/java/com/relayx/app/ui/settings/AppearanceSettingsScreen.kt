package com.relayx.app.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.relayx.app.appearance.*
import com.relayx.app.ui.LocalAppearanceStore
import com.relayx.app.wallpaper.WallpaperChooser

/** Device-wide appearance is available before login. Wallpapers are private to an account. */
@Composable
internal fun AppearanceSettingsScreen(accountId: String?, onBack: () -> Unit) {
    val store = LocalAppearanceStore.current
    AppearanceContent(store, onBack) {
        if (accountId != null) WallpaperChooser(accountId)
        else Text("Sign in to choose a wallpaper for your chats.")
    }
}

@Composable
internal fun AppearanceContent(store: AppearanceStore, onBack: () -> Unit, wallpaper: @Composable () -> Unit) {
    val s by store.settings.collectAsState()
    Column(
        Modifier.fillMaxSize().semantics { paneTitle = "Appearance" }.verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TextButton(onClick = onBack) { Text("Back") }
        Text("Appearance", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
        Text("Changes apply on this device. They don’t change how other people see your messages.",
            style = MaterialTheme.typography.bodyMedium)
        Section("Theme")
        Choices("mode", AppearanceMode.entries, s.mode, { it.label }, store::setMode)
        Section("Accent color")
        Choices("accent", AccentPalette.entries, s.accent, { it.label }, store::setAccent)
        Section("Text size")
        Text("Larger sizes build on your Android text size.", style = MaterialTheme.typography.bodySmall)
        Choices("text", TextSize.entries, s.textSize, { it.label }, store::setTextSize)
        Section("Motion")
        Toggle("Reduce motion", "Skip animated screen and account transitions.", s.reduceMotion, store::setReduceMotion)
        Section("Emoji shortcuts")
        Toggle("Use Twemoji artwork", "Changes the five quick emoji buttons in Tools. Typed and sent messages keep their original Unicode.",
            s.useTwemojiShortcuts, store::setUseTwemojiShortcuts)
        Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickGlyph.entries.forEach { ShortcutGlyph(it, s.useTwemojiShortcuts) }
        }
        Text("Twemoji artwork © Twitter, Inc. and other contributors. Unmodified, CC BY 4.0. github.com/twitter/twemoji · creativecommons.org/licenses/by/4.0/",
            style = MaterialTheme.typography.bodySmall)
        Section("Chat wallpaper")
        wallpaper()
        HorizontalDivider()
        OutlinedButton(onClick = store::reset, enabled = s != AppearanceSettings()) { Text("Reset appearance") }
        Text("Resets theme, accents, text, motion and emoji shortcuts. Wallpapers stay unchanged.",
            style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun Section(title: String) {
    HorizontalDivider()
    Text(title, Modifier.padding(top = 6.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun <T : Enum<T>> Choices(key: String, options: List<T>, current: T, label: (T) -> String, select: (T) -> Unit) {
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        options.forEach { value ->
            Row(Modifier.fillMaxWidth().testTag("appearance:$key:${value.name}")
                .selectable(value == current, role = Role.RadioButton) { select(value) }
                .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(value == current, onClick = null)
                Text(label(value))
            }
        }
    }
}

@Composable
private fun Toggle(title: String, explanation: String, checked: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = set)
        .heightIn(min = 48.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(explanation, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
