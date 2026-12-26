package com.sm.ganjeh.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long the finger stays on a button that wipes without a second question. */
private const val HOLD = 2000

/**
 * The two answers where one of them can not be taken back. They never look alike, so the eye need not read to tell them apart: the
 * safe one is a filled pill, the one that wipes is a squared frame in red. The wipe stands at the left, the safe one at the right.
 * [hold] = nothing else will ask, so the wipe wants the finger to stay; a tap only says so.
 */
@Composable
fun SafeOrWipe(
    safe: String, safeIcon: Icon, onSafe: () -> Unit, wipe: String, onWipe: () -> Unit, modifier: Modifier = Modifier, hold: Boolean = true,
) = Hands {
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Wipe(wipe, onWipe, Modifier.weight(1f), hold = hold)
        Btn(safe, onSafe, Modifier.weight(1.25f).height(52.dp), icon = safeIcon)
    }
}

/** A squared red button that deletes for good; with [hold], the finger stays on it for [HOLD] ms so no second question is needed. */
@Composable
fun Wipe(text: String, onWipe: () -> Unit, modifier: Modifier = Modifier, hold: Boolean = true, height: Dp = 52.dp) {
    val p = C
    val act by rememberUpdatedState(onWipe)
    val buzz = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var held by remember { mutableFloatStateOf(0f) }
    // a tap on a button that wants to be held: the words say what to do
    var told by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val words = if (told) tr("نگه دارید", "Press and hold") else text
    val press = if (!hold) Modifier.tap(10.dp, .04f, onClick = onWipe) else Modifier
        .semantics {
            role = Role.Button
            // a screen reader holds with its own gesture
            onLongClick(text) { act(); true }
        }
        .pointerInput(Unit) {
            var hint: Job? = null
            awaitEachGesture {
                awaitFirstDown().consume()
                hint?.cancel()
                told = false
                var done = false
                // counted on the clock: a phone with its animations switched off must wait just as long
                val run = scope.launch {
                    val start = withFrameMillis { it }
                    while (held < 1f) held = withFrameMillis { ((it - start) / HOLD.toFloat()).coerceAtMost(1f) }
                    done = true
                    buzz.performHapticFeedback(HapticFeedbackType.LongPress)
                    act()
                }
                var up = false
                // also when the gesture itself is taken away: nothing may be wiped without the finger
                try {
                    up = waitForUpOrCancellation()?.also { it.consume() } != null
                } finally {
                    if (!done) { run.cancel(); held = 0f }
                }
                if (!done && up) hint = scope.launch { told = true; delay(1500); told = false }
            }
        }
    Row(
        modifier.height(height).clip(shape).drawBehind { if (held > 0f) drawRect(p.danger, size = Size(size.width * held, size.height)) }
            .border(1.5.dp, p.danger, shape).then(press).padding(horizontal = if (height < 46.dp) 12.dp else 10.dp),
        Arrangement.spacedBy(if (height < 46.dp) 6.dp else 8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        val ink = if (held > .5f) p.onDanger else p.danger
        Glyph(Ic.trash, size = if (height < 46.dp) 17.dp else 20.dp, color = ink)
        FitTxt(words, Modifier.weight(1f, false), T.strong, ink)
    }
}

/**
 * A few views side by side in the head of a page, the present one lit: one tap changes it and what is chosen is seen without opening
 * anything. [cell] draws one of them in the given ink.
 */
@Composable
fun <T> ViewSwitch(all: List<T>, now: T, label: (T) -> String, onPick: (T) -> Unit, modifier: Modifier = Modifier, cell: @Composable (T, Color) -> Unit) {
    val p = C
    Row(modifier.clip(S.shapePill).background(p.card).border(1.dp, p.line, S.shapePill).padding(3.dp)) {
        for (x in all) {
            val on = x == now
            val bg by animateColorAsState(if (on) p.soft else p.soft.copy(alpha = 0f), M.color, label = "")
            Box(
                Modifier.tap(S.pill, .06f, label = label(x), role = Role.Tab) { if (!on) onPick(x) }.semantics { selected = on }.clip(S.shapePill)
                    .drawBehind { drawRect(bg) }.height(32.dp).widthIn(min = 38.dp).padding(horizontal = 8.dp),
                Alignment.Center,
            ) { cell(x, if (on) p.onSoft else p.dim) }
        }
    }
}
