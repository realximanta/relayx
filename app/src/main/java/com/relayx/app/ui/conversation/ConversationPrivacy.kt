package com.relayx.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

private tailrec fun Context.hostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.hostActivity()
    else -> null
}

/** The screenshot flag and visibility gate apply to the whole thread, not just protected rows.
 * Nothing is marked read when the activity is backgrounded or another window covers the chat. */
@Composable
internal fun privateConversationIsVisible(): Boolean {
    val activity = LocalContext.current.hostActivity()
    val window = activity?.window
    DisposableEffect(window) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val wasSecure = ((window?.attributes?.flags ?: 0) and flag) != 0
        window?.addFlags(flag)
        onDispose { if (!wasSecure) window?.clearFlags(flag) }
    }
    val view = LocalView.current
    val lifecycle = (activity as? ComponentActivity)?.lifecycle
    var resumed by remember(lifecycle) { mutableStateOf(lifecycle?.currentState == Lifecycle.State.RESUMED) }
    var focused by remember(view) { mutableStateOf(view.hasWindowFocus()) }
    DisposableEffect(view, lifecycle) {
        val observer = LifecycleEventObserver { _, _ -> resumed = lifecycle?.currentState == Lifecycle.State.RESUMED }
        val focus = ViewTreeObserver.OnWindowFocusChangeListener { focused = it }
        lifecycle?.addObserver(observer)
        view.viewTreeObserver.addOnWindowFocusChangeListener(focus)
        onDispose {
            lifecycle?.removeObserver(observer)
            if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(focus)
        }
    }
    return resumed && focused
}
