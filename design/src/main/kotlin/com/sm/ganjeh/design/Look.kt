package com.sm.ganjeh.design

import android.app.Activity
import android.content.res.Configuration
import android.view.View
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.animation.animateColorAsState
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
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

/** The strips beside the content (system buttons or a camera hole at the side when the phone lies): who is on top says their colour. Every window has its own. */
private val LocalSides = compositionLocalOf { androidx.compose.runtime.mutableStateListOf<Pair<Any, Color>>() }

/** The strips take [color] as long as this is on screen. */
@Composable
fun Sides(color: Color) {
    val me = remember { Any() }
    val sides = LocalSides.current
    DisposableEffect(me, color) {
        val i = sides.indexOfFirst { it.first === me }
        if (i < 0) sides.add(me to color) else sides[i] = me to color
        onDispose { }
    }
    DisposableEffect(me) { onDispose { sides.removeAll { it.first === me } } }
}

/** Root of every window: content runs in the direction of the language (see [Reads] and [Hands]), colours of [pane], right icon colour in the system bars. */
@Composable
fun Look(pane: Int, content: @Composable () -> Unit) {
    val dark = isDark()
    val view = LocalView.current
    LaunchedEffect(dark) {
        (view.context as? Activity)?.window?.let { WindowCompat.getInsetsController(it, view).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark } }
    }
    val first = panePalette(pane, dark).bg
    val sides = remember { androidx.compose.runtime.mutableStateListOf<Pair<Any, Color>>() }
    val side = animateColorAsState(sides.lastOrNull()?.second ?: first, M.color, label = "")
    LaunchedEffect(side) {
        val v = (view.context as? Activity)?.findViewById<View>(android.R.id.content) ?: return@LaunchedEffect
        snapshotFlow { side.value }.collect { v.setBackgroundColor(it.toArgb()) }
    }
    CompositionLocalProvider(LocalSides provides sides) { Reads { Tint(panePalette(pane, dark), content) } }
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
    // the activity library turns the veil on again after every change of the configuration, also when the insets stay the same
    addOnConfigurationChangedListener { window.isNavigationBarContrastEnforced = false; window.decorView.post { window.isNavigationBarContrastEnforced = false } }
    // System buttons and a camera hole at the side take their place here, once for everything: pages, menus, sheets and players start beside them.
    // What is below learns only of the insets above and under it.
    ViewCompat.setOnApplyWindowInsetsListener(findViewById<View>(android.R.id.content)) { v, i ->
        window.isNavigationBarContrastEnforced = false
        val s = i.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())
        if (v.paddingLeft != s.left || v.paddingRight != s.right) v.setPadding(s.left, 0, s.right, 0)
        if (s.left == 0 && s.right == 0) i else WindowInsetsCompat.Builder(i).apply {
            for (t in intArrayOf(WindowInsetsCompat.Type.navigationBars(), WindowInsetsCompat.Type.statusBars())) {
                val a = i.getInsets(t)
                val b = i.getInsetsIgnoringVisibility(t)
                setInsets(t, Insets.of(0, a.top, 0, a.bottom))
                setInsetsIgnoringVisibility(t, Insets.of(0, b.top, 0, b.bottom))
            }
        }.build()
    }
}
