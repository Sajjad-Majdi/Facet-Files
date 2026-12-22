package com.sm.ganjeh.music

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Song
import com.sm.ganjeh.core.Thumbs
import com.sm.ganjeh.core.thumb
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Palette
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Thumb
import com.sm.ganjeh.design.oklch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The colour of a song that has no cover: the same for all songs of an album. */
fun hueOf(s: Song): Float = Math.floorMod(s.album.ifEmpty { s.artist.ifEmpty { s.title } }.hashCode() * 31 shr 4, 360).toFloat()

/** A large cover. A song that has none gets its own [Window] instead of a grey box; [over] lies on a real cover only. */
@Composable
fun BigCover(s: Song, side: Dp, modifier: Modifier = Modifier, shape: Shape = S.shapeCard, over: @Composable () -> Unit = {}) {
    val key = s.thumb()
    val px = with(LocalDensity.current) { side.roundToPx() }
    var none by remember(key) { mutableStateOf(Thumbs.hasNone(key)) }
    if (!none) DisposableEffect(key, px) {
        // the same wish as that of the thumb below: it is loaded once
        val size = Thumbs.sizeFor(px)
        val done: (Bitmap?) -> Unit = { if (it == null) none = true }
        Thumbs.want(key, size, done)
        onDispose { Thumbs.cancel(key, size, done) }
    }
    Box(modifier.clip(shape).background(C.card)) {
        if (!none) { Thumb(key, Modifier.fillMaxSize(), side, shape, Kind.AUDIO, Ic.album); over() }
        AnimatedVisibility(none, enter = fadeIn(M.slowFade), exit = fadeOut(M.fade)) { Window(hueOf(s), Modifier.fillMaxSize()) }
    }
}

/** The picture of a song without a cover: an orosi window, coloured glass in lead, one of its own for every hue. Drawn once. */
@Composable
fun Window(hue: Float, modifier: Modifier = Modifier) {
    val dark = C.dark
    val lead = C.bg
    Spacer(modifier.drawWithCache { val w = orosi(size, hue, dark, lead); onDrawBehind { w() } })
}

/** The same window as a picture, for places that belong to the system: its player card, the lock screen, the home screen. */
fun windowOf(s: Song): Bitmap {
    val n = 512
    val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
    val hue = hueOf(s)
    val size = Size(n.toFloat(), n.toFloat())
    val w = orosi(size, hue, true, Palette.of(hue, true).bg)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(b.asImageBitmap()), size) { w() }
    return b
}

private fun orosi(size: Size, hue: Float, dark: Boolean, lead: Color): DrawScope.() -> Unit {
    val c = Offset(size.width / 2, size.height / 2)
    val s = size.width
    fun at(r: Float, a: Double) = Offset(c.x + (r * s * cos(a)).toFloat(), c.y + (r * s * sin(a)).toFloat())
    val panes = ArrayList<Pair<Path, Color>>()
    fun pane(l: Float, turn: Float, p: Offset, q: Offset, r: Offset, t: Offset) {
        panes.add(Path().apply { moveTo(p.x, p.y); lineTo(q.x, q.y); lineTo(r.x, r.y); lineTo(t.x, t.y); close() } to oklch(if (dark) l else l + .16f, .13f, (hue + turn + 360) % 360))
    }
    val n = if (hue.toInt() % 2 == 0) 8 else 6
    val step = 2 * PI / n
    // rings from the middle outwards: every pane touches its neighbours
    for (i in 0 until n) {
        val a = i * step - PI / 2
        val b = a + step / 2
        pane(.72f, 40f, at(0f, a), at(.1f, a - step / 2), at(.17f, a), at(.1f, b))
        pane(.56f, 12f, at(.17f, a), at(.1f, b), at(.17f, a + step), at(.3f, b))
        pane(.46f, -18f, at(.17f, a), at(.3f, a - step / 2), at(.42f, a), at(.3f, b))
        pane(.62f, 26f, at(.42f, a), at(.3f, b), at(.42f, a + step), at(.52f, b))
        pane(.38f, -34f, at(.42f, a), at(.52f, a - step / 2), at(.78f, a), at(.52f, b))
        pane(.5f, 4f, at(.78f, a), at(.52f, b), at(.78f, a + step), at(1.1f, b))
    }
    val light = Brush.radialGradient(listOf(Color.White.copy(alpha = .3f), Color.White.copy(alpha = 0f)), Offset(s * .28f, s * .2f), s * .75f)
    val deep = Brush.radialGradient(listOf(lead.copy(alpha = 0f), lead.copy(alpha = .5f)), c, s * .8f)
    val line = Stroke(s * .009f, join = StrokeJoin.Round)
    return {
        drawRect(lead)
        for ((p, col) in panes) drawPath(p, col)
        drawRect(light)
        drawRect(deep)
        for ((p, _) in panes) drawPath(p, lead, style = line)
    }
}
