package com.sm.ganjeh.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditsTest {
    private val w = 4000
    private val h = 3000

    @Test fun tiltNeverLeavesEmptyCorners() {
        for (a in listOf(-45f, -20f, -3f, 0f, .5f, 7f, 30f, 45f)) for (c in listOf(null, Cut(900f, -600f, 1500f, 1200f), Cut(-1900f, -1400f, 150f, 150f), Cut(0f, 0f, 4000f, 1000f))) {
            val r = Edits(angle = a, cut = c).real(w, h)
            assertTrue("$a $c -> $r", r.inside(a, w.toFloat(), h.toFloat()))
            val want = c ?: Cut(0f, 0f, 4000f, 3000f)
            assertEquals("shape is kept", want.w / want.h, r.w / r.h, .01f)
            assertTrue(r.w <= want.w + .1f && r.w > 20)
        }
        // no tilt, no change
        assertEquals(Cut(0f, 0f, 4000f, 3000f), Edits().real(w, h))
    }

    @Test fun aMoveStopsAtTheEdge() {
        val c = Cut(0f, 0f, 1000f, 1000f)
        val r = c.towards(c.copy(cx = 9000f), 0f, 4000f, 3000f)
        assertEquals(1500f, r.cx, 3f)
        assertTrue(r.inside(0f, 4000f, 3000f))
        assertFalse(c.copy(cx = 1510f).inside(0f, 4000f, 3000f))
    }

    @Test fun fourTurnsAndTwoMirrorsComeBack() {
        val e = Edits(angle = 5f, cut = Cut(300f, -200f, 1000f, 800f), ratio = 1.25f)
        assertEquals(e.cut, e.turn().turn().turn().turn().cut)
        assertEquals(e.turns, e.turn().turn().turn().turn().turns)
        assertEquals(e, e.mirror().mirror())
        assertEquals(Cut(200f, 300f, 800f, 1000f), e.turn().cut)
        // a turn of a mirrored picture goes to the right as well: the marked corner of the cut goes with it
        assertEquals(3, e.mirror().turn().turns)
        assertTrue(e.turn().real(w, h).inside(5f, 3000f, 4000f))
    }

    @Test fun plainMeansNothingToSave() {
        assertTrue(Edits().plain)
        assertTrue(Edits(ratio = 1f).plain)
        assertFalse(Edits(turns = 1).plain)
        assertFalse(Edits(look = 2).plain)
    }

    @Test fun coloursWorkInOrder() {
        fun on(m: FloatArray, r: Float, g: Float, b: Float) = List(3) { i -> m[i * 5] * r + m[i * 5 + 1] * g + m[i * 5 + 2] * b + m[i * 5 + 4] }
        assertTrue(Edits().colours().contentEquals(Colours.ONE))
        // first doubled, then ten more
        val m = Colours.then(Colours.scale(2f, 2f, 2f), Colours.scale(1f, 1f, 1f, 10f))
        assertEquals(listOf(30f, 50f, 70f), on(m, 10f, 20f, 30f))
        val grey = on(Edits(saturation = -1f).colours(), 200f, 40f, 90f)
        assertEquals(grey[0], grey[1], .1f)
        assertEquals(grey[1], grey[2], .1f)
        assertTrue(on(Edits(light = .5f).colours(), 100f, 100f, 100f)[0] > 125f)
        val warm = on(Edits(warmth = 1f).colours(), 100f, 100f, 100f)
        assertTrue(warm[0] > 110 && warm[2] < 85)
val full = on(Edits(look = 8).colours(), 10f, 60f, 200f)
        val half = on(Edits(look = 8, strength = .5f).colours(), 10f, 60f, 200f)
        assertEquals("half strength is half way", (10f + full[0]) / 2, half[0], .01f)
        assertEquals((200f + full[2]) / 2, half[2], .01f)
        for (x in Looks.all) assertEquals(20, x.matrix.size)
    }
}
