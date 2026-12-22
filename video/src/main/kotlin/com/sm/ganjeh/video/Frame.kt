package com.sm.ganjeh.video

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign

/** The sums of the player: how the picture stands in the window and what a finger means. No Android here. */
object Frame {
    const val FIT = 0
    const val FILL = 1
    const val STRETCH = 2

    /** pinched by hand */
    const val FREE = 3
    const val MIN = .25f
    const val MAX = 6f

    /** one point of the film on one point of the screen */
    const val REAL = 4

    /** Size of a picture with [aspect] (width / height) that fits a window. A film that did not tell its shape yet counts as a wide one. */
    fun fit(w: Float, h: Float, aspect: Float): Pair<Float, Float> {
        val r = if (aspect > 0f) aspect else 16 / 9f
        return if (w <= 0f || h <= 0f) w to h else if (w / h > r) h * r to h else w to w / r
    }

    /** How much the fitted picture must grow to leave no black. */
    fun fill(w: Float, h: Float, aspect: Float): Float { val (a, b) = fit(w, h, aspect); return if (a <= 0f || b <= 0f) 1f else max(w / a, h / b) }

    /** Scale of the fitted picture in both directions for a mode. */
    fun scale(mode: Int, zoom: Float, w: Float, h: Float, aspect: Float, real: Float = 1f): Pair<Float, Float> = when (mode) {
        REAL -> real to real
        FILL -> fill(w, h, aspect).let { it to it }
        STRETCH -> { val (a, b) = fit(w, h, aspect); if (a <= 0f || b <= 0f) 1f to 1f else w / a to h / b }
        FREE -> zoom to zoom
        else -> 1f to 1f
    }

    /** The furthest the picture may move to one side, in parts of the window; it never leaves an edge open. */
    fun room(picture: Float, scale: Float, window: Float): Float = if (window <= 0f) 0f else max(0f, (picture * scale - window) / 2 / window)

    /** A moved picture in px: [part] of the window as it was kept, held where no edge opens in the window of now. */
    fun held(part: Float, picture: Float, scale: Float, window: Float): Float = room(picture, scale, window).let { part.coerceIn(-it, it) * window }

    /** What a zoom is called: the picture stays where the fingers left it. */
    fun rest(zoom: Float, fill: Float): Int = if (abs(zoom - 1f) < .004f) FIT else if (abs(zoom / fill - 1f) < .004f) FILL else FREE

    /** The way of the button: whole, filling, stretched, real size, and whole again. What would look like now is passed over. */
    fun nextSize(mode: Int, looks: (Int) -> Pair<Float, Float>?): Int {
        val at = ROUND.indexOf(mode)
        if (at < 0) return FIT
        val now = looks(mode) ?: (1f to 1f)
        for (i in 1..ROUND.size) { val m = ROUND[(at + i) % ROUND.size]; val l = looks(m) ?: continue; if (abs(l.first / now.first - 1f) > .01f || abs(l.second / now.second - 1f) > .01f) return m }
        return FIT
    }

    private val ROUND = listOf(FIT, FILL, STRETCH, REAL)

    // ---- a dark screen ----

    /** A clip or a music video goes on with its sound when the screen is turned off; a film waits. Twenty minutes (Sajjad, 2026-12-22). */
    fun soundGoesOn(dur: Long, wanted: Boolean, over: Boolean): Boolean = wanted && !over && dur in 1 until 20 * 60_000L

    // ---- a pinch ----

    /** how long the fingers go on while the picture rests at a stop (in ln of the zoom) */
    private const val REST = .06f

    /** The places where a pinch rests for a moment: the whole picture and the full window. In ln of the zoom, in order. */
    fun stops(fill: Float): List<Float> = ln(fill).let { if (it > .01f) listOf(0f, it) else listOf(0f) }

    /** The way of the fingers that belongs to a zoom [v] (ln); the way is longer than the zoom by a rest at every stop. */
    fun way(v: Float, stops: List<Float>): Float {
        var more = 0f
        for (s in stops) { if (v < s - 1e-3f) break; if (v <= s + 1e-3f) return s + more + REST / 2; more += REST }
        return v + more
    }

    /** The zoom (ln) for a way of the fingers. No jumps: it moves on from a stop where it came in. */
    fun zoomAt(way: Float, stops: List<Float>): Float {
        var more = 0f
        for (s in stops) { if (way - more < s) break; if (way - more <= s + REST) return s; more += REST }
        return way - more
    }

    // ---- fingers ----

    /** -1 left, 0 middle, 1 right */
    fun side(x: Float): Int = if (x < .36f) -1 else if (x > .64f) 1 else 0

    /**
     * How far a sideways drag seeks. [part] = dragged part of the window, -1..1. Short moves are fine (a third of the window = 25 s),
     * long ones run through the film.
     */
    fun seekBy(part: Float, dur: Long): Long {
        val p = min(abs(part), 1f)
        val near = min(75_000f, dur * .8f)
        val far = min(dur * .9f, 20 * 60_000f)
        return (sign(part) * (near * p + max(0f, far - near) * p * p * p)).toLong()
    }

    /** Dragging the bar with the finger lifted away from it moves slower. [away] in dp. */
    fun fineness(away: Float): Float = if (away < 40f) 1f else max(.08f, 1f / (1f + (away - 40f) / 45f))

    /** A level after a vertical drag. [part] = moved part of the window height, up is positive. */
    fun level(from: Float, part: Float, max: Float): Float = (from + part * 1.35f).coerceIn(0f, max)

    /** Volume 0..2 as a step of the phone and the lift in mB on top of it: 200 % is eight times the sound, as in RPlayer. */
    fun volume(level: Float, steps: Int): Pair<Int, Int> =
        if (level <= 0f) 0 to 0 else (min(level, 1f) * steps).roundToInt().coerceAtLeast(1) to (6000 * log10(max(1f, level))).roundToInt()

    /** Speed while the finger rests on the film; moving it sideways ([dp]) turns the speed up or down. */
    fun holdSpeed(dp: Float): Float = ((2f + dp / 48f * .25f) * 4).roundToInt().coerceIn(2, 16) / 4f

    /** Slider steps of .05 that catch at whole quarters. */
    fun speedStep(v: Float): Float {
        val q = (v * 4).roundToInt() / 4f
        return if (abs(v - q) < .035f) q else (v * 20).roundToInt() / 20f
    }

    /** Where to start: the last place, a little before it; from the top when it was nearly over or just begun. */
    fun startAt(pos: Long, dur: Long): Long = if (pos < 10_000 || dur > 0 && pos >= dur * 95 / 100) 0 else pos - 2000
}
