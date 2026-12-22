package com.sm.ganjeh.video

import kotlin.math.abs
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
    const val MAX = 6f

    /** Size of a picture with [aspect] (width / height) that fits a window. A film that did not tell its shape yet counts as a wide one. */
    fun fit(w: Float, h: Float, aspect: Float): Pair<Float, Float> {
        val r = if (aspect > 0f) aspect else 16 / 9f
        return if (w <= 0f || h <= 0f) w to h else if (w / h > r) h * r to h else w to w / r
    }

    /** How much the fitted picture must grow to leave no black. */
    fun fill(w: Float, h: Float, aspect: Float): Float { val (a, b) = fit(w, h, aspect); return if (a <= 0f || b <= 0f) 1f else max(w / a, h / b) }

    /** Scale of the fitted picture in both directions for a mode. */
    fun scale(mode: Int, zoom: Float, w: Float, h: Float, aspect: Float): Pair<Float, Float> = when (mode) {
        FILL -> fill(w, h, aspect).let { it to it }
        STRETCH -> { val (a, b) = fit(w, h, aspect); if (a <= 0f || b <= 0f) 1f to 1f else w / a to h / b }
        FREE -> zoom to zoom
        else -> 1f to 1f
    }

    /** The furthest the picture may move to one side, in parts of the window; it never leaves an edge open. */
    fun room(picture: Float, scale: Float, window: Float): Float = if (window <= 0f) 0f else max(0f, (picture * scale - window) / 2 / window)

    /** A moved picture in px: [part] of the window as it was kept, held where no edge opens in the window of now. */
    fun held(part: Float, picture: Float, scale: Float, window: Float): Float = room(picture, scale, window).let { part.coerceIn(-it, it) * window }

    /** The widest a subtitle may be, in px. [aside] 0..1 = how far a page stands beside the film; both sides stay alike, so the middle holds. */
    fun textWidth(window: Int, side: Int, inset: Int, page: Float, aside: Float): Int =
        (window - 2 * max(side, (inset * aside).roundToInt()) - (page * aside).roundToInt()).coerceAtLeast(0)

    /** Lying, the gap of the play group in one row between the keys at both ends, in dp of [width]; 0 = it needs a row of its own. */
    fun driveGap(width: Float): Int = if (width >= 578f) 16 else if (width >= 538f) 6 else 0

    /** Where a pinch comes to rest: the whole picture and the full window catch it lightly. */
    fun rest(zoom: Float, fill: Float): Int = if (zoom < 1.05f) FIT else if (abs(zoom / fill - 1f) < .06f) FILL else FREE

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

    /** Volume 0..2 as a step of the phone and the lift in mB on top of it. */
    fun volume(level: Float, steps: Int): Pair<Int, Int> =
        if (level <= 0f) 0 to 0 else (min(level, 1f) * steps).roundToInt().coerceAtLeast(1) to (max(0f, level - 1f) * 1200).roundToInt()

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
