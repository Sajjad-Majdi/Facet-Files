package com.sm.ganjeh.core.text

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** How much of a film's sound is speech, in steps of 20 ms. Mono sound goes in, only one number per step is kept. */
class Voice(private val rate: Int) {
    private var n = 0L
    private var next = edge(1)
    private var from = 0L
    private var sum = 0f
    private var x0 = 0f
    private var high = 0f
    private var low = 0f
    private val aHigh: Float
    private val aLow: Float
    private var db = FloatArray(1 shl 16)
    var size = 0
        private set

    init {
        val dt = 1f / rate
        fun rc(f: Float) = 1f / (2 * PI.toFloat() * f)
        aHigh = rc(250f) / (rc(250f) + dt)
        aLow = dt / (rc(3000f) + dt)
    }

    // the edges are counted from the start: 44.1 kHz does not divide into whole steps, and a small error grows to seconds in a film
    private fun edge(i: Int) = Math.round(i * rate * Align.BIN)

    /** One sample, -1..1. */
    fun push(x: Float) {
        val h = aHigh * (high + x - x0)
        x0 = x; high = h
        low += aLow * (h - low)
        sum += low * low
        if (++n < next) return
        put(10 * log10(sum / (n - from) + 1e-9f))
        sum = 0f; from = n; next = edge(size + 1)
    }

    /** Silence until [s] seconds: a sound track may begin late or have holes. */
    fun until(s: Double) {
        val to = (s * rate).toLong()
        if (to - n < rate / 10) return
        while (next <= to) { n = next; put(10 * log10(sum / max(1, n - from) + 1e-9f)); sum = 0f; from = n; next = edge(size + 1) }
        n = max(n, to)
    }

    private fun put(v: Float) { if (size == db.size) db = db.copyOf(size * 2); db[size++] = v }

    /**
     * 0..1 per step: how much the voice band swings in the rhythm of syllables (3 to 8 a second) while it is over the local background.
     * Music and noise can be as loud as speech, but they do not swing like it.
     */
    fun finish(): FloatArray {
        val db = db.copyOf(size)
        val win = (5 / Align.BIN).toInt()
        val smooth = db.copyOf()
        for (i in 1 until size) smooth[i] = smooth[i - 1] * .8f + db[i] * .2f
        val mins = FloatArray((size + win - 1) / win) { k -> var m = Float.MAX_VALUE; for (i in k * win until min(size, (k + 1) * win)) m = min(m, smooth[i]); m }
        val fast = Align.mean(db, 2)
        val slow = Align.mean(db, 7)
        val swing = Align.mean(FloatArray(size) { abs(fast[it] - slow[it]) }, 12)
        return FloatArray(size) { i ->
            val k = i / win
            var floor = mins[k]
            if (k > 0) floor = min(floor, mins[k - 1])
            if (k + 1 < mins.size) floor = min(floor, mins[k + 1])
            if (smooth[i] - max(floor, -65f) > 6.3f) min(swing[i] / 3, 1f) else 0f
        }
    }
}

/**
 * Matches the times of a subtitle to the speech of a film: one offset, another frame rate, and changes of the offset inside the film (scenes
 * that were cut or added). The method of Sajjad's RPlayer (`align.rs`), with the same numbers.
 */
object Align {
    /** seconds of one step of the speech track */
    const val BIN = .02

    /** under this the match is not safe */
    const val SAFE = .35f

    /** [start], [end] = new times in seconds; a line of a scene that this film does not have gets no length. [shift] = the usual offset. */
    class Result(val start: DoubleArray, val end: DoubleArray, val ratio: Double, val shift: Double, val splits: Int, val confidence: Float) {
        /** a few tenths are the habit of whoever timed it, not a mistake */
        val inTime get() = splits == 0 && ratio == 1.0 && abs(shift) < .3
    }

    private val RATIOS = doubleArrayOf(1.0, 25 / 23.976, 23.976 / 25, 25.0 / 24, 24.0 / 25, 24 / 23.976, 23.976 / 24)

    /** the largest offset that is searched, in seconds */
    private const val REACH = 900.0

    /** average lines that must fit better before the offset may change inside the film */
    private const val SPLIT = 30f

    /** steps of 60 ms between the offsets that are tried */
    private const val STEP = 3

    /** False for sounds in brackets and for song lines. */
    fun isSpoken(t: String): Boolean {
        if ('♪' in t || '♫' in t) return false
        var close = '\u0000'
        for (c in t) {
            if (close != '\u0000') { if (c == close) close = '\u0000'; continue }
            when (c) { '[' -> close = ']'; '(' -> close = ')'; else -> if (c.isLetterOrDigit()) return true }
        }
        return false
    }

    /** The mean of every value and its [h] neighbours on both sides. */
    internal fun mean(v: FloatArray, h: Int): FloatArray {
        val cum = DoubleArray(v.size + 1)
        for (i in v.indices) cum[i + 1] = cum[i] + v[i]
        return FloatArray(v.size) { val a = max(0, it - h); val b = min(v.size, it + h + 1); ((cum[b] - cum[a]) / (b - a)).toFloat() }
    }

    /** Times in seconds, [speech] from [Voice]. [progress] gets 0..1 and may throw to end the work. Null = too little to go by. */
    fun run(start: DoubleArray, end: DoubleArray, spoken: BooleanArray, speech: FloatArray, progress: (Float) -> Unit = {}): Result? {
        val count = start.size
        if (count < 5 || speech.size < 500) return null
        // sounds and songs do not say where the speech is, unless there is nearly nothing else
        val talk = spoken.count { it }
        val all = talk < 30 || talk * 4 < count
        val used = BooleanArray(count) { all || spoken[it] }
        val lines = if (all) count else talk
        // without the mean of 30 s, loud and quiet parts of a film count the same
        val refr = mean(speech, (15 / BIN).toInt()).let { m -> FloatArray(speech.size) { speech[it] - m[it] } }
        // a line at 99 hours must not blow up the sums
        val most = max(refr.size * BIN + REACH, 60.0)
        val fits = BooleanArray(count) { used[it] && start[it] in 0.0..most }
        var last = 0.0
        for (i in 0 until count) if (start[i] in 0.0..most) last = max(last, min(end[i], most))
        val need = refr.size + (last * 1.05 / BIN).toInt() + 2
        val size = Integer.highestOneBit(need - 1) shl 1
        val fft = Fft(size)
        val fr = refr.copyOf(size)
        val fi = FloatArray(size)
        fft.run(fr, fi)

        // the frame rate and the best single offset
        val far = min((REACH / BIN).toInt(), size / 2 - 1)
        var ratio = 0.0; var peak = 0f; var bin = 0
        for ((n, r) in RATIOS.withIndex()) {
            progress(.02f + .5f * n / RATIOS.size)
            val x = FloatArray(size)
            val y = FloatArray(size)
            for (i in 0 until count) if (fits[i]) {
                val a = (start[i] * r / BIN).toInt()
                val b = min(min((max(0.0, end[i]) * r / BIN).toInt(), a + 500), size)
                if (a < b) x.fill(1f, a, b)
            }
            fft.run(x, y)
            for (i in 0 until size) {
                // conj(subtitle) * film, conjugated once more so that a forward transform turns it back
                val re = x[i] * fr[i] + y[i] * fi[i]
                val im = x[i] * fi[i] - y[i] * fr[i]
                x[i] = re; y[i] = -im
            }
            fft.run(x, y)
            var top = -Float.MAX_VALUE; var at = 0
            for (o in -far..far) { val v = x[if (o < 0) o + size else o] / size; if (v > top) { top = v; at = o } }
            // the film's own speed wins unless another one is clearly better; a cut must not look like the tiny 0.1 % change
            val margin = if (ratio == 1.0) (if (abs(r - 1) < .005) 1.28f else 1.18f) else 1f
            if (ratio == 0.0 || top > peak * margin) { ratio = r; peak = top; bin = at }
        }

        val cum = FloatArray(refr.size + 1).also { c -> var s = 0.0; for (i in refr.indices) { s += refr[i]; c[i + 1] = s.toFloat() } }
        fun sum(a: Int, b: Int) = cum[b.coerceIn(0, refr.size)] - cum[a.coerceIn(0, refr.size)]

        if (ratio != 1.0 && abs(ratio - 1) < .005) {
            // the tiny change must fit the first and the last third of the film: a cut fails here
            val s = (0 until count).filter { fits[it] }
            if (s.size >= 30) {
                fun part(l: List<Int>) = l.sumOf { i -> sum((start[i] * ratio / BIN).roundToInt() + bin, (min(end[i], start[i] + 8) * ratio / BIN).roundToInt() + bin).toDouble() }
                if (part(s.take(s.size / 3)) <= 0 || part(s.takeLast(s.size / 3)) <= 0) ratio = 1.0
            }
        }
        progress(.55f)

        val sa = DoubleArray(count) { start[it] * ratio }
        val sb = DoubleArray(count) { max(end[it], start[it]) * ratio }
        val order = (0 until count).sortedBy { sa[it] }.toIntArray()
        val from = IntArray(count) { (sa[it].coerceIn(-1e6, 1e6) / BIN).roundToInt() }
        val to = IntArray(count) { (min(sb[it], sa[it] + 8).coerceIn(-1e6, 1e6) / BIN).roundToInt() }

        // how one line fits at an offset: the speech inside it, less the speech in the 0.3 s before it
        fun gain(i: Int, off: Int): Float {
            if (!used[i]) return 0f
            val a = from[i] + off
            return sum(a, to[i] + off) - .5f * sum(a - 15, a)
        }

        val reach = (max(min(REACH, refr.size * BIN * .6), 30.0) / BIN).toInt()
        val k = 2 * reach / STEP + 1
        fun off(j: Int) = j * STEP - reach

        val global = FloatArray(k)
        for (i in order) if (used[i]) for (j in 0 until k) global[j] += gain(i, off(j))
        // what a random offset gives: the middle of all, so that peaks do not count
        val noise = FloatArray(k) { abs(global[it]) }.let { it.sort(); max(it[k / 2] / .6745f, 1e-3f) }
        // a change must pay for itself: some thirty well placed lines, and more than luck can give
        fun cost(fit: Float) = maxOf(SPLIT * fit / lines, 14 * noise / sqrt(lines.toFloat()), 1e-3f)
        var penalty = cost(global.max())
        progress(.62f)

        val words = (k + 63) / 64
        val offs = IntArray(count)
        // one offset fits a film with several changes badly, so the first price can be too low: the path itself then tells what a line is worth
        for (round in 0..1) {
            val score = FloatArray(k)
            val jumped = LongArray(words * count)
            val back = IntArray(count)
            for (n in 0 until count) {
                if (n % 64 == 0) progress(.62f + .17f * (round + n.toFloat() / count))
                val i = order[n]
                var bj = 0
                for (j in 1 until k) if (score[j] > score[bj]) bj = j
                back[n] = bj
                val floor = score[bj] - penalty
                for (j in 0 until k) {
                    if (score[j] < floor) { score[j] = floor; jumped[n * words + (j shr 6)] = jumped[n * words + (j shr 6)] or (1L shl (j and 63)) }
                    score[j] += gain(i, off(j))
                }
            }
            var j = 0
            for (q in 1 until k) if (score[q] > score[j]) j = q
            for (n in count - 1 downTo 0) {
                offs[n] = off(j)
                if (n > 0 && jumped[n * words + (j shr 6)] ushr (j and 63) and 1L == 1L) j = back[n]
            }
            var fit = 0f
            for (n in 0 until count) fit += gain(order[n], offs[n])
            val real = cost(fit)
            if (real < penalty * 1.15f) break
            penalty = real
        }

        // parts with one offset each; tiny ones go to the neighbour that suits them better
        class Part(var a: Int, var b: Int, var off: Int)
        val parts = ArrayList<Part>()
        for (n in 0 until count) { val l = parts.lastOrNull(); if (l != null && abs(l.off - offs[n]) < 20) l.b = n + 1 else parts.add(Part(n, n + 1, offs[n])) }
        fun fit(p: Part, o: Int): Float { var f = 0f; for (n in p.a until p.b) f += gain(order[n], o); return f }
        while (parts.size > 1) {
            val t = parts.indexOfFirst { p -> (p.a until p.b).count { used[order[it]] } < 6 }
            if (t < 0) break
            val p = parts.removeAt(t)
            val into = parts[if (t == 0) 0 else if (t >= parts.size) parts.size - 1 else if (fit(p, parts[t - 1].off) >= fit(p, parts[t].off)) t - 1 else t]
            into.a = min(into.a, p.a); into.b = max(into.b, p.b)
        }
        for (p in parts) {
            val o = p.off
            var top = fit(p, o)
            for (d in -15..15) { val v = fit(p, o + d); if (v > top) { top = v; p.off = o + d } }
        }

        val outA = DoubleArray(count)
        val outB = DoubleArray(count)
        for (p in parts) for (n in p.a until p.b) { val i = order[n]; outA[i] = sa[i] + p.off * BIN; outB[i] = sb[i] + p.off * BIN }
        // where the offset drops by d the film misses d seconds: find the cut that keeps the best lines on both sides, hide those inside
        for (w in 0 until parts.size - 1) {
            val a = parts[w]; val b = parts[w + 1]
            val oa = a.off * BIN; val ob = b.off * BIN
            val d = oa - ob
            if (d < .3) continue
            val mid = sa[order[b.a]]
            val lo = (a.a until b.a).firstOrNull { abs(sa[order[it]] - mid) < d + 60 } ?: b.a
            val hi = ((b.a until b.b).lastOrNull { abs(sa[order[it]] - mid) < d + 60 } ?: b.a) + 1
            fun side(cut: Double, i: Int) = if (sb[i] <= cut + .15) a else if (sa[i] >= cut + d - .15) b else null
            var top = -Float.MAX_VALUE; var best = 0.0
            for (n in lo until hi) for (cut in doubleArrayOf(sb[order[n]], sa[order[n]] - d)) {
                var v = 0f
                for (m in lo until hi) side(cut, order[m])?.let { v += gain(order[m], it.off) }
                if (v > top) { top = v; best = cut }
            }
            for (n in lo until hi) {
                val i = order[n]
                val s = side(best, i)
                if (s != null) { outA[i] = sa[i] + s.off * BIN; outB[i] = sb[i] + s.off * BIN } else { outA[i] = best + oa; outB[i] = best + oa }
            }
        }
        val len = refr.size * BIN
        for (i in 0 until count) {
            if (outB[i] <= 0 || outA[i] >= len + 60) outB[i] = outA[i]
            outA[i] = max(0.0, outA[i])
            outB[i] = max(outA[i], outB[i])
        }

        // how sure: the fit of the path against the spread of wrong offsets. Many parts can also be luck, so the bar rises with them
        val total = parts.sumOf { fit(it, it.off).toDouble() }.toFloat()
        val sure = if (total <= 0 || parts.size > (lines / 25).coerceIn(2, 12)) 0f else ((total / noise - 2.2f * (parts.size - 1) - 4.5f) / 8).coerceIn(0f, 1f)
        val mid = parts.flatMap { p -> List(p.b - p.a) { p.off } }.sorted()[count / 2] * BIN
        progress(1f)
        return Result(outA, outB, ratio, mid, parts.size - 1, sure)
    }

    /** Radix 2, in place. */
    private class Fft(private val n: Int) {
        private val c = FloatArray(n / 2) { cos(-2 * PI * it / n).toFloat() }
        private val s = FloatArray(n / 2) { sin(-2 * PI * it / n).toFloat() }

        fun run(x: FloatArray, y: FloatArray) {
            val shift = 32 - Integer.numberOfTrailingZeros(n)
            for (i in 0 until n) {
                val j = Integer.reverse(i) ushr shift
                if (j > i) { val a = x[i]; x[i] = x[j]; x[j] = a; val b = y[i]; y[i] = y[j]; y[j] = b }
            }
            var len = 2
            while (len <= n) {
                val half = len / 2
                val step = n / len
                var b = 0
                while (b < n) {
                    var t = 0
                    for (i in b until b + half) {
                        val u = i + half
                        val re = x[u] * c[t] - y[u] * s[t]
                        val im = x[u] * s[t] + y[u] * c[t]
                        x[u] = x[i] - re; y[u] = y[i] - im
                        x[i] += re; y[i] += im
                        t += step
                    }
                    b += len
                }
                len *= 2
            }
        }
    }
}
