package com.sm.ganjeh.gallery

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Lang
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Selection
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A wall of any number of photos and videos, newest first: one drawing with its own scroller. Two fingers go through its levels
 * (whole pictures, then 3 to 11 across). [pad] comes from `Page`.
 *
 * [sel] holds [Pic.id]s: long press and drag selects, a tap on a date line takes the whole day; null = no selection. [dated] false = one
 * plain grid without date lines (search results). [head] scrolls above the first picture. [onOpen] gets the index and the place in the window.
 */
@Composable
fun PhotoWall(
    items: List<Pic>, pad: PaddingValues, modifier: Modifier = Modifier, state: WallState = rememberWallState(), sel: Selection<Long>? = null,
    dated: Boolean = true, head: (@Composable () -> Unit)? = null, onOpen: (Int, Rect?) -> Unit,
) {
    val p = C
    val density = LocalDensity.current
    val ctx = LocalContext.current
    val buzz = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    state.scope = scope
    val painter = remember(state, density) { WallPainter(state, ctx, density) }
    var width by remember { mutableIntStateOf(0) }
    val fa = Lang.fa
    val open by rememberUpdatedState(onOpen)
    val list by rememberUpdatedState(items)
    // the wall may still show the list before this one: what the finger sees is what opens
    fun tapped(i: Int) {
        val q = state.plan?.items?.getOrNull(i) ?: return
        val at = if (list.getOrNull(i)?.id == q.id) i else list.indexOfFirst { it.id == q.id }
        if (at >= 0) open(at, state.rectOf(i))
    }
    LaunchedEffect(items, dated, width, density.density, fa) {
        val before = state.plan
        if (width == 0 || before?.fits(items, dated, width, density.density, fa) == true) return@LaunchedEffect
        val p = withContext(Dispatchers.Default) { Plan.make(items, dated, width, density.density, before, state.level) }
        while (!p.has(state.level)) withContext(Dispatchers.Default) { p.level(state.level) }
        state.install(p)
    }
    val moving = state.moving
    LaunchedEffect(moving) { if (!moving) state.rested() }
    DisposableEffect(state) {
        Walls.list.add(state)
        onDispose { Walls.list.remove(state); state.shots.clear() }
    }
    Layout(
        {
            Box(Modifier.fillMaxWidth()) { head?.invoke() }
            Box(Modifier.fillMaxSize()) { com.sm.ganjeh.design.Hands { Scrub(state, pad) } }
            Spoken(state, sel) { tapped(it) }
        },
        modifier.fillMaxSize().clipToBounds()
            .onGloballyPositioned { state.origin = it.positionInRoot() }
            .semantics {
                verticalScrollAxisRange = ScrollAxisRange({ (state.y - state.min).toFloat() }, { state.plan?.let { (state.max(it.level(state.level)) - state.min).toFloat() } ?: 0f })
                scrollBy { _, dy -> scope.launch { state.by(dy) }; true }
            }
            .scrollable(state.scroll, Orientation.Vertical)
            .pointerInput(state, sel, painter) { touch(state, painter, sel, scope, buzz) { i -> tapped(i) } }
            .drawBehind { painter.p = p; painter.sel = sel; with(painter) { paint() } },
    ) { m, c ->
        val h = m[0].measure(Constraints(minWidth = c.maxWidth, maxWidth = c.maxWidth))
        state.frame(c.maxWidth, c.maxHeight, pad.calculateTopPadding().roundToPx(), pad.calculateBottomPadding().roundToPx(), h.height)
        if (width != c.maxWidth) width = c.maxWidth
        val all = Constraints.fixed(c.maxWidth, c.maxHeight)
        val s = m[1].measure(all)
        val v = m[2].measure(all)
        layout(c.maxWidth, c.maxHeight) {
            h.placeWithLayer(0, 0) { state.tick; state.placeHead(this) }
            v.place(0, 0)
            s.place(0, 0)
        }
    }
}

/** The walls that are alive. The viewer flies out of one and back into it. */
internal object Walls {
    val list = ArrayList<WallState>()

    /** The wall that shows [pic] exactly at [place]. */
    fun find(pic: Pic, place: Rect): WallState? = if (pic.id == 0L) null else list.find { val i = it.indexOf(pic); i >= 0 && it.rectOf(i) == place }
}

private suspend fun PointerInputScope.touch(
    s: WallState, painter: WallPainter, sel: Selection<Long>?, scope: CoroutineScope, buzz: HapticFeedback, onOpen: (Int) -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown(false)
    // a finger that stops a fling is not a tap
    val caught = s.moving
    if (down.isConsumed && !caught) return@awaitEachGesture
    val slop = viewConfiguration.touchSlop
    var two = false
    var tapped = false
    val held = try {
        withTimeout(viewConfiguration.longPressTimeoutMillis) {
            while (true) {
                val e = awaitPointerEvent()
                if (e.changes.count { it.pressed } > 1) { two = true; break }
                val c = e.changes.find { it.id == down.id } ?: break
                if (!c.pressed) { tapped = !c.isConsumed && !caught; if (tapped) c.consume(); break }
                if (c.isConsumed || (c.position - down.position).getDistance() > slop) break
            }
        }
        false
    } catch (_: PointerEventTimeoutCancellationException) {
        true
    }
    val at = down.position
    if (tapped) {
        val g = if (sel != null) painter.dateAt(at.x, at.y) else -1
        if (g >= 0) { pickGroup(s, sel!!, g); buzz.performHapticFeedback(HapticFeedbackType.SegmentTick) } else {
            val i = s.cellAt(at)
            if (i >= 0) if (sel != null && sel.active) { sel.toggle(s.plan!!.items[i].id); buzz.performHapticFeedback(HapticFeedbackType.SegmentTick) } else onOpen(i)
        }
        return@awaitEachGesture
    }
    val start = if (held && sel != null && !caught) s.cellAt(at) else -1
    if (start >= 0) {
        // from here on the finger belongs to the selection
        val range = Range(s, sel!!, start)
        buzz.performHapticFeedback(HapticFeedbackType.LongPress)
        var pos = at
        var job: Job? = null
        val edge = 84.dp.toPx()
        fun push(): Float {
            val top = s.topPad + edge * .5f - pos.y
            val end = pos.y - (s.viewH - s.bottomPad - edge * .4f)
            return if (top > 0) -top / 5 else if (end > 0) end / 5 else 0f
        }
        try {
            while (true) {
                val e = awaitPointerEvent()
                e.changes.forEach { it.consume() }
                val c = e.changes.find { it.id == down.id } ?: break
                if (!c.pressed) break
                pos = c.position
                if (range.to(pos)) buzz.performHapticFeedback(HapticFeedbackType.SegmentTick)
                if (push() == 0f) { job?.cancel(); job = null } else if (job?.isActive != true) job = scope.launch {
                    s.scroll.scroll { while (isActive) { withFrameNanos { }; scrollBy(-push().coerceIn(-48f, 48f)); range.to(pos) } }
                }
            }
        } finally { job?.cancel() }
        return@awaitEachGesture
    }
    // scrolling belongs to the scroller; a second finger turns it into a pinch at any time
    // holding = two fingers have the wall now; pinched = this gesture was a pinch at some time
    var holding = false
    var pinched = false
    while (true) {
        if (!two) {
            val e = awaitPointerEvent()
            if (e.changes.none { it.pressed }) break
            if (e.changes.count { it.pressed } < 2) { if (pinched) e.changes.forEach { it.consume() }; continue }
            two = true
        }
        val e = awaitPointerEvent()
        e.changes.forEach { it.consume() }
        if (e.changes.count { it.pressed } < 2) {
            if (holding) { s.release(); holding = false }
            two = false
            if (e.changes.none { it.pressed }) break
            continue
        }
        val c = e.calculateCentroid()
        if (c == Offset.Unspecified) continue
        // a finger that comes back takes the wall out of its settling move again
        if (!holding || !s.grabbed) { s.grab(c.x, c.y); holding = true; pinched = true }
        if (s.pinch(e.calculateZoom(), c.x, c.y)) buzz.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }
}

internal fun WallState.cellAt(o: Offset): Int {
    val p = plan ?: return -1
    if (grabbed || o.y < topPad * .85f) return -1
    return p.level(level).hit(o.x, (o.y + y).toInt())
}

private fun pickGroup(s: WallState, sel: Selection<Long>, g: Int) {
    val p = s.plan ?: return
    val l = p.level(s.level)
    val ids = ArrayList<Long>()
    var all = true
    for (i in l.groups[g] until l.groups[g + 1]) { val id = p.items[i].id; ids.add(id); if (id !in sel) all = false }
    if (all) sel.removeAll(ids) else sel.addAll(ids)
}

/** The range under a dragging finger. What was selected before stays when the range shrinks again. */
private class Range(private val s: WallState, private val sel: Selection<Long>, private val start: Int) {
    private val before = sel.toSet()
    private val items = s.plan!!.items
    private var last = start

    init { sel.set(items[start].id, true) }

    fun to(o: Offset): Boolean {
        val p = s.plan ?: return false
        if (p.items !== items) return false
        val i = p.level(s.level).near(o.x, (o.y + s.y).toInt())
        if (i < 0 || i == last) return false
        val a = minOf(start, i)
        val b = max(start, i)
        for (k in minOf(last, i)..max(last, i)) { val id = items[k].id; sel.set(id, k in a..b || id in before) }
        last = i
        return true
    }
}

/** The handle at the right edge. While it is held, a bubble rolls through the months and the years stand along the edge. */
@Composable
private fun Scrub(s: WallState, pad: PaddingValues) {
    val p = C
    val buzz = LocalHapticFeedback.current
    var held by remember { mutableStateOf(false) }
    var track by remember { mutableFloatStateOf(1f) }
    var awake by remember { mutableStateOf(false) }
    val plan = s.plan ?: return
    val level = s.level
    val long = remember(plan, level, track) { plan.level(level).height > track * 2.5f }
    LaunchedEffect(s.moving, held) { if (s.moving || held) awake = true else { delay(1400); awake = false } }
    val show by animateFloatAsState(if (long && awake) 1f else 0f, M.slowFade, label = "")
    val grow by animateFloatAsState(if (held) 1f else 0f, M.move(), label = "")
    val knob = 46.dp
    val lay = plan.level(level)
    Box(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding()).onGloballyPositioned { track = it.size.height.toFloat() }) {
        if (show == 0f) return@Box
        if (grow > .01f && plan.dated) {
            val years = remember(plan, level) {
                val y = plan.years
                val all = s.max(lay) - s.min
                List(y.size - 1) { g -> plan.title(Level.YEAR, g) to ((lay.top[lay.rowOf(y[g])] - lay.spec.head - s.topPad - s.min) / all).toFloat().coerceIn(0f, 1f) }
            }
            var free = Float.NEGATIVE_INFINITY
            for ((name, part) in years) {
                val at = part * (track - with(LocalDensity.current) { knob.toPx() })
                if (at < free) continue
                free = at + with(LocalDensity.current) { 25.dp.toPx() }
                Txt(
                    name,
                    Modifier.align(Alignment.TopEnd).offset { IntOffset(-20.dp.roundToPx(), at.roundToInt() + 13.dp.roundToPx()) }
                        .graphicsLayer { alpha = grow.coerceIn(0f, 1f); translationX = (1f - grow) * 24.dp.toPx() }
                        .background(p.raised, S.shapePill).padding(horizontal = 8.dp, vertical = 2.dp),
                    T.tiny, p.dim,
                )
            }
        }
        Spacer(
            Modifier.align(Alignment.TopEnd).offset { IntOffset(0, (s.part * (track - knob.toPx())).roundToInt()) }
                .graphicsLayer { alpha = show; translationX = (1 - show) * 20.dp.toPx() }
                .size(32.dp, knob)
                .pointerInput(s) {
                    awaitEachGesture {
                        val d = awaitFirstDown()
                        d.consume()
                        held = true
                        var at = s.part
                        try {
                            verticalDrag(d.id) { c ->
                                val dy = c.position.y - c.previousPosition.y
                                c.consume()
                                // the handle moves under the finger, so its own shift is part of the way
                                at = (at + dy / (track - knob.toPx())).coerceIn(0f, 1f)
                                s.part = at
                            }
                        } finally { held = false; s.rested() }
                    }
                }
                .drawBehind {
                    val w = (5 + 4 * grow).dp.toPx()
                    drawRoundRect(p.accent, Offset(size.width - w - 5.dp.toPx(), 0f), Size(w, size.height), CornerRadius(w))
                },
        )
        if (grow > .01f && plan.dated) {
            val under = with(LocalDensity.current) { 19.dp.toPx() }
            val month by remember(plan, level) {
                derivedStateOf {
                    val l = plan.level(level)
                    if (l.count == 0) "" else {
                        // never older or newer than the date line that is held under the title: the same rule as the painter's
                        val line = (s.y + s.topPad).toInt()
                        val held = l.groups[l.groupAt(line + (under - l.spec.head * .56f).toInt())]
                        plan.title(Level.MONTH, plan.monthOf(max(l.rows[l.rowAt(line)], held)))
                    }
                }
            }
            LaunchedEffect(month) { if (held) buzz.performHapticFeedback(HapticFeedbackType.SegmentTick) }
            Box(
                Modifier.align(Alignment.TopEnd).offset { IntOffset(-64.dp.roundToPx(), (s.part * (track - knob.toPx())).roundToInt() + 2.dp.roundToPx()) }
                    .graphicsLayer { alpha = grow.coerceIn(0f, 1f); scaleX = .6f + .4f * grow; scaleY = scaleX; transformOrigin = TransformOrigin(1f, .5f) }
                    .background(p.accent, S.shapePill).padding(horizontal = 16.dp, vertical = 9.dp),
            ) { SwapText(month, style = T.strong, color = p.onAccent) }
        }
    }
}

/** What TalkBack (and a test) can touch: an empty box over every visible cell, made only while such a service runs and the wall rests. */
@Composable
private fun Spoken(s: WallState, sel: Selection<Long>?, onOpen: (Int) -> Unit) {
    val ctx = LocalContext.current
    val am = remember { ctx.getSystemService(AccessibilityManager::class.java) }
    var on by remember { mutableStateOf(am.isEnabled) }
    DisposableEffect(am) {
        val l = AccessibilityManager.AccessibilityStateChangeListener { on = it }
        am.addAccessibilityStateChangeListener(l)
        onDispose { am.removeAccessibilityStateChangeListener(l) }
    }
    var seen by remember { mutableStateOf(IntRange.EMPTY) }
    val plan = s.plan
    LaunchedEffect(on, plan, s.level, s.moving) {
        if (!on || s.moving || plan == null || plan.items.isEmpty()) { seen = IntRange.EMPTY; return@LaunchedEffect }
        delay(400)
        val l = plan.level(s.level)
        seen = l.rows[l.rowAt((s.y + s.topPad).toInt())] until l.rows[l.rowAt((s.y + s.viewH - s.bottomPad).toInt()) + 1]
    }
    val range = seen
    Layout({
        if (plan != null) for (i in range) if (i in plan.items.indices) {
            val pic = plan.items[i]
            key(pic.id) {
                Spacer(
                    Modifier.layoutId(i).semantics {
                        contentDescription = (if (pic.isVideo) tr("ویدیو", "Video") else tr("عکس", "Photo")) + " " + Fmt.dateTime(pic.time)
                        if (sel != null) selected = pic.id in sel
                        onClick { if (sel != null && sel.active) sel.toggle(pic.id) else onOpen(i); true }
                    },
                )
            }
        }
    }) { m, c ->
        val l = plan?.level(s.level)
        val all = m.map { x ->
            val i = (x.layoutId as? Int) ?: -1
            if (l != null && i in 0 until l.count) i to x.measure(Constraints.fixed(l.w(i).coerceAtLeast(0), l.high[l.rowOf(i)].coerceAtLeast(0)))
            else -1 to x.measure(Constraints.fixed(0, 0))
        }
        layout(c.maxWidth, c.maxHeight) {
            for ((i, p) in all) if (l != null && i in 0 until l.count) p.place(l.x(i), (l.top[l.rowOf(i)] - s.y).roundToInt())
        }
    }
}
