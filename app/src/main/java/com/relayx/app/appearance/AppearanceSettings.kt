package com.relayx.app.appearance

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Stable storage values are separate from enum names and user-facing labels. */
internal enum class AppearanceMode(val id: String, val label: String) {
    SYSTEM("system", "Follow system"), LIGHT("light", "Light"), DARK("dark", "Dark"), AMOLED("amoled", "AMOLED black");

    fun isDark(systemDark: Boolean) = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK, AMOLED -> true
    }
}

/** Only reviewed foreground/background pairs may be selected, not arbitrary low-contrast RGB values. */
internal enum class AccentPalette(val id: String, val label: String, val lightRgb: Int, val darkRgb: Int) {
    JADE("jade", "Jade", 0x006B58, 0x80E1CA),
    BLUE("blue", "Sapphire", 0x195EA5, 0xA6CAFF),
    PLUM("plum", "Plum", 0x75438E, 0xE4B3FF),
    AMBER("amber", "Amber", 0x794E00, 0xF9C368)
}

internal enum class TextSize(val id: String, val label: String, val multiplier: Float) {
    SYSTEM("system", "Device default", 1f), LARGE("large", "Larger", 1.12f), LARGER("larger", "Largest", 1.25f)
}

internal data class AppearanceSettings(
    val mode: AppearanceMode = AppearanceMode.SYSTEM,
    val accent: AccentPalette = AccentPalette.JADE,
    val textSize: TextSize = TextSize.SYSTEM,
    val reduceMotion: Boolean = false,
    val useTwemojiShortcuts: Boolean = false
) {
    fun encode(): Map<String, String> = mapOf("mode" to mode.id, "accent" to accent.id, "text" to textSize.id,
        "reduceMotion" to reduceMotion.toString(), "twemoji" to useTwemojiShortcuts.toString())

    companion object {
        fun decode(values: Map<String, *>): AppearanceSettings = AppearanceSettings(
            AppearanceMode.entries.firstOrNull { it.id == values["mode"] } ?: AppearanceMode.SYSTEM,
            AccentPalette.entries.firstOrNull { it.id == values["accent"] } ?: AccentPalette.JADE,
            TextSize.entries.firstOrNull { it.id == values["text"] } ?: TextSize.SYSTEM,
            values["reduceMotion"] == "true",
            values["twemoji"] == "true"
        )
    }
}

internal interface AppearancePersistence {
    fun read(): Map<String, *>
    fun write(values: Map<String, String>)
}

/** This store contains only presentation choices; no account identifier, chat or session data. */
internal class AppearanceStore(private val persistence: AppearancePersistence) {
    private val current = MutableStateFlow(AppearanceSettings.decode(persistence.read()))
    val settings: StateFlow<AppearanceSettings> = current.asStateFlow()

    fun setMode(mode: AppearanceMode) = update { it.copy(mode = mode) }
    fun setAccent(accent: AccentPalette) = update { it.copy(accent = accent) }
    fun setTextSize(textSize: TextSize) = update { it.copy(textSize = textSize) }
    fun setReduceMotion(enabled: Boolean) = update { it.copy(reduceMotion = enabled) }
    fun setUseTwemojiShortcuts(enabled: Boolean) = update { it.copy(useTwemojiShortcuts = enabled) }
    fun reset() = update { AppearanceSettings() }

    @Synchronized
    private fun update(change: (AppearanceSettings) -> AppearanceSettings) {
        val before = current.value
        val next = change(before)
        if (before == next) return
        persistence.write(next.encode())
        current.value = next
    }
}
