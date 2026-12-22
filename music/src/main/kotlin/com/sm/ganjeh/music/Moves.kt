package com.sm.ganjeh.music

import com.sm.ganjeh.design.fromRight
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineStart
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.LocalOnScreen
import com.sm.ganjeh.design.LocalShell
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Stack
import com.sm.ganjeh.design.glyph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

fun smooth(from: Float, to: Float, v: Float): Float { val x = ((v - from) / (to - from)).coerceIn(0f, 1f); return x * x * (3 - 2 * x) }

// ---- pages that grow ----

/** How far the page around has grown out of what was tapped ([from], root bounds), 0..1. Pages move their cover with it. */
class Growth(val from: Rect?, val part: () -> Float)

val LocalGrowth = compositionLocalOf { Growth(null) { 1f } }

/** The cover of a page that grows: at 0 it lies exactly on the picture that was tapped, at 1 in its own place. */
fun Modifier.grown(): Modifier = composed {
    val g = LocalGrowth.current
    val from = g.from
    if (from == null) this else {
        var here by remember { mutableStateOf(Rect.Zero) }
        onGloballyPositioned { val r = it.boundsInRoot(); if (r.width > 0f) here = r }.graphicsLayer {
            val v = g.part()
            if (v < 1f && here.width > 0f) {
                val r = lerp(from, here, v)
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = r.width / here.width; scaleY = scaleX
                translationX = r.left - here.left; translationY = r.top - here.top
            }
        }
    }
}

/** What stands around that cover comes when it has nearly landed. */
fun Modifier.arriving(): Modifier = composed { val g = LocalGrowth.current; if (g.from == null) this else graphicsLayer { alpha = smooth(.55f, .98f, g.part()) } }

private class Sheaf<P : Any>(val at: Stack.At<P>, val from: Rect?, first: Float) { val t = Animatable(first) }

/**
 * The pages of the pane. A page that was opened from a picture grows out of it and shrinks back; others slide in. The page below stays as it
 * was. [origin] gives the picture's place once, for the page that is opened now.
 */
@Composable
fun <P : Any> GrowHost(stack: Stack<P>, active: Boolean, origin: () -> Rect?, content: @Composable (P, Boolean) -> Unit) {
    val holder = rememberSaveableStateHolder()
    val shell = LocalShell.current
    val scope = rememberCoroutineScope()
    val sheaves = remember { mutableStateListOf<Sheaf<P>>().apply { stack.list.forEach { add(Sheaf(it, null, 1f)) } } }
    val back = remember { Animatable(0f) }
    val ids = stack.list.map { it.id }
    LaunchedEffect(ids) {
        for (s in sheaves.toList()) if (s.at.id !in ids) scope.launch {
            s.t.snapTo(s.t.value * (1f - .3f * back.value))
            back.snapTo(0f)
            s.t.animateTo(0f, M.settle())
            sheaves.remove(s)
            holder.removeState(s.at.id)
        }
        for (a in stack.list) if (sheaves.none { it.at.id == a.id }) {
            shell.slim = 0f
            val s = Sheaf(a, origin(), 0f)
            sheaves.add(s)
            scope.launch { s.t.animateTo(1f, M.settle()) }
        }
    }
    PredictiveBackHandler(active && stack.depth > 1) { flow ->
        try { flow.collect { back.snapTo(it.progress) }; stack.pop() } catch (e: CancellationException) { back.animateTo(0f, M.move()) }
    }
    val top = stack.top.id
    val p = C
    val side = if (fromRight) -1 else 1
    Box(Modifier.fillMaxSize()) {
        sheaves.forEachIndexed { i, s ->
            key(s.at.id) {
                // a page that is leaving keeps what the gesture did to it until its own motion has taken it over
                val pulled = { if ((s.at.id == stack.top.id || stack.list.none { it.id == s.at.id }) && i > 0) back.value else 0f }
                val part = { s.t.value * (1f - .3f * pulled()) }
                val growth = remember(s) { Growth(s.from) { part() } }
                val over = sheaves.getOrNull(i + 1)
                val covered = s.at.id != top && s.at.id in ids
                Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer {
                            // a page that is fully covered is not drawn
                            if (over != null && over.t.value >= 1f && back.value == 0f) { alpha = 0f; return@graphicsLayer }
                            if (i == 0) return@graphicsLayer
                            val v = part()
                            if (v >= 1f) return@graphicsLayer
                            if (s.from == null) { alpha = smooth(0f, .7f, v); translationX = (1f - v) * 48.dp.toPx() * side } else {
                                alpha = smooth(0f, .22f, v)
                                val r = lerp(s.from, Rect(0f, 0f, size.width, size.height), v)
                                val c = S.card.toPx() * (1f - v * .4f)
                                clip = true
                                shape = GenericShape { _, _ -> addRoundRect(RoundRect(r, CornerRadius(c))) }
                            }
                        }
                        .then(if (i > 0) Modifier.pointerInput(Unit) { }.drawBehind { drawRect(p.bg) } else Modifier)
                        .then(if (covered) Modifier.clearAndSetSemantics { } else Modifier),
                ) {
                    CompositionLocalProvider(LocalGrowth provides growth, LocalOnScreen provides (LocalOnScreen.current && !covered)) {
                        holder.SaveableStateProvider(s.at.id) { content(s.at.page, active && s.at.id == top) }
                    }
                }
            }
        }
    }
}

// ---- lists put in order by hand ----

/** Moves rows of a list with a handle. The rows that can move start at index [first], [count] of them. */
@Stable
class Sorter(val list: LazyListState) {
    var first = 0
    var count = 0
    var onMove: (Int, Int) -> Unit = { _, _ -> }
    var onDrop: () -> Unit = {}
    var key by mutableStateOf<Any?>(null)
        private set
    var dy by mutableFloatStateOf(0f)
        private set
    var held by mutableStateOf(false)
        private set
    private var at = -1
    private var turn = 0

    fun start(k: Any) { turn++; key = k; dy = 0f; held = true; at = list.layoutInfo.visibleItemsInfo.find { it.key == k }?.index ?: -1 }

    /** True when the row took a new place. */
    fun drag(d: Float): Boolean {
        dy += d
        val all = list.layoutInfo.visibleItemsInfo.filter { it.index in first until first + count }
        val me = all.indexOfFirst { it.key == key }
        // the list has not been laid out since the last move
        if (me < 0 || all[me].index != at) return false
        val to = Sums.target(all[me].offset + dy + all[me].size / 2f, IntArray(all.size) { all[it].offset }, IntArray(all.size) { all[it].size }, me)
        if (to == me) return false
        // the list keeps its place although its first row changes
        if (all[me].index == list.firstVisibleItemIndex || all[to].index == list.firstVisibleItemIndex) list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        dy -= if (to > me) all[to].offset + all[to].size - all[me].size - all[me].offset else all[to].offset - all[me].offset
        at = all[to].index
        onMove(all[me].index - first, at - first)
        return true
    }

    /** How far the row stands over the edge of the list, for scrolling on. */
    fun over(edge: Float): Float {
        val i = list.layoutInfo
        val me = i.visibleItemsInfo.find { it.key == key } ?: return 0f
        val y = me.offset + dy
        val end = i.viewportEndOffset - i.afterContentPadding
        return if (y < edge) y - edge else if (y + me.size > end - edge) y + me.size - end + edge else 0f
    }

    suspend fun drop() {
        val me = turn
        held = false
        onDrop()
        // another row may be taken while this one still settles: then it has the word
        try { Animatable(dy).animateTo(0f, M.move()) { if (turn == me) dy = value } } finally { if (turn == me) key = null }
    }
}

/** The row that is dragged floats over the others, which make room. */
fun LazyItemScope.sortable(s: Sorter, key: Any): Modifier =
    if (s.key == key) Modifier.zIndex(1f).graphicsLayer {
        translationY = s.dy
        scaleX = if (s.held) 1.02f else 1f; scaleY = scaleX
    } else Modifier.animateItem()

/** The handle at the right end of a row. */
@Composable
fun Grip(s: Sorter, key: Any, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val buzz = LocalHapticFeedback.current
    val on = s.key == key && s.held
    Box(
        modifier.pointerInput(s, key) {
            awaitEachGesture {
                val d = awaitFirstDown()
                d.consume()
                s.start(key)
                buzz.performHapticFeedback(HapticFeedbackType.LongPress)
                var job: Job? = null
                fun moved(y: Float) { if (s.drag(y)) buzz.performHapticFeedback(HapticFeedbackType.SegmentTick) }
                try {
                    // every move is taken, so that neither the row (swipe) nor the list gets one
                    while (true) {
                        val c = awaitPointerEvent().changes.find { it.id == d.id } ?: break
                        val y = c.positionChange().y
                        c.consume()
                        if (!c.pressed) break
                        moved(y)
                        if (s.over(28.dp.toPx()) == 0f) { job?.cancel(); job = null } else if (job?.isActive != true) job = scope.launch {
                            while (isActive) {
                                val o = s.over(28.dp.toPx())
                                if (o == 0f) break
                                val went = s.list.scrollBy(o / 4)
                                if (went == 0f) break
                                moved(0f)
                                withFrameNanos { }
                            }
                        }
                    }
                } finally {
                    job?.cancel()
                    // also when the row has just gone with its scope
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { s.drop() }
                }
            }
        },
        Alignment.Center,
    ) { Glyph(Ic.grip, color = if (on) C.accent else C.faint) }
}

/** A row that can be thrown out sideways; what happens shows under it. */
fun Modifier.swipeOff(enabled: Boolean = true, onOff: () -> Unit): Modifier = composed {
    val p = C
    val x = remember { Animatable(0f) }
    var w by remember { mutableFloatStateOf(1f) }
    val scope = rememberCoroutineScope()
    val off by rememberUpdatedState(onOff)
    onGloballyPositioned { w = it.size.width.toFloat() }
        .drawBehind {
            if (x.value == 0f) return@drawBehind
            val a = (abs(x.value) / 60.dp.toPx()).coerceIn(0f, 1f)
            val s = S.rowIcon.toPx()
            val left = if (x.value > 0) 22.dp.toPx() else this.size.width - 22.dp.toPx() - s
            val top = (this.size.height - s) / 2
            inset(left, top, this.size.width - left - s, top) { scale(.7f + .3f * a) { glyph(Ic.trash, p.danger.copy(alpha = a)) } }
        }
        .graphicsLayer { translationX = x.value; alpha = 1f - .5f * (abs(x.value) / w).coerceIn(0f, 1f) }
        .draggable(
            rememberDraggableState { d -> scope.launch { x.snapTo(x.value + d) } }, Orientation.Horizontal, enabled,
            onDragStopped = { v ->
                scope.launch {
                    if (abs(x.value) > w * .38f || abs(v) > 1800 && v * x.value > 0) { x.animateTo(if (x.value > 0) w * 1.1f else -w * 1.1f, M.settle(1f), v); off(); delay(500); x.animateTo(0f, M.move()) } else x.animateTo(0f, M.move(), v)
                }
            },
        )
}
