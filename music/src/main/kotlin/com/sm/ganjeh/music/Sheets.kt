package com.sm.ganjeh.music

import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.Entry
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Eq
import com.sm.ganjeh.core.EqState
import com.sm.ganjeh.core.Music
import com.sm.ganjeh.core.Song
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.Buttons
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Chip
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.Sheet
import com.sm.ganjeh.design.Slide
import com.sm.ganjeh.design.SwapIcon
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.Switch
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.ToastStrip
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** The queue while a row is moved. The [keys] move with their rows: the same song can stand there twice. */
private class Moved(val list: List<Song>, val here: Int, val keys: List<String>)

/** What plays next, in playing order: tap to jump, handle to move, throw out sideways. */
@Composable
fun QueueSheet(acts: Acts, onClose: () -> Unit) = Sheet(
    onClose, tr("صف پخش", "Queue"), scroll = false,
    actions = { IconBtn(Ic.listPlus, tr("افزودن همه به فهرست پخش", "Add all to a playlist")) { acts.toPlaylist(Music.queue.value.filter { it.isFile }) } },
) {
    val queue by Music.queue.collectAsStateWithLifecycle()
    val now by Music.now.collectAsStateWithLifecycle()
    // while a row is moved the order lives here; it is given to the player when the finger leaves
    var moved by remember { mutableStateOf<Moved?>(null) }
    val list = moved?.list ?: queue
    val here = moved?.here ?: now?.index ?: -1
    val own = remember(queue) { Sums.keys(queue.map { if (it.id > 0) it.id else it.path.hashCode().toLong() }) }
    val keys = moved?.keys ?: own
    val ls = rememberLazyListState((here - 1).coerceAtLeast(0))
    val sorter = remember(ls) { Sorter(ls) }
    val start = remember { intArrayOf(-1, -1) }
    LaunchedEffect(queue) { moved = null }
    sorter.count = list.size
    sorter.onMove = { a, b ->
        if (start[0] < 0) start[0] = a
        start[1] = b
        moved = Moved(
            list.toMutableList().apply { add(b, removeAt(a)) }, when (here) { a -> b; in (a + 1)..b -> here - 1; in b until a -> here + 1; else -> here },
            keys.toMutableList().apply { add(b, removeAt(a)) },
        )
    }
    sorter.onDrop = {
        if (start[0] >= 0 && start[0] != start[1]) Music.move(start[0], start[1]) else moved = null
        start[0] = -1
    }
    LazyColumn(Modifier.weight(1f, false), ls) {
        itemsIndexed(list, { i, _ -> keys[i] }, { _, _ -> 0 }) { i, s ->
            val on = i == here
            val off = {
                // the same song can stand in the queue more than once: this very place counts
                val q = Music.queue.value
                val at = if (q.getOrNull(i) == s) i else q.indexOf(s)
                if (at >= 0) {
                    Music.removeAt(at)
                    Toaster.undo(tr("«${name(s.title)}» از صف رفت", "“${s.title}” left the queue")) { Music.insert(listOf(s), at) }
                }
            }
            Row(
                sortable(sorter, keys[i]).swipeOff(onOff = off).background(if (sorter.key == keys[i]) C.card else C.raised),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SongRow(
                    s, Modifier.weight(1f).graphicsLayer { alpha = if (i < here) .65f else 1f }, current = on, playing = on && now?.playing == true,
                    onLong = { r -> acts.menu(r) { listOf(Entry(tr("برداشتن از صف", "Remove from queue"), Ic.minus) { off() }) + acts.song(s) } },
                    grip = { Grip(sorter, keys[i], Modifier.size(40.dp, 56.dp)) },
                ) { if (on) Music.toggle() else Music.jump(i) }
            }
        }
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp), Alignment.Center) { ToastStrip() }
}

/** Stops the music after a while or at the end of the song. */
@Composable
fun SleepSheet(onClose: () -> Unit) = Sheet(onClose, tr("زمان خواب", "Sleep timer")) {
    val at by Music.sleepAt.collectAsStateWithLifecycle()
    var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(at) { while (at != null && at != 0L) { tick = System.currentTimeMillis(); delay(1000 - tick % 1000) } }
    var pick by remember { mutableFloatStateOf(30f) }
    val left = at?.takeIf { it > 0 }?.let { (it - tick).coerceAtLeast(0) }
    Hands { Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.Center, Alignment.CenterVertically) {
        if (at == 0L) SwapText(tr("پایان این آهنگ", "End of this song"), style = T.big, color = C.accent)
        else {
            // read from the right: the number stands before its word
            AnimatedVisibility(left == null && Fmt.fa) { Txt("دقیقه", Modifier.padding(end = 8.dp), T.body, C.dim) }
            Rolling(if (left != null) Fmt.time(left + 999) else Fmt.num(pick.roundToInt()), style = T.big, color = if (left != null) C.accent else C.text)
            AnimatedVisibility(left == null && !Fmt.fa) { Txt("min", Modifier.padding(start = 8.dp), T.body, C.dim) }
        }
    } }
    Slide(pick, { pick = (it / 5).roundToInt() * 5f; if (at != null) Music.sleep(pick.toInt()) }, Modifier.padding(horizontal = 12.dp), 5f..120f, label = tr("دقیقه", "Minutes"))
    // in step with the slider above
    Hands { Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
        for (m in intArrayOf(10, 15, 20, 30, 45, 60, 90)) Chip(Fmt.num(m), on = pick.roundToInt() == m) { pick = m.toFloat(); if (at != null) Music.sleep(m) }
    } }
    Buttons {
        Btn(tr("پایان آهنگ", "End of song"), { Music.sleep(if (at == 0L) null else 0) }, Modifier.weight(1f), if (at == 0L) Ic.check else Ic.music, BtnKind.SOFT)
        if (at != null) Btn(tr("لغو زمان خواب", "Cancel timer"), { Music.sleep(null) }, Modifier.weight(1f), Ic.close)
        else Btn(tr("شروع", "Start"), { Music.sleep(pick.roundToInt()) }, Modifier.weight(1f), Ic.moon)
    }
}

/** 1.25 → ۱٫۲۵ */
private fun speedText(v: Float): String {
    val h = (v * 100).roundToInt()
    return Fmt.digits("${h / 100}" + (if (Fmt.fa) "٫" else ".") + "${h / 10 % 10}${h % 10}")
}

@Composable
fun SpeedSheet(onClose: () -> Unit) = Sheet(onClose, tr("سرعت پخش", "Speed")) {
    val now by Music.now.collectAsStateWithLifecycle()
    val v = now?.speed ?: 1f
    Hands { Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.Center, Alignment.CenterVertically) {
        Rolling(speedText(v), style = T.big, color = if (v == 1f) C.text else C.accent)
        Txt("×", Modifier.padding(start = 6.dp), T.head, C.dim)
    } }
    Slide(v, { Music.setSpeed((it * 20).roundToInt() / 20f) }, Modifier.padding(horizontal = 12.dp), .5f..2f, 1f, tr("سرعت", "Speed"))
    Hands { Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        for (s in floatArrayOf(.75f, 1f, 1.25f, 1.5f, 2f)) Chip(speedText(s), on = abs(v - s) < .01f) { Music.setSpeed(s) }
    } }
}

private class Preset(val fa: String, val en: String, vararg val db: Float)

private val presets = listOf(
    Preset("تخت", "Flat", 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    Preset("سنتی", "Acoustic", 1f, 1.5f, 2f, 1f, 1.5f, 2f, 3f, 3f, 2.5f, 1.5f),
    Preset("آواز", "Vocal", -3f, -2f, -1f, 1f, 3f, 4f, 3.5f, 2f, .5f, -1f),
    Preset("پاپ", "Pop", -1f, 1f, 3f, 3.5f, 1.5f, 0f, -.5f, 1f, 2f, 2.5f),
    Preset("راک", "Rock", 4f, 3.5f, 2f, 0f, -1f, -.5f, 1.5f, 3f, 4f, 4f),
    Preset("الکترونیک", "Electronic", 5f, 4.5f, 2f, 0f, -1.5f, 0f, 1f, 2f, 4f, 5f),
    Preset("کلاسیک", "Classical", 3f, 2.5f, 2f, 1f, 0f, 0f, 0f, 1.5f, 2.5f, 3f),
    Preset("جاز", "Jazz", 3f, 2f, 1f, 1.5f, -1f, -1f, 0f, 1.5f, 2.5f, 3f),
    Preset("گفتار", "Speech", -6f, -4f, -1f, 1.5f, 3f, 3.5f, 3f, 1.5f, -1f, -4f),
    Preset("کم‌صدا", "Night", 4.5f, 3.5f, 2f, 0f, 0f, 0f, 1f, 2f, 3f, 3.5f),
)

/** The equalizer: draw the curve with a finger. Every output (speaker, wire, bluetooth) keeps its own. */
@Composable
fun EqSheet(onClose: () -> Unit) {
    LaunchedEffect(Unit) { Eq.look() }
    val st by Eq.state.collectAsStateWithLifecycle()
    val out by Eq.output.collectAsStateWithLifecycle()
    Sheet(
        onClose, tr("اکولایزر", "Equalizer"),
        actions = {
            Row(Modifier.padding(start = 16.dp, end = 12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                SwapIcon(when (out) { "wire" -> Ic.headphones; "bluetooth" -> Ic.radio; else -> Ic.volume }, 18.dp)
                SwapText(when (out) { "wire" -> tr("برای هدفون", "For headphones"); "bluetooth" -> tr("برای بلوتوث", "For bluetooth"); else -> tr("برای بلندگو", "For the speaker") }, style = T.small, color = C.dim)
                Switch(st.on, Modifier.padding(start = 10.dp).padding(end = 4.dp), tr("اکولایزر", "Equalizer")) { Eq.set(st.copy(on = it)) }
            }
        },
    ) {
        // low tones at the left, high ones at the right
        Hands { Curve(st) }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
            for (x in presets) {
                val l = x.db.toList()
                Chip(tr(x.fa, x.en), on = st.on && st.gains == l) { Eq.set(st.copy(on = true, gains = l)) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Txt(tr("بم", "Bass"))
            Slide(st.bass, { Eq.set(st.copy(on = true, bass = it)) }, Modifier.weight(1f), label = tr("بم", "Bass"))
        }
    }
}

@Composable
private fun Curve(st: EqState) = androidx.compose.foundation.layout.Column {
    val p = C
    val n = Eq.bands.size
    val on by animateFloatAsState(if (st.on) 1f else 0f, M.slowFade, label = "")
    val shown = remember { List(n) { Animatable(st.gains[it]) } }
    var held by remember { mutableIntStateOf(-1) }
    val grow by animateFloatAsState(if (held >= 0) 1f else 0f, M.touch(), label = "")
    var last by remember { mutableIntStateOf(0) }
    if (held >= 0) last = held
    val buzz = LocalHapticFeedback.current
    // presets and outputs: the curve flows into its new shape; under the finger it follows at once
    LaunchedEffect(st.gains) { for (i in 0 until n) launch { if (held >= 0) shown[i].snapTo(st.gains[i]) else shown[i].animateTo(st.gains[i], M.move()) } }
    val path = remember { Path() }
    val fill = remember { Path() }
    Box(Modifier.padding(horizontal = 12.dp)) {
        Spacer(
            Modifier.fillMaxWidth().height(210.dp).semantics { contentDescription = tr("منحنی صدا", "Sound curve") }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val d = awaitFirstDown()
                        d.consume()
                        val cell = size.width / n.toFloat()
                        var before = 0
                        fun put(o: Offset) {
                            val i = (o.x / cell).toInt().coerceIn(0, n - 1)
                            // a neighbour is taken only when the finger is clearly over it
                            val near = if (held >= 0 && abs(o.x - (held + .5f) * cell) < cell * .7f) held else i
                            val pad = 14.dp.toPx()
                            var db = (1f - (o.y - pad) / (size.height - 2 * pad)) * 2 * Eq.MAX_DB - Eq.MAX_DB
                            db = if (abs(db) < .7f) 0f else (db.coerceIn(-Eq.MAX_DB, Eq.MAX_DB) * 2).roundToInt() / 2f
                            held = near
                            val key = near * 100 + db.roundToInt()
                            if (db == 0f && key != before) buzz.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            before = key
                            val s = Eq.state.value
                            if (!s.on || s.gains[near] != db) Eq.set(s.copy(on = true, gains = s.gains.toMutableList().also { it[near] = db }))
                        }
                        put(d.position)
                        drag(d.id) { it.consume(); put(it.position) }
                        held = -1
                    }
                }
                .drawBehind {
                    val pad = 14.dp.toPx()
                    val cell = size.width / n
                    val h = size.height - 2 * pad
                    fun y(db: Float) = pad + h * (1f - (db + Eq.MAX_DB) / (2 * Eq.MAX_DB))
                    val v = FloatArray(n) { shown[it].value }
                    val m = Sums.slopes(v)
                    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx()))
                    for (db in intArrayOf(-12, 0, 12)) drawLine(p.line, Offset(0f, y(db.toFloat())), Offset(size.width, y(db.toFloat())), 1.dp.toPx(), pathEffect = if (db == 0) null else dash)
                    path.rewind()
                    path.moveTo(0f, y(v[0]))
                    path.lineTo(cell / 2, y(v[0]))
                    for (i in 0 until n - 1) {
                        val x0 = (i + .5f) * cell
                        path.cubicTo(x0 + cell / 3, y(v[i] + m[i] / 3), x0 + cell * 2 / 3, y(v[i + 1] - m[i + 1] / 3), x0 + cell, y(v[i + 1]))
                    }
                    path.lineTo(size.width, y(v[n - 1]))
                    fill.rewind()
                    fill.addPath(path)
                    fill.lineTo(size.width, size.height)
                    fill.lineTo(0f, size.height)
                    fill.close()
                    val c = lerp(p.faint, p.accent, on)
                    drawPath(fill, Brush.verticalGradient(listOf(c.copy(alpha = .1f + .3f * on), c.copy(alpha = 0f))))
                    drawPath(path, c, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    for (i in 0 until n) {
                        val o = Offset((i + .5f) * cell, y(v[i]))
                        val r = (5 + if (i == last) 6 * grow else 0f).dp.toPx()
                        drawCircle(p.raised, r + 2.dp.toPx(), o)
                        drawCircle(c, r, o)
                    }
                },
        )
        // the value stands over the finger
        if (grow > .01f) Row(Modifier.fillMaxWidth()) {
            for (i in 0 until n) Box(Modifier.weight(1f), Alignment.TopCenter) {
                if (i == last) Txt(
                    dbText(st.gains[i]),
                    Modifier.graphicsLayer {
                        val pad = 14.dp.toPx()
                        val y = pad + (210.dp.toPx() - 2 * pad) * (1f - (shown[i].value + Eq.MAX_DB) / (2 * Eq.MAX_DB))
                        translationY = if (y > 60.dp.toPx()) y - 46.dp.toPx() else y + 18.dp.toPx()
                        alpha = grow.coerceIn(0f, 1f); scaleX = .7f + .3f * grow; scaleY = scaleX
                    },
                    T.small, p.text,
                )
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        for (hz in Eq.bands) Txt(if (hz < 1000) Fmt.num(hz) else Fmt.num(hz / 1000) + tr("ک", "k"), Modifier.weight(1f), T.tiny, p.dim, align = TextAlign.Center)
    }
}

private fun dbText(v: Float): String {
    val h = abs((v * 10).roundToInt())
    return (if (v > 0) "+" else if (v < 0) "−" else "") + Fmt.digits(if (h % 10 == 0) "${h / 10}" else "${h / 10}" + (if (Fmt.fa) "٫" else ".") + "${h % 10}")
}
