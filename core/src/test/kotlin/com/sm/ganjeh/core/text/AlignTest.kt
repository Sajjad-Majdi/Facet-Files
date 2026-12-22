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
}
