package com.sm.ganjeh.core.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

class AlignTest {
    private class Lines(val a: DoubleArray, val b: DoubleArray) {
        val size get() = a.size
        fun moved(f: (Int, Double) -> Double) = Lines(DoubleArray(size) { f(it, a[it]) }, DoubleArray(size) { f(it, b[it]) })
    }

    /** Talk like in a film: bursts of lines with pauses, about 20 lines a minute. */
    private fun film(n: Int, seed: Long): Lines {
        val r = Random(seed)
        var t = 40.0
        val a = DoubleArray(n); val b = DoubleArray(n)
        for (i in 0 until n) {
            t += if (r.nextDouble() < .12) 5 + r.nextDouble() * 30 else .1 + r.nextDouble() * 1.2
            a[i] = t
            t += .8 + r.nextDouble() * 2.6
            b[i] = t
        }
        return Lines(a, b)
    }

    /** What is heard, imperfectly: a fifth of the lines is missed, a quarter of the steps is noise. */
    private fun speech(l: Lines, seed: Long, skip: Set<Int> = emptySet()): FloatArray {
        val r = Random(seed)
        val v = FloatArray((l.b.max() / Align.BIN).toInt() + 1)
        for (i in 0 until l.size) if (r.nextDouble() > .2 && i !in skip) for (k in (l.a[i] / Align.BIN).toInt() until (l.b[i] / Align.BIN).toInt()) v[k] = 1f
        for (i in v.indices) if (r.nextDouble() < .25) v[i] = r.nextFloat()
        return v
    }

    private fun run(l: Lines, s: FloatArray) = Align.run(l.a, l.b, BooleanArray(l.size) { true }, s)!!
    private fun worst(r: Align.Result, want: Lines, skip: IntRange = IntRange.EMPTY) = (0 until want.size).filter { it !in skip }.maxOf { abs(r.start[it] - want.a[it]) }

    @Test fun one_offset() {
        val truth = film(700, 7)
        val r = run(truth.moved { _, t -> t - 2.5 }, speech(truth, 3))
        assertEquals(0, r.splits); assertEquals(1.0, r.ratio, 0.0)
        assertEquals(2.5, r.shift, .06)
        assertTrue("${r.confidence}", r.confidence > .8f)
        assertFalse(r.inTime)
        assertTrue("a right one is left alone", run(truth, speech(truth, 4)).inTime)
    }

    @Test fun another_frame_rate() {
        val truth = film(900, 11)
        val k = 25 / 23.976
        val r = run(truth.moved { _, t -> t / k + 4 }, speech(truth, 5))
        assertEquals(k, r.ratio, 1e-6); assertEquals(0, r.splits)
        assertTrue("${worst(r, truth)}", worst(r, truth) < .15)
    }

    @Test fun an_added_scene_moves_the_rest() {
        val sub = film(800, 21)
        val truth = Lines(DoubleArray(800) { sub.a[it] + if (it < 300) 0 else 42 }, DoubleArray(800) { sub.b[it] + if (it < 300) 0 else 42 })
        val r = run(sub, speech(truth, 9))
        assertEquals(1, r.splits)
        assertTrue("${worst(r, truth, 298..302)}", worst(r, truth, 298..302) < .1)
    }

    @Test fun lines_of_a_cut_scene_are_hidden() {
        val sub = film(900, 33)
        val gap = sub.a[415] - sub.a[400]
        val truth = sub.moved { i, t -> if (i < 400) t else t - gap }
        val r = run(sub, speech(truth, 13, (400..414).toSet()))
        assertEquals(1, r.splits)
        assertTrue((400..414).count { r.end[it] <= r.start[it] } >= 12)
        assertTrue("${worst(r, truth, 398..417)}", worst(r, truth, 398..417) < .15)
    }

    @Test fun another_film_is_not_believed() {
        for (s in 1L..4L) { val r = run(film(700, 100 + s), speech(film(700, 500 + s), s)); assertTrue("${r.confidence}", r.confidence < Align.SAFE) }
    }

    @Test fun a_line_at_the_end_of_time_does_no_harm() {
        val truth = film(500, 41)
        val sub = Lines(DoubleArray(501) { if (it < 500) truth.a[it] - 1.8 else 356_400.0 }, DoubleArray(501) { if (it < 500) truth.b[it] - 1.8 else 356_404.0 })
        val r = run(sub, speech(truth, 19))
        assertEquals(0, r.splits); assertEquals(1.8, r.shift, .08)
        assertTrue(Align.run(DoubleArray(3), DoubleArray(3), BooleanArray(3), FloatArray(900)) == null)
    }

    /** Four syllables in second 2, a steady tone as loud in second 6. */
    private fun sound(rate: Int, x: Int, r: Random): Float {
        val t = x.toDouble() / rate
        val on = when (x / rate) { 2 -> (.5 - .5 * cos(2 * PI * 4 * t)).let { it * it }; 6 -> 1.0; else -> 0.0 }
        return ((r.nextDouble() - .5) * .0024 + on * sin(2 * PI * 700 * t) * .18).toFloat()
    }

    @Test fun hears_syllables_but_not_a_tone() {
        for (rate in intArrayOf(8000, 8820)) {
            val v = Voice(rate); val r = Random(3)
            for (x in 0 until rate * 12) v.push(sound(rate, x, r))
            val s = v.finish()
            assertEquals(600, s.size)
            assertTrue("${s[125]} ${s[325]} ${s[60]} ${s[270]}", s[125] > .8f && max(s[325], max(s[60], s[270])) < .1f)
        }
    }

    @Test fun the_clock_of_the_sound_does_not_drift() {
        val v = Voice(8820)
        repeat(8820 * 600) { v.push(0f) }
        assertEquals(30_000, v.size)
        v.until(700.0)
        assertEquals("a hole is silence", 35_000, v.size)
        v.until(650.0)
        assertEquals("never back", 35_000, v.size)
    }

    @Test fun sounds_and_songs_are_no_speech() {
        assertEquals(listOf(false, true, false, true, false), listOf("[door opens]", "[Tom] Hi.", "♪ La la ♪", "(sighs)\nسلام", "...").map(Align::isSpoken))
    }

    // ---- which version of the film ----

    @Test fun releases() {
        val v = Release("Dune.2021.1080p.WEB-DL.x264-EVO")
        fun kind(n: String) = v.fit(listOf(n))!!.kind
        assertEquals(Release.EXACT, kind("Dune.2021.1080p.WEB-DL.x264-EVO"))
        assertEquals(Release.NEAR, kind("Dune.2021.720p.WEBRip.x265-RARBG"))
        assertEquals(Release.TITLE, kind("Dune.2021.1080p.BluRay.x264-SPARKS"))
        assertEquals("the best name counts", "Dune.2021.720p.WEBRip.x265-RARBG", v.fit(listOf("Dune.fa", "Dune.2021.720p.WEBRip.x265-RARBG"))!!.name)
        val e = Release("Show.S01E02.720p.HDTV")
        assertTrue(e.fit(listOf("Show.S01E03.720p.HDTV")) == null)
        assertTrue(e.fit(listOf("Show.S01.720p.HDTV")) != null)
        assertEquals(5 to 14, Release("Breaking.Bad.S05E14.720p.WEB-DL.DD5.1-NTb").let { it.season to it.episode })
        assertEquals(1 to 2, Release("Friends 1x02 The One").let { it.season to it.episode })
        assertEquals("Charlottes Web is no source", Release.TITLE, Release("Charlottes Web 2006 720p BluRay").fit(listOf("Charlottes Web 2006"))!!.kind)
    }

    @Test fun times_from_outside() {
        val t = Subtitles.parse("a.srt", "1\n00:00:01,000 --> 00:00:02,000\none\n\n2\n00:00:03,000 --> 00:00:04,000\n<i>two</i>\n\n3\n00:00:05,000 --> 00:00:06,000\nthree\n")
        val r = t.retimed(intArrayOf(9000, 500, 7000), intArrayOf(9900, 500, 8000))
        assertEquals("a line without a length is gone, the rest is in order", listOf("three", "one"), r.text.toList())
        assertEquals(listOf(7000, 9000), r.start.toList())
    }

    // ---- fast probe-based sync ----

    private fun sliceProbes(fullSpeech: FloatArray, centers: DoubleArray, windowSec: Double = 30.0): List<SpeechWindow> =
        centers.toList().mapNotNull { c ->
            val startBin = max(0, ((c - windowSec * 0.5) / Align.BIN).toInt())
            val endBin = minOf(fullSpeech.size, startBin + (windowSec / Align.BIN).toInt())
            if (endBin - startBin < 100) null else SpeechWindow(startBin * Align.BIN, fullSpeech.copyOfRange(startBin, endBin))
        }

    @Test fun probe_sync_finds_small_and_large_offsets() {
        val truth = film(1600, 71)
        val fullSpeech = speech(truth, 31)
        val dur = fullSpeech.size * Align.BIN
        val spoken = BooleanArray(truth.size) { true }

        for (shift in doubleArrayOf(2.5, -14.2, 185.0)) {
            val sub = truth.moved { _, t -> t - shift }
            val centers = Align.pickProbeWindows(sub.a, sub.b, spoken, dur, 30.0, 3)
            assertEquals(3, centers.size)
            val probes = sliceProbes(fullSpeech, centers, 30.0)
            val o = Align.runProbes(sub.a, sub.b, spoken, probes, dur)
            assertEquals("shift=$shift status=${o.status}", Align.ProbeStatus.MATCH, o.status)
            val r = o.result!!
            assertEquals(1.0, r.ratio, 0.0)
            assertEquals(0, r.splits)
            assertEquals("shift=$shift got=${r.shift}", shift, r.shift, 0.08)
            assertTrue("${r.confidence}", r.confidence >= Align.SAFE)
        }
    }

    @Test fun probe_sync_handles_frame_rate_drift() {
        val truth = film(1600, 83)
        val fullSpeech = speech(truth, 43)
        val dur = fullSpeech.size * Align.BIN
        val spoken = BooleanArray(truth.size) { true }
        val k = 25 / 23.976
        val sub = truth.moved { _, t -> t / k + 4 }
        val centers = Align.pickProbeWindows(sub.a, sub.b, spoken, dur, 30.0, 3)
        val o = Align.runProbes(sub.a, sub.b, spoken, sliceProbes(fullSpeech, centers, 30.0), dur)
        assertEquals("status=${o.status}", Align.ProbeStatus.MATCH, o.status)
        val r = o.result!!
        assertEquals(k, r.ratio, 1e-6)
        assertTrue("${worst(r, truth)}", worst(r, truth) < .15)
    }

    @Test fun probe_sync_detects_cut_or_added_scene_as_split() {
        val sub = film(1200, 21)
        val truth = Lines(DoubleArray(1200) { sub.a[it] + if (it < 450) 0 else 42 }, DoubleArray(1200) { sub.b[it] + if (it < 450) 0 else 42 })
        val fullSpeech = speech(truth, 9)
        val dur = fullSpeech.size * Align.BIN
        val spoken = BooleanArray(sub.size) { true }
        val centers = Align.pickProbeWindows(sub.a, sub.b, spoken, dur, 30.0, 3)
        val o = Align.runProbes(sub.a, sub.b, spoken, sliceProbes(fullSpeech, centers, 30.0), dur)
        assertEquals("added scene must trigger SPLIT fallback", Align.ProbeStatus.SPLIT, o.status)
    }

    @Test fun probe_sync_rejects_wrong_film() {
        for (s in 1L..5L) {
            val sub = film(1200, 200 + s)
            val fullSpeech = speech(film(1200, 600 + s), s)
            val dur = fullSpeech.size * Align.BIN
            val spoken = BooleanArray(sub.size) { true }
            val centers = Align.pickProbeWindows(sub.a, sub.b, spoken, dur, 30.0, 3)
            val o = Align.runProbes(sub.a, sub.b, spoken, sliceProbes(fullSpeech, centers, 30.0), dur)
            assertTrue("seed=$s must not match wrong film, got ${o.status} conf=${o.result?.confidence}", o.status != Align.ProbeStatus.MATCH)
        }
    }

    @Test fun probe_sync_is_fast_on_two_and_a_half_hour_movie() {
        // Synthetic 2h 38m movie (~9500 s, ~2500 lines)
        val truth = film(2500, 99)
        val maxEnd = truth.b.max()
        val dur = maxOf(9495.0, maxEnd + 30.0)
        val fullSpeech = speech(truth, 55)
        val padded = if (fullSpeech.size * Align.BIN < dur) fullSpeech.copyOf((dur / Align.BIN).toInt()) else fullSpeech
        val sub = truth.moved { _, t -> t - 7.4 }
        val spoken = BooleanArray(sub.size) { true }

        val t0 = System.nanoTime()
        val centers = Align.pickProbeWindows(sub.a, sub.b, spoken, dur, 25.0, 3)
        val probes = sliceProbes(padded, centers, 25.0)
        val o = Align.runProbes(sub.a, sub.b, spoken, probes, dur)
        val ms = (System.nanoTime() - t0) / 1e6

        assertEquals(Align.ProbeStatus.MATCH, o.status)
        val res = o.result!!
        assertEquals(7.4, res.shift, 0.08)
        println("2.5h probe align took %.1f ms (shift=%.3f, conf=%.2f)".format(ms, res.shift, res.confidence))
        assertTrue("expected probe sync under 500 ms, took $ms ms", ms < 500.0)
    }

    @Test fun probe_sync_handles_overlapping_lines_and_near_edge_probes() {
        val truth = film(600, 123)
        val fullSpeech = speech(truth, 67)
        val dur = fullSpeech.size * Align.BIN
        // Duplicate 80 lines with slight overlaps (dual/sign subtitles) and shift by -6.2 s.
        val dupCount = truth.size + 80
        val a = DoubleArray(dupCount) { if (it < truth.size) truth.a[it] + 6.2 else truth.a[it - truth.size] + 6.25 }
        val b = DoubleArray(dupCount) { if (it < truth.size) truth.b[it] + 6.2 else truth.b[it - truth.size] + 6.35 }
        val spoken = BooleanArray(dupCount) { true }
        // Deliberately place probes near start and end so ±REACH lags extend well outside [0, dur].
        val centers = doubleArrayOf(90.0, dur * 0.5, dur - 90.0)
        val probes = sliceProbes(fullSpeech, centers, 25.0)
        val o = Align.runProbes(a, b, spoken, probes, dur)
        assertEquals("status=${o.status}", Align.ProbeStatus.MATCH, o.status)
        assertEquals(-6.2, o.result!!.shift, 0.1)
    }
}
