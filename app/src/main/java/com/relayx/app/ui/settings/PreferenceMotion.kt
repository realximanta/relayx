package com.relayx.app.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/**
 * Replace the old panel immediately, then fade *only the incoming* panel. An outgoing account's
 * phone number or login fields must not linger during a transition. Compose also respects the
 * Android animator duration scale; a local opt-out never turns system animations back on.
 */
@Composable
internal fun <T> PreferenceMotion(target: T, reduced: Boolean, content: @Composable (T) -> Unit) {
    key(target) {
        val alpha = remember { Animatable(1f) }
        LaunchedEffect(reduced) {
            if (reduced) alpha.snapTo(1f) else {
                alpha.snapTo(.82f)
                alpha.animateTo(1f, tween(durationMillis = 120))
            }
        }
        Box(if (reduced) Modifier else Modifier.graphicsLayer { this.alpha = alpha.value }) {
            content(target)
        }
    }
}
