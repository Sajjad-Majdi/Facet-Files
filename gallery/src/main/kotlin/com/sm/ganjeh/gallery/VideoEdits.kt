package com.sm.ganjeh.gallery

import androidx.compose.animation.core.animate
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import com.sm.ganjeh.design.M
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Everything that was done to a video. The times are milliseconds of the original; the speed changes only the output clock.
 * Turning, cutting out and colours are those of a photo ([Cut], [Edits]).
 */
internal data class Take(
    val from: Long, val to: Long, val turns: Int = 0, val flip: Boolean = false, val cut: Cut? = null, /** 0 = free */ val ratio: Float = 0f,
    val mute: Boolean = false, val speed: Float = 1f, val volume: Float = 1f, val tone: Edits = Edits(),
) {
    val duration get() = ((to - from) / speed.toDouble()).roundToLong().coerceAtLeast(0)
    val gain get() = if (mute) 0f else volume.coerceIn(0f, 2f)
    val framed get() = turns != 0 || flip || cut != null

    fun trimmed(length: Long) = from != 0L || to != length
    fun changed(length: Long) = trimmed(length) || framed || speed != 1f || gain != 1f || !tone.plain

    fun pw(s: IntSize) = (if (turns % 2 == 0) s.width else s.height).toFloat()
    fun ph(s: IntSize) = (if (turns % 2 == 0) s.height else s.width).toFloat()
    fun whole(s: IntSize) = Cut(0f, 0f, pw(s), ph(s))
    fun real(s: IntSize) = cut ?: whole(s)

    /** A quarter turn to the right of what is seen; a mirrored picture turns the other way inside. */
    fun turn() = copy(turns = (turns + if (flip) 3 else 1) % 4, cut = cut?.turned(), ratio = if (ratio > 0f) 1f / ratio else 0f)
    fun mirror() = copy(flip = !flip, cut = cut?.mirrored())
    fun unframed() = copy(turns = 0, flip = false, cut = null, ratio = 0f)
    fun cutTo(c: Cut, s: IntSize) = copy(cut = c.orNull(pw(s), ph(s)))
    fun shaped(q: Float, s: IntSize) = if (q <= 0f) copy(ratio = 0f) else cutTo(Crop.shaped(real(s), q, 0f, pw(s), ph(s)), s).copy(ratio = q)

    fun cropped(s: IntSize) = real(s).let { IntSize(max(1, it.w.roundToInt()), max(1, it.h.roundToInt())) }

    /** left, right, bottom, top of the cut from -1 to 1, as the writer wants them */
    fun edges(s: IntSize): FloatArray? = cut?.let { c ->
        val x = pw(s) / 2
        val y = ph(s) / 2
        floatArrayOf(
            ((c.cx - c.w / 2) / x).coerceIn(-1f, 1f), ((c.cx + c.w / 2) / x).coerceIn(-1f, 1f),
            (-(c.cy + c.h / 2) / y).coerceIn(-1f, 1f), (-(c.cy - c.h / 2) / y).coerceIn(-1f, 1f),
        )
    }

    /** The smaller sizes that make sense for a lighter copy, by the short side as everybody names them. */
    fun caps(s: IntSize): List<Int> = cropped(s).let { z -> CAPS.filter { it < min(z.width, z.height) } }

    /** The size with the short side at [cap] (0 = as it is). Never larger than it is. */
    fun output(s: IntSize, cap: Int): IntSize {
        val z = cropped(s)
        val short = min(z.width, z.height)
        if (cap <= 0 || cap >= short) return z
        fun even(v: Int) = max(2, (v.toDouble() * cap / short / 2).roundToInt() * 2)
        return IntSize(even(z.width), even(z.height))
    }

    private companion object { val CAPS = listOf(1080, 720, 480) }
}

/** Android has 4x5 rows with offsets in bytes. GL multiplies a matrix of columns by (r, g, b, 1). */
internal fun glMatrix(m: FloatArray) = floatArrayOf(
    m[0], m[5], m[10], 0f,
    m[1], m[6], m[11], 0f,
    m[2], m[7], m[12], 0f,
    m[4] / 255, m[9] / 255, m[14] / 255, 1f,
)

/** The video being worked on: what is wanted, all steps back and forward, and what is on screen, always moving towards it. */
@Stable
internal class FilmWork(private val scope: CoroutineScope, whole: Long, size: IntSize) : Toned {
    var source by mutableStateOf(size)
        private set
    var length by mutableLongStateOf(whole)
        private set
    var now by mutableStateOf(Take(0, whole))
        private set
    val past = mutableStateListOf<Take>()
    val future = mutableStateListOf<Take>()
    private var before: Take? = null

    var view by mutableStateOf(now.whole(size))
        private set
    var frame by mutableStateOf(view)
        private set
    var spin by mutableFloatStateOf(0f)
        private set
    var squeeze by mutableFloatStateOf(1f)
        private set
    var mirror by mutableFloatStateOf(1f)
        private set
    var colours by mutableStateOf(Colours.ONE)
        private set
    /** 1 = the crop frame is on the picture */
    var cut by mutableFloatStateOf(0f)
        private set
    private var cutting = false
    private var job: Job? = null

    /** The room for the picture in pixels, and the free edge around it while cropping. */
    var areaW by mutableFloatStateOf(1f)
    var areaH by mutableFloatStateOf(1f)
    var edge = 0f
    var gap = 0f

    fun scale(v: Cut): Float {
        val e = edge * cut * 2
        return min(max(1f, areaW - e) / v.w, max(1f, areaH - e) / v.h)
    }

    /** The middle of the picture from the top. It stands right above the time line, the free room is above it; [gap] < 0 = in the middle. */
    fun middle(v: Cut): Float {
        val h = v.h * scale(v)
        val free = areaH - h
        return areaH - h / 2 - if (gap < 0f) free / 2 else min(free / 2, gap + (edge - gap) * cut)
    }

    /** The player knows the real size of the picture. */
    fun measured(size: IntSize) {
        if (size == source) return
        source = size
        now = now.copy(cut = null).let { if (it.ratio > 0f) it.shaped(it.ratio, size) else it }
        job?.cancel()
        rest()
    }

    /** The player knows the real length. */
    fun lasts(ms: Long) {
        if (ms <= 0 || ms == length) return
        if (now.to == length || now.to > ms) now = now.copy(from = now.from.coerceAtMost(max(0, ms - LEAST)), to = ms)
        length = ms
    }

    fun crop(on: Boolean) { if (cutting != on) { cutting = on; flow() } }

    override fun begin() { if (before == null) before = now }
    override fun end() {
        val b = before ?: return
        before = null
        if (b != now) { past.add(b); if (past.size > 60) past.removeAt(0); future.clear() }
    }

    /** Changes while a finger moves: shown at once. */
    fun live(e: Take) {
        val same = e.cut == now.cut && e.tone == now.tone
        now = e
        if (!same) { job?.cancel(); rest() }
    }

    /** A change by a tap: everything flows to it. */
    fun set(e: Take, step: Boolean = true) {
        if (e == now) return
        if (step) { past.add(now); future.clear() }
        val turned = ((e.turns - now.turns) * (if (e.flip) -1 else 1) + 8) % 4
        val over = e.flip != now.flip
        now = e
        if (over || turned != 0) {
            // the picture stands in its new place at once and comes there from the old one
            val old = scale(view)
            view = goal()
            frame = e.real(source)
            squeeze *= old / scale(view)
            if (turned != 0) spin -= if (turned == 3) -90f else 90f * turned
            if (over) mirror = -1f
        }
        flow()
    }

    fun back() { if (past.isNotEmpty()) { future.add(now); set(past.removeAt(past.lastIndex), false) } }
    fun forth() { if (future.isNotEmpty()) { past.add(now); set(future.removeAt(future.lastIndex), false) } }

    override val tone get() = now.tone
    override fun tint(e: Edits) = live(now.copy(tone = e))
    override fun toned(e: Edits) = set(now.copy(tone = e))

    private fun goal() = if (cutting) now.whole(source) else now.real(source)

    private fun rest() {
        view = goal(); frame = now.real(source); spin = 0f; squeeze = 1f; mirror = 1f; cut = if (cutting) 1f else 0f
        now.tone.colours().let { if (!it.contentEquals(colours)) colours = it }
    }

    private fun flow() {
        job?.cancel()
        val v0 = view; val f0 = frame; val s0 = spin; val q0 = squeeze; val m0 = mirror; val c0 = colours; val k0 = cut
        val v = goal(); val f = now.real(source); val col = now.tone.colours(); val k = if (cutting) 1f else 0f
        val tinted = !c0.contentEquals(col)
        job = scope.launch {
            animate(0f, 1f, animationSpec = M.settle(.0008f)) { t, _ ->
                view = v0.mix(v, t); frame = f0.mix(f, t); spin = s0 * (1 - t); squeeze = q0 + (1 - q0) * t; mirror = m0 + (1 - m0) * t
                cut = k0 + (k - k0) * t
                if (tinted) colours = Colours.mix(c0, col, t.coerceIn(0f, 1f))
            }
            rest()
        }
    }

    companion object {
        /** the shortest piece, ms */
        const val LEAST = 500L
    }
}
