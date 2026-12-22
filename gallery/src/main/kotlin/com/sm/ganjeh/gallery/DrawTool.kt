package com.sm.ganjeh.gallery

import com.sm.ganjeh.design.Hands
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.Buttons
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Field
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Sheet
import com.sm.ganjeh.design.Slide
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import com.sm.ganjeh.design.usable
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** A picture of the screen: the pen is what it is opened for. */
internal val Pic.isShot get() = Albums.isShots(dir) || name.startsWith("Screenshot", true)

/** Smallest and largest thickness on screen in dp: width of a line, half width of the eraser, height of letters. */
private fun Pen.least() = when (this) { Pen.PEN -> 2f; Pen.MARKER -> 8f; Pen.ERASER -> 8f; Pen.TEXT -> 14f }
private fun Pen.most() = when (this) { Pen.PEN -> 26f; Pen.MARKER -> 52f; Pen.ERASER -> 40f; Pen.TEXT -> 120f }

/** Fine at the thin end. */
private fun Pen.dp(v: Float) = least() + (most() - least()) * v * v
private fun Pen.value(dp: Float) = sqrt(((dp - least()) / (most() - least())).coerceIn(0f, 1f))

/** The place on the photo under a point of the screen. */
internal fun Work.spot(o: Offset, box: IntSize): Offset {
    val s = scale(view) * squeeze
    return now.toPhoto((o.x - box.width / 2f) / s + view.cx, (o.y - box.height / 2f) / s + view.cy, w, h, tilt)
}

/** Two fingers (or one) move the picture: what is under them stays under them. */
internal fun Work.nudge(to: Offset, pan: Offset, zoom: Float, box: IntSize) {
    val v = view
    val s = scale(v)
    val nw = (v.w / zoom).coerceIn(frame.w / 16, frame.w * 1.25f)
    val s2 = s * v.w / nw
    val x = v.cx + (to.x - pan.x - box.width / 2f) / s
    val y = v.cy + (to.y - pan.y - box.height / 2f) / s
    look(Cut(x - (to.x - box.width / 2f) / s2, y - (to.y - box.height / 2f) / s2, nw, v.h * nw / v.w))
}

private fun PointerEvent.fingers(): Int { var n = 0; for (i in changes.indices) if (changes[i].pressed) n++; return n }
private fun List<Mark>.swap(old: Mark, new: Mark) = map { if (it === old) new else it }

/** One finger draws, rubs out or moves a text; two fingers move the picture. [d] = the first finger, just down. */
internal suspend fun AwaitPointerEventScope.sketch(w: Work, d: PointerInputChange) = when (w.pad.pen) {
    Pen.TEXT -> place(w, d)
    Pen.ERASER -> rub(w, d)
    else -> stroke(w, d)
}

private suspend fun AwaitPointerEventScope.stroke(w: Work, d: PointerInputChange) {
    val pad = w.pad
    val pen = pad.pen
    val s = w.scale(w.view)
    val l = Live(pen.dp(pad.sizes[pen.ordinal]).dp.toPx() / s, pad.colours[pen.ordinal], pen == Pen.MARKER)
    val least = 1.4f.dp.toPx() / s
    fun add(o: Offset) { val p = w.spot(o, size); l.add(p.x, p.y, least) }
    add(d.position)
    pad.live = l
    var good = false
    var two = false
    try {
        while (true) {
            val e = awaitPointerEvent()
            if (e.fingers() > 1) { two = true; break }
            val c = e.changes.find { it.id == d.id } ?: break
            // a finger that the system took away for a gesture of its own arrives here as used
            if (!c.pressed) { good = !c.isConsumed; break }
            for (i in c.historical.indices) add(c.historical[i].position)
            add(c.position)
            c.consume()
            pad.tick++
        }
    } finally {
        val i = l.ink()
        pad.live = null
        if (good) { if (i.right > 0 && i.bottom > 0 && i.left < w.w && i.top < w.h) { val e = w.now; w.slip(e.copy(marks = e.marks + i)); w.step(e) } } else pad.fade(i)
    }
    if (two) pinch(w)
}

private suspend fun AwaitPointerEventScope.rub(w: Work, d: PointerInputChange) {
    val pad = w.pad
    val r = Pen.ERASER.dp(pad.sizes[Pen.ERASER.ordinal]).dp.toPx() / w.scale(w.view)
    val before = w.now
    var at = w.spot(d.position, size)
    fun wipe(to: Offset) {
        val a = at
        at = to
        pad.rub = to
        val all = w.now.marks
        val left = all.filterNot { m -> when (m) { is Ink -> m.hit(a.x, a.y, to.x, to.y, r); is Note -> m.hit(to.x, to.y, r * .5f) } }
        if (left.size < all.size) w.now = w.now.copy(marks = left)
    }
    pad.rubSize = r
    pad.rubbing(true)
    var two = false
    var good = false
    try {
        wipe(at)
        while (true) {
            val e = awaitPointerEvent()
            if (e.fingers() > 1) { two = true; break }
            val c = e.changes.find { it.id == d.id } ?: break
            if (!c.pressed) { good = !c.isConsumed; break }
            for (i in c.historical.indices) wipe(w.spot(c.historical[i].position, size))
            wipe(w.spot(c.position, size))
            c.consume()
        }
    } finally {
        pad.rubbing(false)
        if (good) w.step(before) else w.now = before
    }
    if (two) pinch(w)
}

private suspend fun AwaitPointerEventScope.pinch(w: Work) {
    try {
        while (true) {
            val e = awaitPointerEvent()
            e.changes.forEach { it.consume() }
            val n = e.fingers()
            if (n == 0) break
            val c = e.calculateCentroid()
            if (n > 1 && c != Offset.Unspecified) w.nudge(c, e.calculatePan(), e.calculateZoom(), size)
        }
    } finally { w.rest() }
}

/** A tap writes, a drag moves the text under the finger, two fingers turn and size it. */
private suspend fun AwaitPointerEventScope.place(w: Work, d: PointerInputChange) {
    val pad = w.pad
    val slack = 10.dp.toPx() / w.scale(w.view)
    fun under(o: Offset, r: Float): Note? { val p = w.spot(o, size); return w.now.marks.lastOrNull { it is Note && it.hit(p.x, p.y, r) } as Note? }
    var note = under(d.position, slack)
    if (note != null) pad.pick(note.id)
    var angle = note?.angle ?: 0f
    val before = w.now
    var moved = false
    var tapped = false
    var two = false
    try {
        while (true) {
            val e = awaitPointerEvent()
            val n = e.fingers()
            if (n == 0) { tapped = !moved && e.changes.none { it.isConsumed }; break }
            e.changes.forEach { it.consume() }
            if (n == 1 && !moved && (e.changes.first { it.pressed }.position - d.position).getDistance() < viewConfiguration.touchSlop) continue
            if (n > 1 && note == null) {
                note = if (moved) null else e.calculateCentroid().let { if (it == Offset.Unspecified) null else under(it, slack * 3) }
                if (note == null) { two = true; break }
                pad.pick(note.id)
                angle = note.angle
            }
            moved = true
            val c = e.calculateCentroid()
            if (c == Offset.Unspecified) continue
            val pan = e.calculatePan()
            val o = note
            if (o == null) { if (w.near != null) w.nudge(c, pan, 1f, size); continue }
            val a = w.spot(c - pan, size)
            val b = w.spot(c, size)
            val turn = if (w.now.flip) -e.calculateRotation() else e.calculateRotation()
            val z = (o.size * e.calculateZoom()).coerceIn(max(w.w, w.h) * .004f, max(w.w, w.h) * 1.2f) / o.size
            val q = Math.toRadians(turn.toDouble())
            val cs = cos(q).toFloat() * z
            val sn = sin(q).toFloat() * z
            angle += turn
            val new = o.copy(
                cx = (b.x + (o.cx - a.x) * cs - (o.cy - a.y) * sn).coerceIn(0f, w.w.toFloat()), cy = (b.y + (o.cx - a.x) * sn + (o.cy - a.y) * cs).coerceIn(0f, w.h.toFloat()),
                size = o.size * z, angle = if (n > 1) straight(angle, w.now.upright()) else o.angle,
            )
            w.slip(w.now.copy(marks = w.now.marks.swap(o, new)))
            note = new
        }
    } finally { if (moved) { w.step(before); if (w.near != null && !two) w.rest() } }
    if (two) pinch(w) else if (tapped) { val p = w.spot(d.position, size); pad.writing = Writing(note, p.x, p.y) }
}

/** An angle that catches lightly where the text stands or lies straight. */
internal fun straight(angle: Float, upright: Float): Float {
    val off = (angle - upright) - ((angle - upright) / 90f).roundToInt() * 90f
    return if (abs(off) < 3f) angle - off else angle
}

/** Thickness and tools, below them the colours. */
@Composable
internal fun DrawTool(w: Work) = Column(Modifier.fillMaxSize(), Arrangement.SpaceEvenly) {
    val p = C
    val pad = w.pad
    val density = LocalDensity.current
    val pen = pad.pen
    val i = pen.ordinal
    val note = if (pen == Pen.TEXT && pad.picked != 0) w.now.marks.find { it is Note && it.id == pad.picked } as Note? else null
    var held by remember { mutableStateOf<Edits?>(null) }
    val v = if (note != null) pen.value(note.size * w.scale(w.view) / density.density) else pad.sizes[i]
    // a picked text shows its own colour
    val dye = note?.color ?: pad.colours[i]
    val col by animateColorAsState(Color(dye), M.color, label = "")
    val thick by animateFloatAsState(pen.dp(v), M.move(), label = "")
    val ring by animateFloatAsState(if (pen == Pen.ERASER) 1f else 0f, M.slowFade, label = "")
    val see by animateFloatAsState(if (pen == Pen.MARKER) .5f else 1f, M.slowFade, label = "")
    fun choose(x: Pen) { if (pad.pen != x) { pad.pen = x; pad.pick(0) } }
    // tools for the hand: the same places in every language
    Hands { Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(
            Modifier.size(34.dp).drawBehind {
                val r = (thick * density.density / if (pen == Pen.ERASER) 1f else 2f).coerceIn(1f, size.minDimension / 2 - 1)
                if (ring < 1f) { drawCircle(col, r, alpha = see * (1 - ring)); drawCircle(p.line, r, alpha = 1 - ring, style = Stroke(1.dp.toPx())) }
                if (ring > 0f) drawCircle(p.accent, r, alpha = ring, style = Stroke(1.6.dp.toPx()))
            },
        )
        Slide(
            v, { x ->
                pad.sizes[i] = x
                if (note != null) {
                    if (held == null) held = w.now
                    w.slip(w.now.copy(marks = w.now.marks.swap(note, note.copy(size = with(density) { pen.dp(x).dp.toPx() } / w.scale(w.view)))))
                }
            },
            Modifier.weight(1f), label = tr("ضخامت", "Thickness"), onDone = { held?.let(w::step); held = null },
        )
        IconBtn(Ic.eraser, tr("پاک‌کن", "Eraser"), active = pen == Pen.ERASER) { choose(Pen.ERASER) }
        IconBtn(Ic.type, tr("نوشته", "Text"), active = pen == Pen.TEXT) { choose(Pen.TEXT) }
        IconBtn(Ic.highlighter, tr("ماژیک", "Highlighter"), active = pen == Pen.MARKER) { choose(Pen.MARKER) }
        IconBtn(Ic.edit, tr("قلم", "Pen"), active = pen == Pen.PEN) { choose(Pen.PEN) }
    } }
    Hands { Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).usable(pen != Pen.ERASER)) {
        for (x in COLOURS) {
            val here = dye == x.argb && pen != Pen.ERASER
            val on by animateFloatAsState(if (here) 1f else 0f, M.move(), label = "")
            Spacer(
                Modifier.weight(1f).tap(S.pill, .1f, pen != Pen.ERASER, tr(x.fa, x.en)) {
                    pad.colours[i] = x.argb
                    if (note != null && note.color != x.argb) { val e = w.now; w.now = e.copy(marks = e.marks.swap(note, note.copy(color = x.argb))); w.step(e) }
                }.semantics { selected = here }.height(44.dp).drawBehind {
                    val r = 12.dp.toPx()
                    drawCircle(Color(x.argb), r * (1f - .1f * on))
                    drawCircle(p.line, r * (1f - .1f * on), style = Stroke(1.dp.toPx()))
                    if (on > 0f) drawCircle(p.accent, r * (.9f + .45f * on), alpha = on.coerceIn(0f, 1f), style = Stroke(2.2.dp.toPx()))
                },
            )
        }
    } }
    pad.writing?.let { x -> Write(w, x, density) { pad.writing = null } }
}

/** The sheet for the words. Without words the text goes. */
@Composable
private fun Write(w: Work, x: Writing, density: Density, onClose: () -> Unit) = Sheet(onClose) {
    val close = LocalClose.current
    val f = rememberTextFieldState(x.note?.words?.text ?: "")
    fun ok() {
        w.write(x, f.text.toString().trim(), density)
        close()
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) { Field(f, tr("نوشته", "Text"), Modifier.weight(1f), lines = 4, max = 600, focus = true) }
    Buttons {
        Btn(tr("انصراف", "Cancel"), close, Modifier.weight(1f), kind = BtnKind.SOFT)
        Btn(tr("تأیید", "Done"), ::ok, Modifier.weight(1f))
    }
}

private fun Work.write(x: Writing, text: String, density: Density) {
    val e = now
    val old = x.note
    if (old != null) {
        if (text == old.words.text) return
        now = e.copy(marks = if (text.isEmpty()) e.marks.filter { it !== old } else e.marks.swap(old, old.copy(words = Words(text, old.words.wrap))))
        step(e)
        return
    }
    if (text.isEmpty()) return
    val pen = Pen.TEXT
    val s = scale(view)
    val tall = with(density) { pen.dp(pad.sizes[pen.ordinal]).dp.toPx() }
    val words = Words(text, Words.EM * areaW * .94f / tall)
    val k = tall / s / Words.EM / 2
    // it starts where the finger was, but whole
    val at = e.fromPhoto(x.x, x.y, w, h)
    val rx = max(0f, min(frame.w, view.w) / 2 - words.w * k)
    val ry = max(0f, min(frame.h, view.h) / 2 - words.h * k)
    val to = e.toPhoto(at.x.coerceIn(view.cx - rx, view.cx + rx), at.y.coerceIn(view.cy - ry, view.cy + ry), w, h)
    val n = Note(pad.nextId(), words, to.x, to.y, tall / s, e.upright(), pad.colours[pen.ordinal])
    now = e.copy(marks = e.marks + n)
    step(e)
    pad.pick(n.id)
}
