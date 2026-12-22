package com.sm.ganjeh.music

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.Music
import com.sm.ganjeh.core.Now
import com.sm.ganjeh.core.Waves
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.Lyrics
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.LocalOnScreen
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.tr
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlin.math.max

/**
 * The seek bar: the loudness picture of the song, grown out of a flat line. The finger seeks; the higher it goes the finer it gets, and the
 * picture zooms in with it. The bubble shows the time and, when the song has timed lyrics, the line that is sung there.
 */
@Composable
fun WaveBar(now: Now, lyrics: Lyrics?, modifier: Modifier = Modifier, height: Dp = 64.dp) {
    val p = C
    val song = now.song
    val seen = LocalOnScreen.current
    // one state for all songs: the gesture below keeps writing to it
    var pos by remember { mutableLongStateOf(Music.position()) }
    var total by remember { mutableLongStateOf(Music.duration()) }
    var held by remember { mutableStateOf(false) }
    val life = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(song, now.playing, seen, life) {
        // after a jump the player needs a moment until it tells the new place
        life.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                if (!held) { pos = Music.position(); total = Music.duration() }
                if (!seen) break
                delay(if (now.playing) 100 else 400)
            }
        }
    }

    val grow = remember { Animatable(0f) }
    var wave by remember { mutableStateOf(FloatArray(0)) }
    LaunchedEffect(song) {
        if (grow.value > 0f) grow.animateTo(0f, tween(120))
        val v = Waves.of(song) ?: return@LaunchedEffect
        wave = v
        grow.animateTo(1f, tween(440, easing = FastOutSlowInEasing))
        // the next one is read ahead, so its picture stands there with its cover
        Music.peekNext()?.let { Waves.of(it) }
    }

    var at by remember { mutableFloatStateOf(0f) }
    var rate by remember { mutableFloatStateOf(1f) }
    var anchor by remember { mutableFloatStateOf(0f) }
    val touch by animateFloatAsState(if (held) 1f else 0f, M.move(), label = "")
    val zoom by animateFloatAsState(if (held) when { rate >= 1f -> 1f; rate >= .5f -> 1.7f; rate >= .25f -> 3f; else -> 6f } else 1f, M.settle(), label = "")
    val buzz = LocalHapticFeedback.current
    val dur by rememberUpdatedState(total)

    fun part() = if (held) at else if (total > 0) (pos.toFloat() / total).coerceIn(0f, 1f) else 0f

    Column(modifier) {
        Box {
            Spacer(
                Modifier.fillMaxWidth().height(height)
                    .semantics {
                        contentDescription = tr("جای پخش", "Position")
                        progressBarRangeInfo = ProgressBarRangeInfo(part(), 0f..1f)
                        setProgress { Music.seek((it * dur).toLong()); true }
                    }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val d = awaitFirstDown()
                            d.consume()
                            val s = awaitHorizontalTouchSlopOrCancellation(d.id) { c, _ -> c.consume() }
                            if (s == null) {
                                // a tap jumps there
                                if (currentEvent.changes.all { !it.pressed } && dur > 0) { val f = (d.position.x / size.width).coerceIn(0f, 1f); pos = (f * dur).toLong(); Music.seek(pos) }
                                return@awaitEachGesture
                            }
                            // the finger takes the place under it, then moves it
                            at = (s.position.x / size.width).coerceIn(0f, 1f)
                            anchor = at
                            rate = 1f
                            held = true
                            buzz.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            var x = s.position.x
                            val ok = drag(s.id) { c ->
                                val r = Sums.rate(-c.position.y / density)
                                if (r != rate) { if (rate >= 1f) anchor = at; rate = r; buzz.performHapticFeedback(HapticFeedbackType.SegmentTick) }
                                at = (at + (c.position.x - x) / size.width * r).coerceIn(0f, 1f)
                                if (r >= 1f) anchor = at
                                x = c.position.x
                                c.consume()
                            }
                            if (ok && dur > 0) { pos = (at * dur).toLong(); Music.seek(pos) }
                            held = false
                        }
                    }
                    .drawBehind {
                        val bar = 3.dp.toPx()
                        val step = bar + 2.2.dp.toPx()
                        val n = (size.width / step).toInt().coerceAtLeast(1)
                        val f = part()
                        val g = grow.value
                        val z = zoom
                        // where the present place stands on screen: it stays under the thumb while the picture is large
                        val here = if (z > 1.001f) anchor + (f - anchor) * (1f / z).coerceIn(0f, 1f) else f
                        val bars = shaped(wave, n)
                        val low = 3.dp.toPx()
                        val tall = size.height - 6.dp.toPx()
                        val r = CornerRadius(bar / 2)
                        val left = (size.width - n * step + step - bar) / 2
                        val quiet = p.line
                        for (i in 0 until n) {
                            val x = (i + .5f) / n
                            val v = f + (x - here) / z
                            val up = ((g * 1.5f - x * .5f)).coerceIn(0f, 1f)
                            val e = up * up * (3 - 2 * up)
                            val h = if (v < 0f || v > 1f) low * .5f else low + (tall - low) * (if (z > 1.001f) Sums.at(bars, v) else bars[i]) * e
                            // the bar the song is in fills step by step
                            val fill = ((f - (v - .5f / n / z)) * n * z).coerceIn(0f, 1f)
                            val o = Offset(left + i * step, (size.height - h) / 2)
                            val s = Size(bar, h)
                            if (fill < 1f) drawRoundRect(quiet, o, s, r)
                            if (fill > 0f) drawRoundRect(p.accent, o, s, r, alpha = fill)
                        }
                        if (touch > .01f) {
                            val x = here * size.width
                            drawRoundRect(p.text, Offset(x - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height), r, alpha = touch.coerceIn(0f, 1f))
                        }
                    },
            )
            if (touch > .01f) {
                val ms = (at * total).toLong()
                val line = lyrics?.takeIf { it.synced }?.let { l -> l.lineAt(ms).let { i -> if (i >= 0) l.lines[i].substringBefore('\n') else "" } } ?: ""
                Column(
                    Modifier.layout { m, c ->
                        val b = m.measure(c.copy(minWidth = 0, minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity))
                        layout(c.maxWidth, 0) { b.place((at * c.maxWidth - b.width / 2).toInt().coerceIn(0, max(0, c.maxWidth - b.width)), -b.height - 10.dp.roundToPx()) }
                    }.graphicsLayer { alpha = touch.coerceIn(0f, 1f); scaleX = .7f + .3f * touch; scaleY = scaleX; transformOrigin = TransformOrigin(at, 1f) }
                        .background(p.raised, S.shapeCard).padding(horizontal = 14.dp, vertical = 8.dp).widthIn(max = 260.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Rolling(Fmt.time(ms), style = T.head, color = p.accent)
                    if (line.isNotEmpty()) Txt(line, style = T.small, color = p.dim, align = TextAlign.Center)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp), Arrangement.SpaceBetween) {
            val s by remember(song.id, song.path) { derivedStateOf { (if (held) (at * total).toLong() else pos) / 1000 } }
            Rolling(Fmt.time(s * 1000), style = T.small, color = p.dim)
            Rolling(Fmt.time(total), style = T.small, color = p.dim)
        }
    }
}

private var lastWave: FloatArray? = null
private var lastBars = FloatArray(0)

/** The bars for this width, worked out once per song. */
private fun shaped(v: FloatArray, n: Int): FloatArray {
    if (lastWave !== v || lastBars.size != n) { lastBars = Sums.bars(v, n); lastWave = v }
    return lastBars
}
