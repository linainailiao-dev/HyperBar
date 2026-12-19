package com.hyperlyric.status.customclock.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

/** Material3 1.3 chooses dark icons from system night mode on its own window.
 * The area above a light sheet is still the dark blueprint. Never target the Activity. */
@Composable
internal fun ClockDialogStatusBar(fullscreen: Boolean) {
    if (!fullscreen) return
    val view = LocalView.current
    val window = remember(view) {
        generateSequence(view.parent) { it.parent }
            .filterIsInstance<DialogWindowProvider>()
            .firstOrNull()?.window
    } ?: return

    DisposableEffect(window, view) {
        val controller = WindowCompat.getInsetsController(window, view)
        val restore = useCanvasStatusIcons(
            darkIcons = controller.isAppearanceLightStatusBars,
            setDarkIcons = { controller.isAppearanceLightStatusBars = it }
        )
        onDispose { restore() }
    }
}

// Android calls dark foreground icons “light status bars”. Leave navigation bars alone.
internal fun useCanvasStatusIcons(darkIcons: Boolean, setDarkIcons: (Boolean) -> Unit): () -> Unit {
    if (!darkIcons) return {}
    setDarkIcons(false)
    return { setDarkIcons(true) }
}
