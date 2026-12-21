package com.sm.ganjeh.music

import kotlin.math.pow

/** The arithmetic of gestures and drawings, apart from the screen so that it can be tested. */
object Sums {
    /** How much slower a seek goes when the finger is [up] dp above the wave. */
    fun rate(up: Float): Float = when { up < 48f -> 1f; up < 120f -> .5f; up < 200f -> .25f; else -> .1f }

    /** The loudness picture for [n] bars: averages of the values under each bar, quiet parts lower, so that the shape shows. */
    fun bars(v: FloatArray, n: Int): FloatArray {
        if (v.isEmpty() || n <= 0) return FloatArray(n.coerceAtLeast(0))
        var low = 1f
        for (x in v) if (x < low) low = x
        val floor = low * .7f
        return FloatArray(n) { i ->
            val from = i * v.size / n
            val to = ((i + 1) * v.size / n).coerceIn(from + 1, v.size)
            var s = 0f
            for (k in from until to) s += v[k]
            ((s / (to - from) - floor) / (1f - floor).coerceAtLeast(.05f)).coerceIn(0f, 1f).pow(1.35f)
        }
    }

    /** Height at a place 0..1 of the song, between the bars; 0 outside. */
    fun at(b: FloatArray, f: Float): Float {
        if (b.isEmpty() || f < 0f || f > 1f) return 0f
        val x = f * b.size - .5f
        val i = kotlin.math.floor(x).toInt()
        val a = b[i.coerceIn(0, b.size - 1)]
        val c = b[(i + 1).coerceIn(0, b.size - 1)]
        return a + (c - a) * (x - i)
    }

    /**
     * Where a dragged row goes. [mid] = the middle of the row now, [tops] and [heights] = the rows on screen, [me] = its own place among them.
     * Returns the place it should take.
     */
    fun target(mid: Float, tops: IntArray, heights: IntArray, me: Int): Int {
        for (i in 0 until me) if (mid < tops[i] + heights[i] / 2f) return i
        var best = me
        for (i in me + 1 until tops.size) if (mid > tops[i] + heights[i] / 2f) best = i
        return best
    }

    /** Points of a smooth curve through [y] at even steps: no overshoot between two points. Returns the slope at each point. */
    fun slopes(y: FloatArray): FloatArray {
        val n = y.size
        val m = FloatArray(n)
        for (i in 1 until n - 1) {
            val a = y[i] - y[i - 1]
            val b = y[i + 1] - y[i]
            m[i] = if (a * b <= 0f) 0f else 2 * a * b / (a + b)
        }
        if (n > 1) { m[0] = y[1] - y[0]; m[n - 1] = y[n - 1] - y[n - 2] }
        return m
    }

    /** Keys for a list that may hold the same thing twice: "id#0", "id#1". They stay the same when the list is reordered. */
    fun keys(ids: List<Long>): List<String> {
        val seen = HashMap<Long, Int>()
        return ids.map { id -> val n = seen[id] ?: 0; seen[id] = n + 1; "$id#$n" }
    }
}
