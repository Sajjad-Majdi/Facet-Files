package com.sm.ganjeh.gallery

import android.view.animation.AnimationUtils
import androidx.compose.animation.core.animate
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Scroller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * Where a [PhotoWall] stands: its level, its scroll place, the pinch in progress. Survives rotation and process death by remembering
 * the picture at the top, not a number of pixels.
 */
@Stable
class WallState internal constructor(level: Int, private var startId: Long, private var startShift: Int) : Scroller {
    internal var plan by mutableStateOf<Plan?>(null)
        private set

    /** Content y at the top edge of the screen, while the wall rests in one level. */
    internal var y by mutableDoubleStateOf(0.0)

    /** Goes up to ask for a new frame. */
    internal var tick by mutableIntStateOf(0)

    /** The level it rests in or goes to. */
    var level by mutableIntStateOf(level)
        internal set

    // ---- the window, set by the layout ----
    internal var viewW = 0
    internal var viewH = 0
    internal var topPad = 0
    internal var bottomPad = 0

    /** Height of what stands above the first picture and scrolls with it. */
    internal var headH = 0
    internal var origin = Offset.Zero

    /** Picture that is left out because it flies in the viewer. */
    internal var hole by mutableLongStateOf(NONE)

    internal val shots = Shots { tick++ }
    internal lateinit var scope: CoroutineScope

    val count get() = plan?.items?.size ?: 0
    internal val min get() = -(topPad + headH).toDouble()
    internal fun max(l: WallLayout) = maxOf(min, (l.height + bottomPad - viewH).toDouble())

    /** Called when the paddings, the head or the window change: who stands at the top stays at the top. */
    internal fun frame(w: Int, h: Int, top: Int, bottom: Int, head: Int) {
        if (w == viewW && h == viewH && top == topPad && bottom == bottomPad && head == headH) return
        val atTop = viewH == 0 || y <= min + 1
        val shift = top - topPad
        viewW = w; viewH = h; topPad = top; bottomPad = bottom; headH = head
        val p = plan
        y = if (p == null || atTop) min else (y - shift).coerceIn(min, max(p.level(level)))
        tick++
    }

    // ---- a new list ----

    /** Old places of what was on screen, while the cells move to their new ones. */
    internal class Morph(val from: Plan, val level: Int, val scroll: Double, val gone: List<Shot>)

    internal var morph: Morph? = null
        private set
    internal var morphed by mutableFloatStateOf(1f)
    private var morphJob: Job? = null

    internal fun install(p: Plan) {
        val old = plan
        val l = p.level(level)
        if (old == null || old.width != p.width || p.was == null) {
            if (old == null) {
                val i = if (startId != NONE) p.indexOf(startId) else -1
                y = if (i >= 0) (l.top[l.rowOf(i)] - topPad - startShift).toDouble().coerceIn(min, max(l)) else min
                startId = NONE
            } else {
                // another width or language: the picture at the top stays there
                val ol = old.level(level)
                val i = firstSeen(old)
                val n = if (i < 0) -1 else if (p.items === old.items) i else p.indexOf(old.items[i].id)
                y = if (y <= min + 1 || n < 0) min else (l.top[l.rowOf(n)] + (y - ol.top[ol.rowOf(i)])).coerceIn(min, max(l))
                if (p.items !== old.items) shots.clear()
            }
            morphJob?.cancel()
            morph = null
            endPinch()
            plan = p
            settled()
            return
        }
        settlePinch()
        val ol = old.level(level)
        val scroll = y
        val new = p.now!!
        var to = min
        if (y > min + 1) {
            // the first picture that is still there keeps its place
            var i = firstSeen(old)
            while (i in new.indices && new[i] < 0) i++
            to = if (i in new.indices) l.top[l.rowOf(new[i])] + (y - ol.top[ol.rowOf(i)]) else y
        }
        val gone = shots.remap(new, p.items).filter { val r = ol.rowOf(it.i); ol.top[r] < scroll + viewH && ol.top[r] + ol.high[r] > scroll }
        y = to.coerceIn(min, max(l))
        plan = p
        settled()
        morph = Morph(old, level, scroll, gone)
        morphed = 0f
        morphJob?.cancel()
        morphJob = scope.launch {
            animate(0f, 1f, animationSpec = M.settle()) { v, _ -> morphed = v }
            morph = null
            morphed = 1f
        }
    }

    /** The first picture whose top is under the title. */
    private fun firstSeen(p: Plan): Int {
        if (p.items.isEmpty()) return -1
        val l = p.level(level)
        val line = (y + topPad).toInt()
        val r = l.rowAt(line)
        return l.rows[if (l.top[r] < line - l.high[r] / 2 && r + 1 < l.rowCount) r + 1 else r]
    }

    // ---- scrolling ----

    /** Pixels per ms, smoothed. Decides which size of thumbs is worth asking for. */
    internal var speed = 0f
        private set
    private var way = 0f
    private var wayAt = 0L

    private fun walked(d: Float) {
        val t = AnimationUtils.currentAnimationTimeMillis()
        if (t != wayAt) {
            val dt = t - wayAt
            speed = if (dt > 80) 0f else speed * .5f + abs(way) / dt * .5f
            way = 0f
            wayAt = t
        }
        way += d
    }

    internal fun rested() { speed = 0f; way = 0f; tick++ }

    /** Moves the content by [d] pixels (finger down = positive). Returns what was used. */
    private fun move(d: Float): Float {
        val p = plan ?: return 0f
        if (grabbed) { if (freeing) grabY += d; tick++; return d }
        val n = (y - d).coerceIn(min, max(p.level(level)))
        val used = (y - n).toFloat()
        if (used != 0f) { y = n; walked(used) }
        return used
    }

    internal val scroll = ScrollableState { move(it) }

    /** Scroll of a level: where it rests, or what keeps the grabbed picture under the fingers. */
    internal fun scrollOf(l: WallLayout): Double =
        if (!grabbed) y else l.scrollFor(grabItem, if (l === grabOf) grabPart else grabPart.coerceIn(0f, 1f), grabY).coerceIn(min, max(l))

    /** What stands above the first picture belongs to a level: it moves and grows with it, and changes over together with it. */
    internal fun placeHead(g: GraphicsLayerScope) {
        val p = plan
        if (p == null) { g.translationY = topPad.toFloat(); return }
        val k = if (grabbed) seen else level
        val y = (-scrollOf(p.level(k)) - headH).toFloat().coerceAtLeast(-headH - 1f)
        if (!grabbed) { g.translationY = y; return }
        val s = grown(k)
        g.transformOrigin = TransformOrigin(0f, 0f)
        g.scaleX = s
        g.scaleY = s
        g.translationX = grabX * (1 - s)
        g.translationY = grabY + (y - grabY) * s
        g.alpha = abs(2 * mix - 1)
    }

    // ---- pinch ----
    internal var grabbed = false
        private set

    /** the fingers have left, the level finds its place by itself */
    internal var freeing = false
        private set

    /** the picture under the fingers, the part of it, and the level in which it was touched */
    private var grabItem = 0
    private var grabPart = 0f
    private var grabOf: WallLayout? = null
    internal var grabX = 0f
        private set
    internal var grabY = 0f
        private set

    /** the wall gives way a little when it is pinched beyond its last level */
    internal var stretch by mutableFloatStateOf(1f)
        private set

    /** place on the line of [Zoom] */
    private var line by mutableFloatStateOf(0f)
    private var fingers = 0f
    private var fingersX = 0f
    private var began = 0f
    private var stop = -1
    private var lineSpeed = 0f
    private var lineAt = 0L
    private var zoomJob: Job? = null
    private var layJob: Job? = null

    /** The two levels that change into each other, and how far: 0 = only [wide] is seen, 1 = only [dense]. */
    internal var wide = level
        private set
    internal var dense = level
        private set
    internal var mix = 0f
        private set
    private var toDense = false
    internal val seen get() = if (mix > .5f) dense else wide

    /** How much larger the cells of a level are drawn than they are. */
    internal fun grown(l: Int): Float = plan?.let { exp(it.zoom.at[l] - line) } ?: 1f

    /** The level that should be seen now. */
    private fun wanted(p: Plan): Int {
        if (freeing) return level
        val a = p.zoom.before(line)
        return if (a < p.zoom.last && line - p.zoom.at[a] > if (seen > a) .035f else .07f) a + 1 else a
    }

    /** One frame of the change between two levels. It runs by the clock, so fingers that rest never hold two pictures over each other. */
    internal fun blend(ease: Float): Boolean {
        val p = plan ?: return false
        val to = wanted(p)
        if (mix == 0f || mix == 1f) {
            val now = seen
            if (to == now) return false
            if (!p.has(to)) { lay(to, to); return false }
            wide = minOf(now, to)
            dense = maxOf(now, to)
            mix = if (now == wide) 0f else 1f
            toDense = to == dense
        } else if (to <= wide) toDense = false else if (to >= dense) toDense = true
        val goal = if (toDense) 1f else 0f
        mix += (goal - mix) * ease
        if (abs(goal - mix) < .015f) mix = goal
        return true
    }

    /** Lays levels out off the main thread. */
    private fun lay(a: Int, b: Int) {
        val p = plan ?: return
        if (layJob?.isActive == true || (a..b).all { p.has(it) }) return
        layJob = scope.launch { withContext(Dispatchers.Default) { for (i in a..b) p.level(i) }; tick++ }
    }

    /** The wall rests: the levels beside this one wait for the next pinch, the others are let go. */
    private fun settled() {
        val a = (level - 1).coerceAtLeast(0)
        val b = (level + 1).coerceAtMost(Level.LAST)
        plan?.keep(a, b)
        layJob?.cancel()
        layJob = null
        lay(a, b)
    }

    internal fun grab(x: Float, at: Float) {
        val p = plan ?: return
        if (p.items.isEmpty()) return
        zoomJob?.cancel()
        zoomJob = null
        if (!grabbed) { wide = level; dense = level; mix = 0f; line = p.zoom.at[level]; grabX = x; grabY = at }
        val l = p.level(seen)
        val g = grown(seen)
        // the point of the unscaled level that is under the fingers
        val cy = grabY + (at - grabY) / g + scrollOf(l)
        val i = l.near(grabX + (x - grabX) / g, cy.toInt())
        val r = l.rowOf(i)
        grabItem = i
        grabPart = ((cy - l.top[r]) / l.high[r]).toFloat()
        grabOf = l
        grabY = at
        fingersX = x
        grabbed = true
        freeing = false
        fingers = p.zoom.fingers(line) + (1f - stretch) / GIVE
        began = p.zoom.level(line)
        stop = p.zoom.before(line)
        lineSpeed = 0f
        lineAt = 0
        tick++
    }

    /** Returns true when a level is reached. */
    internal fun pinch(zoom: Float, x: Float, at: Float): Boolean {
        val p = plan ?: return false
        if (!grabbed || zoom <= 0f) return false
        val d = -ln(zoom)
        fingers += d
        val now = AnimationUtils.currentAnimationTimeMillis()
        if (now != lineAt) { lineSpeed = lineSpeed * .6f + d / (now - lineAt).coerceIn(4, 60) * .4f; lineAt = now }
        line = p.zoom.line(fingers)
        stretch = 1f - p.zoom.beyond(fingers) * GIVE
        grabX = (grabX + x - fingersX).coerceIn(0f, viewW.toFloat())
        fingersX = x
        grabY = at
        tick++
        val a = p.zoom.before(line)
        lay((a - 1).coerceAtLeast(0), (a + 2).coerceAtMost(Level.LAST))
        if (line != p.zoom.at[a]) { if (abs(a - stop) > 1) stop = a; return false }
        return (stop != a).also { stop = a }
    }

    internal fun release() {
        val p = plan ?: return
        if (!grabbed) return
        fly(p.zoom.goal(began, p.zoom.level(p.zoom.line(fingers + lineSpeed * 140)), level), lineSpeed * 1000)
    }

    /** Goes to a level as if it was pinched in the middle of the screen. */
    fun zoomTo(l: Int) {
        val p = plan
        if (l == level) return
        if (p == null || p.items.isEmpty() || viewH == 0) { level = l; return }
        if (!grabbed) grab(viewW / 2f, topPad + (viewH - topPad - bottomPad) * .4f)
        fly(l, 0f)
    }

    private fun fly(goal: Int, v: Float) {
        val p = plan ?: return
        zoomJob?.cancel()
        val there = p.has(goal)
        if (there) { level = goal; freeing = true }
        zoomJob = scope.launch {
            if (!there) { withContext(Dispatchers.Default) { p.level(goal) }; level = goal; freeing = true }
            tick++
            coroutineScope {
                launch { animate(stretch, 1f, animationSpec = M.settle()) { s, _ -> stretch = s } }
                animate(line, p.zoom.at[goal], v, M.settle(.0003f)) { u, _ -> line = u }
            }
            // the fade has nearly always ended by now; it is never cut off
            var n = 0
            while (n++ < 30 && (seen != level || mix != 0f && mix != 1f)) { tick++; withFrameNanos { } }
            settlePinch()
        }
    }

    private fun settlePinch() {
        val p = plan ?: return
        if (!grabbed) return
        y = scrollOf(p.level(level))
        endPinch()
        settled()
        tick++
    }

    private fun endPinch() {
        zoomJob?.cancel()
        zoomJob = null
        grabbed = false
        freeing = false
        grabOf = null
        wide = level
        dense = level
        mix = 0f
        stretch = 1f
    }

    // ---- for the viewer ----

    /** Where a picture is in the window. Null when it is not in sight. */
    fun rectOf(i: Int): Rect? {
        val p = plan ?: return null
        if (i !in p.items.indices || grabbed) return null
        val l = p.level(level)
        val r = l.rowOf(i)
        val t = (l.top[r] - y).toFloat()
        if (t + l.high[r] < topPad * .7f || t > viewH) return null
        return Rect(origin.x + l.x(i), origin.y + t, origin.x + l.x(i) + l.w(i), origin.y + t + l.high[r])
    }

    fun indexOf(pic: Pic): Int = plan?.indexOf(pic.id) ?: -1

    /** Brings a picture into the free part of the screen, without motion (it happens behind the viewer). */
    fun reveal(i: Int) {
        val p = plan ?: return
        if (i !in p.items.indices || viewH == 0) return
        settlePinch()
        val l = p.level(level)
        val r = l.rowOf(i)
        val top = l.top[r] - l.spec.head
        val end = l.top[r] + l.high[r]
        val a = y + topPad
        val b = y + viewH - bottomPad
        if (l.top[r] >= a && end <= b) return
        y = (if (l.top[r] < a || end - top > b - a) (top - topPad).toDouble() else (end + bottomPad - viewH).toDouble()).coerceIn(min, max(l))
    }

    // ---- [Scroller]: a tap on the active pane icon goes to the top ----
    private val now get() = plan?.takeIf { it.items.isNotEmpty() }?.level(level)
    override val first get() = now?.let { if (y <= min) 0 else it.rows[it.rowAt((y + topPad).toInt())].coerceAtLeast(1) } ?: 0
    override val visible get() = now?.let { it.rows[it.rowAt((y + viewH).toInt()) + 1] - it.rows[it.rowAt(y.toInt())] } ?: 0
    override val total get() = count
    override val moving get() = scroll.isScrollInProgress
    override suspend fun to(index: Int) = scroll.scroll(MutatePriority.UserInput) {
        val l = plan?.level(level) ?: return@scroll
        settlePinch()
        y = if (index <= 0 || l.count == 0) min else (l.top[l.rowOf(index.coerceAtMost(l.count - 1))] - topPad - l.spec.head).toDouble().coerceIn(min, max(l))
    }

    override suspend fun by(px: Float) { scroll.scrollBy(-px) }
    override fun keyAt(o: Offset): Any? = null

    /** For the scrubber: 0 = top, 1 = end. */
    internal var part: Float
        get() {
            val l = plan?.level(level) ?: return 0f
            val m = max(l) - min
            return if (m <= 0) 0f else ((y - min) / m).toFloat().coerceIn(0f, 1f)
        }
        set(v) {
            val l = plan?.level(level) ?: return
            settlePinch()
            val n = min + (max(l) - min) * v
            walked((n - y).toFloat())
            y = n
        }

    companion object {
        /** part of the way beyond the last level that the wall follows */
        private const val GIVE = .22f

        internal val saver = listSaver<WallState, Any>(
            { s ->
                val p = s.plan
                val i = if (p == null || s.y <= s.min + 1) -1 else s.firstSeen(p)
                val l = p?.level(s.level)
                listOf(-1 - s.level, if (i < 0) s.startId else p!!.items[i].id, if (i < 0) s.startShift else (l!!.top[l.rowOf(i)] - s.y - s.topPad).toInt())
            },
            // a level of the four of old is not below zero
            { val l = it[0] as Int; WallState(if (l < 0) (-1 - l).coerceAtMost(Level.LAST) else Level.ofOld(l), it[1] as Long, it[2] as Int) },
        )
    }
}

/** [level]: one of [Level] */
@Composable
fun rememberWallState(level: Int = Level.DAY): WallState = rememberSaveable(saver = WallState.saver) { WallState(level, NONE, 0) }

/** No picture: ids of the library are above zero, ids of files outside of it below. */
internal const val NONE = Long.MIN_VALUE
