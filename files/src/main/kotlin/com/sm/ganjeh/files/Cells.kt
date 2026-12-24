package com.sm.ganjeh.files

import com.sm.ganjeh.design.fromRight
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Prefs
import com.sm.ganjeh.core.ThumbKey
import com.sm.ganjeh.core.Thumbs
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Check
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Origin
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Thumb
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.cover
import com.sm.ganjeh.design.glyph
import com.sm.ganjeh.design.origin
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.parts
import com.sm.ganjeh.design.tr

/** Asks for the inside of a folder as long as it is on screen. */
@Composable
fun rememberPeek(path: String, stamp: Long): Peek? {
    // hidden files count only when they are shown; the old count stays until the new one is there
    val hidden by Prefs.showHidden.flow.collectAsStateWithLifecycle()
    var p by remember(path) { mutableStateOf(Peeks.now(path)) }
    LaunchedEffect(path, stamp, hidden) { p = Peeks.load(path, stamp) }
    return p
}

/** Up to three pictures of one folder icon. */
private class Pics(val keys: List<ThumbKey>, val size: Int) : RememberObserver {
    val got = List(keys.size) { mutableStateOf<Bitmap?>(Thumbs.peekAny(keys[it], size)) }
    private val done = List<(Bitmap?) -> Unit>(keys.size) { i -> { b -> if (b != null) got[i].value = b } }
    override fun onRemembered() = keys.forEachIndexed { i, k -> Thumbs.want(k, size, done[i]) }
    override fun onForgotten() = keys.forEachIndexed { i, k -> Thumbs.cancel(k, size, done[i]) }
    override fun onAbandoned() = Unit
}

/** A folder of coloured glass: its newest pictures stand in it and look over the front. */
@Composable
fun FolderArt(peek: Peek?, modifier: Modifier = Modifier, side: Dp = 44.dp) {
    val p = C
    val keys = peek?.pics
    val pics = remember(keys, side) { if (keys.isNullOrEmpty()) null else Pics(keys, if (side > 90.dp) Thumbs.M else Thumbs.S) }
    val rise by animateFloatAsState(if (pics != null && pics.got.any { it.value != null }) 1f else 0f, M.move(), label = "")
    val shut by animateFloatAsState(if (peek?.count == -1) 1f else 0f, M.slowFade, label = "")
    Spacer(
        modifier.drawWithCache {
            val s = size.minDimension
            val r = CornerRadius(s * .1f)
            val tone = p.of(Kind.FOLDER)
            val back = lerp(p.raised, tone, if (p.dark) .4f else .72f)
            val front = lerp(p.raised, tone, if (p.dark) .66f else .44f)
            // light falls on the front from above
            val glass = androidx.compose.ui.graphics.Brush.verticalGradient(listOf(lerp(front, if (p.dark) p.text else p.raised, .2f), lerp(front, back, .3f)), s * .42f, s * .89f)
            val edge = lerp(front, if (p.dark) p.text else p.raised, .45f)
            val w = s * .5f
            val card = Path().apply { addRoundRect(RoundRect(0f, 0f, w, w, CornerRadius(s * .06f))) }
            onDrawBehind {
                val o = Offset((size.width - s) / 2, (size.height - s) / 2)
                translate(o.x, o.y) {
                    drawRoundRect(back, Offset(s * .04f, s * .13f), Size(s * .42f, s * .3f), r)
                    drawRoundRect(back, Offset(s * .04f, s * .21f), Size(s * .92f, s * .67f), r)
                    if (pics != null && rise > 0f) {
                        val n = pics.got.size
                        for (i in n - 1 downTo 0) {
                            val b = pics.got[i].value ?: continue
                            val c = if (n == 1) .5f else if (n == 2) .33f + .34f * i else .26f + .24f * i
                            val y = s * (.34f - .29f * rise) + if (n == 3 && i != 1) s * .05f else 0f
                            translate(s * c - w / 2, y) {
                                rotate((c - .5f) * 34f * rise, Offset(w / 2, w)) {
                                    clipPath(card) { inset(0f, 0f, this.size.width - w, this.size.height - w) { cover(b, rise.coerceIn(0f, 1f)) } }
                                }
                            }
                        }
                    }
                    drawRoundRect(glass, Offset(s * .04f, s * .42f), Size(s * .92f, s * .47f), r)
                    drawLine(edge, Offset(s * .13f, s * .425f), Offset(s * .87f, s * .425f), s * .016f)
                    if (shut > 0f) inset(s * .36f, s * .5f, this.size.width - s * .64f, this.size.height - s * .78f) { glyph(Ic.lock, p.text.copy(alpha = shut * .8f)) }
                }
            }
        },
    )
}

/** The way from one level of the folder view to the next: pictures start at their old size and place in the cell. */
@Stable
class Morph {
    val t = Animatable(1f)
    var side = 1f
        private set
    var x = 0f
        private set
    var y = 0f
        private set

    suspend fun from(side: Float, x: Float, y: Float) {
        this.side = side; this.x = x; this.y = y
        t.snapTo(0f)
        t.animateTo(1f, M.move())
    }

    companion object { val still = Morph() }
}

val ROW = 60.dp
val ROW_PIC = 44.dp
val ROW_X = 16.dp
val ROW_Y = 8.dp
val TILE_GAP = 4.dp

/**
 * One file or folder, as a row ([level] 0) or a tile. It is one layout for all levels, so the picture stays the same thing while the folder
 * changes its view. [side] = side of the picture. [note] = second line instead of the usual one,
 * [inside] = what a folder holds when it is not a real one.
 */
@Composable
fun Cell(
    x: Item, modifier: Modifier = Modifier, level: Int = 0, side: Dp = ROW_PIC, morph: Morph = Morph.still, picking: Boolean = false, on: Boolean = false, lit: Boolean = false,
    note: String? = null, inside: Peek? = null,
    /** a button at the end of a row; while things are chosen the mark stands in its place */
    end: (@Composable () -> Unit)? = null, onClick: (Rect) -> Unit,
) {
    val p = C
    val at = remember { Origin() }
    val mark by animateFloatAsState(if (on) 1f else 0f, M.slowFade, label = "")
    val glow by animateFloatAsState(if (lit) 1f else 0f, M.tone, label = "")
    val rtl = fromRight
    val peek = inside ?: if (x.e.isDir) rememberPeek(x.path, x.e.modified) else null
    Layout(
        {
            Box(
                Modifier.origin(at).graphicsLayer {
                    val t = morph.t.value
                    val k = (1f + (morph.side / size.width - 1f) * (1f - t)) * (1f - .1f * mark * (if (level == 0) 0f else 1f))
                    if (k != 1f) {
                        scaleX = k; scaleY = k
                        if (t != 1f) { transformOrigin = TransformOrigin(if (rtl) 1f else 0f, 0f); translationX = morph.x * (1f - t) * (if (rtl) -1 else 1); translationY = morph.y * (1f - t) } else transformOrigin = TransformOrigin.Center
                    }
                },
            ) {
                if (x.e.isDir) FolderArt(peek, Modifier.fillMaxSize(), side)
                else Thumb(x.thumb, Modifier.fillMaxSize(), side, S.shapeSmall, x.kind)
            }
            Column(Modifier.graphicsLayer { alpha = ((morph.t.value - .3f) / .7f).coerceIn(0f, 1f) }) {
                val sub = note ?: second(x, peek, level == 0)
                Txt(x.name, style = if (level == 0) T.body else if (level == 1) T.small else T.tiny, middle = true)
                if (level < 2) Txt(sub, style = if (level == 0) T.small else T.tiny, color = p.dim, middle = note != null)
            }
            Box(contentAlignment = Alignment.Center) {
                AnimatedVisibility(picking, enter = M.popIn, exit = M.popOut) { Check(on, Modifier.padding(if (level == 0) 0.dp else 5.dp), if (level == 2) 20.dp else 24.dp, level > 0) }
                if (end != null) AnimatedVisibility(!picking, enter = M.popIn, exit = M.popOut) { end() }
            }
        },
        modifier.semantics { selected = on }.tap(if (level == 0) 0.dp else S.small, if (level == 0) .012f else .03f) { onClick(at.rect) }.drawBehind {
            if (mark > 0f) drawRoundRect(p.soft, cornerRadius = CornerRadius(if (level == 0) 0f else S.small.toPx()), alpha = mark * .75f)
            if (glow > 0f) drawRoundRect(p.accent, cornerRadius = CornerRadius(if (level == 0) 0f else S.small.toPx()), alpha = glow * .3f)
        },
    ) { m, c ->
        val w = c.maxWidth
        val mk = m[2].measure(Constraints())
        if (level == 0) {
            val s = ROW_PIC.roundToPx()
            val a = m[0].measure(Constraints.fixed(s, s))
            val left = (ROW_X + 12.dp).roundToPx() + s
            val tx = m[1].measure(Constraints(maxWidth = (w - left - ROW_X.roundToPx() - if (mk.width > 0) mk.width + 10.dp.roundToPx() else 0).coerceAtLeast(0)))
            val h = maxOf(ROW.roundToPx(), tx.height + 8.dp.roundToPx())
            layout(w, h) {
                a.placeRelative(ROW_X.roundToPx(), (h - s) / 2)
                tx.placeRelative(left, (h - tx.height) / 2)
                mk.placeRelative(w - mk.width - ROW_X.roundToPx(), (h - mk.height) / 2)
            }
        } else {
            val g = TILE_GAP.roundToPx() / 2
            val s = w - 2 * g
            val a = m[0].measure(Constraints.fixed(s, s))
            val tx = m[1].measure(Constraints(maxWidth = s - g))
            layout(w, g + s + 3.dp.roundToPx() + tx.height + 7.dp.roundToPx()) {
                a.placeRelative(g, g)
                tx.placeRelative(g + g / 2, g + s + 3.dp.roundToPx())
                mk.placeRelative(w - g - mk.width, g)
            }
        }
    }
}

/** The second line: how many things for a folder, size and day for a file. */
@Composable
private fun second(x: Item, peek: Peek?, long: Boolean): String {
    val fa = com.sm.ganjeh.design.Lang.fa
    return remember(x, peek?.count, long, fa) {
        if (x.e.isDir) things(peek) else parts(Fmt.size(x.e.size), if (long) Fmt.dayTitle(x.e.modified, System.currentTimeMillis()) else null)
    }
}

fun things(peek: Peek?): String = when (peek?.count) {
    null -> ""
    -1 -> tr("بسته", "Closed")
    0 -> tr("خالی", "Empty")
    else -> Fmt.count(peek.count, "مورد", "item", "items")
}
