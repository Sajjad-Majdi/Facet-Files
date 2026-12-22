package com.sm.ganjeh.design

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** False inside a pane that is kept alive but not on screen: looping motion and polling must rest. */
val LocalOnScreen = compositionLocalOf { true }

/**
 * A page over the whole window (search, settings, text reader). Rises from below, follows the back gesture, leaves the same way.
 * Its own bars float over it: the page has a fresh [Shell] and [Backdrop]. Close it from inside with `LocalClose.current()`.
 */
@Composable
fun FullPage(onClose: () -> Unit, content: @Composable () -> Unit) = Over {
    val t = remember { Animatable(0f) }
    val drag = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(onClose)
    var leaving by remember { mutableStateOf(false) }
    fun leave() { if (!leaving) { leaving = true; scope.launch { t.animateTo(0f, M.settle()); done() } } }
    LaunchedEffect(Unit) { t.animateTo(1f, M.settle()) }
    PredictiveBackHandler { flow ->
        try { flow.collect { drag.snapTo(it.progress) }; leave() } catch (e: CancellationException) { drag.animateTo(0f, M.move()) }
    }
    val shell = remember { Shell() }
    val back = rememberBackdrop()
    val p = C
    Sides(p.bg)
    CompositionLocalProvider(LocalClose provides ::leave, LocalShell provides shell, LocalBackdrop provides back) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val v = t.value
                translationY = (1f - v) * size.height * .18f + drag.value * 60.dp.toPx()
                alpha = (v * 1.5f - .1f).coerceIn(0f, 1f)
                scaleX = 1f - .06f * drag.value; scaleY = scaleX
                if (drag.value > 0f) { clip = true; shape = S.shapeSheet }
            }.pointerInput(Unit) { detectTapGestures { } }.backdrop(back, p.bg).drawBehind { drawRect(p.bg) },
        ) {
            // glass inside of the page must not look at the layer it is part of: it would draw itself for ever
            CompositionLocalProvider(LocalBackdrop provides null, content = content)
        }
    }
}
