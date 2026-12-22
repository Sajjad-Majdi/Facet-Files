package com.sm.ganjeh.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.M
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Something drawn on a photo, in pixels of the upright picture, so that it stays on its place whatever is cut, turned or mirrored. */
internal sealed class Mark

/** One finished stroke. [xy] = its points, one after the other. */
internal class Ink(val xy: FloatArray, val width: Float, val color: Int, val glow: Boolean) : Mark() {
    val left: Float
    val top: Float
    val right: Float
    val bottom: Float

    init {
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (i in xy.indices step 2) { l = min(l, xy[i]); r = max(r, xy[i]); t = min(t, xy[i + 1]); b = max(b, xy[i + 1]) }
        val o = width / 2 + 2
        left = l - o; top = t - o; right = r + o; bottom = b + o
    }

    val path: Path by lazy { Path().also { smooth(it, xy, 0, xy.size / 2, true) } }

    /** Does the way of a finger from x1,y1 to x2,y2 with a half width of [r] touch it? */
    fun hit(x1: Float, y1: Float, x2: Float, y2: Float, r: Float): Boolean {
        if (max(x1, x2) + r < left || min(x1, x2) - r > right || max(y1, y2) + r < top || min(y1, y2) - r > bottom) return false
        val far = r + width / 2
        if (xy.size == 2) return near(xy[0], xy[1], x1, y1, x2, y2) <= far
        for (i in 0 until xy.size - 2 step 2) if (apart(xy[i], xy[i + 1], xy[i + 2], xy[i + 3], x1, y1, x2, y2) <= far) return true
        return false
    }
}

/** How strong the highlighter covers. */
private const val GLOW = 128

/** The words of a text, laid out once at [EM] pixels; size, place and tilt come from the [Note]. */
internal class Words(val text: String, val wrap: Float) {
    val layout: StaticLayout by lazy {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = EM
            typeface = Core.app.resources.getFont(com.sm.ganjeh.design.R.font.estedad)
            fontVariationSettings = "'wght' 800, 'KSHD' 100"
        }
        val w = ceil(min(Layout.getDesiredWidth(text, p), max(EM, wrap))).toInt() + 1
        StaticLayout.Builder.obtain(text, 0, text.length, p, w).setIncludePad(false).setLineSpacing(0f, 1f).build()
    }
    val w get() = layout.width.toFloat()
    val h get() = layout.height.toFloat()

    companion object { const val EM = 100f }
}

/** A text. [id] stays while it is moved or changed. [size] = height of the letters, [angle] in degrees, both on the upright picture. */
internal class Note(val id: Int, val words: Words, val cx: Float, val cy: Float, val size: Float, val angle: Float, val color: Int) : Mark() {
    fun copy(words: Words = this.words, cx: Float = this.cx, cy: Float = this.cy, size: Float = this.size, angle: Float = this.angle, color: Int = this.color) = Note(id, words, cx, cy, size, angle, color)
    fun hit(x: Float, y: Float, r: Float) = inBox(x, y, cx, cy, angle, words.w * size / Words.EM / 2 + r, words.h * size / Words.EM / 2 + r)
}

/** Is x,y inside the box around cx,cy with half sides [hw] and [hh], tilted by [angle]? */
internal fun inBox(x: Float, y: Float, cx: Float, cy: Float, angle: Float, hw: Float, hh: Float): Boolean {
    val a = Math.toRadians(-angle.toDouble())
    val c = cos(a).toFloat()
    val s = sin(a).toFloat()
    return abs((x - cx) * c - (y - cy) * s) <= hw && abs((x - cx) * s + (y - cy) * c) <= hh
}

/** Distance of a point from a line piece. */
private fun near(px: Float, py: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
    val dx = x2 - x1
    val dy = y2 - y1
    val q = dx * dx + dy * dy
    val t = if (q == 0f) 0f else (((px - x1) * dx + (py - y1) * dy) / q).coerceIn(0f, 1f)
    return hypot(px - x1 - dx * t, py - y1 - dy * t)
}

/** Distance of two line pieces, 0 when they cross. */
private fun apart(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, dx: Float, dy: Float): Float {
    fun side(px: Float, py: Float, qx: Float, qy: Float, x: Float, y: Float) = (qx - px) * (y - py) - (qy - py) * (x - px)
    if (side(ax, ay, bx, by, cx, cy) * side(ax, ay, bx, by, dx, dy) < 0 && side(cx, cy, dx, dy, ax, ay) * side(cx, cy, dx, dy, bx, by) < 0) return 0f
    return min(min(near(ax, ay, cx, cy, dx, dy), near(bx, by, cx, cy, dx, dy)), min(near(cx, cy, ax, ay, bx, by), near(dx, dy, ax, ay, bx, by)))
}

/** Adds the points [from] until [to] as a smooth line. It ends in the middle of the last piece, or with [whole] at the last point. */
private fun smooth(p: Path, xy: FloatArray, from: Int, to: Int, whole: Boolean) {
    if (to - from < 1) return
    val x0 = xy[2 * from]
    val y0 = xy[2 * from + 1]
    if (from == 0) p.moveTo(x0, y0) else p.moveTo((x0 + xy[2 * from - 2]) / 2, (y0 + xy[2 * from - 1]) / 2)
    // a dot needs a tiny way to become visible
    if (from == 0 && to == 1) { p.lineTo(x0 + .1f, y0); return }
    for (i in from until to - 1) p.quadTo(xy[2 * i], xy[2 * i + 1], (xy[2 * i] + xy[2 * i + 2]) / 2, (xy[2 * i + 1] + xy[2 * i + 3]) / 2)
    if (whole) p.lineTo(xy[2 * to - 2], xy[2 * to - 1])
}

/** From the space of the cut back to the pixels of the upright picture: the other way of [Edits.place]. */
internal fun Edits.toPhoto(x: Float, y: Float, w: Int, h: Int, tilt: Float = angle): Offset {
    val a = Math.toRadians(-tilt.toDouble())
    val c = cos(a).toFloat()
    val s = sin(a).toFloat()
    var px = x * c - y * s
    var py = x * s + y * c
    if (flip) px = -px
    repeat(turns) { val o = px; px = py; py = -o }
    return Offset(px + w / 2f, py + h / 2f)
}

/** The same way as [Edits.place]. */
internal fun Edits.fromPhoto(x: Float, y: Float, w: Int, h: Int, tilt: Float = angle): Offset {
    var px = x - w / 2f
    var py = y - h / 2f
    repeat(turns) { val o = px; px = -py; py = o }
    if (flip) px = -px
    val a = Math.toRadians(tilt.toDouble())
    val c = cos(a).toFloat()
    val s = sin(a).toFloat()
    return Offset(px * c - py * s, px * s + py * c)
}

/** The tilt that a text needs on the picture to stand upright on screen. */
internal fun Edits.upright(): Float = if (flip) angle - 90f * turns else -(angle + 90f * turns)

/** A part to look at, moved so that it lies inside [frame]. */
internal fun Cut.within(frame: Cut): Cut {
    val nw = min(w, frame.w)
    val nh = min(h, frame.h)
    val rx = (frame.w - nw) / 2
    val ry = (frame.h - nh) / 2
    return Cut(cx.coerceIn(frame.cx - rx, frame.cx + rx), cy.coerceIn(frame.cy - ry, frame.cy + ry), nw, nh)
}

/** The strokes and texts on a canvas that already stands on the pixels of the upright picture. */
internal class Painter {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    fun ink(c: Canvas, i: Ink, alpha: Float = 1f) {
        pen.color = i.color
        pen.alpha = ((if (i.glow) GLOW else 255) * alpha).toInt()
        pen.strokeWidth = i.width
        c.drawPath(i.path, pen)
    }

    /** The stroke under the finger: pieces that are done, the running one, and a straight end to the finger itself. */
    fun live(c: Canvas, l: Live, alpha: Float) {
        pen.color = l.color
        pen.strokeWidth = l.width
        val n = c.saveLayerAlpha(null, ((if (l.glow) GLOW else 255) * alpha).toInt())
        for (i in l.pieces.indices) c.drawPath(l.pieces[i], pen)
        c.drawPath(l.tail, pen)
        c.restoreToCount(n)
    }

    /** [side] = -1 on a mirrored picture: words stay readable. */
    fun note(c: Canvas, w: Words, cx: Float, cy: Float, size: Float, angle: Float, color: Int, side: Float, alpha: Float = 1f) {
        if (alpha <= 0f) return
        val l = w.layout
        val k = size / Words.EM
        c.save()
        c.translate(cx, cy)
        c.rotate(angle)
        c.scale(k * side, k)
        c.translate(-l.width / 2f, -l.height / 2f)
        l.paint.color = color
        l.paint.alpha = (255 * alpha).toInt()
        l.draw(c)
        c.restore()
    }

    /** Everything, for the file that is saved. */
    fun all(c: Canvas, marks: List<Mark>, flip: Boolean) {
        for (m in marks) if (m is Ink) ink(c, m)
        for (m in marks) if (m is Note) note(c, m.words, m.cx, m.cy, m.size, m.angle, m.color, if (flip) -1f else 1f)
    }
}

/** The stroke under the finger. Long ones are cut into pieces, so that only the last short piece changes. */
internal class Live(val width: Float, val color: Int, val glow: Boolean) {
    private var xy = FloatArray(512)
    private var n = 0
    private var from = 0
    val pieces = ArrayList<Path>()
    val tail = Path()

    fun add(x: Float, y: Float, least: Float) {
        if (n > 0 && hypot(x - xy[2 * n - 2], y - xy[2 * n - 1]) < least) return
        if (2 * n + 2 > xy.size) xy = xy.copyOf(xy.size * 2)
        xy[2 * n] = x; xy[2 * n + 1] = y
        n++
        if (n - from > 48) {
            pieces += Path().also { smooth(it, xy, from, n - 1, false) }
            from = n - 2
        }
        tail.rewind()
        smooth(tail, xy, from, n, true)
    }

    fun ink() = Ink(xy.copyOf(2 * n), width, color, glow)
}

/** One thing that comes ([a1] = 1), goes ([a1] = 0) or changes from [from] to [mark]. */
internal class Change(val mark: Mark, val from: Note?, val a0: Float, val a1: Float) {
    var t by mutableFloatStateOf(0f)
    val alpha get() = (a0 + (a1 - a0) * t).coerceIn(0f, 1f)
}

/** Finished strokes as one bitmap; [held] = what is in it. [k] = its pixels per pixel of the photo. */
private class Layer(val bitmap: Bitmap, val k: Float) {
    val canvas = Canvas(bitmap)
    var held: List<Ink> = emptyList()
}

internal enum class Pen { ERASER, TEXT, MARKER, PEN }

/** The drawing on a photo as it is on screen: the chosen tool, what comes and goes, and the finished strokes baked together. */
internal class Pad(private val w: Int, private val h: Int, private val scope: CoroutineScope) {
    var on by mutableStateOf(false)
    var pen by mutableStateOf(Pen.PEN)
    val colours = mutableStateListOf(COLOURS[2].argb, COLOURS[0].argb, COLOURS[4].argb, COLOURS[2].argb)
    val sizes = mutableStateListOf(.4f, .3f, .45f, .3f)

    /** the text that was touched last: colour and size go to it */
    var picked by mutableIntStateOf(0)
        private set
    var shown by mutableIntStateOf(0)
        private set
    val mark = Animatable(0f)

    /** a text is being written: a new one at a place, or an old one */
    var writing by mutableStateOf<Writing?>(null)
    var live by mutableStateOf<Live?>(null)
    var tick by mutableIntStateOf(0)

    /** the eraser under the finger, in pixels of the photo */
    var rub by mutableStateOf(Offset.Zero)
    var rubSize by mutableFloatStateOf(0f)
    val rubSeen = Animatable(0f)

    private val changes = mutableStateListOf<Change>()
    private var front by mutableStateOf<Layer?>(null)
    private var spare: Layer? = null
    private var baking = false
    private var goal: List<Ink> = emptyList()
    private val painter = Painter()
    private val film = Paint(Paint.FILTER_BITMAP_FLAG)
    private var last = 0

    /** size of the picture on screen, for the bitmap of the strokes */
    var fit = 1f

    fun nextId() = ++last

    fun pick(id: Int) {
        if (picked == id) return
        picked = id
        scope.launch {
            if (mark.value > 0f) mark.animateTo(0f, M.fade)
            if (picked != id) return@launch
            shown = id
            if (id != 0) mark.animateTo(1f, M.slowFade)
        }
    }

    /** The drawing changes from [a] to [b]. [quiet] = the finger itself did it, nothing has to flow. */
    fun change(a: List<Mark>, b: List<Mark>, quiet: Boolean) {
        if (a === b) return
        if (!quiet) {
            val old = a.toHashSet()
            val now = b.toHashSet()
            val fresh = ArrayList<Change>()
            for (m in a) if (m !in now) {
                val to = if (m is Note) b.find { it is Note && it.id == m.id } else null
                if (to != null) fresh += Change(to, m as Note, 1f, 1f) else fresh += Change(m, null, seen(m), 0f)
            }
            for (m in b) if (m !in old && !(m is Note && a.any { it is Note && it.id == m.id })) fresh += Change(m, null, changes.find { it.mark === m }?.alpha ?: 0f, 1f)
            if (fresh.isNotEmpty()) {
                changes.removeAll { c -> fresh.any { it.mark === c.mark } }
                changes += fresh
                scope.launch {
                    animate(0f, 1f, animationSpec = M.settle(.002f)) { t, _ -> for (c in fresh) c.t = t }
                    changes.removeAll(fresh)
                }
            }
            if (picked != 0 && b.none { it is Note && it.id == picked }) pick(0)
        }
        bake(b)
    }

    private fun changeOf(m: Mark): Change? { for (i in changes.indices) if (changes[i].mark === m) return changes[i]; return null }
    private fun seen(m: Mark) = changeOf(m)?.alpha ?: 1f

    /** Puts the finished strokes into a second bitmap beside the main thread and swaps it in; until then they are drawn one by one. */
    private fun bake(marks: List<Mark>) {
        goal = marks.filterIsInstance<Ink>()
        if (baking) return
        baking = true
        scope.launch {
            try {
                while (front?.held !== goal && (front != null || goal.isNotEmpty())) {
                    val want = goal
                    val k = min(fit * 1.3f, sqrt(3e6f / w / h))
                    val now = front
                    val next = withContext(Dispatchers.Default) { layer(now, want, k) }
                    spare = now
                    front = next
                }
            } catch (e: OutOfMemoryError) { warn("draw", e) } finally { baking = false }
        }
    }

    private fun layer(now: Layer?, want: List<Ink>, k: Float): Layer {
        val same = now != null && abs(now.k / k - 1) < .3f
        val s = spare?.takeIf { same && it.k == now!!.k } ?: (if (same) now!!.k else k).let { z -> Layer(Bitmap.createBitmap(max(1, (w * z).toInt()), max(1, (h * z).toInt()), Bitmap.Config.ARGB_8888), z) }
        val c = s.canvas
        val had = if (same) now!!.held else emptyList()
        c.drawColor(0, PorterDuff.Mode.CLEAR)
        if (same) c.drawBitmap(now!!.bitmap, 0f, 0f, null)
        c.save()
        c.scale(s.k, s.k)
        val brush = Painter()
        if (want.size >= had.size && had.indices.all { had[it] === want[it] }) for (i in had.size until want.size) brush.ink(c, want[i]) else {
            // only the place that changed is drawn again
            val a = had.toHashSet()
            val b = want.toHashSet()
            val r = RectF()
            for (i in had) if (i !in b) r.union(i.left, i.top, i.right, i.bottom)
            for (i in want) if (i !in a) r.union(i.left, i.top, i.right, i.bottom)
            c.clipRect(r)
            c.drawColor(0, PorterDuff.Mode.CLEAR)
            for (i in want) if (i.right > r.left && i.left < r.right && i.bottom > r.top && i.top < r.bottom) brush.ink(c, i)
        }
        c.restore()
        s.held = want
        return s
    }

    /** Is every stroke of the bitmap still wanted, first and in the same order? */
    private fun usable(l: Layer, marks: List<Mark>): Boolean {
        var i = 0
        for (k in marks.indices) {
            val m = marks[k]
            if (m !is Ink) continue
            if (i == l.held.size) return true
            if (l.held[i] !== m || changeOf(m) != null) return false
            i++
        }
        return i == l.held.size
    }

    /** Draws on a canvas that stands on the pixels of the photo. [s] = screen pixels per photo pixel, [side] = -1 when words must be mirrored back. */
    fun paint(c: Canvas, marks: List<Mark>, s: Float, side: Float, alpha: Float) {
        if (alpha <= 0f || marks.isEmpty() && changes.isEmpty() && live == null) return
        var from = 0
        val l = front
        // zoomed in far, the strokes themselves are sharper than their bitmap
        if (l != null && s <= l.k * 1.6f && usable(l, marks)) {
            if (l.held.isNotEmpty()) {
                film.alpha = (255 * alpha).toInt()
                c.save()
                c.scale(w.toFloat() / l.bitmap.width, h.toFloat() / l.bitmap.height)
                c.drawBitmap(l.bitmap, 0f, 0f, film)
                c.restore()
            }
            from = l.held.size
        }
        var n = 0
        for (i in marks.indices) { val m = marks[i]; if (m is Ink && n++ >= from) painter.ink(c, m, alpha * seen(m)) }
        for (i in changes.indices) { val x = changes[i]; val m = x.mark; if (x.a1 == 0f && m is Ink) painter.ink(c, m, alpha * x.alpha) }
        live?.let { if (tick >= 0) painter.live(c, it, alpha) }
        for (i in marks.indices) { val m = marks[i]; if (m is Note) note(c, m, changeOf(m), side, alpha) }
        for (i in changes.indices) { val x = changes[i]; val m = x.mark; if (x.a1 == 0f && m is Note) note(c, m, x, side, alpha) }
    }

    private fun note(c: Canvas, m: Note, x: Change?, side: Float, alpha: Float) {
        val f = x?.from
        if (x == null) painter.note(c, m.words, m.cx, m.cy, m.size, m.angle, m.color, side, alpha)
        else if (f == null) painter.note(c, m.words, m.cx, m.cy, m.size * (.8f + .2f * x.alpha), m.angle, m.color, side, alpha * x.alpha)
        else {
            val t = x.t.coerceIn(0f, 1f)
            val cx = f.cx + (m.cx - f.cx) * t
            val cy = f.cy + (m.cy - f.cy) * t
            val size = f.size + (m.size - f.size) * t
            // the short way round
            var turn = (m.angle - f.angle) % 360f
            if (turn > 180f) turn -= 360f else if (turn < -180f) turn += 360f
            val angle = f.angle + turn * t
            val color = androidx.core.graphics.ColorUtils.blendARGB(f.color, m.color, t)
            if (f.words !== m.words) { painter.note(c, f.words, cx, cy, size, angle, color, side, alpha * (1 - t)); painter.note(c, m.words, cx, cy, size, angle, color, side, alpha * t) }
            else painter.note(c, m.words, cx, cy, size, angle, color, side, alpha)
        }
    }

    private val box = RectF()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /** The frame of the touched text and the ring of the eraser. [px] = photo pixels of one dp. */
    fun hands(c: Canvas, marks: List<Mark>, px: Float, color: Int, back: Int) {
        val a = mark.value
        if (a > 0f && on) for (i in marks.indices) {
            val m = marks[i]
            if (m !is Note || m.id != shown) continue
            val k = m.size / Words.EM / 2
            val o = (8f + 6f * (1 - a)) * px
            box.set(-m.words.w * k - o, -m.words.h * k - o / 2, m.words.w * k + o, m.words.h * k + o / 2)
            line.color = color
            line.alpha = (255 * a).toInt()
            line.strokeWidth = 1.6f * px
            c.save()
            c.translate(m.cx, m.cy)
            c.rotate(m.angle)
            c.drawRoundRect(box, 10f * px, 10f * px, line)
            c.restore()
        }
        val r = rubSeen.value
        if (r > 0f) {
            line.strokeWidth = 3.4f * px
            line.color = back
            line.alpha = (150 * r).toInt()
            c.drawCircle(rub.x, rub.y, rubSize * (.6f + .4f * r), line)
            line.strokeWidth = 1.6f * px
            line.color = color
            line.alpha = (255 * r).toInt()
            c.drawCircle(rub.x, rub.y, rubSize * (.6f + .4f * r), line)
        }
    }

    /** A stroke that was dropped fades away. */
    fun fade(m: Mark) {
        val x = Change(m, null, 1f, 0f)
        changes += x
        scope.launch { animate(0f, 1f, animationSpec = M.fade) { t, _ -> x.t = t }; changes.remove(x) }
    }

    fun rubbing(yes: Boolean) { scope.launch { rubSeen.animateTo(if (yes) 1f else 0f, M.fade) } }
}

/** What the sheet for writing works on: the text [note], or a new one at x,y of the photo. */
internal class Writing(val note: Note?, val x: Float, val y: Float)

/** Colours of ink: they belong to the picture, not to the app, so they are the same in every theme. */
internal class Dye(val argb: Int, val fa: String, val en: String)

internal val COLOURS = listOf(
    Dye(0xFFFFFFFF.toInt(), "سفید", "White"),
    Dye(0xFF101014.toInt(), "سیاه", "Black"),
    Dye(0xFFF5222D.toInt(), "قرمز", "Red"),
    Dye(0xFFFF7A00.toInt(), "نارنجی", "Orange"),
    Dye(0xFFFFD60A.toInt(), "زرد", "Yellow"),
    Dye(0xFF14B84B.toInt(), "سبز", "Green"),
    Dye(0xFF1677FF.toInt(), "آبی", "Blue"),
    Dye(0xFFB02EE8.toInt(), "بنفش", "Purple"),
)

/** Puts the matrix from the photo to the space of the cut on [c], for [Pad.paint]. */
internal fun Canvas.onPhoto(m: Matrix, e: Edits, w: Int, h: Int, tilt: Float) {
    e.place(m, w, h, tilt)
    concat(m)
    clipRect(0f, 0f, w.toFloat(), h.toFloat())
}
