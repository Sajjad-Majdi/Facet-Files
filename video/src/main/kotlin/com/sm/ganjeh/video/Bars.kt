package com.sm.ganjeh.video

import androidx.compose.ui.unit.LayoutDirection
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Icon
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Over
import com.sm.ganjeh.design.Reads
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Sheet
import com.sm.ganjeh.design.SwapIcon
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.cover
import com.sm.ganjeh.design.fromRight
import com.sm.ganjeh.design.parts
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

// The controls lie on the film as light: no boxes, only a soft shade that lets white signs be read on every scene.

/** Clear of the buttons of the phone and its camera, in every turned position. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
internal val safe @Composable get() = WindowInsets.navigationBarsIgnoringVisibility.union(WindowInsets.displayCutout)

private val DRIVE = 74.dp

/** width of a page beside the film */
internal val PANEL = 352.dp
private val TOOLS = 54.dp
private val LINE = 48.dp

/** Things that come and go in place, in any scope. */
@Composable
internal fun Come(on: Boolean, modifier: Modifier = Modifier, enter: EnterTransition = M.popIn, exit: ExitTransition = M.popOut, content: @Composable () -> Unit) =
    AnimatedVisibility(on, modifier, enter, exit) { content() }

private val rise = fadeIn(M.slowFade) + slideInVertically(M.place) { it / 3 }
private val sink = fadeOut(M.fade) + slideOutVertically(M.place) { it / 3 }

/** Text over the film: a soft shadow holds it on bright scenes. */
@Composable
internal fun TextStyle.lit(): TextStyle = merge(shadow = Shadow(C.scrim.copy(alpha = .8f), Offset(0f, 1f), 7f))

/** A soft dark cloud behind a sign on the film, without an edge. */
@Composable
internal fun Modifier.halo(strength: Float = .5f, reach: Float = 1f): Modifier {
    val dark = C.scrim
    return drawWithCache {
        val r = size.maxDimension * .95f * reach
        val b = Brush.radialGradient(0f to dark.copy(alpha = strength), .3f to dark.copy(alpha = strength * .72f), .6f to dark.copy(alpha = strength * .26f), .82f to dark.copy(alpha = strength * .06f), 1f to dark.copy(alpha = 0f), center = Offset(size.width / 2, size.height / 2), radius = r)
        onDrawBehind { scale(size.width / size.maxDimension, size.height / size.maxDimension) { drawCircle(b, r) } }
    }
}

/** A sign on the film for a thumb: white, large, with nothing around it. */
@Composable
internal fun Key(
    icon: Icon, label: String, desk: Desk, modifier: Modifier = Modifier, target: Dp = 54.dp, size: Dp = 26.dp, filled: Boolean = false, on: Boolean = false,
    mirror: Boolean = false, shade: Float = .22f, onLong: (() -> Unit)? = null, onClick: () -> Unit,
) = Box(
    modifier.tap(S.pill, .12f, label = label, onLong = onLong?.let { f -> { desk.touched++; f() } }) { desk.touched++; onClick() }.size(target).halo(shade, .8f), Alignment.Center,
) { SwapIcon(icon, size, if (on) C.accent else C.text, filled, if (mirror) Modifier.graphicsLayer { scaleX = -1f } else Modifier) }

/** Dusk at the two edges, the film between them stays as it is; [line] = only the time line is there. */
@Composable
internal fun Shade(up: Float, line: Float) {
    val d = C.scrim
    if (up > 0f || line > 0f) Spacer(
        Modifier.fillMaxSize().drawWithCache {
            fun fall(k: Float) = arrayOf(0f to d.copy(alpha = .84f * k), .3f to d.copy(alpha = .66f * k), .65f to d.copy(alpha = .26f * k), 1f to d.copy(alpha = 0f))
            val top = 132.dp.toPx().coerceAtMost(size.height * .4f)
            val low = 210.dp.toPx().coerceAtMost(size.height * .5f)
            val a = Brush.verticalGradient(*fall(1f), startY = 0f, endY = top)
            val b = Brush.verticalGradient(*fall(1f), startY = size.height, endY = size.height - low)
            onDrawBehind {
                if (up > 0f) drawRect(a, size = Size(size.width, top), alpha = up)
                drawRect(b, Offset(0f, size.height - low), Size(size.width, low), alpha = maxOf(up, line))
            }
        },
    )
}

// ---- top ----

/** The way back and the name, at the other end what the film says and sounds like, and the rest. Persian from the right edge, English from the left. */
@Composable
internal fun Top(act: PlayerActivity, cin: Cinema, desk: Desk) = Reads {
    Column(Modifier.fillMaxWidth().windowInsetsPadding(safe).padding(horizontal = 14.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Key(Ic.arrowLeft, tr("بازگشت", "Back"), desk, mirror = fromRight) { act.finish() }
            Column(Modifier.weight(1f)) {
                val n = cin.name
                SwapText(n.title, style = T.strong.lit())
                Come(n.isEpisode, enter = M.growIn, exit = M.growOut) { SwapText(parts(partName(n), n.episodeTitle), style = T.small.lit(), color = C.onSoft) }
            }
            Come(cin.fault == null) {
                Row {
                    Key(Ic.audioTrack, tr("صدا", "Sound"), desk) { desk.leaf = Leaf.SOUND }
                    Key(if (cin.subNow.isEmpty()) Ic.captionsOff else Ic.captions, tr("زیرنویس", "Subtitles"), desk, onLong = { cin.sub(if (cin.subNow.isEmpty()) "" else "off") }) { desk.leaf = Leaf.SUBS }
                    Key(Ic.more, tr("بیشتر", "More"), desk) { desk.leaf = Leaf.MORE }
                }
            }
        }
        // under the name: away from the faces and from the text of the film
        Come(cin.begun != null && cin.fault == null, Modifier.padding(start = 44.dp), M.growIn, M.growOut) { Resumed(cin, desk) }
    }
}

// ---- play ----

/** Play in the middle and largest, ten seconds at its sides, the neighbours outside. */
@Composable
private fun Drive(cin: Cinema, desk: Desk, gap: Dp) = Row(Modifier.height(DRIVE), Arrangement.spacedBy(gap), Alignment.CenterVertically) {
    Side(cin.prev != null) { Key(Ic.prev, tr("قبلی", "Previous"), desk, size = 25.dp, filled = true) { cin.prev() } }
    Step(cin, desk, -1)
    Play(cin, desk)
    Step(cin, desk, 1)
    Side(cin.next != null) { Key(Ic.next, tr("بعدی", "Next"), desk, size = 25.dp, filled = true) { cin.next() } }
}

/** Keeps its place, so that play stays in the middle. */
@Composable
private fun Side(on: Boolean, content: @Composable () -> Unit) = Box(Modifier.size(54.dp)) { Come(on, content = content) }

@Composable
private fun Play(cin: Cinema, desk: Desk) {
    val white = C.text
    // 0 = play, 1 = pause: the triangle opens into two bars
    val t by animateFloatAsState(if (cin.wanted) 1f else 0f, M.move(), label = "")
    Box(Modifier.tap(S.pill, .1f, label = if (cin.ended) tr("از اول", "Start over") else if (cin.wanted) tr("مکث", "Pause") else tr("پخش", "Play")) { desk.touched++; cin.toggle() }.size(DRIVE).halo(.3f, .8f), Alignment.Center) {
        AnimatedContent(cin.ended, transitionSpec = { M.popIn.togetherWith(M.popOut).using(null) }, contentAlignment = Alignment.Center, label = "") { over ->
            if (over) Glyph(Ic.refresh, size = 46.dp, color = white) else {
                val path = remember { Path() }
                Spacer(Modifier.size(58.dp).drawBehind { scale(size.width / 24f, Offset.Zero) { shape(path, t); drawPath(path, white); drawPath(path, white, style = ROUND) } })
            }
        }
    }
}

private val ROUND = Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round)

/** The sign between play and pause, on a 24 grid. */
private fun shape(p: Path, t: Float) {
    fun m(a: Float, b: Float) = a + (b - a) * t
    p.reset()
    p.moveTo(m(7.2f, 6.6f), m(4.6f, 5f)); p.lineTo(m(13.4f, 9.2f), m(8.3f, 5f)); p.lineTo(m(13.4f, 9.2f), m(15.7f, 19f)); p.lineTo(m(7.2f, 6.6f), m(19.4f, 19f)); p.close()
    p.moveTo(m(13.4f, 14.8f), m(8.3f, 5f)); p.lineTo(m(19.6f, 17.4f), m(12f, 5f)); p.lineTo(m(19.6f, 17.4f), m(12f, 19f)); p.lineTo(m(13.4f, 14.8f), m(15.7f, 19f)); p.close()
}

/** Ten seconds back or forward. The ring turns with the tap and the number adds up while the taps go on. */
@Composable
private fun Step(cin: Cinema, desk: Desk, way: Int) {
    val white = C.text
    val scope = rememberCoroutineScope()
    val turn = remember { Animatable(0f) }
    var n by remember { mutableIntStateOf(0) }
    LaunchedEffect(n) { if (n > 0) { delay(900); n = 0 } }
    Box(
        Modifier.tap(S.pill, .1f, label = if (way < 0) tr("۱۰ ثانیه عقب", "Back 10 seconds") else tr("۱۰ ثانیه جلو", "Forward 10 seconds")) {
            desk.touched++; n++; cin.jump(way * 10_000L)
            scope.launch { turn.animateTo(0f, M.move(), way * 1400f) }
        }.size(58.dp).halo(.24f, .8f),
        Alignment.Center,
    ) {
        Glyph(Ic.rotateCw, Modifier.graphicsLayer { rotationZ = turn.value; scaleX = if (way < 0) -1f else 1f }, 40.dp, white, stroke = 1.3f)
        Rolling(Fmt.num(n.coerceAtLeast(1) * 10), Modifier.clearAndSetSemantics { }, T.tiny.merge(fontWeight = T.strong.fontWeight), white)
    }
}

// ---- bottom ----

/**
 * The time line, long and thin, and under it in one row: lock and turn, the play group, picture size and small window. Upright it takes two rows.
 * [tools] = all of it, [line] = the time line alone (a finger seeks on the film). [onTop] = where it begins in the window.
 */
@Composable
internal fun Bottom(act: PlayerActivity, cin: Cinema, desk: Desk, tools: Boolean, line: Boolean, onTop: (Float) -> Unit) = Hands {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
        Box(Modifier.fillMaxWidth().height(LINE).onGloballyPositioned { onTop(it.boundsInRoot().top) }) { Come(tools || line, enter = rise, exit = sink) { Times(cin, desk) } }
        val ends = @Composable {
            Row(Modifier.fillMaxWidth().height(TOOLS), verticalAlignment = Alignment.CenterVertically) {
                // the way out of the lock is where the way in was
                Come(tools || desk.locked && (desk.key || cin.fault != null), enter = rise, exit = sink) {
                    Key(if (desk.locked) Ic.lockOpen else Ic.lock, if (desk.locked) tr("باز کردن قفل", "Unlock") else tr("قفل", "Lock"), desk, on = desk.locked, shade = if (desk.locked) .6f else .22f) {
                        if (desk.locked) { desk.locked = false; desk.key = false; desk.shown = true } else { desk.shown = false; desk.locked = true; desk.key = true }
                    }
                }
                Come(tools, enter = rise, exit = sink) { Key(Ic.turn, tr("چرخاندن", "Turn"), desk) { act.turn() } }
                Spacer(Modifier.weight(1f))
                Come(tools, enter = rise, exit = sink) {
                    Row {
                        Key(Ic.aspect, tr("اندازه تصویر", "Picture size"), desk, on = cin.setup.mode != Frame.FIT) { resize(cin) }
                        Key(Ic.pip, tr("پنجره کوچک", "Small window"), desk) { act.shrink() }
                    }
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // lying but narrow (a split screen, a small phone): the play group draws together, or takes its own row as upright
            val gap = if (act.landscape) Frame.driveGap(maxWidth.value) else 0
            if (gap > 0) Box(Modifier.fillMaxWidth().height(DRIVE), Alignment.Center) {
                ends()
                Come(tools, enter = rise, exit = sink) { Drive(cin, desk, gap.dp) }
            } else Column {
                Box(Modifier.fillMaxWidth().height(DRIVE), Alignment.Center) { Come(tools, enter = rise, exit = sink) { Drive(cin, desk, 6.dp) } }
                ends()
            }
        }
    }
}

/** Where the film went on from; a tap takes it from the start. It leaves by itself. */
@Composable
private fun Resumed(cin: Cinema, desk: Desk) {
    // the next episode may tell its own place while this is still here; while it leaves, the last one stays
    var at by remember { mutableLongStateOf(0) }
    cin.begun?.let { at = it }
    Reads {
        Row(Modifier.tap(S.pill, .04f) { desk.touched++; cin.begun = null; cin.seek(0) }.heightIn(min = 48.dp).padding(horizontal = 14.dp).halo(.35f), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
            val t = Fmt.time(at)
            SwapText(tr("ادامه از $t", "Resumed at $t"), style = T.small.lit())
            Txt(tr("از اول", "Start over"), style = T.small.merge(fontWeight = T.strong.fontWeight).lit(), color = C.accent)
        }
    }
}

@Composable
private fun Times(cin: Cinema, desk: Desk) {
    val p = C
    var at by remember { mutableLongStateOf(cin.pos) }
    var loaded by remember { mutableLongStateOf(0) }
    var left by remember { mutableStateOf(false) }
    LaunchedEffect(cin.playing, cin.jumps, cin.key) {
        while (true) {
            // some files run on a little after the length they tell
            at = if (cin.dur > 0) cin.pos.coerceAtMost(cin.dur) else cin.pos
            loaded = cin.player.bufferedPosition
            if (!cin.playing) { delay(400); at = if (cin.dur > 0) cin.pos.coerceAtMost(cin.dur) else cin.pos; loaded = cin.player.bufferedPosition; if (!cin.waiting) break }
            delay(if (cin.dur < 120_000) 50 else 250)
        }
    }
    val shown = cin.scrub ?: at
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        val style = T.small.merge(fontWeight = T.strong.fontWeight).lit()
        Rolling(Fmt.time(shown), Modifier.widthIn(min = 42.dp).clipToBounds(), style, p.text)
        SeekBar(cin, desk, shown, loaded, Modifier.weight(1f))
        Box(Modifier.tap(S.small, .06f, label = tr("زمان مانده یا کل", "Time left or total")) { desk.touched++; left = !left }.widthIn(min = 48.dp).height(LINE), Alignment.CenterEnd) {
            if (cin.dur > 0) { if (left) Rolling(Fmt.time(shown - cin.dur), Modifier.clipToBounds(), style, p.text) else SwapText(Fmt.time(cin.dur), style = style, color = p.text) }
        }
    }
}

/** Time as a thin line that swells under the finger: loaded part, watched part, the loop marks. Lift the finger away from it for fine steps. */
@Composable
private fun SeekBar(cin: Cinema, desk: Desk, at: Long, loaded: Long, modifier: Modifier) {
    val p = C
    var held by remember { mutableStateOf(false) }
    val grow by animateFloatAsState(if (held) 1f else if (cin.scrub != null) .5f else 0f, M.touch(), label = "")
    val d = cin.dur.coerceAtLeast(1)
    val part by animateFloatAsState(if (cin.dur <= 0) 0f else (at.toFloat() / d).coerceIn(0f, 1f), if (cin.scrub != null) snap() else M.settle(), label = "")
    val full by animateFloatAsState(if (cin.dur <= 0) 0f else (loaded.toFloat() / d).coerceIn(0f, 1f), M.settle(), label = "")
    Spacer(
        modifier.height(LINE).onGloballyPositioned { desk.bar = it.boundsInRoot() }
            .semantics {
                contentDescription = tr("جای پخش", "Position")
                progressBarRangeInfo = ProgressBarRangeInfo(part, 0f..1f)
                setProgress { cin.seek((it * d).toLong()); true }
            }
            .pointerInput(cin.key) {
                val pad = PAD.toPx()
                awaitEachGesture {
                    val f = awaitFirstDown()
                    // read here: a length that grows while the film plays must not cut a drag
                    if (cin.dur <= 0) return@awaitEachGesture
                    f.consume()
                    val w = size.width - 2 * pad
                    var ms = ((f.position.x - pad) / w).coerceIn(0f, 1f) * cin.dur
                    held = true
                    cin.scrubTo(ms.toLong())
                    var ok = false
                    try {
                        ok = drag(f.id) { c ->
                            val away = abs(c.position.y - size.height / 2).toDp().value
                            ms = (ms + c.positionChange().x / w * cin.dur * Frame.fineness(away)).coerceIn(0f, cin.dur.toFloat())
                            c.consume()
                            cin.scrubTo(ms.toLong())
                        }
                    } finally {
                        cin.scrubEnd(ok)
                        held = false
                    }
                    desk.touched++
                }
            }
            .drawBehind {
                val pad = PAD.toPx()
                val w = size.width - 2 * pad
                val y = size.height / 2
                val th = (3 + 7 * grow).dp.toPx()
                drawLine(p.text, Offset(pad, y), Offset(pad + w, y), th, StrokeCap.Round, alpha = .3f)
                if (full > part) drawLine(p.text, Offset(pad, y), Offset(pad + w * full, y), th, StrokeCap.Round, alpha = .3f)
                val x = pad + w * part
                if (x > pad) drawLine(p.accent, Offset(pad, y), Offset(x, y), th, StrokeCap.Round)
                val m = 8.dp.toPx()
                if (cin.a >= 0) {
                    val a = pad + w * cin.a / d
                    if (cin.b >= 0) drawLine(p.tone(40f), Offset(a, y), Offset(pad + w * cin.b / d, y), th)
                    drawLine(p.tone(40f), Offset(a, y - m), Offset(a, y + m), 3.dp.toPx(), StrokeCap.Round)
                }
                if (cin.b >= 0) { val b = pad + w * cin.b / d; drawLine(p.tone(40f), Offset(b, y - m), Offset(b, y + m), 3.dp.toPx(), StrokeCap.Round) }
                drawCircle(p.scrim, (8.5f + 5 * grow).dp.toPx(), Offset(x, y), alpha = .3f)
                drawCircle(p.accent, (7 + 5 * grow).dp.toPx(), Offset(x, y))
            },
    )
}

private val PAD = 8.dp

/** The picture of the place the finger points to, over the time line, with its time and how far it is. */
@Composable
internal fun Scrub(cin: Cinema, desk: Desk) {
    val to = cin.scrub
    var last by remember { mutableLongStateOf(0) }
    if (to != null) last = to
    Come(to != null, Modifier.fillMaxSize(), fadeIn(M.fade), fadeOut(M.slowFade)) {
        val from = remember { cin.pos }
        val b = cin.frames?.shown
        val shape = (if (cin.aspect > 0f) cin.aspect else 1.78f).coerceIn(.5f, 2.4f)
        val h = if (shape < 1f) 104.dp else 72.dp
        Column(
            Modifier.above(2.dp) { desk.bar.let { r -> val pad = PAD.toPx(); Offset(r.left + pad + (r.width - 2 * pad) * (if (cin.dur > 0) last.toFloat() / cin.dur else 0f), r.top) } },
            Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally,
        ) {
            // small, and only once there is a picture: some films give none, then the time alone is enough
            AnimatedVisibility(b != null, enter = M.popIn, exit = M.popOut) {
                Spacer(Modifier.size(h * shape, h).clip(S.shapeSmall).drawBehind { if (b != null) cover(b) }.border(1.dp, C.text.copy(alpha = .6f), S.shapeSmall))
            }
            Row(Modifier.halo(.5f), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Txt(Fmt.time(last), style = T.head.lit())
                val d = last - from
                Txt((if (d < 0) "-" else "+") + Fmt.time(abs(d)), style = T.strong.lit(), color = C.accent)
            }
        }
    }
}

// ---- pages ----

/** A page of the player. Upright it rises from below; lying it stands without a box on a shade at the right thumb, the film beside it stays as it is. */
@Composable
internal fun Page(side: Boolean, onClose: () -> Unit, title: String? = null, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) =
    if (side) Drawer(onClose, title, scroll, content) else Sheet(onClose, title, scroll, content = content)

@Composable
private fun Drawer(onClose: () -> Unit, title: String?, scroll: Boolean, content: @Composable ColumnScope.() -> Unit) = Over {
    val x = remember { Animatable(1f) }
    var w by remember { mutableFloatStateOf(1f) }
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(onClose)
    var leaving by remember { mutableStateOf(false) }
    fun leave(v: Float = 0f) {
        if (leaving) return
        leaving = true
        scope.launch { x.animateTo(1f, M.settle(), v / w); done() }
    }
    LaunchedEffect(Unit) { x.animateTo(0f, M.settle()) }
    BackHandler { leave() }
    val p = C
    val inset = safe
    Box(
        Modifier.fillMaxSize()
            .drawWithCache {
                val dark = p.scrim.copy(alpha = 1f)
                // it is full where the content begins
                val edge = size.width - inset.getRight(this, LayoutDirection.Ltr) - PANEL.toPx()
                val from = edge - 150.dp.toPx()
                val k = 150.dp.toPx() / (size.width - from)
                val b = Brush.horizontalGradient(0f to dark.copy(alpha = 0f), k * .35f to dark.copy(alpha = .22f), k * .7f to dark.copy(alpha = .62f), k to dark.copy(alpha = .82f), 1f to dark.copy(alpha = .92f), startX = from, endX = size.width)
                onDrawBehind { drawRect(b, Offset(from, 0f), Size(size.width - from, size.height), alpha = (1f - x.value).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) { detectTapGestures { leave() } }
            .windowInsetsPadding(safe.union(WindowInsets.ime)),
        AbsoluteAlignment.TopRight,
    ) {
        CompositionLocalProvider(LocalClose provides { leave() }) {
            Column(
                Modifier.width(PANEL).onSizeChanged { w = it.width + 120f }.fillMaxHeight().graphicsLayer { translationX = x.value * w * .4f; alpha = 1f - x.value.coerceIn(0f, 1f) }
                    .pointerInput(Unit) { detectTapGestures { } }
                    .draggable(
                        rememberDraggableState { d -> if (!leaving) scope.launch(start = CoroutineStart.UNDISPATCHED) { x.snapTo((x.value + d / w).coerceAtLeast(0f)) } }, Orientation.Horizontal,
                        onDragStopped = { v -> if (v > 1200 || x.value > .3f && v > -400) leave(v) else scope.launch { x.animateTo(0f, M.move(), v / w) } },
                    ).padding(top = 10.dp),
            ) {
                if (title != null) Txt(title, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), T.head)
                Column((if (scroll) Modifier.weight(1f, false).verticalScroll(rememberScrollState()) else Modifier.weight(1f, false)).padding(bottom = 12.dp), content = content)
            }
        }
    }
}
