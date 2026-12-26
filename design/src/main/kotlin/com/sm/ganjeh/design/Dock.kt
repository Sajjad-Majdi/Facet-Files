package com.sm.ganjeh.design

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.produceState
import androidx.compose.ui.unit.Dp
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Music
import com.sm.ganjeh.core.Now
import com.sm.ganjeh.core.Song
import com.sm.ganjeh.core.Thumbs
import com.sm.ganjeh.core.thumb
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private val paneIcons = listOf(Ic.folder, Ic.image, Ic.music, Ic.video)
fun paneName(i: Int) = when (i) {
    Pane.FILES -> tr("فایل‌ها", "Files")
    Pane.GALLERY -> tr("گالری", "Gallery")
    Pane.MUSIC -> tr("موسیقی", "Music")
    else -> tr("ویدیو", "Video")
}

fun paneIcon(i: Int) = paneIcons[i]

/** Song progress 0..1, moving smoothly only while it plays and this is on screen. */
@Composable
fun rememberProgress(now: Now?): () -> Float {
    var v by remember { mutableFloatStateOf(0f) }
    fun read() { val d = Music.duration(); v = if (d > 0) (Music.position().toFloat() / d).coerceIn(0f, 1f) else 0f }
    val on = LocalOnScreen.current
    LaunchedEffect(now?.song, now?.playing, on) {
        read()
        while (on && now?.playing == true) { delay(250); read() }
    }
    return { v }
}

/**
 * Everything that floats at the bottom: [strips] (tray, running copy, messages), the music strip or disc, the pane pill, search, and the
 * selection bar that takes their place. [paneHues] = colour of each pane's icon.
 */
@Composable
fun Dock(shell: Shell, pane: Int, onPane: (Int) -> Unit, now: Now?, onDisc: (Origin) -> Unit, onSearch: () -> Unit, modifier: Modifier = Modifier, strips: @Composable () -> Unit = {}) = Hands {
    // a lying phone has no height to give away: the bar stands at the right side ([RAIL]), only messages, tray and selection come up from below
    val side = lying
    val density = LocalDensity.current
    val away by animateFloatAsState(if (shell.hidden > 0) 1f else 0f, M.settle(), label = "")
    val p = C
    Column(
        modifier.fillMaxWidth()
            // content goes dark behind the bars, so glass edges stay calm
            .drawBehind { if (!side) drawRect(Brush.verticalGradient(listOf(p.bg.copy(alpha = 0f), p.bg.copy(alpha = .86f), p.bg.copy(alpha = .94f), p.bg)), alpha = 1f - away) }
            .graphicsLayer { translationY = away * (size.height + 40) }
            .onSizeChanged { shell.bottom = with(density) { it.height.toDp() - 16.dp } }
            .navigationBarsPadding()
            .padding(start = 8.dp, end = 8.dp, top = if (side) 16.dp else 26.dp, bottom = 8.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
    ) {
        Reads(strips)
        val sel = shell.selection
        // a message takes the place of the strip for its few seconds: never more than two bars
        AnimatedVisibility(now != null && pane == Pane.MUSIC && sel == null && Toaster.now == null && !side, enter = M.growIn + slideInVertically(M.place) { it / 2 }, exit = M.growOut) {
            var last by remember { mutableStateOf(now) }
            if (now != null) last = now
            last?.let { MusicStrip(it, now != null, onDisc) }
        }
        AnimatedContent(
            sel != null, Modifier.graphicsLayer {
                val s = if (sel != null) 0f else shell.slim
                scaleX = 1f - .13f * s; scaleY = scaleX; translationY = 7.dp.toPx() * s; transformOrigin = TransformOrigin(.5f, 1f)
            },
            { (fadeIn(M.slowFade) + scaleIn(M.move(), .85f)).togetherWith(fadeOut(M.fade) + scaleOut(M.move(), .9f)).using(SizeTransform(false) { _, _ -> M.size }) },
            Alignment.BottomCenter, "",
        ) { selecting ->
            if (selecting) {
                var ui by remember { mutableStateOf(shell.selection) }
                shell.selection?.let { ui = it }
                ui?.let { SelectBar(it) }
            } else if (side) Spacer(Modifier.size(1.dp)) else Row(verticalAlignment = Alignment.CenterVertically) {
                // the place of the disc stays free in the music pane: the icons must not move away under the finger
                val room by animateDpAsState(if (now != null) 64.dp else 0.dp, M.move(), label = "")
                Box(Modifier.width(room.coerceAtLeast(0.dp)).wrapContentWidth(Alignment.End, true)) {
                    androidx.compose.animation.AnimatedVisibility(now != null && pane != Pane.MUSIC, enter = fadeIn(M.slowFade) + scaleIn(M.move(), .5f), exit = fadeOut(M.fade) + scaleOut(M.move(), .5f)) {
                        var last by remember { mutableStateOf(now) }
                        if (now != null) last = now
                        last?.let { Disc(it, now != null, onDisc) }
                    }
                }
                PanePill(shell, pane, onPane)
                Spacer(Modifier.width(8.dp))
                Glass(Modifier.size(56.dp)) { IconBtn(Ic.search, tr("جستجو", "Search"), Modifier.align(Alignment.Center), 23.dp, onClick = onSearch) }
            }
        }
    }
}

/** Width of the bar at the side while the phone lies. */
val RAIL = 68.dp

/** The dock of a lying phone: disc, panes and search one under the other at the right thumb. */
@Composable
fun Rail(shell: Shell, pane: Int, onPane: (Int) -> Unit, now: Now?, onDisc: (Origin) -> Unit, onSearch: () -> Unit, modifier: Modifier = Modifier) = Hands {
    val p = C
    val away by animateFloatAsState(if (shell.hidden > 0) 1f else 0f, M.settle(), label = "")
    val y by animateFloatAsState(pane.toFloat(), M.move(), label = "")
    val four = com.sm.ganjeh.core.Prefs.colour.value < 0
    Column(
        modifier.width(RAIL).fillMaxHeight().graphicsLayer { translationX = away * size.width }.statusBarsPadding().navigationBarsPadding(),
        Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        AnimatedVisibility(now != null, enter = M.growIn + scaleIn(M.move(), .5f), exit = M.growOut + scaleOut(M.move(), .5f)) {
            var last by remember { mutableStateOf(now) }
            if (now != null) last = now
            last?.let { Disc(it, now != null, onDisc) }
        }
        Glass {
            Column(Modifier.width(50.dp).drawBehind {
                val cell = 48.dp.toPx()
                val c = Offset(size.width / 2, cell * (y + .5f))
                drawCircle(p.accent.copy(alpha = .2f), 21.dp.toPx(), c)
                drawCircle(Brush.radialGradient(listOf(p.accent.copy(alpha = .3f), p.accent.copy(alpha = 0f)), c, 22.dp.toPx()), 21.dp.toPx(), c)
            }) {
                for (i in 0..3) {
                    val on by animateFloatAsState(if (i == pane) 1f else 0f, M.move(), label = "")
                    Box(Modifier.size(50.dp, 48.dp).tap(S.pill, .1f, label = paneName(i), role = Role.Tab) { if (i == pane) shell.toTop++ else onPane(i) }.semantics { selected = i == pane }, Alignment.Center) {
                        val rest = if (four) androidx.compose.ui.graphics.lerp(p.dim, p.tone(Pane.hues[i]), .6f) else p.dim
                        Spacer(Modifier.size(23.dp).drawBehind { glyph(paneIcons[i], androidx.compose.ui.graphics.lerp(rest, p.accent, on.coerceIn(0f, 1f)), stroke = 1.8f + .3f * on) })
                    }
                }
            }
        }
        Glass(Modifier.size(50.dp)) { IconBtn(Ic.search, tr("جستجو", "Search"), Modifier.align(Alignment.Center), 22.dp, onClick = onSearch) }
    }
}

@Composable
private fun PanePill(shell: Shell, pane: Int, onPane: (Int) -> Unit) {
    val p = C
    val four = com.sm.ganjeh.core.Prefs.colour.value < 0
    val pick by rememberUpdatedState(onPane)
    val cur by rememberUpdatedState(pane)
    var finger by remember { mutableFloatStateOf(-1f) }
    val x by animateFloatAsState(if (finger >= 0) finger else pane.toFloat(), M.move(), label = "")
    // the colours of the dock move together with the page: the light and the icons take them as they are, so all change in the same moment
    val light = p.accent
    Glass {
        Row(
            Modifier.height(56.dp)
                .pointerInput(Unit) {
                    val cell = 56.dp.toPx()
                    fun at(px: Float) = (px / cell - .5f).coerceIn(0f, 3f)
                    awaitEachGesture {
                        val d = awaitFirstDown(false)
                        val s = awaitHorizontalTouchSlopOrCancellation(d.id) { c, _ -> c.consume() } ?: return@awaitEachGesture
                        finger = at(s.position.x)
                        horizontalDrag(s.id) {
                            it.consume()
                            finger = at(it.position.x)
                            val i = finger.roundToInt()
                            if (i != cur) pick(i)
                        }
                        finger = -1f
                    }
                }
                .drawBehind {
                    val cell = 56.dp.toPx()
                    val c = Offset(cell * (x + .5f), size.height / 2)
                    // the light stretches while it travels
                    val far = abs(x - x.roundToInt()) * 14.dp.toPx()
                    val w = 50.dp.toPx() + far
                    val h = 50.dp.toPx() - far * .3f
                    // a circle at rest, 3 dp from the edge of the bar on every side; icon and name sit close to its middle, so the name stays inside
                    drawRoundRect(light.copy(alpha = .2f), Offset(c.x - w / 2, c.y - h / 2), Size(w, h), CornerRadius(h / 2))
                    drawCircle(Brush.radialGradient(listOf(light.copy(alpha = .3f), light.copy(alpha = 0f)), c, 25.dp.toPx()), h / 2, c)
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (i in 0..3) {
                val on by animateFloatAsState(if (i == pane) 1f else 0f, M.move(), label = "")
                Box(
                    Modifier.width(56.dp).height(56.dp).tap(S.pill, .1f, label = paneName(i), role = Role.Tab) { if (i == pane) shell.toTop++ else onPane(i) }.semantics { selected = i == pane },
                    Alignment.Center,
                ) {
                    val rest = if (four) androidx.compose.ui.graphics.lerp(p.dim, p.tone(Pane.hues[i]), .6f) else p.dim
                    Spacer(Modifier.graphicsLayer { translationY = -8.5.dp.toPx() * on; scaleX = 1f - .1f * on; scaleY = scaleX }.size(23.dp).drawBehind { glyph(paneIcons[i], androidx.compose.ui.graphics.lerp(rest, p.accent, on.coerceIn(0f, 1f)), stroke = 1.8f + .3f * on) })
                    Txt(paneName(i), Modifier.graphicsLayer { alpha = on.coerceIn(0f, 1f); translationY = 9.dp.toPx(); scaleX = .52f + .28f * on; scaleY = scaleX }, T.tiny, p.accent)
                }
            }
        }
    }
}

/** The cover of the playing song with its progress ring. Tap = big player; it can be thrown away to the left. */
@Composable
private fun Disc(now: Now, on: Boolean, onDisc: (Origin) -> Unit) {
    val p = C
    val at = remember { Origin() }
    val part = rememberProgress(now)
    Glass((if (lying) Modifier else Modifier.padding(end = 8.dp)).size(56.dp).flingAway(if (on) true else null, Music::stop).origin(at)) {
        Box(
            Modifier.size(56.dp).tap(S.pill, .08f, label = now.song.title) { onDisc(at) }.drawWithContent {
                drawContent()
                val w = 2.6.dp.toPx()
                val i = 3.dp.toPx() + w / 2
                val z = Size(size.width - 2 * i, size.height - 2 * i)
                drawArc(p.line, 0f, 360f, false, Offset(i, i), z, style = Stroke(w))
                drawArc(p.accent, -90f, 360f * part(), false, Offset(i, i), z, style = Stroke(w, cap = StrokeCap.Round))
            },
            Alignment.Center,
        ) {
            val turn = spin(now.playing)
            AnimatedContent(now.song, transitionSpec = { (fadeIn(M.slowFade) + scaleIn(M.move(), .6f)).togetherWith(fadeOut(M.fade)) }, label = "") {
                Cover(it, 42.dp, turn)
            }
        }
    }
}

/** The round cover of the playing song. One without a cover shows the window that the big player draws for it: a turning note would stand on its head. */
@Composable
private fun Cover(s: Song, side: Dp, turn: () -> Float) {
    val px = with(LocalDensity.current) { side.roundToPx() }
    val own by produceState<Bitmap?>(null, s.thumb()) {
        value = withContext(Io.disk) { runCatching { if (Thumbs.load(s.thumb(), Thumbs.sizeFor(px)) != null) null else Music.picture?.invoke(s)?.let { Bitmap.createScaledBitmap(it, px, px, true) } }.getOrNull() }
    }
    val a by animateFloatAsState(if (own != null) 1f else 0f, M.slowFade, label = "")
    Box(Modifier.size(side).graphicsLayer { rotationZ = turn(); clip = true; shape = S.shapePill }.drawWithContent { drawContent(); own?.let { cover(it, a) } }) { Thumb(s.thumb(), Modifier.fillMaxSize(), side, S.shapePill, Kind.AUDIO) }
}

/** An angle that turns slowly while [on] and keeps its place when it stops. */
@Composable
fun spin(on: Boolean): () -> Float {
    var a by remember { mutableFloatStateOf(0f) }
    val seen = LocalOnScreen.current
    LaunchedEffect(on, seen) {
        if (!on || !seen) return@LaunchedEffect
        var t = withFrameNanos { it }
        while (true) { delay(33); withFrameNanos { a = (a + (it - t) / 1e9f * 30f) % 360f; t = it } }
    }
    return { a }
}

@Composable
private fun MusicStrip(now: Now, on: Boolean, onDisc: (Origin) -> Unit) {
    val p = C
    val at = remember { Origin() }
    val part = rememberProgress(now)
    Glass(Modifier.widthIn(max = 420.dp).fillMaxWidth().flingAway(if (on) true else null, Music::stop).origin(at)) {
        HandRow(
            Modifier.tap(S.pill, .015f, label = now.song.title) { onDisc(at) }.padding(start = 7.dp, end = 4.dp).heightIn(min = 56.dp).padding(vertical = 3.dp), 10.dp, fixed = true,
            hand = { Row {
                IconBtn(Ic.prev, tr("قبلی", "Previous"), size = 22.dp, filled = true) { Music.prev() }
                IconBtn(if (now.playing) Ic.pause else Ic.play, if (now.playing) tr("توقف", "Pause") else tr("پخش", "Play"), size = 24.dp, filled = true, color = p.accent) { Music.toggle() }
                IconBtn(Ic.next, tr("بعدی", "Next"), size = 22.dp, filled = true) { Music.next() }
            } },
        ) {
            val turn = spin(now.playing)
            Box(
                Modifier.size(46.dp).drawWithContent {
                    drawContent()
                    val w = 2.6.dp.toPx()
                    val z = Size(size.width - w, size.height - w)
                    drawArc(p.line, 0f, 360f, false, Offset(w / 2, w / 2), z, style = Stroke(w))
                    drawArc(p.accent, -90f, 360f * part(), false, Offset(w / 2, w / 2), z, style = Stroke(w, cap = StrokeCap.Round))
                }, Alignment.Center,
            ) { Cover(now.song, 37.dp, turn) }
            Column(Modifier.weight(1f)) {
                SwapText(now.song.title, style = T.strong)
                if (now.song.artist.isNotEmpty()) SwapText(now.song.artist, style = T.small, color = p.dim)
            }
        }
    }
}

/** Pulled far enough or thrown sideways it is gone: [onGone]. A new [key] that is not null puts it back in its place. */
@Composable
private fun Modifier.flingAway(key: Any?, onGone: () -> Unit): Modifier {
    val x = remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = rememberCoroutineScope()
    // new music before it was gone: it is back in its place
    LaunchedEffect(key) { if (key != null) x.snapTo(0f) }
    val gone by rememberUpdatedState(onGone)
    return this.offset { IntOffset(x.value.roundToInt(), 0) }.graphicsLayer { alpha = (1f - abs(x.value) / (size.width * 1.6f + 1)).coerceIn(0f, 1f) }.pointerInput(Unit) {
        val far = 90.dp.toPx()
        val quick = 500.dp.toPx()
        val speed = VelocityTracker()
        detectHorizontalDragGestures(
            onDragStart = { speed.resetTracking() },
            onDragEnd = {
                val v = speed.calculateVelocity().x
                // a short flick counts too, when it goes on the way it was pulled
                val away = abs(x.value) > far || abs(v) > quick && v * x.value > 0
                scope.launch {
                    // it stays outside while its place closes
                    if (away) { x.animateTo(if (x.value > 0) 1600f else -1600f, tween(170)); gone() } else x.animateTo(0f, M.move())
                }
            },
            onDragCancel = { scope.launch { x.animateTo(0f, M.move()) } },
        ) { c, d -> speed.addPointerInputChange(c); c.consume(); scope.launch { x.snapTo(x.value + d) } }
    }
}

@Composable
private fun SelectBar(ui: SelectionUi) {
    val p = C
    val wipe = ui.main.find { it.wipe }
    val safe = ui.main.find { !it.wipe }
    if (wipe != null && safe != null && ui.main.size == 2) {
        Glass(Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
            SafeOrWipe(safe.text, safe.icon!!, safe.onClick, wipe.text, wipe.onClick, Modifier.padding(8.dp), hold = true)
        }
        return
    }
    Glass(Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
        // how many, the way out and "all" stand in the head of the page
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            val own = ui.main.any { it.main }
            val more = ui.more()
            if (more.isNotEmpty()) MenuButton(Ic.more, tr("بیشتر", "More"), entries = ui.more)
            ui.main.forEachIndexed { i, e ->
                val main = if (own) e.main else i == ui.main.lastIndex && !e.danger
                val c = if (main) p.onAccent else if (e.danger) p.danger else p.text
                Column(
                    Modifier.padding(start = if (main) 4.dp else 0.dp).tap(S.pill, .08f, label = e.text, onClick = e.onClick).width(if (main) 66.dp else 56.dp).height(46.dp)
                        .drawBehind { if (main) drawRoundRect(p.accent, cornerRadius = CornerRadius(size.height / 2)) }.padding(horizontal = 5.dp),
                    Arrangement.spacedBy(1.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
                ) {
                    Glyph(e.icon!!, size = 21.dp, color = c)
                    FitTxt(e.text, style = T.tiny, color = c, min = 7.sp)
                }
            }
        }
    }
}

/** A glass strip above the dock: tray, running copy, message. */
@Composable
fun Strip(visible: Boolean, modifier: Modifier = Modifier, hand: (@Composable RowScope.() -> Unit)? = null, content: @Composable RowScope.() -> Unit) = AnimatedVisibility(
    visible, enter = M.growIn + slideInVertically(M.place) { it / 2 } + scaleIn(M.move(), .9f), exit = M.growOut + slideOutVertically(M.place) { it / 2 },
) {
    Glass(modifier.widthIn(max = 420.dp).fillMaxWidth(), S.shapeCard) {
        HandRow(Modifier.fillMaxWidth().height(52.dp).padding(start = 14.dp, end = if (hand != null) 6.dp else 14.dp), 8.dp, hand = hand, fixed = true, content = content)
    }
}

/** Shows [Toaster] messages. */
@Composable
fun ToastStrip() {
    val m = Toaster.now
    var last by remember { mutableStateOf(m) }
    if (m != null) last = m
    // short: what was deleted can still be taken back from the trash
    LaunchedEffect(m) { if (m != null) { delay(if (m.action != null || m.danger) 3000 else 1800); Toaster.clear(m) } }
    val act = last?.action
    Strip(m != null, Modifier.flingAway(m) { Toaster.clear(Toaster.now) }, hand = if (act == null) null else ({ Btn(act, { last?.let { if (Toaster.now === it) { it.onAction(); Toaster.clear(it) } } }, Modifier.height(42.dp), kind = BtnKind.SOFT) })) {
        val x = last ?: return@Strip
        Reads { SwapText(x.text, Modifier.weight(1f), T.body, if (x.danger) C.danger else C.text) }
    }
}
