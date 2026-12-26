package com.sm.ganjeh.gallery

import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.FitTxt
import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Palette
import com.sm.ganjeh.design.Reads
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.flow
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The sums of cropping, the same for photos and videos. pw x ph = the picture after its quarter turns, angle = its tilt. */
internal object Crop {
    /** Standing; the lying ones are the same turned over. */
    val SHAPES = listOf(1 to 1, 4 to 5, 3 to 4, 2 to 3, 9 to 16)

    fun same(a: Float, b: Float) = abs(a - b) < .004f

    /** A shape that looks different when it is turned over. */
    fun turns(q: Float) = q > 0f && !same(q, 1f)

    /** The largest piece of the shape [q] around the middle of [now]; it moves only where it would leave the picture. */
    fun shaped(now: Cut, q: Float, angle: Float, pw: Float, ph: Float): Cut {
        val w = min(pw, ph * q)
        val h = min(ph, w / q)
        val x = (pw - w) / 2
        val y = (ph - h) / 2
        return Cut(now.cx.coerceIn(-x, x), now.cy.coerceIn(-y, y), w, h).fit(angle, pw, ph)
    }

    /** As far as it goes, first across, then down: at one edge it still slides along it. */
    fun moved(c: Cut, dx: Float, dy: Float, angle: Float, pw: Float, ph: Float): Cut {
        val a = c.towards(c.copy(cx = c.cx + dx), angle, pw, ph)
        return a.towards(a.copy(cy = a.cy + dy), angle, pw, ph)
    }

    /** Pulls the side [x] (-1 left, 1 right) and [y] (-1 top, 1 bottom). The opposite one stays, and so does the shape [q] unless it is 0. */
    fun pulled(c: Cut, x: Int, y: Int, dx: Float, dy: Float, q: Float, least: Float, angle: Float, pw: Float, ph: Float): Cut {
        if (q <= 0f) {
            val nw = if (x == 0) c.w else max(least, c.w + dx * x)
            val a = c.towards(c.copy(cx = c.cx + (nw - c.w) / 2 * x, w = nw), angle, pw, ph)
            val nh = if (y == 0) a.h else max(least, a.h + dy * y)
            return a.towards(a.copy(cy = a.cy + (nh - a.h) / 2 * y, h = nh), angle, pw, ph)
        }
        val grow = if (x != 0 && (y == 0 || abs(dx * x) > abs(dy * y * q))) dx * x else dy * y * q
        val nw = max(least * max(1f, q), c.w + grow)
        val nh = nw / q
        return c.towards(Cut(c.cx + (nw - c.w) / 2 * x, c.cy + (nh - c.h) / 2 * y, nw, nh), angle, pw, ph)
    }

    /** Which of two sides a finger took: -1, 1, or 0 for none. */
    fun side(at: Float, low: Float, high: Float, near: Float) =
        if (abs(at - low) < near && abs(at - low) <= abs(at - high)) -1 else if (abs(at - high) < near) 1 else 0
}

/**
 * The frame [f] in the space of the picture; [px] = one pixel of the screen there. What lies outside of it, up to [fx] and [fy] from the middle, is veiled while cropping ([cut] = 1)
 * and gone otherwise ([cut] = 0). [grid] = a finger holds it.
 */
internal fun Canvas.cropFrame(f: Cut, fx: Float, fy: Float, px: Float, density: Float, cut: Float, grid: Float, paint: Paint, p: Palette) {
    val l = f.cx - f.w / 2
    val t = f.cy - f.h / 2
    val r = l + f.w
    val b = t + f.h
    paint.style = Paint.Style.FILL
    paint.color = p.bg.toArgb()
    paint.alpha = (255 * (1f - .38f * cut)).toInt()
    drawRect(-fx, -fy, fx, t, paint)
    drawRect(-fx, b, fx, fy, paint)
    drawRect(-fx, t, l, b, paint)
    drawRect(r, t, fx, b, paint)
    if (cut <= 0f) return
    val dp = density * px
    paint.color = p.text.toArgb()
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 1.2f * dp
    paint.alpha = (200 * cut).toInt()
    drawRect(l, t, r, b, paint)
    if (grid > 0f) {
        paint.strokeWidth = .8f * dp
        paint.alpha = (120 * cut * grid).toInt()
        for (i in 1..2) { drawLine(l + f.w * i / 3, t, l + f.w * i / 3, b, paint); drawLine(l, t + f.h * i / 3, r, t + f.h * i / 3, paint) }
    }
    paint.color = p.accent.toArgb()
    paint.alpha = (255 * cut).toInt()
    paint.strokeCap = Paint.Cap.ROUND
    paint.strokeWidth = (3.4f + grid.coerceAtLeast(0f)) * dp
    val a = min(18 * dp, min(f.w, f.h) * .3f)
    for (i in 0..3) {
        val x = if (i and 1 == 0) l else r
        val y = if (i and 2 == 0) t else b
        drawLine(x, y, x + if (i and 1 == 0) a else -a, y, paint)
        drawLine(x, y, x, y + if (i and 2 == 0) a else -a, paint)
    }
    val m = a * .55f
    drawLine(f.cx - m, t, f.cx + m, t, paint); drawLine(f.cx - m, b, f.cx + m, b, paint)
    drawLine(l, f.cy - m, l, f.cy + m, paint); drawLine(r, f.cy - m, r, f.cy + m, paint)
}

/** The shapes for cropping, each drawn as it is, and at the right the button that turns them over. [own] = the shape of the picture itself. */
@Composable
internal fun Shapes(ratio: Float, own: Float, modifier: Modifier = Modifier, onRatio: (Float) -> Unit) {
    // free and square say nothing about standing or lying: the last word counts
    var lay by remember(own > 1f) { mutableStateOf(own > 1f) }
    val lying = if (Crop.turns(ratio)) ratio > 1f else lay
    // two cells can mean the same shape: the one that was tapped is lit
    var last by remember { mutableIntStateOf(-1) }
    fun shape(i: Int): Float {
        if (i == 0) return 0f
        if (i == 1) return own
        val (a, b) = Crop.SHAPES[i - 2]
        return if (lying) b.toFloat() / a else a.toFloat() / b
    }
    fun fits(i: Int) = if (i == 0) ratio <= 0f else ratio > 0f && (Crop.same(ratio, shape(i)) || i == 1 && Crop.same(ratio, 1 / own))
    val all = Crop.SHAPES.size + 2
    val chosen = if (last >= 0 && fits(last)) last else (0 until all).firstOrNull(::fits) ?: -1
    fun choose(q: Float) { lay = if (Crop.turns(q)) q > 1f else lying; onRatio(q) }
    Hands {
        Row(modifier.fillMaxWidth().padding(start = 8.dp, end = 10.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Row(Modifier.weight(1f)) { Reads { Row {
                for (i in 0 until all) {
                    val name = when (i) {
                        0 -> tr("آزاد", "Free")
                        1 -> tr("اصلی", "Original")
                        else -> Crop.SHAPES[i - 2].let { (a, b) -> Fmt.digits(if (lying) "$b:$a" else "$a:$b") }
                    }
                    ShapeCell(name, i > 1, if (i == 1 && chosen == 1) ratio else shape(i), chosen == i) { last = i; choose(shape(i)) }
                }
            } } }
            val side by animateFloatAsState(if (lying) 90f else 0f, M.move(), label = "")
            IconBtn(Ic.ratio, tr("ایستاده یا خوابیده", "Portrait or landscape"), Modifier.graphicsLayer { rotationZ = side }) {
                if (Crop.turns(ratio)) choose(1 / ratio) else lay = !lying
            }
        }
    }
}

@Composable
private fun RowScope.ShapeCell(name: String, digits: Boolean, q: Float, on: Boolean, onClick: () -> Unit) {
    val p = C
    val lit by animateFloatAsState(if (on) 1f else 0f, M.slowFade, label = "")
    val shape by animateFloatAsState(if (q > 0f) q else 1f, M.move(), label = "")
    val ink by flow(if (on) p.onSoft else p.dim)
    Column(
        Modifier.weight(1f).tap(S.small, .06f, label = name, onClick = onClick).semantics { selected = on }
            .drawBehind {
                val k = .8f + .2f * lit
                val box = Size(size.width * k, size.height * k)
                if (lit > 0f) drawRoundRect(p.soft, Offset((size.width - box.width) / 2, (size.height - box.height) / 2), box, CornerRadius(S.small.toPx()), alpha = lit)
            }.padding(vertical = 6.dp),
        Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.size(24.dp).drawBehind {
            val line = 1.8.dp.toPx()
            val most = 19.dp.toPx()
            val s = shape.coerceIn(.3f, 3.4f)
            val w = if (s >= 1f) most else most * s
            val h = w / s
            val x = (size.width - w) / 2
            val y = (size.height - h) / 2
            if (q > 0f) drawRoundRect(ink, Offset(x, y), Size(w, h), CornerRadius(3.dp.toPx()), Stroke(line)) else {
                // free: only the four corners
                val a = most * .32f
                for (i in 0..3) {
                    val cx = if (i and 1 == 0) x else x + w
                    val cy = if (i and 2 == 0) y else y + h
                    drawLine(ink, Offset(cx, cy), Offset(cx + if (i and 1 == 0) a else -a, cy), line, StrokeCap.Round)
                    drawLine(ink, Offset(cx, cy), Offset(cx, cy + if (i and 2 == 0) a else -a), line, StrokeCap.Round)
                }
            }
        })
        if (digits) Rolling(name, style = T.tiny, color = ink) else FitTxt(name, style = T.tiny, color = ink)
    }
}
