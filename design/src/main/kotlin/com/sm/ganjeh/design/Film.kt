package com.sm.ganjeh.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sm.ganjeh.core.text.Fmt
import kotlin.math.abs
import kotlin.math.roundToInt

// The signs a film gives to a finger: the same in the film player and in the gallery. They lie on the picture as light, without boxes.

/** Text over a film: a soft shadow holds it on bright scenes. */
@Composable
fun TextStyle.lit(blur: Float = 7f): TextStyle = merge(shadow = Shadow(C.scrim.copy(alpha = .8f), Offset(0f, 1f), blur))

/** A soft dark cloud behind a sign on the film, without an edge. */
@Composable
fun Modifier.halo(strength: Float = .5f, reach: Float = 1f): Modifier {
    val dark = C.scrim
    return drawWithCache {
        val r = size.maxDimension * .95f * reach
        val b = Brush.radialGradient(0f to dark.copy(alpha = strength), .3f to dark.copy(alpha = strength * .72f), .6f to dark.copy(alpha = strength * .26f), .82f to dark.copy(alpha = strength * .06f), 1f to dark.copy(alpha = 0f), center = Offset(size.width / 2, size.height / 2), radius = r)
        onDrawBehind { scale(size.width / size.maxDimension, size.height / size.maxDimension) { drawCircle(b, r) } }
    }
}

/** A finger seeks on the film: the new time, large and light, and how far it is. It hangs over the finger and is gone with it. */
@Composable
fun SeekWords(on: Boolean, from: Long, to: Long, at: () -> Offset) = Hands {
    var a by remember { mutableLongStateOf(from) }
    var b by remember { mutableLongStateOf(to) }
    if (on) { a = from; b = to }
    AnimatedVisibility(on, Modifier.fillMaxSize(), fadeIn(M.fade) + scaleIn(M.settle(), .96f), fadeOut(M.fade)) {
        val far = b - a
        Column(
            Modifier.layout { m, c ->
                val p = m.measure(c.copy(minWidth = 0, minHeight = 0))
                layout(c.maxWidth, c.maxHeight) {
                    val side = 16.dp.roundToPx()
                    val o = at()
                    // a thumb that seeks near the lower edge must not push the words out at the top of a low window
                    p.place(
                        (o.x.roundToInt() - p.width / 2).coerceIn(side, (c.maxWidth - side - p.width).coerceAtLeast(side)),
                        (o.y.roundToInt() - 64.dp.roundToPx() - p.height).coerceIn(side * 2, (c.maxHeight - side - p.height).coerceAtLeast(side * 2)),
                    )
                }
            },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Txt(Fmt.time(b), style = LARGE.lit(10f), color = C.text)
            Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                Trail(far)
                Txt((if (far < 0) "\u2212" else "+") + Fmt.time(abs(far)), style = HOWFAR.lit(8f), color = C.text)
            }
        }
    }
}

private val LARGE = T.big.merge(TextStyle(fontSize = 54.sp, lineHeight = 62.sp, fontWeight = FontWeight(500), fontFeatureSettings = "tnum"))
private val HOWFAR = T.head.merge(TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight(600), fontFeatureSettings = "tnum"))

/** Three small arrows that light up one after the other as the film runs under the finger; they turn over with the way. */
@Composable
private fun Trail(far: Long) {
    val p = C
    val way by animateFloatAsState(if (far < 0) -1f else 1f, M.move(), label = "")
    Spacer(
        Modifier.size(26.dp, 14.dp).drawBehind {
            val w = size.width / 3
            val run = (abs(far) / 400f) % 3f
            for (i in 0..2) {
                val d = abs(run - i).let { minOf(it, 3f - it) }
                val a = .35f + .65f * (1f - d).coerceIn(0f, 1f)
                val x = if (way >= 0) w * i + w * .3f else size.width - w * i - w * .3f
                val k = w * .42f * way
                drawPath(Path().apply { moveTo(x, size.height * .18f); lineTo(x + k, size.height / 2); lineTo(x, size.height * .82f) }, p.accent, a, Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        },
    )
}

/** Taps on one side add up. [side] -1 left, 1 right; [n] = how many so far, [at] = the finger. */
class Leap(val side: Int, val n: Int, val at: Offset, val seconds: Int = 10)

/** Light runs over the side that was tapped, with the seconds so far. Fills the film or the window. */
@Composable
fun Leaping(leap: Leap?, modifier: Modifier = Modifier) = Hands {
    val p = C
    var last by remember { mutableStateOf<Leap?>(null) }
    if (leap != null) last = leap
    val on by animateFloatAsState(if (leap != null) 1f else 0f, M.slowFade, label = "")
    val wave = remember { Animatable(0f) }
    LaunchedEffect(leap) { if (leap != null) { wave.snapTo(0f); wave.animateTo(1f, M.settle()) } }
    val l = last ?: return@Hands
    if (on == 0f) return@Hands
    Box(
        modifier.fillMaxSize().drawBehind {
            val r = size.height * 1.05f
            val c = Offset(if (l.side < 0) size.width * .3f - r else size.width * .7f + r, size.height / 2)
            drawCircle(p.accent, r, c, alpha = .13f * on)
            val w = wave.value
            if (w < 1f) Path().apply { addOval(Rect(c, r)) }.let { path ->
                drawContext.canvas.save(); drawContext.canvas.clipPath(path)
                drawCircle(p.accent, size.minDimension * .8f * w, l.at, alpha = .22f * (1f - w))
                drawContext.canvas.restore()
            }
        },
    ) {
        Column(
            Modifier.align(if (l.side < 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 36.dp).graphicsLayer { alpha = on; translationX = (1f - wave.value) * -l.side * 18.dp.toPx() }.halo(.7f, .9f).padding(horizontal = 14.dp, vertical = 8.dp),
            Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally,
        ) {
            Glyph(if (l.side < 0) Ic.rewind else Ic.forward, size = 30.dp, color = p.text)
            Row(verticalAlignment = Alignment.CenterVertically) {
                // the word stands after the number in the direction of its language
                if (Fmt.fa) Txt("ثانیه", Modifier.padding(end = 5.dp), T.strong)
                Rolling(Fmt.num(l.n * l.seconds), style = T.head)
                if (!Fmt.fa) Txt("s", Modifier.padding(start = 4.dp), T.strong)
            }
        }
    }
}

/** A double tap in the middle answers with a big sign that melts away. */
@Composable
fun BoxScope.Pulse(n: Int, playing: Boolean) {
    val t = remember { Animatable(1f) }
    LaunchedEffect(n) { if (n > 0) { t.snapTo(0f); t.animateTo(1f, tween(380)) } }
    if (t.value >= 1f) return
    Box(Modifier.align(Alignment.Center).graphicsLayer { val v = t.value; alpha = 1f - v; scaleX = .8f + .6f * v; scaleY = scaleX }.halo(.6f).size(84.dp), Alignment.Center) {
        Glyph(if (playing) Ic.play else Ic.pause, size = 54.dp, color = C.text, filled = true)
    }
}

/** A sign with a word beside the finger: speed, size. */
@Composable
fun Sign(icon: Icon, text: String, modifier: Modifier = Modifier) = Row(modifier.halo(.7f).padding(horizontal = 16.dp, vertical = 9.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Glyph(icon, size = 20.dp, color = C.accent)
    SwapText(text, style = T.head.lit())
}

/** Puts something over a point, inside the window; under it when there is no room. */
fun Modifier.above(gap: Dp, at: Density.() -> Offset) = layout { m, c ->
    val p = m.measure(c.copy(minWidth = 0, minHeight = 0))
    layout(c.maxWidth, c.maxHeight) {
        val side = 14.dp.roundToPx()
        val o = at()
        val y = o.y.roundToInt() - gap.roundToPx() - p.height
        p.place(
            (o.x.roundToInt() - p.width / 2).coerceIn(side, (c.maxWidth - side - p.width).coerceAtLeast(side)),
            (if (y < side) o.y.roundToInt() + gap.roundToPx() else y).coerceIn(side, (c.maxHeight - side - p.height).coerceAtLeast(side)),
        )
    }
}

/** The sign between play (0) and pause (1): the triangle opens into two bars. */
@Composable
fun PlaySign(playing: Boolean, size: Dp, color: Color = C.text) {
    val t by animateFloatAsState(if (playing) 1f else 0f, M.move(), label = "")
    val path = remember { Path() }
    Spacer(Modifier.size(size).drawBehind { scale(this.size.width / 24f, Offset.Zero) { playShape(path, t); drawPath(path, color); drawPath(path, color, style = ROUND) } })
}

private val ROUND = Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round)

/** On a 24 grid. */
private fun playShape(p: Path, t: Float) {
    fun m(a: Float, b: Float) = a + (b - a) * t
    p.reset()
    p.moveTo(m(7.2f, 6.6f), m(4.6f, 5f)); p.lineTo(m(13.4f, 9.2f), m(8.3f, 5f)); p.lineTo(m(13.4f, 9.2f), m(15.7f, 19f)); p.lineTo(m(7.2f, 6.6f), m(19.4f, 19f)); p.close()
    p.moveTo(m(13.4f, 14.8f), m(8.3f, 5f)); p.lineTo(m(19.6f, 17.4f), m(12f, 5f)); p.lineTo(m(19.6f, 17.4f), m(12f, 19f)); p.lineTo(m(13.4f, 14.8f), m(15.7f, 19f)); p.close()
}
