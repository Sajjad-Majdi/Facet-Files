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

/** One short decoded speech window from the film, starting at [startSec] seconds (step = [Align.BIN]). */
class SpeechWindow(val startSec: Double, val speech: FloatArray)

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

    enum class ProbeStatus { MATCH, WEAK, SPLIT }

    class ProbeOutcome(val status: ProbeStatus, val result: Result?)

    private val RATIOS = doubleArrayOf(1.0, 25 / 23.976, 23.976 / 25, 25.0 / 24, 24.0 / 25, 24 / 23.976, 23.976 / 24)

    /** the largest offset that is searched, in seconds */
    private const val REACH = 900.0

    /** average lines that must fit better before the offset may change inside the film */
    private const val SPLIT = 30f

    /** coarse downsampling factor for FFT search (4 × 0.02 s = 0.08 s) */
    private const val COARSE = 4
    private const val CBIN = BIN * COARSE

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

    private fun downsample(v: FloatArray, factor: Int): FloatArray {
        val n = (v.size + factor - 1) / factor
        return FloatArray(n) { k ->
            val a = k * factor
            val b = min(v.size, a + factor)
            var s = 0f
            for (i in a until b) s += v[i]
            s / (b - a)
        }
    }

    /** Robust noise floor from median(|v|) / 0.6745 over [lo, hi), ignoring zero-padded out-of-range lags. */
    private fun robustNoise(v: FloatArray, lo: Int = 0, hi: Int = v.size, maxSamples: Int = 2048): Float {
        val a = lo.coerceIn(0, v.size)
        val b = hi.coerceIn(a, v.size)
        val length = b - a
        if (length <= 0) return 1e-3f
        val stride = max(1, length / maxSamples)
        val count = (length + stride - 1) / stride
        val s = FloatArray(count)
        var j = 0
        var i = a
        while (i < b) {
            val av = abs(v[i])
            if (av > 1e-6f) s[j++] = av
            i += stride
        }
        if (j < 16) {
            j = 0; i = a
            while (i < b) { s[j++] = abs(v[i]); i += stride }
        }
        s.sort(0, j)
        return max(s[j / 2] / .6745f, 1e-3f)
    }

    private fun lowerBound(a: DoubleArray, target: Double): Int {
        var lo = 0; var hi = a.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (a[mid] < target) lo = mid + 1 else hi = mid }
        return lo
    }

    private fun spokenMask(spoken: BooleanArray): Pair<BooleanArray, Int> {
        val count = spoken.size
        val talk = spoken.count { it }
        val all = talk < 30 || talk * 4 < count
        val used = BooleanArray(count) { all || spoken[it] }
        return used to (if (all) count else talk)
    }

    /**
     * Picks up to [maxWindows] dialogue-rich window centers (in seconds) spread across the film,
     * skipping intros and credits, while staying at least 60 s away from any timestamp in [avoid].
     */
    fun pickProbeWindows(
        start: DoubleArray,
        end: DoubleArray,
        spoken: BooleanArray,
        durationSec: Double,
        windowSec: Double = 30.0,
        maxWindows: Int = 3,
        avoid: DoubleArray = DoubleArray(0),
    ): DoubleArray {
        if (maxWindows <= 0 || durationSec <= windowSec) return DoubleArray(0)
        val (used, _) = spokenMask(spoken)
        val minC = max(windowSec * 0.5, durationSec * 0.10)
        val maxC = min(durationSec - windowSec * 0.5, durationSec * 0.90)
        val lo = if (maxC - minC >= windowSec * maxWindows) minC else windowSec * 0.5
        val hi = if (maxC - minC >= windowSec * maxWindows) maxC else durationSec - windowSec * 0.5
        if (hi <= lo) return doubleArrayOf(durationSec * 0.5)

        val order = (start.indices).filter { used[it] && start[it] in 0.0..durationSec }.sortedBy { start[it] }
        val sa = DoubleArray(order.size) { start[order[it]] }
        val sb = DoubleArray(order.size) { min(max(end[order[it]], sa[it]), sa[it] + 8.0) }
        val half = windowSec * 0.5
        val band = (hi - lo) / maxWindows
        val out = ArrayList<Double>(maxWindows)

        for (b in 0 until maxWindows) {
            val bLo = lo + b * band
            val bHi = lo + (b + 1) * band
            val fallback = bLo + band * 0.5
            var bestC = fallback
            var bestScore = -1.0
            val first = lowerBound(sa, bLo)
            val step = max(1, (order.size / 150))
            var idx = first
            while (idx < sa.size && sa[idx] <= bHi) {
                val c = (sa[idx] + half * 0.5).coerceIn(bLo, bHi)
                if (avoid.any { abs(it - c) < 60.0 } || out.any { abs(it - c) < windowSec }) { idx += step; continue }
                val wLo = c - half
                val wHi = c + half
                var k = lowerBound(sa, wLo - 8.0)
                var lines = 0
                var speech = 0.0
                while (k < sa.size && sa[k] <= wHi) {
                    val ov = min(sb[k], wHi) - max(sa[k], wLo)
                    if (ov > 0.0) { lines++; speech += ov }
                    k++
                }
                val fill = speech / windowSec
                // Prefer moderate dialogue with pauses (best for sharp correlation peaks).
                val balance = 1.0 - abs(fill - 0.5) * 1.4
                val sc = lines * max(0.15, balance)
                if (sc > bestScore) { bestScore = sc; bestC = c }
                idx += step
            }
            if (bestScore < 0.0) {
                if (avoid.none { abs(it - fallback) < 45.0 } && out.none { abs(it - fallback) < windowSec }) bestC = fallback
                else continue
            }
            out.add(bestC)
        }
        return out.sorted().toDoubleArray()
    }

    /**
     * Fast alignment from a few short decoded speech windows spread across the film.
     * Correlates each short audio probe against the entire subtitle track over ±[REACH] seconds.
     * Returns [ProbeStatus.SPLIT] when probes strongly disagree (indicating a cut/added scene so
     * the caller should fall back to full-film [run]), or [ProbeStatus.WEAK] when more probes are needed.
     */
    fun runProbes(
        start: DoubleArray,
        end: DoubleArray,
        spoken: BooleanArray,
        probes: List<SpeechWindow>,
        durationSec: Double = 0.0,
        progress: (Float) -> Unit = {},
    ): ProbeOutcome {
        val count = start.size
        if (count < 5 || probes.isEmpty()) return ProbeOutcome(ProbeStatus.WEAK, null)
        val (used, _) = spokenMask(spoken)
        val rawOrder = (0 until count).filter { used[it] && start[it] >= 0.0 }.sortedBy { start[it] }
        if (rawOrder.size < 5) return ProbeOutcome(ProbeStatus.WEAK, null)
        val baseSa = DoubleArray(rawOrder.size) { start[rawOrder[it]] }
        val baseSb = DoubleArray(rawOrder.size) { min(max(end[rawOrder[it]], baseSa[it]), baseSa[it] + 8.0) }
        val dur = if (durationSec > 0.0) durationSec else max(baseSb.last(), probes.maxOf { it.startSec + it.speech.size * BIN })

        class Prep(val startSec: Double, val cum: FloatArray, val len: Int, val cRefr: FloatArray, val fr: FloatArray, val fi: FloatArray)
        val prepsRaw = probes.mapNotNull { p ->
            val sp = p.speech
            if (sp.size < 50) return@mapNotNull null
            var activeBins = 0
            for (v in sp) if (v > 0.05f) activeBins++
            if (activeBins < 10) return@mapNotNull null
            val h = min(sp.size / 2, (15 / BIN).toInt())
            val m = mean(sp, h)
            val refr = FloatArray(sp.size) { sp[it] - m[it] }
            var energy = 0f
            for (v in refr) energy += abs(v)
            if (energy < 1f) return@mapNotNull null
            val cum = FloatArray(refr.size + 1)
            var s = 0.0
            for (i in refr.indices) { s += refr[i]; cum[i + 1] = s.toFloat() }
            val cRefr = downsample(refr, COARSE)
            var cMean = 0.0
            for (v in cRefr) cMean += v
            val cm = (cMean / cRefr.size).toFloat()
            for (i in cRefr.indices) cRefr[i] -= cm
            Triple(p.startSec, cum, Pair(refr.size, cRefr))
        }
        if (prepsRaw.isEmpty()) return ProbeOutcome(ProbeStatus.WEAK, null)

        val far = (max(min(REACH, max(dur * 0.6, 30.0)), 30.0) / CBIN).roundToInt()
        val totalLen = 2 * far + 1
        val maxCLen = prepsRaw.maxOf { it.third.second.size }
        val fftSize = Integer.highestOneBit(2 * far + maxCLen - 1) shl 1
        val fft = Fft(fftSize)
        val active = prepsRaw.map { (startSec, cum, pair) ->
            val cRefr = pair.second
            val fr = cRefr.copyOf(fftSize)
            val fi = FloatArray(fftSize)
            fft.run(fr, fi)
            Prep(startSec, cum, pair.first, cRefr, fr, fi)
        }.sortedBy { it.startSec }

        val onsetC = max(1, (0.3 / CBIN).roundToInt())
        val x = FloatArray(fftSize)
        val y = FloatArray(fftSize)
        val total = FloatArray(totalLen)
        val candM = IntArray(12)
        val candV = FloatArray(12)
        val tmpScores = FloatArray(active.size)

        fun probeGain(p: Prep, r: Double, offSec: Double): Float {
            val t0 = p.startSec
            val t1 = t0 + p.len * BIN
            val sLo = (t0 - offSec - 8.5) / r
            val sHi = (t1 - offSec + 0.5) / r
            val cum = p.cum
            val len = p.len
            var k = lowerBound(baseSa, sLo)
            var sum = 0f
            while (k < baseSa.size && baseSa[k] <= sHi) {
                val a = ((baseSa[k] * r + offSec - t0) / BIN).roundToInt()
                val b = ((baseSb[k] * r + offSec - t0) / BIN).roundToInt()
                if (b > 0 && a < len) {
                    if (a >= 15 && b <= len) {
                        sum += cum[b] - 1.5f * cum[a] + 0.5f * cum[a - 15]
                    } else {
                        val cA = a.coerceIn(0, len)
                        val cB = b.coerceIn(0, len)
                        val cPre = (a - 15).coerceIn(0, len)
                        sum += (cum[cB] - cum[cA]) - 0.5f * (cum[cA] - cum[cPre])
                    }
                }
                k++
            }
            return sum
        }

        class Cand(
            val ratio: Double, val offSec: Double, val fineScore: Float, val coarsePeak: Float,
            val coarseNoise: Float, val probeScores: FloatArray, val indOffsets: DoubleArray, val indSnr: FloatArray,
        )

        var best: Cand? = null
        var bestUnit: Cand? = null
        val subFirst = baseSa.first()
        val subLast = baseSb.last()
        val probeSpan = if (active.size >= 2) active.last().startSec - active.first().startSec else 0.0

        for ((rn, r) in RATIOS.withIndex()) {
            progress(rn.toFloat() / RATIOS.size)
            total.fill(0f)
            val indOff = DoubleArray(active.size)
            val indSnr = FloatArray(active.size)
            var unionLo = totalLen
            var unionHi = 0
            for ((pi, p) in active.withIndex()) {
                val xLen = 2 * far + p.cRefr.size
                val base = p.startSec - far * CBIN
                x.fill(0f); y.fill(0f)
                val sLo = (base - 9.0) / r
                val sHi = (base + xLen * CBIN + 1.0) / r
                val kStart = lowerBound(baseSa, sLo)
                var k = kStart
                // Clamp overlapping subtitle interiors to 1f so dual/overlapping lines never dominate the correlation.
                while (k < baseSa.size && baseSa[k] <= sHi) {
                    val a = ((baseSa[k] * r - base) / CBIN).roundToInt()
                    val b = ((baseSb[k] * r - base) / CBIN).roundToInt()
                    if (b > 0 && a < xLen) {
                        val a0 = max(0, a); val b0 = min(xLen, b)
                        for (j in a0 until b0) x[j] = 1f
                    }
                    k++
                }
                // Apply pre-line silence weight only where no other subtitle line is active.
                k = kStart
                while (k < baseSa.size && baseSa[k] <= sHi) {
                    val a = ((baseSa[k] * r - base) / CBIN).roundToInt()
                    if (a > 0 && a < xLen + onsetC) {
                        val p0 = max(0, a - onsetC); val p1 = min(xLen, a)
                        for (j in p0 until p1) if (x[j] == 0f) x[j] = -0.5f
                    }
                    k++
                }
                fft.run(x, y)
                val fr = p.fr; val fi = p.fi
                for (i in 0 until fftSize) {
                    // IFFT(X * conj(F)) = conj(FFT(conj(X) * F)) / N
                    val re = x[i] * fr[i] + y[i] * fi[i]
                    val im = x[i] * fi[i] - y[i] * fr[i]
                    x[i] = re; y[i] = im
                }
                fft.run(x, y)
                val pDur = p.len * BIN
                val vLo = ((subFirst * r - pDur - base) / CBIN).toInt().coerceIn(0, totalLen)
                val vHi = (((subLast * r - base) / CBIN).toInt() + 1).coerceIn(vLo, totalLen)
                if (vLo < unionLo) unionLo = vLo
                if (vHi > unionHi) unionHi = vHi
                var pTop = -Float.MAX_VALUE
                var pAt = 0
                val inv = 1f / fftSize
                for (m in 0 until totalLen) {
                    val v = x[m] * inv
                    total[m] += v
                    if (v > pTop) { pTop = v; pAt = m }
                }
                val pNoise = robustNoise(x, vLo, vHi, 1024) * inv
                indOff[pi] = (far - pAt) * CBIN
                indSnr[pi] = if (pNoise > 0f) pTop / pNoise else 0f
            }

            val cNoise = robustNoise(total, unionLo, unionHi)
            // Extract top 12 well-separated coarse peaks.
            var nCand = 0
            candV.fill(-Float.MAX_VALUE)
            val nms = max(4, (0.6 / CBIN).roundToInt())
            for (m in 0 until totalLen) {
                val v = total[m]
                if (nCand == candM.size && v <= candV[nCand - 1]) continue
                var replaced = -1
                var blocked = false
                for (ci in 0 until nCand) {
                    if (abs(candM[ci] - m) <= nms) {
                        if (v > candV[ci]) replaced = ci else blocked = true
                        break
                    }
                }
                if (blocked) continue
                if (replaced >= 0) {
                    candM[replaced] = m; candV[replaced] = v
                } else if (nCand < candM.size) {
                    candM[nCand] = m; candV[nCand] = v; nCand++
                } else {
                    candM[nCand - 1] = m; candV[nCand - 1] = v
                }
                // Keep sorted descending by value.
                var q = if (replaced >= 0) replaced else nCand - 1
                while (q > 0 && candV[q] > candV[q - 1]) {
                    val tv = candV[q]; candV[q] = candV[q - 1]; candV[q - 1] = tv
                    val tm = candM[q]; candM[q] = candM[q - 1]; candM[q - 1] = tm
                    q--
                }
            }

            // Refine each candidate peak at full 20 ms resolution.
            var rBestFine = -Float.MAX_VALUE
            var rBestOff = 0.0
            var rBestCoarse = -Float.MAX_VALUE
            val rBestProbes = FloatArray(active.size)
            for (ci in 0 until nCand) {
                val centerOff = (far - candM[ci]) * CBIN
                val cPeak = candV[ci]
                for (d in -20..20) {
                    val o = centerOff + d * BIN
                    var sum = 0f
                    for (pi in active.indices) {
                        val g = probeGain(active[pi], r, o)
                        tmpScores[pi] = g
                        sum += g
                    }
                    if (sum > rBestFine) {
                        rBestFine = sum
                        rBestOff = o
                        rBestCoarse = cPeak
                        tmpScores.copyInto(rBestProbes)
                    }
                }
            }

            val cand = Cand(r, rBestOff, rBestFine, rBestCoarse, cNoise, rBestProbes, indOff, indSnr)
            if (r == 1.0) bestUnit = cand
            val cur = best
            if (cur == null) {
                best = cand
            } else {
                val margin = if (cur.ratio == 1.0) (if (abs(r - 1.0) < .005) 1.28f else 1.18f) else 1f
                val threshold = if (cur.coarsePeak > 0f) cur.coarsePeak * margin else cur.coarsePeak
                if (cand.coarsePeak > threshold) best = cand
            }

            // Early exit: if unit frame rate already achieves an unambiguous, unanimous match across widely
            // spaced probes, even the smallest FPS drift (0.1%) cannot match better — skip the other 6 ratios.
            if (r == 1.0 && active.size >= 2 && probeSpan >= max(120.0, dur * 0.25)) {
                val unitSure = ((cand.coarsePeak / cand.coarseNoise) - 4.2f) / 5.8f
                val allPos = cand.probeScores.all { it > 0f }
                val noDisagree = active.indices.all { pi -> indSnr[pi] < 5.8f || abs(indOff[pi] - rBestOff) <= 0.45 }
                val strongAgree = active.indices.count { pi -> abs(indOff[pi] - rBestOff) <= 0.45 }
                if (unitSure >= 0.55f && allPos && noDisagree && strongAgree >= 2) break
            }
        }
        progress(1f)

        var chosen = best ?: return ProbeOutcome(ProbeStatus.WEAK, null)
        // Tiny 0.1 % rate change must agree at both ends of the film; a cut fails here.
        if (chosen.ratio != 1.0 && abs(chosen.ratio - 1.0) < .005 && active.size >= 2) {
            if (chosen.probeScores.first() <= 0f || chosen.probeScores.last() <= 0f) {
                chosen = bestUnit ?: return ProbeOutcome(ProbeStatus.WEAK, null)
            }
        }

        fun hasSplit(c: Cand, snrBar: Float): Boolean {
            // Case 1: two very strong probes pointing to different offsets.
            var strongCount = 0
            var minStrong = Double.MAX_VALUE
            var maxStrong = -Double.MAX_VALUE
            for (pi in active.indices) {
                if (c.indSnr[pi] >= snrBar) {
                    strongCount++
                    minStrong = min(minStrong, c.indOffsets[pi])
                    maxStrong = max(maxStrong, c.indOffsets[pi])
                    if (abs(c.indOffsets[pi] - c.offSec) > 0.6 && c.probeScores[pi] <= 0f) return true
                }
            }
            if (strongCount >= 2 && maxStrong - minStrong > 0.6) return true
            // Case 2: a pair of probes tightly agrees at one offset (consensus), while another probe strongly
            // disagrees (different peak with non-trivial SNR AND negative fit at the consensus offset).
            if (active.size >= 3) {
                for (i in active.indices) {
                    for (j in i + 1 until active.size) {
                        if (abs(c.indOffsets[i] - c.indOffsets[j]) <= 0.5) {
                            val consensus = 0.5 * (c.indOffsets[i] + c.indOffsets[j])
                            for (k in active.indices) {
                                if (k == i || k == j) continue
                                if (abs(c.indOffsets[k] - consensus) > 0.8 && c.indSnr[k] >= 3.6f && probeGain(active[k], c.ratio, consensus) < -15f) {
                                    return true
                                }
                            }
                        }
                    }
                }
            }
            return false
        }

        if (hasSplit(chosen, 5.8f)) return ProbeOutcome(ProbeStatus.SPLIT, null)

        val sure = ((chosen.coarsePeak / chosen.coarseNoise) - 4.2f) / 5.8f
        val clampedSure = sure.coerceIn(0f, 1f)
        val posProbes = chosen.probeScores.count { it > 0f }
        val indAgree = active.indices.count { pi -> abs(chosen.indOffsets[pi] - chosen.offSec) <= 0.5 }
        val okProbes = if (active.size <= 2) posProbes == active.size else (posProbes == active.size || (posProbes >= active.size - 1 && (clampedSure >= 0.45f || indAgree >= 2)))
        if (active.size < 2 || clampedSure < SAFE || !okProbes) {
            if (bestUnit != null && hasSplit(bestUnit, 5.5f)) return ProbeOutcome(ProbeStatus.SPLIT, null)
            return ProbeOutcome(ProbeStatus.WEAK, null)
        }

        val outA = DoubleArray(count)
        val outB = DoubleArray(count)
        for (i in 0 until count) {
            var a = start[i] * chosen.ratio + chosen.offSec
            var b = max(end[i], start[i]) * chosen.ratio + chosen.offSec
            if (b <= 0 || a >= dur + 60) b = a
            a = max(0.0, a)
            b = max(a, b)
            outA[i] = a
            outB[i] = b
        }
        return ProbeOutcome(ProbeStatus.MATCH, Result(outA, outB, chosen.ratio, chosen.offSec, 0, clampedSure))
    }

    /** Times in seconds, [speech] from [Voice]. [progress] gets 0..1 and may throw to end the work. Null = too little to go by. */
    fun run(start: DoubleArray, end: DoubleArray, spoken: BooleanArray, speech: FloatArray, progress: (Float) -> Unit = {}): Result? {
        val count = start.size
        if (count < 5 || speech.size < 500) return null
        // sounds and songs do not say where the speech is, unless there is nearly nothing else
        val (used, lines) = spokenMask(spoken)
        // without the mean of 30 s, loud and quiet parts of a film count the same
        val refr = mean(speech, (15 / BIN).toInt()).let { m -> FloatArray(speech.size) { speech[it] - m[it] } }
        // a line at 99 hours must not blow up the sums
        val most = max(refr.size * BIN + REACH, 60.0)
        val fits = BooleanArray(count) { used[it] && start[it] in 0.0..most }
        var last = 0.0
        for (i in 0 until count) if (start[i] in 0.0..most) last = max(last, min(end[i], most))

        // Coarse-to-fine FFT (4x downsampled to 80 ms bins): ~5x faster and 4x less memory on feature films.
        val cRefr = downsample(refr, COARSE)
        val need = cRefr.size + (last * 1.05 / CBIN).toInt() + 2
        val size = Integer.highestOneBit(need - 1) shl 1
        val fft = Fft(size)
        val fr = cRefr.copyOf(size)
        val fi = FloatArray(size)
        fft.run(fr, fi)

        val x = FloatArray(size)
        val y = FloatArray(size)
        val far = min((REACH / CBIN).toInt(), size / 2 - 1)
        var ratio = 0.0; var peak = 0f; var coarseBin = 0
        for ((n, r) in RATIOS.withIndex()) {
            progress(.02f + .5f * n / RATIOS.size)
            x.fill(0f); y.fill(0f)
            for (i in 0 until count) if (fits[i]) {
                val a = (start[i] * r / CBIN).toInt()
                val b = min(min((max(0.0, end[i]) * r / CBIN).toInt(), a + 500 / COARSE), size)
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
            if (ratio == 0.0 || top > peak * margin) { ratio = r; peak = top; coarseBin = at }
        }

        val cum = FloatArray(refr.size + 1).also { c -> var s = 0.0; for (i in refr.indices) { s += refr[i]; c[i + 1] = s.toFloat() } }
        fun sum(a: Int, b: Int) = cum[b.coerceIn(0, refr.size)] - cum[a.coerceIn(0, refr.size)]

        // Refine the coarse offset at full 20 ms resolution.
        var bin = coarseBin * COARSE
        run {
            var bestFine = -Double.MAX_VALUE
            var bestOff = bin
            for (o in bin - 8..bin + 8) {
                var v = 0.0
                for (i in 0 until count) if (fits[i]) {
                    val a = (start[i] * ratio / BIN).roundToInt() + o
                    val b = (min(end[i], start[i] + 8) * ratio / BIN).roundToInt() + o
                    v += sum(a, b)
                }
                if (v > bestFine) { bestFine = v; bestOff = o }
            }
            bin = bestOff
        }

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

        val refrLen = refr.size
        // how one line fits at an offset: the speech inside it, less the speech in the 0.3 s before it
        fun gain(i: Int, off: Int): Float {
            if (!used[i]) return 0f
            val a = from[i] + off
            val b = to[i] + off
            return if (a >= 15 && b <= refrLen) cum[b] - 1.5f * cum[a] + 0.5f * cum[a - 15] else sum(a, b) - .5f * sum(a - 15, a)
        }

        val reach = (max(min(REACH, refrLen * BIN * .6), 30.0) / BIN).toInt()
        val step = if (refrLen > 120_000) 5 else 3
        val k = 2 * reach / step + 1
        fun off(j: Int) = j * step - reach

        val global = FloatArray(k)
        for (i in order) if (used[i]) {
            val a0 = from[i] - reach
            val b0 = to[i] - reach
            if (a0 >= 15 && b0 + (k - 1) * step <= refrLen) {
                var a = a0; var b = b0
                for (j in 0 until k) {
                    global[j] += cum[b] - 1.5f * cum[a] + 0.5f * cum[a - 15]
                    a += step; b += step
                }
            } else {
                for (j in 0 until k) global[j] += gain(i, j * step - reach)
            }
        }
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
                val baseW = n * words
                if (used[i]) {
                    val a0 = from[i] - reach
                    val b0 = to[i] - reach
                    if (a0 >= 15 && b0 + (k - 1) * step <= refrLen) {
                        var a = a0; var b = b0
                        for (j in 0 until k) {
                            var sc = score[j]
                            if (sc < floor) { sc = floor; jumped[baseW + (j shr 6)] = jumped[baseW + (j shr 6)] or (1L shl (j and 63)) }
                            score[j] = sc + (cum[b] - 1.5f * cum[a] + 0.5f * cum[a - 15])
                            a += step; b += step
                        }
                    } else {
                        for (j in 0 until k) {
                            var sc = score[j]
                            if (sc < floor) { sc = floor; jumped[baseW + (j shr 6)] = jumped[baseW + (j shr 6)] or (1L shl (j and 63)) }
                            score[j] = sc + gain(i, j * step - reach)
                        }
                    }
                } else {
                    for (j in 0 until k) {
                        if (score[j] < floor) { score[j] = floor; jumped[baseW + (j shr 6)] = jumped[baseW + (j shr 6)] or (1L shl (j and 63)) }
                    }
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
