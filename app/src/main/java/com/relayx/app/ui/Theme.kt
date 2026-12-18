package com.relayx.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import com.relayx.app.appearance.AccentPalette
import com.relayx.app.appearance.AndroidAppearance
import com.relayx.app.appearance.AppearanceMode
import com.relayx.app.appearance.AppearanceStore

internal val LocalAppearanceStore = staticCompositionLocalOf<AppearanceStore> { error("No RelayTheme") }

private fun rgb(value: Int) = Color(value or 0xFF000000.toInt())

/** Blend two opaque sRGB swatches to keep secondary roles within the chosen accent family. */
private fun mix(a: Int, b: Int, weight: Int): Color {
    fun channel(shift: Int) =
        (((a ushr shift and 255) * (100 - weight) + (b ushr shift and 255) * weight + 50) / 100) shl shift
    return rgb(channel(16) or channel(8) or channel(0))
}

private fun scheme(accent: AccentPalette, dark: Boolean, amoled: Boolean): androidx.compose.material3.ColorScheme {
    val ink = if (dark) accent.darkRgb else accent.lightRgb
    val alternate = if (dark) accent.lightRgb else accent.darkRgb
    val surface = if (dark) { if (amoled) 0x000000 else 0x121416 } else 0xFBFAF9
    val container = mix(ink, if (dark) 0x000000 else 0xFFFFFF, if (dark) 77 else 84)
    val onContainer = mix(ink, if (dark) 0xFFFFFF else 0x000000, 60)
    val background = rgb(surface)
    val onBackground = rgb(if (dark) 0xE8EAEC else 0x191B1E)
    val onAccent = if (dark) rgb(0x101314) else Color.White
    val elevation = if (dark) 0xFFFFFF else 0x000000
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = rgb(ink), onPrimary = onAccent, primaryContainer = container, onPrimaryContainer = onContainer,
        secondary = mix(ink, if (dark) 0xFFFFFF else 0x000000, 22), onSecondary = onAccent,
        secondaryContainer = container, onSecondaryContainer = onContainer,
        tertiary = mix(ink, if (dark) 0xFFFFFF else 0x000000, 38), onTertiary = onAccent,
        tertiaryContainer = container, onTertiaryContainer = onContainer,
        inversePrimary = rgb(alternate), inverseSurface = onBackground, inverseOnSurface = background,
        background = background, onBackground = onBackground, surface = background, onSurface = onBackground,
        surfaceTint = rgb(ink), surfaceBright = if (dark) mix(surface, elevation, 16) else Color.White,
        surfaceDim = if (dark) background else mix(surface, elevation, 12),
        surfaceContainerLowest = if (dark) Color.Black else Color.White,
        surfaceContainerLow = mix(surface, elevation, 3), surfaceContainer = mix(surface, elevation, 6),
        surfaceContainerHigh = mix(surface, elevation, 9), surfaceContainerHighest = mix(surface, elevation, 13),
        surfaceVariant = mix(surface, elevation, 10), onSurfaceVariant = rgb(if (dark) 0xBDC7C8 else 0x465051),
        outline = rgb(if (dark) 0x909B9C else 0x687374), outlineVariant = rgb(if (dark) 0x41494A else 0xBAC4C4)
    )
}

private tailrec fun Context.activityOrNull(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> if (baseContext !== this) baseContext.activityOrNull() else null
    else -> null
}

@Composable
internal fun RelayTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { AndroidAppearance.store(context) }
    val selection by store.settings.collectAsState()
    val dark = selection.mode.isDark(isSystemInDarkTheme())
    val amoled = selection.mode == AppearanceMode.AMOLED
    val colors = remember(selection.accent, dark, amoled) { scheme(selection.accent, dark, amoled) }
    val baseDensity = LocalDensity.current
    val density = remember(baseDensity, selection.textSize) {
        val scale = selection.textSize.multiplier
        if (scale == 1f) baseDensity else Density(baseDensity.density, baseDensity.fontScale * scale)
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            context.activityOrNull()?.let { activity ->
                val bars = WindowCompat.getInsetsController(activity.window, view)
                bars.isAppearanceLightStatusBars = !dark
                bars.isAppearanceLightNavigationBars = !dark
            }
        }
    }
    CompositionLocalProvider(LocalAppearanceStore provides store, LocalDensity provides density) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}
