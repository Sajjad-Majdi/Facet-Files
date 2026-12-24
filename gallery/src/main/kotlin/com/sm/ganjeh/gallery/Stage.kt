package com.sm.ganjeh.gallery

import com.sm.ganjeh.design.Leap
import com.sm.ganjeh.core.Touch
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.view.animation.AnimationUtils
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.Thumbs
import com.sm.ganjeh.core.thumb
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign

/** One picture of the viewer: first its thumb, then the screen-sized one, then sharp tiles while it is zoomed. */
internal class Leaf(val pic: Pic, private val stage: Stage) {
    private val key = pic.thumb()
    private var wish: ((Bitmap?) -> Unit)? = null
    private var job: Job? = null
    var early: Bitmap? = if (pic.isLink) null else Thumbs.peekAny(key, Thumbs.L)
        private set
    var big: Big? = null
        private set
    private var bigAt = 0L
    var broken = false
        private set
    private var tiles: Tiles? = null
    private var larger = false
    private val dst = RectF()

    init {
        if (early == null && !pic.isLink) { val f: (Bitmap?) -> Unit = { b -> Core.main.post { if (b != null && early == null) early = b; stage.tick++ } }; wish = f; Thumbs.want(key, Thumbs.M, f) }
    }

    /** Full size as seen. Before the file is read the library tells it, or the thumb. */
    val w get() = big?.w ?: if (pic.w > 0) pic.w else early?.width ?: stage.w
    val h get() = big?.h ?: if (pic.h > 0) pic.h else early?.height ?: stage.h

    /** Screen pixels per picture pixel when the whole picture is on screen. Tiny pictures are not blown up. */
    val fit get() = min(min(stage.w.toFloat() / w, stage.h.toFloat() / h), 6f)

    fun load() {
        if (job != null || big != null || broken || stage.w == 0) return
        val mine = ++round
        job = stage.scope.launch(Lanes.whole) {
            val b = Big.load(pic, stage.w, stage.h)
            Core.main.post {
                if (closed || mine != round) return@post
                if (b == null) broken = true else {
                    big = b
                    bigAt = AnimationUtils.currentAnimationTimeMillis()
                    b.moving?.let { it.callback = stage.ticker; if (stage.cur == this@Leaf) it.start() }
                }
                stage.tick++
            }
        }
    }

    /** which reading of the file counts */
    private var round = 0

    /** The screen has another shape: the picture stays as it is and is read once more in the size it needs now. */
    fun resized() {
        tiles?.close(); tiles = null
        larger = false
        if (broken || big?.moving != null) return
        big?.still?.let { early = it }
        big = null
        job?.cancel(); job = null
        load()
    }

    fun front(on: Boolean) {
        big?.moving?.let { if (on) { if (!it.isRunning) it.start() } else it.stop() }
        if (!on) { tiles?.close(); tiles = null }
    }

    private var closed = false
    fun close() {
        closed = true
        job?.cancel()
        wish?.let { Thumbs.cancel(key, Thumbs.M, it) }
        big?.moving?.let { it.stop(); it.callback = null }
        tiles?.close()
    }

    /** Draws the picture into [l],[t] … [r],[b]. Returns true while something fades. */
    fun draw(c: android.graphics.Canvas, l: Float, t: Float, r: Float, b: Float, alpha: Float, now: Long, zoomed: Boolean, resting: Boolean): Boolean {
        dst.set(l, t, r, b)
        val g = big
        val e = early
        val f = if (g == null) 0f else ((now - bigAt) / 140f).coerceIn(0f, 1f)
        val p = stage.paint
        if (f < 1f) {
            if (e != null) { p.alpha = (alpha * 255).toInt(); c.drawBitmap(e, null, dst, p) } else if (g == null) {
                val tone = if (pic.isLink) 0 else Thumbs.colour(key)
                stage.fill.color = if (tone != 0) tone else stage.palette.card.toArgb()
                stage.fill.alpha = (alpha * 255).toInt()
                // without a known shape there is nothing to hold a place for
                if (!broken && pic.w > 0) c.drawRect(dst, stage.fill)
            }
        }
        if (g != null) {
            val m = g.moving
            if (m != null) {
                c.save()
                c.translate(l, t)
                c.scale((r - l) / m.intrinsicWidth, (b - t) / m.intrinsicHeight)
                m.setBounds(0, 0, m.intrinsicWidth, m.intrinsicHeight)
                // setting it always would ask for the next frame for ever
                (alpha * f * 255).toInt().let { if (m.alpha != it) m.alpha = it }
                m.draw(c)
                c.restore()
            } else {
                p.alpha = (alpha * f * 255).toInt()
                c.drawBitmap(g.still!!, null, dst, p)
                // more pixels are wanted than the bitmap has
                if (zoomed && !pic.isVideo && r - l > g.still.width * 1.05f && g.w > g.still.width) {
                    val x = tiles ?: Tiles(pic, stage.scope) { stage.tick++ }.also { tiles = it }
                    if (x.failed) whole() else if (x.draw(c, dst, g.w.toFloat(), stage.w, stage.h, now, resting)) return true
                }
            }
        }
        return f < 1f && g != null
    }

    /** The type has no pieces: read the whole picture once more, larger. */
    private fun whole() {
        if (larger) return
        larger = true
        stage.scope.launch(Lanes.whole) {
            val b = Big.large(pic, 14e6f) ?: return@launch
            Core.main.post { if (!closed) { early = big?.still ?: early; big = b; bigAt = AnimationUtils.currentAnimationTimeMillis(); stage.tick++ } }
        }
    }
}

/**
 * What happens on the screen of the viewer: which picture, how far it is swiped, zoomed, dragged down. All motion of the pictures is here;
 * the bars around it only look at [page], [bars] and [cur].
 */
internal class Stage(list: List<Pic>, start: Int, val scope: CoroutineScope) {
    var list by mutableStateOf(list)
    lateinit var palette: Palette
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    var tick by mutableIntStateOf(0)

    /** 1 = the next picture comes from the right, -1 = from the left */
    var way by mutableIntStateOf(1)
    var w = 0
    var h = 0

    /** The place in the list; between two whole numbers while it is swiped. */
    var page by mutableFloatStateOf(start.toFloat())
    var index by mutableIntStateOf(start)
        private set

    /** The film strip moves [page]: pictures change without sliding. */
    var scrubbing by mutableStateOf(false)

    // zoom of the present picture: 1 = whole, offset of its middle from the middle of the screen
    var zoom by mutableFloatStateOf(1f)
        private set
    private var ox by mutableFloatStateOf(0f)
    private var oy by mutableFloatStateOf(0f)

    /** 0 = in its cell, 1 = open */
    var grow by mutableFloatStateOf(0f)

    /** dragged down: way of the finger, and how much smaller the picture is by now */
    private var dropX by mutableFloatStateOf(0f)
    private var dropY by mutableFloatStateOf(0f)

    /** the back gesture, 0..1 */
    var peek by mutableFloatStateOf(0f)
    private var cell: Rect? = null
    private var from: Rect? = null
    private val opened = list.getOrNull(start)

    /** the picture that goes away after "delete", 0..1 */
    private var goneAt by mutableIntStateOf(-1)
    private var gone by mutableFloatStateOf(0f)
    private var out: Pic? = null

    /** Bars are wanted. */
    var bars by mutableStateOf(true)
    val busy get() = grow < 1f || dropY != 0f
    var onClosed: () -> Unit = {}
    var onDetails: () -> Unit = {}

    /** The film of the present picture. It lives from the moment its page rests until it has left the screen. */
    var film by mutableStateOf<Clip?>(null)
        private set

    // ---- the answers to a finger on the film ----

    /** The finger that seeks on the film itself. */
    var hand by mutableStateOf(Offset.Unspecified)
        private set
    var leap by mutableStateOf<Leap?>(null)
        private set
    var pulse by mutableIntStateOf(0)
        private set

    /** A resting finger lets the film run twice as fast. */
    var fast by mutableStateOf(false)
        private set
    var restAt = Offset.Zero
        private set

    /** Something of the film was touched: the bars wait anew before they go. */
    var woke by mutableIntStateOf(0)

    /** Where the film stands on the screen now. */
    val filmBox: Rect get() {
        tick
        val l = cur ?: return Rect(0f, 0f, w.toFloat(), h.toFloat())
        val k = zoom * (1f - (abs(dropY) / h.coerceAtLeast(1) * .9f).coerceAtMost(.45f))
        val pw = l.w * l.fit * k
        val ph = l.h * l.fit * k
        val cx = w / 2f + ox + dropX + (index - page) * w * way
        val cy = h / 2f + oy + dropY
        return Rect(cx - pw / 2, cy - ph / 2, cx + pw / 2, cy + ph / 2)
    }

    /** sound is off for the films of this visit */
    private var mute = false
    private var leaving = false

    private val leaves = HashMap<Pic, Leaf>()
    val cur: Leaf? get() = list.getOrNull(index)?.let(leaves::get)
    private var job: Job? = null

    /** Opening and closing: a finger does not stop them. */
    private var door: Job? = null
    private var looping = false

    /** Animated pictures ask for frames through this. */
    val ticker = object : android.graphics.drawable.Drawable.Callback {
        override fun invalidateDrawable(d: android.graphics.drawable.Drawable) { tick++ }
        override fun scheduleDrawable(d: android.graphics.drawable.Drawable, r: Runnable, at: Long) { Core.main.postAtTime(r, d, at) }
        override fun unscheduleDrawable(d: android.graphics.drawable.Drawable, r: Runnable) { Core.main.removeCallbacks(r, d) }
    }

    private fun run(f: suspend CoroutineScope.() -> Unit) { finish(); job = scope.launch(block = f) }

    /** Stops the motion that runs. A picture on its way out is gone at once, so that nothing new meets half a list. */
    private fun finish() {
        job?.cancel()
        val p = out ?: return
        out = null
        goneAt = -1
        gone = 0f
        val i = list.indexOf(p)
        if (i < 0 || list.size < 2) return
        cur?.front(false)
        list = list.filterIndexed { k, _ -> k != i }
        index = i.coerceAtMost(list.lastIndex)
        page = index.toFloat()
        zoom = 1f; ox = 0f; oy = 0f
        hide()
        tick++
    }

    // ---- which picture ----

    private var had: List<Pic>? = null
    private var hadScrub = false

    /** Keeps the present picture and its neighbours, lets go of the rest. */
    private fun gather() {
        val i = page.roundToInt().coerceIn(0, max(list.lastIndex, 0))
        if (i == index && had === list && hadScrub == scrubbing && leaves.isNotEmpty()) return
        had = list
        hadScrub = scrubbing
        if (i != index) {
            cur?.front(false)
            index = i
            zoom = 1f; ox = 0f; oy = 0f
            hide()
        }
        if (list.isEmpty()) return
        val span = if (scrubbing) 0 else 1
        val want = (i - span..i + span).mapNotNull { list.getOrNull(it) }
        val it = leaves.entries.iterator()
        while (it.hasNext()) { val e = it.next(); if (e.key !in want) { e.value.close(); it.remove() } }
        for (p in listOf(list[i]) + want) leaves.getOrPut(p) { Leaf(p, this) }.let { l -> if (!scrubbing) l.load() }
        cur?.front(true)
    }

    /** The wall this was opened from; it follows along and keeps the place of the present picture empty. Null = opened from elsewhere. */
    private var wall: WallState? = null
    private var wallAt = -1

    /** [move] = the wall may scroll, because it is covered. */
    private fun hide(move: Boolean = true) {
        val w = wall ?: return
        val p = list.getOrNull(index)
        wallAt = if (p == null) -1 else w.indexOf(p)
        if (wallAt >= 0 && move) w.reveal(wallAt)
        w.hole = if (wallAt >= 0) p!!.id else NONE
    }

    fun size(sw: Int, sh: Int) {
        if (sw == w && sh == h) return
        // the turned screen shows the same part of the picture, as large against the whole as before
        val l = cur
        val fx = if (l == null || w == 0) 0f else ox / (l.w * l.fit)
        val fy = if (l == null || w == 0) 0f else oy / (l.h * l.fit)
        w = sw; h = sh
        if (l != null) { ox = (fx * l.w * l.fit).coerceIn(-limitX(), limitX()); oy = (fy * l.h * l.fit).coerceIn(-limitY(), limitY()) }
        for (x in leaves.values) x.resized()
        gather()
        tick++
    }

    /** Grows out of [from]. */
    fun open(from: Rect?) {
        this.from = from
        // only the wall whose cell was touched: another one, or one of a hidden pane, must not move
        wall = list.getOrNull(index)?.let { p -> from?.let { Walls.find(p, it) } }
        hide(false)
        cell = from
        door = scope.launch { animate(0f, 1f, animationSpec = spring(.92f, 580f, .0008f)) { v, _ -> grow = v }; grow = 1f }
    }

    /** Goes back into its cell, or fades when that is not on screen. */
    fun close(v: Float = 0f) {
        if (leaving) return
        leaving = true
        film?.pause()
        hide()
        bars = true
        cell = if (wall != null) wall?.rectOf(wallAt) else from.takeIf { list.getOrNull(index)?.path == opened?.path }
        shut(v)
    }

    private fun shut(v: Float = 0f) {
        job?.cancel()
        door?.cancel()
        door = scope.launch {
            animate(grow, 0f, min(0f, -v / 4000), spring(1f, 740f, .002f)) { x, _ -> grow = x }
            grow = 0f
            wall?.hole = NONE
            // the cell is drawn again before the flying picture goes, so nothing blinks
            withFrameNanos { }
            onClosed()
        }
    }

    fun dispose() {
        drop()
        wall?.hole = NONE
        for (l in leaves.values) l.close()
        leaves.clear()
    }

    /** Takes the present picture out of the list with its own small motion; the next one moves in. */
    fun remove(p: Pic) {
        if (leaving) return
        finish()
        val i = list.indexOf(p)
        if (i < 0) return
        if (list.size == 1) {
            goneAt = i
            leaving = true
            film?.pause()
            cell = null
            wall?.hole = NONE
            scope.launch { animate(0f, 1f, animationSpec = M.slowFade) { v, _ -> gone = v }; shut() }
            return
        }
        if (i != index) { list = list - p; page = page.coerceAtMost(list.lastIndex.toFloat()); return }
        val to = if (i < list.lastIndex) i + 1 else i - 1
        out = p
        goneAt = i
        gone = 0f
        job = scope.launch {
            coroutineScope {
                launch { animate(0f, 1f, animationSpec = M.slowFade) { v, _ -> gone = v } }
                animate(i.toFloat(), to.toFloat(), animationSpec = M.settle(.002f)) { v, _ -> page = v }
            }
            finish()
        }
    }

    /** Puts a picture back where it was. */
    fun insert(p: Pic, at: Int) {
        if (leaving) return
        finish()
        if (p in list) return
        val i = at.coerceIn(0, list.size)
        cur?.front(false)
        list = list.toMutableList().apply { add(i, p) }
        index = i
        page = i.toFloat()
        scrubbing = false
        zoom = 1f; ox = 0f; oy = 0f; dropX = 0f; dropY = 0f
        hide()
        tick++
    }

    /** The folder around the picture on screen became known: it stays where it is, its neighbours come. */
    fun among(l: List<Pic>, i: Int) {
        val old = list.getOrNull(index)
        val new = l.getOrNull(i) ?: return
        if (old != null) leaves.remove(old)?.let { leaves[new] = it }
        list = l
        index = i
        page = i.toFloat()
        tick++
    }

    /** New facts about known pictures (favourite, name). */
    fun replace(old: Pic, new: Pic) {
        val i = list.indexOf(old)
        if (i < 0) return
        leaves[old]?.let { if (old.path != new.path || old.modified != new.modified) { it.close(); leaves.remove(old) } else { leaves.remove(old); leaves[new] = it } }
        list = list.toMutableList().apply { set(i, new) }
        tick++
    }

    // ---- where things are ----

    private fun limitX(z: Float = zoom): Float = cur?.let { max(0f, (it.w * it.fit * z - w) / 2) } ?: 0f
    private fun limitY(z: Float = zoom): Float = cur?.let { max(0f, (it.h * it.fit * z - h) / 2) } ?: 0f

    /** The largest zoom: every pixel of the picture as a block of three, and never less than four times. */
    private fun most(): Float = cur?.let { max(4f, 3f / it.fit) } ?: 4f

    /** The zoom at which the picture fills the screen, or a clear step when it nearly does already. */
    private fun fill(): Float = cur?.let { val f = max(w / (it.w * it.fit), h / (it.h * it.fit)); if (f < 1.25f) 2.5f else f } ?: 2.5f

    // what [spot] found: the edges of a picture on the screen, and how much of it is seen
    private var le = 0f
    private var to = 0f
    private var ri = 0f
    private var bo = 0f
    private var seen = 1f

    /** Where picture [i] is now, when it does not fly to or from its cell. */
    private fun spot(i: Int, l: Leaf, gap: Float) {
        var cx = w / 2f + (if (scrubbing) i - index.toFloat() else i - page) * (w + gap) * way
        var cy = h / 2f
        var pw = l.w * l.fit
        var ph = l.h * l.fit
        seen = 1f
        if (i == index) {
            cx += ox + dropX
            cy += oy + dropY
            val k = zoom * (1f - (abs(dropY) / h.coerceAtLeast(1) * .9f).coerceAtMost(.45f)) * (1f - .12f * peek)
            pw *= k
            ph *= k
        }
        if (i == goneAt) { cx = w / 2f; cy += gone * h * .06f; pw *= 1f - .3f * gone; ph *= 1f - .3f * gone; seen = 1f - gone }
        if (i == index && grow < 1f && cell == null) {
            // no cell to come from: rise out of the depth
            val s = .86f + .14f * grow
            pw *= s
            ph *= s
            seen *= grow.coerceIn(0f, 1f)
        }
        le = cx - pw / 2
        to = cy - ph / 2
        ri = cx + pw / 2
        bo = cy + ph / 2
    }

    // ---- the film over its picture ----

    private fun same(a: Pic, b: Pic) = a.name == b.name && a.dir == b.dir

    /** The place of the film in the list, -1 = gone. */
    private fun filmAt(f: Clip): Int {
        list.getOrNull(index)?.let { if (same(it, f.pic)) return index }
        return list.indexOfFirst { same(it, f.pic) }
    }

    /** What should play now: the video whose page rests. */
    fun due(): Pic? {
        if (grow < .9f || scrubbing || goneAt >= 0 || page != index.toFloat()) return null
        return list.getOrNull(index)?.takeIf { it.isVideo }
    }

    /** 0 = the film has left, 1 = it is on its way out, 2 = it is the present picture */
    fun fate(): Int {
        val f = film ?: return 2
        val i = filmAt(f)
        return if (i < 0 || scrubbing || abs(page - i) >= .999f) 0 else if (i != index || i == goneAt) 1 else 2
    }

    fun direct(p: Pic?, fate: Int) {
        if (leaving) return
        val f = film
        if (f != null) {
            if (fate == 0) { drop(); if (p == null) return } else if (fate == 1) f.hold() else if (p != null && same(p, f.pic)) f.unhold()
        }
        if (p != null && film.let { it == null || !same(it.pic, p) }) { drop(); film = Clip(p, mute) { bars = true } }
    }

    private fun drop() { film?.let { mute = it.mute; it.close() }; film = null }

    /** Size of the film on the screen when it is not zoomed. */
    fun filmSize(f: Clip): IntSize {
        tick
        val l = list.getOrNull(filmAt(f))?.let(leaves::get) ?: return IntSize.Zero
        return IntSize((l.w * l.fit).roundToInt(), (l.h * l.fit).roundToInt())
    }

    /** the frame of the film on the screen, its scale and its left top corner without the cut */
    private var filmK = 1f
    private var filmX = 0f
    private var filmY = 0f

    private fun lay(f: Clip, bw: Float, bh: Float, gap: Float): Boolean {
        tick
        val i = filmAt(f)
        val l = list.getOrNull(i)?.let(leaves::get) ?: return false
        if (scrubbing || bw < 1f || bh < 1f) return false
        spot(i, l, gap)
        val r = cell
        val g = grow
        if (i == index && g < 1f) {
            if (r != null) {
                le = r.left + (le - r.left) * g
                to = r.top + (to - r.top) * g
                ri = r.right + (ri - r.right) * g
                bo = r.bottom + (bo - r.bottom) * g
            }
            // the picture of the cell shows through before it is there
            seen *= (g / .4f).coerceIn(0f, 1f)
        }
        filmK = max((ri - le) / bw, (bo - to) / bh)
        filmX = (le + ri - bw * filmK) / 2
        filmY = (to + bo - bh * filmK) / 2
        return true
    }

    /** Keeps the film exactly over its picture: swiped, zoomed, dragged down, on the way to its cell. */
    fun place(f: Clip, layer: GraphicsLayerScope, gap: Float, shown: Float) {
        if (!lay(f, layer.size.width, layer.size.height, gap)) { layer.alpha = 0f; return }
        layer.transformOrigin = TransformOrigin(0f, 0f)
        layer.scaleX = filmK
        layer.scaleY = filmK
        layer.translationX = filmX
        layer.translationY = filmY
        // never quite nothing: a surface that is not drawn gets no pictures
        layer.alpha = seen * shown.coerceAtLeast(.01f)
    }

    /** Cuts the film like the frame of the flying picture. */
    fun cut(f: Clip, d: ContentDrawScope, gap: Float) {
        if (grow >= 1f || !lay(f, d.size.width, d.size.height, gap)) { d.drawContent(); return }
        d.clipRect((le - filmX) / filmK, (to - filmY) / filmK, (ri - filmX) / filmK, (bo - filmY) / filmK) { d.drawContent() }
    }

    fun DrawScope.paint(gap: Float) {
        tick
        gather()
        val c = drawContext.canvas.nativeCanvas
        val now = AnimationUtils.currentAnimationTimeMillis()
        val pull = abs(dropY) / h.coerceAtLeast(1)
        val g = grow
        val veil = (g.coerceIn(0f, 1f) * (1f - pull * 1.7f) * (1f - peek * .5f)).coerceIn(0f, 1f)
        fill.color = palette.bg.toArgb()
        fill.alpha = (255 * veil).toInt()
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), fill)
        var fading = false
        for (d in -1..1) {
            if (d != 0 && (scrubbing || g < 1f || page == index.toFloat() || sign(page - index) != sign(d.toFloat()))) continue
            val l = list.getOrNull(index + d)?.let(leaves::get) ?: continue
            // the wall can still move a little while the system bars come back
            if (d == 0 && g < 1f && cell != null) wall?.rectOf(wallAt)?.let { cell = it }
            spot(index + d, l, gap)
            val r = cell
            if (d == 0 && g < 1f && r != null) { fly(c, l, le, to, ri, bo, r, g, now); continue }
            if (l.draw(c, le, to, ri, bo, seen, now, d == 0 && zoom > 1.01f, grow == 1f)) fading = true
        }
        if (fading && !looping) { looping = true; scope.launch { withFrameNanos { }; looping = false; tick++ } }
    }

    private var flying: Skin? = null
    private var flyingOf: Any? = null

    /** Between the cell and its place: the frame opens from the cut square to the whole picture. */
    private fun fly(c: android.graphics.Canvas, l: Leaf, le: Float, to: Float, ri: Float, bo: Float, r: Rect, g: Float, now: Long) {
        val b = l.big?.still ?: l.early
        val x = r.left + (le - r.left) * g
        val y = r.top + (to - r.top) * g
        val ww = r.width + (ri - le - r.width) * g
        val hh = r.height + (bo - to - r.height) * g
        if (b == null) { l.draw(c, x, y, x + ww, y + hh, 1f, now, false, false); return }
        if (flyingOf !== b) { flying = Skin(0, b); flyingOf = b }
        c.save()
        c.translate(x, y)
        flying!!.draw(c, ww, hh, radius * (1f - g).coerceAtLeast(0f), 1f)
        c.restore()
    }

    /** corner of a cell, px */
    var radius = 0f

    // ---- fingers ----

    suspend fun PointerInputScope.touch(gap: Float) = awaitEachGesture {
        val first = awaitFirstDown(false)
        if (leaving || first.isConsumed || goneAt >= 0) return@awaitEachGesture
        val still = job?.isActive != true
        job?.cancel()
        val slop = viewConfiguration.touchSlop
        val speed = VelocityTracker()
        speed.addPosition(first.uptimeMillis, first.position)
        val from = index
        var gone = Offset.Zero
        // 0 = undecided, 1 = pages, 2 = move the zoomed picture, 3 = drag down, 4 = drag up, 5 = two fingers
        var mode = 0
        val whole = zoom <= 1.01f
        val f = film?.takeIf { cur?.pic?.isVideo == true && !it.broken && !busy }
        // a finger on the film itself: thrown = the next picture, drawn calmly = seek. Beside, above and below the film it always turns the page
        val onFilm = f != null && whole && filmBox.contains(first.position) && first.position.x > EDGE.toPx() && first.position.x < w - EDGE.toPx()
        var start = 0L
        var dx = 0f
        while (true) {
            // on a running film the wait for the first move ends: resting = twice as fast, moving = thrown or drawn
            val most = if (mode == 0 && onFilm && f!!.on) 420L else if (mode == 6) SURE else 0L
            var e = if (most == 0L) awaitPointerEvent() else {
                val left = most - (android.os.SystemClock.uptimeMillis() - first.uptimeMillis)
                if (left > 0) withTimeoutOrNull(left) { awaitPointerEvent() } else null
            }
            if (e == null) {
                if (mode == 0) { mode = 7; restAt = first.position; fast = true; f!!.fast(true) }
                else if (abs(speed.calculateVelocity().x) > THROWN.toPx()) mode = 1
                else { mode = 8; f!!.look(); start = f.at; dx = 0f }
                e = awaitPointerEvent()
            }
            val down = e.changes.count { it.pressed }
            if (down == 0) break
            val c = e.changes.firstOrNull { it.pressed } ?: break
            if (down > 1) {
                if (mode == 8) { f!!.drop(false); hand = Offset.Unspecified }
                if (mode == 7) { f!!.fast(false); fast = false }
                if (mode != 5 && mode != 3) { mode = 5; page = page.roundToInt().toFloat() }
                if (mode == 5) {
                    val m = e.calculateCentroid()
                    if (m != Offset.Unspecified) scaleBy(e.calculateZoom(), m, e.calculatePan())
                    e.changes.forEach { it.consume() }
                    speed.resetTracking()
                    continue
                }
            }
            val d = c.positionChange()
            if (d == Offset.Zero) continue
            speed.addPosition(c.uptimeMillis, c.position)
            gone += d
            if (mode == 0 && gone.getDistance() > slop) {
                val side = abs(gone.x) > abs(gone.y)
                val edge = zoom > 1.01f && side && abs(ox) >= limitX() - 1 && sign(gone.x) == sign(ox).let { if (limitX() == 0f) sign(gone.x) else it }
                mode = if (whole) if (side) if (onFilm) 6 else 1 else if (gone.y > 0) 3 else 4 else if (edge) 1 else 2
                if (mode == 3) { hide(); bars = true }
            }
            when (mode) {
                1 -> {
                    val x = d.x * way
                    val end = page <= 0f && x > 0 || page >= list.lastIndex && x < 0
                    page -= x / (w + gap) * if (end) .3f else 1f
                    page = page.coerceIn(from - .98f, from + .98f)
                }

                2, 5 -> { ox = soft(ox + d.x, limitX(), d.x); oy = soft(oy + d.y, limitY(), d.y) }
                3 -> { dropX += d.x * .8f; dropY = max(0f, dropY + d.y) }
                4 -> dropY = (dropY + d.y * .35f).coerceAtMost(0f)
                8 -> { dx += d.x; hand = c.position; f!!.scrub(start + Touch.seekBy(dx / w, f.dur)) }
            }
            if (mode != 0) c.consume()
        }
        val v = speed.calculateVelocity()
        when (mode) {
            // a short throw was over before it was sure
            6 -> turn(from, v.x * way, gap)
            7 -> { f!!.fast(false); fast = false }
            8 -> { f!!.drop(); hand = Offset.Unspecified; woke++ }
            0 -> if (still) tapped(first.position) else rest(Velocity.Zero)
            1 -> turn(from, v.x * way, gap)
            2 -> rest(v)
            3 -> if (v.y > 900 || dropY > 110.dp.toPx() && v.y > -300) close(v.y) else rest(Velocity.Zero)
            4 -> { if (v.y < -500 || dropY < -26.dp.toPx()) onDetails(); rest(Velocity.Zero) }
            5 -> if (zoom < .72f && whole) close() else rest(Velocity.Zero)
        }
    }

    private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.tapped(at: Offset) {
        val f = film
        if (cur?.pic?.isVideo == true && f != null && !f.broken) { tapped(f, at); return }
        val second = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis.coerceAtMost(260)) { awaitFirstDown(false) }
        if (second == null) {
            bars = !bars
            return
        }
        // wait until the finger is up again
        while (true) { val e = awaitPointerEvent(); e.changes.forEach { it.consume() }; if (e.changes.none { it.pressed }) break }
        if (zoom > 1.05f) glide(1f, 0f, 0f) else {
            val z = fill()
            // the touched point stays where it is
            glide(z, ((w / 2f - at.x) * (z - 1)).coerceIn(-limitX(z), limitX(z)), ((h / 2f - at.y) * (z - 1)).coerceIn(-limitY(z), limitY(z)))
        }
    }

    /** On a film as in the film player: one tap = the bars, two in the middle = play or pause, two at a side = ten seconds, and every further one ten more. */
    private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.tapped(f: Clip, at: Offset) {
        var p = at
        var n = 0
        while (true) {
            val next = withTimeoutOrNull(if (n == 0) 240L else 600L) { awaitFirstDown(false) }
            if (next == null || n > 0 && Touch.side(next.position.x / w) != Touch.side(p.x / w)) break
            while (true) { val e = awaitPointerEvent(); e.changes.forEach { it.consume() }; if (e.changes.none { it.pressed }) break }
            p = next.position
            n++
            val s = Touch.side(p.x / w)
            if (s == 0) { f.toggle(); pulse++; break }
            f.jump(s * 10_000L)
            leap = Leap(s, n, p)
        }
        if (n == 0) bars = !bars
        woke++
        if (leap != null) scope.launch { val l = leap; kotlinx.coroutines.delay(200); if (leap === l) leap = null }
    }

    private fun soft(v: Float, limit: Float, d: Float): Float = if (abs(v) <= limit || sign(d) != sign(v)) v else v - d * .65f

    private fun scaleBy(k: Float, m: Offset, pan: Offset) {
        val top = most()
        val z = (zoom * if (zoom > top && k > 1 || zoom < 1 && k < 1) 1 + (k - 1) * .45f else k).coerceIn(.45f, top * 1.6f)
        val r = z / zoom
        ox = (m.x - w / 2f) * (1 - r) + ox * r + pan.x
        oy = (m.y - h / 2f) * (1 - r) + oy * r + pan.y
        zoom = z
    }

    private fun glide(z: Float, x: Float, y: Float) = run {
        val z0 = zoom
        val x0 = ox
        val y0 = oy
        animate(0f, 1f, animationSpec = M.settle(.0005f)) { t, _ -> zoom = z0 + (z - z0) * t; ox = x0 + (x - x0) * t; oy = y0 + (y - y0) * t }
    }

    /** Everything goes to a place where it can stay; a thrown picture runs on. */
    private fun rest(v: Velocity) = run {
        val z = zoom.coerceIn(1f, most())
        val r = z / zoom
        launch { animate(dropX, 0f, animationSpec = M.move()) { x, _ -> dropX = x } }
        launch { animate(dropY, 0f, animationSpec = M.move()) { y, _ -> dropY = y } }
        launch { animate(page, page.roundToInt().toFloat(), animationSpec = M.settle(.001f)) { p, _ -> page = p } }
        if (z != zoom) launch { animate(zoom, z, animationSpec = M.settle(.0005f)) { n, _ -> zoom = n } }
        // the way a free throw would go, bent to the edge
        val spec: AnimationSpec<Float> = spring(1f, if (v == Velocity.Zero) 600f else 60f, .5f)
        launch { animate(ox, (ox * r + v.x * .16f).coerceIn(-limitX(z), limitX(z)), v.x, spec) { x, _ -> ox = x } }
        launch { animate(oy, (oy * r + v.y * .16f).coerceIn(-limitY(z), limitY(z)), v.y, spec) { y, _ -> oy = y } }
    }

    private fun turn(from: Int, vx: Float, gap: Float) {
        val to = (if (vx < -450) kotlin.math.floor(page).toInt() + 1 else if (vx > 450) kotlin.math.ceil(page).toInt() - 1 else page.roundToInt()).coerceIn(from - 1, from + 1).coerceIn(0, max(0, list.lastIndex))
        run { animate(page, to.toFloat(), -vx / (w + gap), spring(1f, 740f, .0006f)) { p, _ -> page = p }; page = to.toFloat() }
    }

    /** To a picture far away: only the strip runs, the picture changes under it. */
    fun jump(at: Int) {
        val p = list.getOrNull(at)
        finish()
        go(list.indexOf(p).coerceAtLeast(0))
    }

    private fun go(i: Int) = run {
        if (abs(i - page) > 1.5f) scrubbing = true
        try { animate(page, i.toFloat(), animationSpec = M.settle(.002f)) { p, _ -> page = p }; page = i.toFloat() } finally { scrubbing = false; tick++ }
    }

    /** The strip lets go: the nearest picture stays. */
    fun settleStrip(v: Float) = run {
        try {
            val goal = (page + v * .22f).roundToInt().coerceIn(0, max(0, list.lastIndex))
            animate(page, goal.toFloat(), v, spring(1f, if (abs(v) > 6) 70f else 600f, .004f)) { p, _ -> page = p.coerceIn(0f, max(0, list.lastIndex).toFloat()) }
            page = goal.toFloat()
        } finally { scrubbing = false; tick++ }
    }

    private companion object {
        /** the edges of the screen turn the page, whatever lies there */
        val EDGE = 28.dp

        /** so long the first move is watched (ms after the touch), and so fast (dp a second) it is a throw */
        const val SURE = 120L
        val THROWN = 700.dp
    }

    fun holdStrip() { finish(); scrubbing = true; zoom = 1f; ox = 0f; oy = 0f }
    fun unpeek() { scope.launch { animate(peek, 0f, animationSpec = M.move()) { v, _ -> peek = v } } }
}
