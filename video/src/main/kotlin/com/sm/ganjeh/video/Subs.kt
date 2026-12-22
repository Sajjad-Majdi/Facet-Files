package com.sm.ganjeh.video

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.text.SubTrack
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Palette
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.T
import kotlinx.coroutines.delay
import kotlin.math.min
import kotlin.math.roundToInt

/** The colours a subtitle can have. */
fun subColours(p: Palette) = listOf(p.text, p.tone(100f), p.tone(205f), p.tone(145f), p.tone(50f))

/** What a file subtitle says at this moment. It sleeps until the next change; nothing runs while the film stands. */
@Composable
private fun saying(cin: Cinema, t: SubTrack?): List<Said> {
    var now by remember { mutableStateOf<List<Said>>(emptyList()) }
    LaunchedEffect(t, cin.playing, cin.jumps, cin.setup.speed, cin.setup.subDelay, cin.setup.audioDelay, cin.key) {
        if (t == null) { now = emptyList(); return@LaunchedEffect }
        while (true) {
            val at = cin.subPos
            val i = t.cuesAt(at)
            val new = if (i.isEmpty()) emptyList() else i.map { Said(t.text[it], t.spans(it).asList(), t.isTop(it)) }
            if (new != now) now = new
            if (!cin.playing) break
            val next = t.nextChange(at)
            if (next < 0) break
            delay(((next - at) / cin.player.playbackParameters.speed).toLong().coerceIn(8, 4000))
        }
    }
    return now
}

/**
 * All subtitles over the picture. [picture] = the visible part of the film in the window, [floor] = height of the bars at the bottom
 * (they push the text up), [page] = px taken by a page beside the film, [onRect] tells where the text is, so that it can be dragged.
 */
@Composable
fun SubLayer(cin: Cinema, picture: Rect, floor: () -> Float, at: () -> Float, page: Density.() -> Float, onRect: (Rect) -> Unit) {
    val one = saying(cin, cin.cues)
    val two = saying(cin, cin.cues2)
    val inside = cin.live
    val first = if (cin.subNow.startsWith("t:")) inside else one
    val second = if (cin.sub2Now.startsWith("t:")) inside else two
    val size by VideoPrefs.subSize.flow.collectAsStateWithLifecycle()
    val colour by VideoPrefs.subColour.flow.collectAsStateWithLifecycle()
    val back by VideoPrefs.subBack.flow.collectAsStateWithLifecycle()
    Block(first, second, false, size, colour, back, picture, floor, at, page, onRect)
    Block(first, second, true, size, colour, back, picture, floor, at, page) {}
}

/** The lines of one place (bottom or top); the second subtitle stands over the first one, smaller. */
@Composable
private fun Block(first: List<Said>, second: List<Said>, top: Boolean, size: Float, colour: Int, back: Int, picture: Rect, floor: () -> Float, at: () -> Float, page: Density.() -> Float, onRect: (Rect) -> Unit) {
    Layout({
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Lines(second.filter { it.top == top }, size * .8f, colour, back, picture)
            Lines(first.filter { it.top == top }, size, colour, back, picture)
        }
    }) { m, c ->
        val side = 16.dp.roundToPx()
        val p = m[0].measure(c.copy(minWidth = 0, minHeight = 0, maxWidth = (c.maxWidth - page().roundToInt() - 2 * side).coerceAtLeast(0)))
        layout(c.maxWidth, c.maxHeight) {
            val edge = 6.dp.toPx()
            val x = (picture.center.x - p.width / 2f).coerceIn(side.toFloat(), (c.maxWidth - side - p.width).toFloat().coerceAtLeast(side.toFloat()))
            val y = if (top) picture.top + picture.height * .04f else {
                val low = min(picture.bottom - picture.height * at(), c.maxHeight - floor()) - p.height - edge
                low.coerceIn(edge, (c.maxHeight - p.height - edge).coerceAtLeast(edge))
            }
            if (!top) onRect(if (p.height == 0) Rect.Zero else Rect(Offset(x, y), androidx.compose.ui.geometry.Size(p.width.toFloat(), p.height.toFloat())))
            p.place(x.roundToInt(), y.roundToInt())
        }
    }
}

@Composable
private fun Lines(said: List<Said>, size: Float, colour: Int, back: Int, picture: Rect) = AnimatedContent(
    said, transitionSpec = { fadeIn(M.fade).togetherWith(fadeOut(M.fade)).using(null) }, contentAlignment = Alignment.BottomCenter, label = "",
) { l ->
    Column(horizontalAlignment = Alignment.CenterHorizontally) { for (s in l) if (s.picture?.bitmap != null) Picture(s.picture.bitmap!!, s.picture.size, picture) else SubText(s, size, colour, back, picture) }
}

@Composable
private fun Picture(b: Bitmap, part: Float, picture: Rect) {
    val w = with(LocalDensity.current) { (picture.width * (if (part > 0f) part.coerceIn(.05f, 1f) else .7f)).toDp() }
    Image(b.asImageBitmap(), null, Modifier.widthIn(max = w))
}

/** One subtitle text with its outline, shadow or box. The size follows the window, so it is right in the small window too. */
@Composable
fun SubText(s: Said, size: Float, colour: Int, back: Int, picture: Rect, modifier: Modifier = Modifier) {
    val p = C
    val density = LocalDensity.current
    val wide = min(picture.width, picture.height * 1.78f)
    // readable when a wide film stands in an upright phone, tiny only in the small window
    val px = (maxOf(wide * .036f, min(with(density) { 17.dp.toPx() }, wide * .05f)) * size).coerceAtLeast(9f)
    val col by animateColorAsState(subColours(p).let { it[colour.coerceIn(it.indices)] }, M.color, label = "")
    val box by animateFloatAsState(if (back == 2) 1f else 0f, M.slowFade, label = "")
    val dark = p.scrim.copy(alpha = 1f)
    val style = with(density) { T.strong.merge(fontSize = px.toSp(), lineHeight = (px * 1.5f).toSp(), textAlign = TextAlign.Center, color = col) }
    val full = remember(s) { marked(s, true) }
    val plain = remember(s) { marked(s, false) }
    val pad = with(density) { (px * .32f).toDp() }
    Box(
        modifier.padding(vertical = 1.dp).drawBehind { if (box > 0f) drawRoundRect(p.scrim, cornerRadius = CornerRadius(S.tile.toPx()), alpha = box) }.padding(horizontal = pad),
        Alignment.Center,
    ) {
        if (back == 0) BasicText(plain, style = style.merge(color = dark, drawStyle = Stroke(px * .17f, join = StrokeJoin.Round)))
        BasicText(full, style = if (back == 1) style.merge(shadow = Shadow(dark, Offset(0f, px * .05f), px * .24f)) else style)
    }
}

/**
 * Text with its styles. A line that holds Persian or Arabic letters gets an invisible right-to-left mark at its start, so that it reads
 * right even when it begins with a Latin name, a number or a dash.
 */
internal fun marked(s: Said, colours: Boolean): AnnotatedString = buildAnnotatedString {
    var from = 0
    while (from <= s.text.length) {
        var to = s.text.indexOf('\n', from)
        if (to < 0) to = s.text.length
        if (from > 0) append('\n')
        if (hasRtl(s.text, from, to)) append('\u200F')
        val move = length - from
        append(s.text, from, to)
        for (x in s.spans) {
            val a = maxOf(x.from, from)
            val b = minOf(x.to, to)
            if (a < b) addStyle(
                SpanStyle(
                    color = if (colours && x.color != 0) Color(x.color) else Color.Unspecified, fontWeight = if (x.bold) FontWeight(800) else null, fontStyle = if (x.italic) FontStyle.Italic else null,
                ),
                a + move, b + move,
            )
        }
        from = to + 1
    }
}

private fun hasRtl(s: String, from: Int, to: Int): Boolean { for (i in from until to) if (s[i] in '\u0590'..'\u08FF' || s[i] in '\uFB1D'..'\uFEFC') return true; return false }
