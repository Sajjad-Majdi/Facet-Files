package com.sm.ganjeh.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CropTest {
    private val shapes = Crop.SHAPES.flatMap { (a, b) -> listOf(a.toFloat() / b, b.toFloat() / a) }.distinct()
    private val pictures = listOf(1920f to 1080f, 1080f to 1920f, 1000f to 1000f, 4000f to 3000f, 3000f to 400f)

    private fun same(want: Cut, got: Cut, by: Float = 1.5f) {
        for ((x, y) in listOf(want.cx to got.cx, want.cy to got.cy, want.w to got.w, want.h to got.h)) assertEquals("$want $got", x, y, by)
    }

    @Test fun aShapeTakesTheLargestPieceAndKeepsTheMiddleWhereItCan() {
        // full height, the middle is kept
        same(Cut(200f, 0f, 1080f, 1080f), Crop.shaped(Cut(200f, 100f, 300f, 200f), 1f, 0f, 1920f, 1080f))
        // the middle gives way at the edge
        same(Cut(420f, 0f, 1080f, 1080f), Crop.shaped(Cut(900f, 300f, 100f, 100f), 1f, 0f, 1920f, 1080f))
        for ((pw, ph) in pictures) for (q in shapes) for (angle in listOf(0f, 7f, -30f)) {
            val c = Crop.shaped(Cut(pw * .3f, -ph * .2f, pw * .2f, ph * .3f), q, angle, pw, ph)
            assertTrue("$c", c.inside(angle, pw, ph))
            assertEquals(q, c.w / c.h, q * .002f)
            if (angle == 0f) assertTrue("one side is full", c.w > pw - 1 || c.h > ph - 1)
        }
    }

    @Test fun theShapeOfThePictureIsNoCut() {
        for ((pw, ph) in pictures) assertNull(Crop.shaped(Cut(pw * .2f, 0f, 50f, 50f), pw / ph, 0f, pw, ph).orNull(pw, ph))
    }

    @Test fun pullingKeepsTheShapeAndTheOtherSide() {
        for ((pw, ph) in pictures) for (q in shapes) {
            val c = Crop.shaped(Cut(0f, 0f, pw, ph), q, 0f, pw, ph)
            for (x in -1..1) for (y in -1..1) for (d in listOf(-5000f, -40f, 25f, 5000f)) {
                if (x == 0 && y == 0) continue
                val a = Crop.pulled(c, x, y, d, -d, q, 48f, 0f, pw, ph)
                assertTrue("$a", a.inside(0f, pw, ph) && a.w > 0 && a.h > 0)
                assertEquals(q, a.w / a.h, q * .002f)
                if (x != 0) assertEquals("the other side stays", c.cx - x * c.w / 2, a.cx - x * a.w / 2, 1f)
                if (y != 0) assertEquals("the other side stays", c.cy - y * c.h / 2, a.cy - y * a.h / 2, 1f)
            }
        }
    }

    @Test fun freePullsOneSideAndNeverCrossesTheOther() {
        val whole = Cut(0f, 0f, 1920f, 1080f)
        same(Cut(-480f, 0f, 960f, 1080f), Crop.pulled(whole, 1, 0, -960f, 300f, 0f, 48f, 0f, 1920f, 1080f))
        same(Cut(936f, 516f, 48f, 48f), Crop.pulled(whole, -1, -1, 9000f, 9000f, 0f, 48f, 0f, 1920f, 1080f))
        same(whole, Crop.pulled(whole, 1, 1, 900f, 900f, 0f, 48f, 0f, 1920f, 1080f))
    }

    @Test fun aMoveSlidesAlongTheEdge() {
        same(Cut(710f, 100f, 500f, 500f), Crop.moved(Cut(0f, 0f, 500f, 500f), 5000f, 100f, 0f, 1920f, 1080f))
    }

    @Test fun aTurnedPictureKeepsItsFrame() {
        val c = Crop.shaped(Cut(300f, 0f, 200f, 200f), 4f / 5, 0f, 1920f, 1080f)
        val t = c.turned()
        assertTrue(t.inside(0f, 1080f, 1920f))
        assertEquals(5f / 4, t.w / t.h, .001f)
        assertEquals(c, t.turned().turned().turned())
    }

    @Test fun aFingerTakesTheNearerSide() {
        assertEquals(-1, Crop.side(12f, 0f, 30f, 26f))
        assertEquals(1, Crop.side(18f, 0f, 30f, 26f))
        assertEquals(0, Crop.side(150f, 0f, 300f, 26f))
    }
}
