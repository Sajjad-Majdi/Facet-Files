package com.sm.ganjeh.design

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.compositeOver
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.ThumbKey
import com.sm.ganjeh.core.Thumbs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

/** Draws a bitmap so that it fills the area (centre cut). */
fun DrawScope.cover(b: Bitmap, alpha: Float = 1f) {
    val k = max(size.width / b.width, size.height / b.height)
    val w = (size.width / k).coerceAtMost(b.width.toFloat())
    val h = (size.height / k).coerceAtMost(b.height.toFloat())
    drawImage(
        b.asImageBitmap(), IntOffset(((b.width - w) / 2).toInt(), ((b.height - h) / 2).toInt()), IntSize(w.roundToInt(), h.roundToInt()),
        IntOffset.Zero, IntSize(size.width.roundToInt(), size.height.roundToInt()), alpha, filterQuality = FilterQuality.Low,
    )
}

private class ThumbState(val key: ThumbKey, val size: Int) : RememberObserver {
    var bitmap by mutableStateOf(Thumbs.peek(key, size))

    /** a smaller or larger one that is already here, shown until the right one comes */
    val early = if (bitmap == null) Thumbs.peekAny(key, size) else null
    val instant = bitmap != null
    var missing by mutableStateOf(Thumbs.hasNone(key))
    private val done: (Bitmap?) -> Unit = { if (it != null) bitmap = it else missing = true }
    override fun onRemembered() { if (bitmap == null && !missing) Thumbs.want(key, size, done) }
    override fun onForgotten() = Thumbs.cancel(key, size, done)
    override fun onAbandoned() = Unit
}

/** The small picture of a photo, film, song, app … [fallback] shows when there is none. [side] = its shorter side on screen. */
@Composable
fun Thumb(key: ThumbKey?, modifier: Modifier = Modifier, side: Dp = 56.dp, shape: Shape = S.shapeTile, kind: Kind = Kind.OTHER, fallback: Icon = icon(kind)) {
    val p = C
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { side.toPx() }
    val st = if (key == null) null else remember(key, px) { ThumbState(key, Thumbs.sizeFor(px.toInt())) }
    val b = st?.bitmap
    val fade = if (st == null || st.instant) null else animateFloatAsState(if (b != null) 1f else 0f, M.fade, label = "")
    val none = st == null || st.missing
    Box(
        modifier.clip(shape).drawBehind {
            val a = fade?.value ?: 1f
            if (a < 1f || none) {
                val c = if (st != null && !none) Thumbs.colour(st.key) else 0
                if (none) blank(p, kind) else drawRect(if (c != 0) Color(c) else p.card)
                st?.early?.let { cover(it) }
            }
            if (b != null) cover(b, a)
        },
        Alignment.Center,
    ) { AnimatedVisibility(none, enter = M.popIn, exit = M.popOut) { Glyph(fallback, size = (side * .42f).coerceIn(14.dp, 44.dp), color = p.of(kind)) } }
}

/** The ground of a thing without a picture: solid glass in the colour of its type, light falls on it from above. */
private fun DrawScope.blank(p: Palette, kind: Kind) {
    fun mix(a: Float) = p.of(kind).copy(alpha = a).compositeOver(p.bg)
    drawRect(Brush.verticalGradient(if (p.dark) listOf(mix(.26f), mix(.14f)) else listOf(mix(.1f), mix(.24f))))
}

/** The line icon of a file type. */
fun icon(k: Kind): Icon = when (k) {
    Kind.FOLDER -> Ic.folder
    Kind.IMAGE -> Ic.image
    Kind.VIDEO -> Ic.video
    Kind.AUDIO -> Ic.music
    Kind.DOC -> Ic.doc
    Kind.PDF -> Ic.bookmark
    Kind.TEXT -> Ic.letterText
    Kind.ZIP -> Ic.zip
    Kind.APK -> Ic.box
    Kind.SUBTITLE -> Ic.captions
    Kind.OTHER -> Ic.file
}

/** What [FastScroll] and drag selection need to know about a list or grid. */
interface Scroller {
    val first: Int
    val visible: Int
    val total: Int
    val moving: Boolean
    suspend fun to(index: Int)
    suspend fun by(px: Float)
    fun keyAt(o: Offset): Any?
}

private class ListScroller(val s: LazyListState) : Scroller {
    override val first get() = s.firstVisibleItemIndex
    override val visible get() = s.layoutInfo.visibleItemsInfo.size
    override val total get() = s.layoutInfo.totalItemsCount
    override val moving get() = s.isScrollInProgress
    override suspend fun to(index: Int) = s.scrollToItem(index)
    override suspend fun by(px: Float) { s.scrollBy(px) }
    override fun keyAt(o: Offset): Any? {
        val y = o.y + s.layoutInfo.viewportStartOffset
        return s.layoutInfo.visibleItemsInfo.find { y >= it.offset && y < it.offset + it.size }?.key
    }
}

private class GridScroller(val s: LazyGridState) : Scroller {
    override val first get() = s.firstVisibleItemIndex
    override val visible get() = s.layoutInfo.visibleItemsInfo.size
    override val total get() = s.layoutInfo.totalItemsCount
    override val moving get() = s.isScrollInProgress
    override suspend fun to(index: Int) = s.scrollToItem(index)
    override suspend fun by(px: Float) { s.scrollBy(px) }
    override fun keyAt(o: Offset): Any? {
        val y = o.y + s.layoutInfo.viewportStartOffset
        return s.layoutInfo.visibleItemsInfo.find { y >= it.offset.y && y < it.offset.y + it.size.height && o.x >= it.offset.x && o.x < it.offset.x + it.size.width }?.key
    }
}

@Composable
fun rememberScroller(s: LazyListState): Scroller = remember(s) { ListScroller(s) }

@Composable
fun rememberScroller(s: LazyGridState): Scroller = remember(s) { GridScroller(s) }

/** Scrolls to the top when the active pane icon is tapped again. */
@Composable
fun ToTop(s: Scroller) {
    val shell = LocalShell.current
    val first = remember { shell.toTop }
    val seen by androidx.compose.runtime.rememberUpdatedState(LocalOnScreen.current)
    LaunchedEffect(shell.toTop) { if (seen && shell.toTop != first) { if (s.first > 40) s.to(20); while (s.first > 0) s.by(-900f).also { androidx.compose.runtime.withFrameNanos { } }; s.to(0) } }
}

/**
 * The handle at the right edge of long lists; hidden until the list moves. While it is dragged a bubble tells where we are
 * ([label] of the first visible index: a letter, a date, a size). Lay it over the list in a Box.
 */
@Composable
fun BoxScope.FastScroll(s: Scroller, top: Dp, bottom: Dp, minItems: Int = 40, label: (Int) -> String) {
    val p = C
    val scope = rememberCoroutineScope()
    var held by remember { mutableStateOf(false) }
    var at by remember { mutableFloatStateOf(0f) }
    var track by remember { mutableFloatStateOf(1f) }
    var awake by remember { mutableStateOf(false) }
    val long by remember(s) { derivedStateOf { s.total > max(minItems, s.visible * 3) } }
    LaunchedEffect(s.moving, held) { if (s.moving || held) awake = true else { delay(1400); awake = false } }
    val show by animateFloatAsState(if (long && awake) 1f else 0f, M.slowFade, label = "")
    val grow by animateFloatAsState(if (held) 1f else 0f, M.move(), label = "")
    val part = { if (held) at else (s.first.toFloat() / (s.total - s.visible).coerceAtLeast(1)).coerceIn(0f, 1f) }
    if (show == 0f) return
    val knob = 46.dp
    // the way the handle can go; a very short window has none: then there is no handle
    val span = with(androidx.compose.ui.platform.LocalDensity.current) { track - knob.toPx() }.let { if (it > 1f) it else 0f }
    val way by rememberUpdatedState(span)
    val right = Modifier.align(androidx.compose.ui.AbsoluteAlignment.TopRight)
    Hands { Box(right.padding(top = top, bottom = bottom).fillMaxHeight().onSizeChanged { track = it.height.toFloat() }) {
        Box(
            Modifier.align(Alignment.TopEnd).offset { IntOffset(0, (part() * span).roundToInt()) }.graphicsLayer { alpha = if (span > 0f) show else 0f; translationX = (1 - show) * 20.dp.toPx() }
                .width(30.dp).padding(start = 8.dp)
                .pointerInput(s) {
                    awaitEachGesture {
                        val d = awaitFirstDown()
                        if (way <= 0f) return@awaitEachGesture
                        d.consume()
                        at = part()
                        held = true
                        var job: Job? = null
                        verticalDrag(d.id) { c ->
                            val dy = c.position.y - c.previousPosition.y
                            c.consume()
                            if (way > 0f) at = (at + dy / way).coerceIn(0f, 1f)
                            job?.cancel()
                            job = scope.launch { s.to((at * (s.total - 1)).roundToInt().coerceAtLeast(0)) }
                        }
                        held = false
                    }
                }
                .drawBehind {
                    val w = (5 + 4 * grow).dp.toPx()
                    drawRoundRect(p.accent, Offset(size.width - w - 5.dp.toPx(), 0f), Size(w, size.height), CornerRadius(w))
                },
        ) { Spacer(Modifier.width(22.dp).padding(top = knob)) }
        if (grow > .01f) Box(
            Modifier.align(Alignment.TopEnd).offset { IntOffset(-44.dp.roundToPx(), (part() * span).roundToInt()) }
                .graphicsLayer { alpha = grow.coerceIn(0f, 1f); scaleX = .6f + .4f * grow; scaleY = scaleX; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, .5f) }
                .background(p.accent, S.shapePill).padding(horizontal = 16.dp, vertical = 9.dp),
        ) { SwapText(label(s.first), style = T.strong, color = p.onAccent) }
    } }
}

/**
 * Long press + drag selects a range, scrolling at the edges. [keys] = all keys in list order. The page itself starts the selection of
 * single things with a tap once something is selected.
 */
@Composable
fun <K : Any> Modifier.dragSelect(s: Scroller, sel: Selection<K>, keys: List<K>): Modifier {
    val all by rememberUpdatedState(keys)
    val scope = rememberCoroutineScope()
    val buzz = LocalHapticFeedback.current
    return pointerInput(s, sel) {
        var start = -1
        var last = -1
        var before = emptySet<K>()
        var job: Job? = null
        var pos = Offset.Zero
        // the list as it was at the long press: it may change under the finger
        var had = emptyList<K>()
        var map = emptyMap<K, Int>()
        fun update() {
            val i = map[s.keyAt(pos) ?: return] ?: return
            if (i == last) return
            last = i
            val r = if (i < start) i..start else start..i
            sel.setAll(before + r.map { had[it] })
            buzz.performHapticFeedback(HapticFeedbackType.SegmentTick)
        }
        fun begin(o: Offset): Boolean {
            had = all
            map = HashMap<K, Int>(had.size * 2).apply { had.forEachIndexed { i, k -> put(k, i) } }
            pos = o
            start = map[s.keyAt(o) as? K] ?: return false
            before = sel.toSet()
            last = -1
            buzz.performHapticFeedback(HapticFeedbackType.LongPress)
            update()
            return true
        }
        // Everything is watched in the first pass, before the rows see it: after the long press the finger belongs to the selection,
        // so letting go never counts as a tap on the row.
        val first = androidx.compose.ui.input.pointer.PointerEventPass.Initial
        awaitEachGesture {
            val d = awaitFirstDown(false, first)
            val early = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final)
                    val c = e.changes.find { it.id == d.id } ?: return@withTimeoutOrNull true
                    // the row below takes the very first event (the down) for itself: that one does not count
                    if (!c.pressed || c.isConsumed && c.previousPressed || e.changes.size > 1 || (c.position - d.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull true
                }
                @Suppress("UNREACHABLE_CODE") true
            }
            if (early != null || !begin(d.position)) return@awaitEachGesture
            try {
                while (true) {
                    val e = awaitPointerEvent(first)
                    e.changes.forEach { it.consume() }
                    val c = e.changes.find { it.id == d.id } ?: break
                    if (!c.pressed) break
                    if (c.position == pos) continue
                    pos = c.position
                    update()
                    val edge = 90.dp.toPx() * 1.6f
                    val near = pos.y < edge || pos.y > size.height - edge
                    if (!near) { job?.cancel(); job = null } else if (job?.isActive != true) job = scope.launch {
                        while (isActive) {
                            val y = pos.y
                            s.by(if (y < edge) (y - edge) / 6 else ((y - size.height + edge) / 6).coerceAtLeast(0f))
                            update()
                            androidx.compose.runtime.withFrameNanos { }
                        }
                    }
                }
            } finally {
                job?.cancel()
                job = null
            }
        }
    }
}

/** Two fingers step through levels: [onStep] gets +1 (bigger things) or -1 (more things). */
fun Modifier.pinchSteps(onStep: (Int) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(false, androidx.compose.ui.input.pointer.PointerEventPass.Initial)
        var z = 1f
        while (true) {
            val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            if (e.changes.none { it.pressed }) break
            if (e.changes.count { it.pressed } < 2) continue
            z *= e.calculateZoom()
            e.changes.forEach { it.consume() }
            if (z > 1.28f) { onStep(1); z = 1f } else if (z < .78f) { onStep(-1); z = 1f }
        }
    }
}
