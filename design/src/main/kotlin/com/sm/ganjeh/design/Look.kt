package com.sm.ganjeh.design

import android.app.Activity
import android.content.res.Configuration
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Prefs

@Composable
fun isDark(): Boolean {
    val t by Prefs.theme.flow.collectAsStateWithLifecycle()
    return when (t) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
}

/** The colours of a pane under the present settings. */
@Composable
fun panePalette(pane: Int, dark: Boolean = isDark()): Palette {
    val one by Prefs.colour.flow.collectAsStateWithLifecycle()
    val hue = if (one in oneHues.indices) oneHues[one] else Pane.hues[pane]
    return remember(hue, dark) { Palette.of(hue, dark) }
}

/** Root of every window: layout never mirrored, colours of [pane], right icon colour in the system bars. */
@Composable
fun Look(pane: Int, content: @Composable () -> Unit) {
    val dark = isDark()
    val view = LocalView.current
    LaunchedEffect(dark) {
        (view.context as? Activity)?.window?.let { WindowCompat.getInsetsController(it, view).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark } }
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Tint(panePalette(pane, dark), content) }
}

/**
 * Sets up an activity window for [Look]: drawn behind the system bars, no veil under the buttons. Call before setContent.
 */
fun androidx.activity.ComponentActivity.wideWindow() {
    // our own theme decides, not the one of the phone (activity-compose asks again after every change of the configuration)
    val style = SystemBarStyle.auto(0, 0) { r ->
        when (Prefs.theme.value) { 1 -> false; 2 -> true; else -> r.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES }
    }
    enableEdgeToEdge(style, style)
    window.isNavigationBarContrastEnforced = false
}
