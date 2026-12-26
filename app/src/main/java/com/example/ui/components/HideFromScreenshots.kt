package com.example.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import java.util.WeakHashMap

/** Keeps the window out of screenshots, screen recordings and the recent-apps preview while this is shown. */
@Composable
fun HideFromScreenshots() {
    val window = LocalContext.current.findWindow() ?: return
    DisposableEffect(window) {
        SecureWindows.hold(window)
        onDispose { SecureWindows.release(window) }
    }
}

/** Several screens can ask at once; the window opens up again only after the last one has gone. */
private object SecureWindows {
    private val holds = WeakHashMap<Window, Int>()

    fun hold(window: Window) {
        holds[window] = (holds[window] ?: 0) + 1
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun release(window: Window) {
        val left = (holds[window] ?: 1) - 1
        if (left > 0) { holds[window] = left; return }
        holds.remove(window)
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

private tailrec fun Context.findWindow(): Window? = when (this) {
    is Activity -> window
    is ContextWrapper -> baseContext.findWindow()
    else -> null
}
