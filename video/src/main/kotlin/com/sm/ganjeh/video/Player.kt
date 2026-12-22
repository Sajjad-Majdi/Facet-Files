package com.sm.ganjeh.video

import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.Reads
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Icon
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.OverlayHost
import com.sm.ganjeh.design.Pane
import com.sm.ganjeh.design.Ring
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Thumb
import com.sm.ganjeh.design.Tint
import com.sm.ganjeh.design.ToastStrip
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.panePalette
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/** Pages of the player that rise from below. */
enum class Leaf { SUBS, SOUND, SPEED, MORE, SLEEP, LINES, FILES, ONLINE, ABOUT }

/** What a finger does now, shown beside it. */
private class Hint(val kind: Int, val at: Offset) {
    companion object { const val LIGHT = 0; const val LOUD = 1; const val SPEED = 2; const val ZOOM = 3; const val DOWN = 4 }
}

/** Taps on one side add up. [n] = how many so far. */
private class Leap(val side: Int, val n: Int, val at: Offset)

/** What the window shows around the film. */
@Stable
class Desk {
    /** starts hidden: the controls slide in over the first frame */
    var shown by mutableStateOf(false)
    var locked by mutableStateOf(false)
    var key by mutableStateOf(false)
    var leaf by mutableStateOf<Leaf?>(null)

    /** every touch of a control starts the waiting anew */
    var touched by mutableIntStateOf(0)
    /** where the time line lies in the window */
    var bar by mutableStateOf(Rect.Zero)
    var speed by mutableFloatStateOf(0f)
    var subAt by mutableFloatStateOf(VideoPrefs.subAt.value)
    var subRect = Rect.Zero

    /** the film window */
    var win = Size.Zero

    /** counts the taps on the size button */
    var sized by mutableIntStateOf(0)
}

/** 1.25 → ۱٫۲۵× */
fun times(v: Float): String {
    val n = (v * 100).roundToInt()
    val s = if (n % 100 == 0) "${n / 100}" else if (n % 10 == 0) "${n / 100}.${n / 10 % 10}" else "${n / 100}." + "${n % 100}".padStart(2, '0')
    return Fmt.digits(if (Fmt.fa) s.replace('.', '٫') else s) + "×"
}

/** The film is dark, so its window always has the dark glass of the video pane. */
@Composable
fun PlayerWindow(act: PlayerActivity) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    Tint(panePalette(Pane.VIDEO, true)) { OverlayHost { Screen(act, act.cinema) } }
}

/** Tinted glass for bars over a film (a blur cannot see the film's own surface). */
@Composable
internal fun Modifier.pane(shape: Shape = S.shapePill): Modifier { val p = C; return clip(shape).background(p.glass).border(1.dp, p.edge, shape) }

@Composable
private fun Screen(act: PlayerActivity, cin: Cinema) {
    val desk = remember { Desk() }
    var win by remember { mutableStateOf(Size.Zero) }
    val zoom = remember { Picture(cin) }
    val stage = act.stage

    LaunchedEffect(cin.key) { desk.shown = true; if (desk.leaf == Leaf.ONLINE) desk.leaf = null }
    LaunchedEffect(desk.shown, desk.touched, cin.playing, desk.leaf, cin.scrub == null) {
        if (desk.shown && cin.playing && desk.leaf == null && cin.scrub == null) { delay(if (cin.begun != null) 5200 else 3400); desk.shown = false }
    }
    LaunchedEffect(cin.begun) { if (cin.begun != null) { delay(7000); cin.begun = null } }
    LaunchedEffect(cin.ended, cin.wanted, cin.fault) { if (cin.ended || !cin.wanted || cin.fault != null) desk.shown = true }
    LaunchedEffect(desk.key, desk.touched) { if (desk.key) { delay(2600); desk.key = false } }
    LaunchedEffect(desk.shown, desk.locked, act.small) { act.bars(desk.shown && !desk.locked && !act.small) }

    // the small window shows the film alone
    LaunchedEffect(act.small) { if (act.small) desk.leaf = null }

    // locked means locked: back only shows the way out
    BackHandler(desk.locked) { desk.key = true; desk.touched++ }

    // the picture goes to its place; the first time at once
    // also when the fingers leave: a small pinch keeps the settings as they were and still has to spring back
    LaunchedEffect(win, cin.aspect, cin.size, cin.setup.mode, cin.setup.zoom, cin.setup.x, cin.setup.y, act.small, zoom.held) { zoom.settle(win, act.small) }
    LaunchedEffect(Unit) { snapshotFlow { floatArrayOf(zoom.sx.value, zoom.sy.value, zoom.x.value, zoom.y.value) }.collect { stage.place(it[0], it[1], it[2], it[3]) } }

    Box(Modifier.fillMaxSize().onSizeChanged { win = Size(it.width.toFloat(), it.height.toFloat()); desk.win = win }) {
        val density = LocalDensity.current
        // how much the bars take at the bottom
        var panel by remember { mutableFloatStateOf(0f) }
        // while a finger seeks, only the time line stays
        val tools = desk.shown && !desk.locked && !act.small && cin.fault == null && desk.leaf == null && cin.scrub == null
        val seeking = cin.scrub != null && !act.small && !desk.locked
        val up by animateFloatAsState(if (tools) 1f else 0f, M.settle(), label = "")
        val low by animateFloatAsState(if (seeking) 1f else 0f, M.settle(), label = "")
        val (fw, fh) = Frame.fit(win.width, win.height, cin.aspect)
        val (ax, ay) = Frame.scale(cin.setup.mode, cin.setup.zoom, win.width, win.height, cin.aspect, cin.real(win.width, win.height) ?: 1f)
        val picture = Rect(Offset(((win.width - fw * ax) / 2).coerceAtLeast(0f), ((win.height - fh * ay) / 2).coerceAtLeast(0f)), Size(minOf(fw * ax, win.width), minOf(fh * ay, win.height)))

        // the card of the next film: the text stands over it. A film that repeats has no next one
        val card = cin.offer && cin.next != null && !cin.repeat && !desk.locked && cin.scrub == null && !act.small
        var cardAt by remember { mutableFloatStateOf(0f) }
        val lift by animateFloatAsState(if (card) 1f else 0f, M.settle(), label = "")
        // the text steps aside for the small picture of a seek
        val words by animateFloatAsState(if (cin.scrub == null && cin.fault == null) 1f else 0f, M.fade, label = "")
        if (!act.small) { Fingers(act, cin, desk, zoom, win, picture); Shade(up, low) }
        // a page beside the film: the text goes to the middle of what is left
        val aside by animateFloatAsState(if (desk.leaf != null && act.landscape) 1f else 0f, M.settle(), label = "")
        // over the shade: the text keeps its full strength. It stands on the time line while that is there
        if (win.width > 0f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = words; translationX = -PANEL.toPx() / 2 * aside }) {
            SubLayer(
                cin, picture, { maxOf(up * (panel - with(density) { 8.dp.toPx() }), lift * cardAt) }, { if (act.small) .04f else desk.subAt },
                // a long line wraps in what the page leaves free
                { PANEL.toPx() * aside },
            ) { desk.subRect = it }
        }
        if (!act.small) {
            Waiting(cin, Modifier.align(Alignment.Center))
            Sized(cin, desk, Modifier.align(Alignment.Center))
            Scrub(cin, desk)
            var broken by remember { mutableStateOf(Fault.BAD) }
            cin.fault?.let { broken = it }
            // the last picture of the film before must not look like this one
            val veil by animateFloatAsState(if (cin.fault != null) 1f else 0f, M.slowFade, label = "")
            val ground = C.bg
            Spacer(Modifier.fillMaxSize().drawBehind { if (veil > 0f) drawRect(ground, alpha = veil) })
            AnimatedVisibility(cin.fault != null && !desk.locked, Modifier.align(Alignment.Center), M.popIn, M.popOut) { Broken(act, cin, broken) }

            Box(Modifier.align(Alignment.TopCenter).windowInsetsPadding(safe).padding(top = 64.dp, start = 12.dp, end = 12.dp).widthIn(max = 440.dp)) {
                Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) { Reads { ToastStrip() }; Timing(cin.hunt) }
            }
            AnimatedVisibility(
                (tools || cin.fault != null) && !desk.locked, Modifier.align(Alignment.TopCenter), fadeIn(M.slowFade) + slideInVertically(M.place) { -it / 3 }, fadeOut(M.fade) + slideOutVertically(M.place) { -it / 3 },
            ) { Top(act, cin, desk) }
            Column(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(safe).padding(bottom = 8.dp)) {
                AnimatedVisibility(
                    card, Modifier.align(Alignment.End).padding(bottom = 4.dp, end = 16.dp),
                    fadeIn(M.slowFade) + slideInHorizontally(M.place) { it / 2 }, fadeOut(M.fade) + slideOutHorizontally(M.place) { it / 2 },
                ) { Box(Modifier.onGloballyPositioned { cardAt = win.height - it.positionInRoot().y + with(density) { 6.dp.toPx() } }) { Next(cin) } }
                Bottom(act, cin, desk, tools, seeking) { panel = win.height - it }
            }
        }
        Flash(act.shots)
    }
    Leaves(act, cin, desk)
}

/** Where the picture stands. Fingers move it directly; when they leave it settles at a whole place. */
@Stable
private class Picture(val cin: Cinema) {
    val sx = Animatable(1f)
    val sy = Animatable(1f)
    val x = Animatable(0f)
    val y = Animatable(0f)
    var held by mutableStateOf(false)
    private var first = true

    suspend fun settle(win: Size, small: Boolean) {
        if (held || win.width <= 0f) return
        val s = cin.setup
        val (ax, ay) = if (small) 1f to 1f else Frame.scale(s.mode, s.zoom, win.width, win.height, cin.aspect, cin.real(win.width, win.height) ?: 1f)
        // a place kept in an upright window may lie outside a lying one
        val (fw, fh) = Frame.fit(win.width, win.height, cin.aspect)
        val gx = if (small || s.mode != Frame.FREE && s.mode != Frame.FILL) 0f else Frame.held(s.x, fw, ax, win.width)
        val gy = if (small || s.mode != Frame.FREE && s.mode != Frame.FILL) 0f else Frame.held(s.y, fh, ay, win.height)
        if (first || small) { first = cin.aspect <= 0f; sx.snapTo(ax); sy.snapTo(ay); x.snapTo(gx); y.snapTo(gy); return }
        kotlinx.coroutines.coroutineScope {
            launch { sx.animateTo(ax, M.settle()) }
            launch { sy.animateTo(ay, M.settle()) }
            launch { x.animateTo(gx, M.settle()) }
            launch { y.animateTo(gy, M.settle()) }
        }
    }

    // where the fingers have brought it, and the way they went, see [Frame.way]
    private var gx = 0f
    private var gy = 0f
    private var gsx = 1f
    private var gsy = 1f
    private var way = 0f
    private var stops = emptyList<Float>()

    fun begin(win: Size) {
        held = true
        gx = x.value; gy = y.value; gsx = sx.value; gsy = sy.value
        stops = Frame.stops(Frame.fill(win.width, win.height, cin.aspect))
        way = Frame.way(ln(gsx.coerceIn(Frame.MIN, Frame.MAX)), stops)
    }

    /** True = it has just come to rest at the whole picture or the full window. */
    fun move(win: Size, zoom: Float, pan: Offset, centre: Offset): Boolean {
        val (w, h) = Frame.fit(win.width, win.height, cin.aspect)
        // the way ends where the zoom ends: turning back answers at once
        if (zoom > 0f) way = (way + ln(zoom)).coerceIn(Frame.way(ln(Frame.MIN), stops), Frame.way(ln(Frame.MAX), stops))
        val v = Frame.zoomAt(way, stops)
        val new = exp(v)
        val rest = v in stops && abs(new - gsx) > .0005f
        val k = new / gsx
        // a stretched picture finds its own shape again on the way
        val newY = new + (gsy * k - new) * .8f
        val ky = newY / gsy
        val c = centre - Offset(win.width / 2, win.height / 2)
        val rx = Frame.room(w, new, win.width) * win.width
        val ry = Frame.room(h, newY, win.height) * win.height
        gx = (c.x + (gx - c.x) * k + pan.x).coerceIn(-rx, rx)
        gy = (c.y + (gy - c.y) * ky + pan.y).coerceIn(-ry, ry)
        gsx = new; gsy = newY
        return rest
    }

    suspend fun show() { val a = gsx; val b = gsy; val c = gx; val d = gy; sx.snapTo(a); sy.snapTo(b); x.snapTo(c); y.snapTo(d) }

    fun leave(win: Size) {
        held = false
        val m = Frame.rest(gsx, Frame.fill(win.width, win.height, cin.aspect))
        cin.picture(m, if (m == Frame.FREE) gsx else 1f, if (m == Frame.FIT) 0f else gx / win.width, if (m == Frame.FIT) 0f else gy / win.height)
    }
}

// ---- fingers ----

private const val TAP = 1
private const val SEEK = 2
private const val LEVEL = 3
private const val PINCH = 4
private const val GONE = 5

/** The whole window as a touch surface, and the small signs that answer a finger. */
@Composable
private fun BoxScope.Fingers(act: PlayerActivity, cin: Cinema, desk: Desk, zoom: Picture, win: Size, picture: Rect) {
    val scope = rememberCoroutineScope()
    val buzz = LocalHapticFeedback.current
    var hint by remember { mutableStateOf<Hint?>(null) }
    var leap by remember { mutableStateOf<Leap?>(null) }
    var pulse by remember { mutableIntStateOf(0) }
    val area by rememberUpdatedState(win)
    val film by rememberUpdatedState(picture)

    LaunchedEffect(act.keyed) { if (act.keyed > 0) { hint = Hint(Hint.LOUD, Offset(win.width - 40, win.height / 2)); delay(1300); hint = null } }
    LaunchedEffect(leap) { if (leap != null) { delay(750); leap = null } }

    Spacer(
        Modifier.fillMaxSize()
            .semantics { contentDescription = tr("فیلم", "Film"); onClick { desk.shown = !desk.shown; true } }
            .pointerInput(Unit) {
                var waiting: Job? = null
                var side = 9
                var last = 0L

                fun tapped(at: Offset, now: Long) {
                    if (desk.locked) { desk.key = true; desk.touched++; return }
                    val s = Frame.side(at.x / area.width)
                    val quick = now - last < 650 && s == side
                    last = now
                    val going = leap
                    when {
                        // the row of taps goes on
                        going != null && quick && s != 0 -> { cin.jump(s * 10_000L); leap = Leap(s, going.n + 1, at) }
                        waiting?.isActive == true && quick -> {
                            waiting?.cancel()
                            if (s == 0) { cin.toggle(); pulse++ } else { cin.jump(s * 10_000L); leap = Leap(s, 1, at) }
                            buzz.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        }
                        else -> { side = s; waiting = scope.launch { delay(240); desk.shown = !desk.shown; desk.touched++ } }
                    }
                }

                awaitEachGesture {
                    val d = awaitFirstDown()
                    // the edges belong to the system: its bars and the back gesture
                    val edge = 26.dp.toPx()
                    val inner = d.position.y > edge && d.position.y < area.height - edge && d.position.x > edge / 2 && d.position.x < area.width - edge / 2
                    var kind = withTimeoutOrNull(420L) { await(d.id, d.position) }
                    if (desk.locked) { if (kind == TAP) tapped(d.position, d.uptimeMillis); return@awaitEachGesture }
                    // a finger that rests on a standing film asks for nothing yet: it may still begin a pinch or a drag
                    if (kind == null && !cin.playing) kind = await(d.id, d.position).let { if (it == TAP) GONE else it }
                    when (kind) {
                        TAP -> tapped(d.position, d.uptimeMillis)
                        SEEK -> if (inner && cin.dur > 0) {
                            val from = cin.pos
                            var dx = 0f
                            var y = d.position.y
                            var ok = false
                            // the end comes also when the window shrinks under the finger
                            try {
                                kind = pull(d.id) { c ->
                                    dx += c.positionChange().x
                                    y = c.position.y
                                    c.consume()
                                    cin.scrubTo(from + Frame.seekBy(dx / area.width, cin.dur))
                                }
                                ok = kind == TAP
                            } finally {
                                // a finger thrown to the top edge takes the seek back
                                cin.scrubEnd(ok && y > edge / 2)
                            }
                        }

                        LEVEL -> if (inner) {
                            if (desk.subRect.inflate(14.dp.toPx()).contains(d.position)) {
                                // from where it is seen: the bars may have lifted it
                                desk.subAt = (film.bottom - desk.subRect.bottom - 6.dp.toPx()) / film.height
                                kind = pull(d.id) { c -> desk.subAt = (desk.subAt - c.positionChange().y / film.height).coerceIn(-(area.height - film.bottom) / film.height, .92f); c.consume() }
                                VideoPrefs.subAt.value = desk.subAt
                            } else if (d.position.x / area.width in .36f..0.64f) {
                                // the middle belongs to neither light nor volume: the film is put down into the disc
                                var y = 0f
                                var far = false
                                try {
                                    kind = pull(d.id) { c ->
                                        y = (y + c.positionChange().y).coerceAtLeast(0f)
                                        c.consume()
                                        act.sink(y)
                                        hint = if (y > 0f) Hint(Hint.DOWN, c.position) else null
                                        if (far != y > area.height * .2f) { far = !far; buzz.performHapticFeedback(HapticFeedbackType.SegmentTick) }
                                    }
                                } finally {
                                    hint = null
                                    if (!(kind == TAP && far && act.listen())) act.sink(null)
                                }
                            } else {
                                val left = d.position.x < area.width / 2
                                if (!left) cin.hearVolume()
                                var part = 0f
                                val from = if (left) act.light else cin.loud
                                hint = Hint(if (left) Hint.LIGHT else Hint.LOUD, d.position)
                                kind = pull(d.id) { c ->
                                    part -= c.positionChange().y / area.height
                                    c.consume()
                                    val v = Frame.level(from, part, if (left) 1f else 2f)
                                    // the lift over 100 % asks for a little more way, so that nobody gets there by chance
                                    if (left) act.light(v) else {
                                        val was = cin.loud
                                        cin.loud(if (from <= 1f && v > 1f) 1f + ((v - 1f) - .12f).coerceAtLeast(0f) else v)
                                        if ((was < 1f) != (cin.loud < 1f)) buzz.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                    }
                                }
                                hint = null
                                // the first finger of a pinch meant nothing by its way
                                if (kind == PINCH) { if (left) act.light(from) else cin.loud(from) }
                            }
                        }

                        null -> if (cin.playing) {
                            buzz.performHapticFeedback(HapticFeedbackType.LongPress)
                            hint = Hint(Hint.SPEED, d.position)
                            desk.speed = 2f
                            cin.hold(2f)
                            var dx = 0f
                            try { while (true) {
                                val e = awaitPointerEvent()
                                if (e.changes.count { it.pressed } > 1) { kind = PINCH; break }
                                val c = e.changes.find { it.id == d.id } ?: break
                                if (!c.pressed) break
                                dx += c.positionChange().x
                                c.consume()
                                val v = Frame.holdSpeed(dx.toDp().value)
                                if (v != desk.speed) { desk.speed = v; cin.hold(v); buzz.performHapticFeedback(HapticFeedbackType.SegmentTick) }
                            } } finally { cin.hold(null); hint = null }
                        }
                    }
                    // also when the second finger comes late, in the middle of something else
                    if (kind == PINCH) {
                        zoom.begin(area)
                        hint = Hint(Hint.ZOOM, Offset(area.width / 2, area.height / 2))
                        // also when the window shrinks under the fingers
                        try { while (true) {
                            val e = awaitPointerEvent()
                            if (e.changes.none { it.pressed }) break
                            if (e.changes.count { it.pressed } > 1) {
                                if (zoom.move(area, e.calculateZoom(), e.calculatePan(), e.calculateCentroid(false))) buzz.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                scope.launch(start = CoroutineStart.UNDISPATCHED) { zoom.show() }
                            }
                            e.changes.forEach { it.consume() }
                        } } finally { zoom.leave(area); hint = null }
                    }
                }
            },
    )

    Leaping(leap)
    Pulse(pulse, cin.wanted)
    var last by remember { mutableStateOf<Hint?>(null) }
    if (hint != null) last = hint
    AnimatedVisibility(hint != null, Modifier.fillMaxSize(), fadeIn(M.fade), fadeOut(M.slowFade)) {
        val h = last ?: return@AnimatedVisibility
        when (h.kind) {
            Hint.LIGHT -> Level(act.light, 1f, Ic.sun, Modifier.beside(h.at, 76.dp))
            Hint.LOUD -> Level(cin.loud, 2f, if (cin.loud <= 0f) Ic.mute else Ic.volume, Modifier.beside(h.at, (-76).dp))
            Hint.DOWN -> Sign(Ic.headphones, tr("فقط صدا", "Sound only"), Modifier.above(72.dp) { h.at })
            Hint.SPEED -> Sign(Ic.forward, times(desk.speed), Modifier.above(48.dp) { h.at })
            else -> Sign(Ic.aspect, Fmt.percent((zoom.sx.value * 100).roundToInt()), Modifier.above(0.dp) { h.at })
        }
    }
}

/** Waits until it is clear what the first finger wants. */
private suspend fun AwaitPointerEventScope.await(id: PointerId, start: Offset): Int {
    while (true) {
        val e = awaitPointerEvent()
        if (e.changes.count { it.pressed } > 1) return PINCH
        val c = e.changes.find { it.id == id } ?: return GONE
        if (c.isConsumed) return GONE
        if (!c.pressed) { c.consume(); return TAP }
        val m = c.position - start
        if (m.getDistance() > viewConfiguration.touchSlop) return if (abs(m.x) > abs(m.y)) SEEK else LEVEL
    }
}

/** Follows one finger. TAP = it was lifted, PINCH = a second one came, GONE = it was taken away. */
private suspend fun AwaitPointerEventScope.pull(id: PointerId, onMove: (PointerInputChange) -> Unit): Int {
    while (true) {
        val e = awaitPointerEvent()
        if (e.changes.count { it.pressed } > 1) return PINCH
        val c = e.changes.find { it.id == id } ?: return GONE
        if (c.isConsumed) return GONE
        if (!c.pressed) { c.consume(); return TAP }
        if (c.positionChange() != Offset.Zero) onMove(c)
    }
}

/** Puts something over a point, inside the window; under it when there is no room. */
internal fun Modifier.above(gap: Dp, at: Density.() -> Offset) = layout { m, c ->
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

/** Puts something to one side of a point ([away] < 0 = left of it), inside the window. */
private fun Modifier.beside(at: Offset, away: Dp) = layout { m, c ->
    val p = m.measure(c.copy(minWidth = 0, minHeight = 0))
    layout(c.maxWidth, c.maxHeight) {
        val side = 20.dp.roundToPx()
        p.place(
            ((at.x + away.toPx()).roundToInt() - p.width / 2).coerceIn(side, (c.maxWidth - side - p.width).coerceAtLeast(side)),
            (at.y.roundToInt() - p.height / 2).coerceIn(side, (c.maxHeight - side - p.height).coerceAtLeast(side)),
        )
    }
}

/** A glass column that fills with light: brightness or volume. Over 100 % it changes its colour. */
@Composable
private fun Level(value: Float, max: Float, icon: Icon, modifier: Modifier) {
    val p = C
    val over = value > 1.001f
    val c by androidx.compose.animation.animateColorAsState(if (over) p.tone(40f) else p.accent, M.color, label = "")
    val top = if (max > 1f && over) max else 1f
    val part by animateFloatAsState((value / top).coerceIn(0f, 1f), M.touch(), label = "")
    Column(modifier.halo(.7f).padding(vertical = 12.dp).width(58.dp), Arrangement.spacedBy(9.dp), Alignment.CenterHorizontally) {
        Txt(Fmt.percent((value * 100).roundToInt()), style = T.strong.lit())
        Spacer(
            Modifier.size(6.dp, 116.dp).drawBehind {
                val r = CornerRadius(size.width)
                drawRoundRect(p.text, cornerRadius = r, alpha = .3f)
                if (part > 0f) { val h = (size.height * part).coerceAtLeast(size.width); drawRoundRect(c, Offset(0f, size.height - h), Size(size.width, h), r) }
            },
        )
        com.sm.ganjeh.design.SwapIcon(icon, 20.dp, p.text)
    }
}

@Composable
private fun Sign(icon: Icon, text: String, modifier: Modifier) = Row(modifier.halo(.7f).padding(horizontal = 16.dp, vertical = 9.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Glyph(icon, size = 20.dp, color = C.accent)
    SwapText(text, style = T.head.lit())
}

/** Says which size the button has chosen. */
@Composable
private fun Sized(cin: Cinema, desk: Desk, modifier: Modifier) {
    var on by remember { mutableStateOf(false) }
    LaunchedEffect(desk.sized) { if (desk.sized > 0) { on = true; delay(1300); on = false } }
    AnimatedVisibility(on, modifier, M.popIn, M.popOut) { Sign(Ic.aspect, sizeName(cin.setup.mode), Modifier) }
}

/** The lines of the subtitle are being put in time; the film goes on meanwhile. */
@Composable
private fun Timing(h: Hunt) = AnimatedVisibility(h.timing != null, enter = M.popIn, exit = M.popOut) {
    var last by remember { mutableFloatStateOf(0f) }
    h.timing?.let { last = it }
    Hands { Row(Modifier.pane().padding(start = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Ring(last.coerceAtLeast(.02f), size = 20.dp)
        Reads { Txt(tr("هم‌زمان‌سازی زیرنویس", "Timing the subtitle"), style = T.small) }
        Rolling(Fmt.percent((last * 100).roundToInt()), Modifier.widthIn(min = 40.dp), T.small, C.dim)
        IconBtn(Ic.close, tr("لغو", "Cancel"), size = 18.dp, color = C.text) { h.stopSync() }
    } }
}

/** Light runs over the side that was tapped, with the seconds so far. */
@Composable
private fun Leaping(leap: Leap?) {
    val p = C
    var last by remember { mutableStateOf<Leap?>(null) }
    if (leap != null) last = leap
    val on by animateFloatAsState(if (leap != null) 1f else 0f, M.slowFade, label = "")
    val wave = remember { Animatable(0f) }
    LaunchedEffect(leap) { if (leap != null) { wave.snapTo(0f); wave.animateTo(1f, M.settle()) } }
    val l = last ?: return
    if (on == 0f) return
    Box(
        Modifier.fillMaxSize().drawBehind {
            val r = size.height * 1.05f
            val c = Offset(if (l.side < 0) size.width * .3f - r else size.width * .7f + r, size.height / 2)
            drawCircle(p.accent, r, c, alpha = .13f * on)
            val w = wave.value
            if (w < 1f) androidx.compose.ui.graphics.Path().apply { addOval(Rect(c, r)) }.let { path ->
                drawContext.canvas.save(); drawContext.canvas.clipPath(path)
                drawCircle(p.accent, size.minDimension * .8f * w, l.at, alpha = .22f * (1f - w))
                drawContext.canvas.restore()
            }
        },
    ) {
        Column(
            Modifier.align(if (l.side < 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 44.dp).graphicsLayer { alpha = on; translationX = (1f - wave.value) * -l.side * 18.dp.toPx() }.halo(.7f, .9f).padding(horizontal = 14.dp, vertical = 8.dp),
            Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally,
        ) {
            Glyph(if (l.side < 0) Ic.rewind else Ic.forward, size = 30.dp, color = p.text)
            Row(verticalAlignment = Alignment.CenterVertically) {
                // the word stands after the number in the direction of its language
                if (Fmt.fa) Txt("ثانیه", Modifier.padding(end = 5.dp), T.strong)
                Rolling(Fmt.num(l.n * 10), style = T.head)
                if (!Fmt.fa) Txt("s", Modifier.padding(start = 4.dp), T.strong)
            }
        }
    }
}

/** A double tap in the middle answers with a big sign that melts away. */
@Composable
private fun BoxScope.Pulse(n: Int, playing: Boolean) {
    val t = remember { Animatable(1f) }
    LaunchedEffect(n) { if (n > 0) { t.snapTo(0f); t.animateTo(1f, androidx.compose.animation.core.tween(380)) } }
    if (t.value >= 1f) return
    Box(Modifier.align(Alignment.Center).graphicsLayer { val v = t.value; alpha = 1f - v; scaleX = .8f + .6f * v; scaleY = scaleX }.halo(.6f).size(84.dp), Alignment.Center) {
        Glyph(if (playing) Ic.play else Ic.pause, size = 54.dp, color = C.text, filled = true)
    }
}

@Composable
private fun Waiting(cin: Cinema, modifier: Modifier) {
    var late by remember { mutableStateOf(false) }
    val on = cin.waiting && cin.fault == null
    LaunchedEffect(on) { if (on) { delay(450); late = true } else late = false }
    AnimatedVisibility(late, modifier, M.popIn, M.popOut) { Ring(size = 90.dp, width = 3.dp) }
}

@Composable
private fun Flash(n: Int) {
    val p = C
    val t = remember { Animatable(0f) }
    LaunchedEffect(n) { if (n > 0) { t.snapTo(.85f); t.animateTo(0f, androidx.compose.animation.core.tween(300)) } }
    if (t.value > 0f) Spacer(Modifier.fillMaxSize().drawBehind { drawRect(p.text, alpha = t.value) })
}

// ---- cards ----

/** What comes after this film, in its last seconds. */
@Composable
private fun Next(cin: Cinema) {
    val p = C
    val path = remember { cin.next } ?: return
    val name = remember(path) { Shelves.nameOf(path) }
    val thumb by produceState<com.sm.ganjeh.core.ThumbKey?>(null, path) {
        value = withContext(Io.disk) {
            val dir = path.substringBeforeLast('/')
            val pic = Index.pics.value?.find { it.dir == dir && it.path == path }
            if (path.startsWith("/")) Kinds.thumb(path, pic?.modified ?: File(path).lastModified(), pic?.id ?: 0) else null
        }
    }
    var left by remember { mutableFloatStateOf(1f) }
    val auto = remember { VideoPrefs.autoNext.value }
    LaunchedEffect(cin.playing) { while (true) { left = ((cin.dur - cin.pos) / 20_000f).coerceIn(0f, 1f); if (!cin.playing) break; delay(250) } }
    Hands { Row(
        Modifier.pane(S.shapeCard).tap(S.card, .03f) { cin.next() }.padding(6.dp).widthIn(max = 330.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Thumb(thumb, Modifier.size(92.dp, 54.dp), 54.dp, S.shapeSmall, Kind.VIDEO)
        Column(Modifier.weight(1f, false)) {
            Txt(if (name.isEpisode) tr("قسمت بعدی", "Next episode") else tr("ویدیوی بعدی", "Next video"), style = T.small, color = p.accent)
            Txt(if (name.isEpisode) partName(name) else name.title, style = T.strong)
        }
        Box(contentAlignment = Alignment.Center) {
            if (auto) Ring(1f - left, size = 36.dp)
            IconBtn(Ic.close, tr("بستن", "Close"), size = 18.dp, color = p.text) { cin.offer = false }
        }
    } }
}

@Composable
private fun Broken(act: PlayerActivity, cin: Cinema, f: Fault) {
    val p = C
    Column(
        Modifier.padding(20.dp).widthIn(max = 420.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
    ) {
        Glyph(if (f == Fault.LINK) Ic.globe else Ic.warning, size = 34.dp, color = p.danger)
        Txt(
            when (f) {
                Fault.GONE -> tr("این فایل دیگر سر جایش نیست", "This file is no longer there")
                Fault.LINK -> tr("این پیوند پاسخ نمی‌دهد", "This link does not answer")
                Fault.BAD -> tr("این ویدیو پخش نمی‌شود", "This video cannot be played")
            },
            style = T.strong, lines = 2, align = androidx.compose.ui.text.style.TextAlign.Center,
        )
        SwapText(cin.name.title, style = T.small, color = p.dim)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (f == Fault.GONE) Btn(tr("بستن", "Close"), { act.finish() }) else {
                Btn(tr("باز کردن با برنامه دیگر", "Open with another app"), { act.elsewhere() }, kind = BtnKind.SOFT)
                if (f == Fault.LINK) Btn(tr("دوباره", "Try again"), { cin.retry() }, icon = Ic.refresh)
            }
            if (cin.next != null) Btn(tr("ویدیوی بعدی", "Next video"), { cin.next() }, icon = Ic.next)
        }
    }
}
