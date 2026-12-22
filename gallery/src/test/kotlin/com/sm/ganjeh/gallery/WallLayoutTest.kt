package com.sm.ganjeh.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.random.Random

class WallLayoutTest {
    private val specs = arrayOf(
        LevelSpec(0, 8, 11, 121, 470f), LevelSpec(3, 8, 11, 121), LevelSpec(5, 6, 11, 132), LevelSpec(11, 3, 11, 154),
    )

    private fun aspects(n: Int): FloatArray {
        val r = Random(7)
        return FloatArray(n) { floatArrayOf(.75f, 1.333f, .5625f, 1.777f, 1f, .46f, 3.2f)[r.nextInt(7)] }
    }

    private fun groups(n: Int, avg: Int): IntArray {
        val r = Random(3)
        val l = arrayListOf(0)
        while (l.last() < n) l.add((l.last() + 1 + r.nextInt(avg * 2)).coerceAtMost(n))
        return l.toIntArray()
    }

    private fun all(n: Int = 20_000) = specs.mapIndexed { i, s -> WallLayout.build(aspects(n), groups(n, intArrayOf(9, 9, 250, 3000)[i]), 1080, s) }

    @Test fun everyItemOnceInOrderInsideThePage() {
        for (l in all()) {
            var next = 0
            var bottom = 0
            for (r in 0 until l.rowCount) {
                assertEquals(next, l.rows[r])
                assertTrue("rows do not overlap", l.top[r] >= bottom)
                bottom = l.top[r] + l.high[r]
                var x = 0
                for (i in l.rows[r] until l.rows[r + 1]) {
                    assertTrue(l.w(i) > 0 && l.x(i) >= x)
                    x = l.x(i) + l.w(i)
                }
                assertTrue("row $r ends at $x", x <= 1080 - 11)
                next = l.rows[r + 1]
            }
            assertEquals(20_000, next)
            assertTrue(l.height >= bottom)
        }
    }

    @Test fun wholePicturesKeepTheirShape() {
        val a = aspects(20_000)
        val l = all()[0]
        for (r in 0 until l.rowCount) {
            assertTrue("height ${l.high[r]}", l.high[r] in 100..(470 * 1.46f).toInt())
            for (i in l.rows[r] until l.rows[r + 1]) assertEquals(a[i], l.w(i).toFloat() / l.high[r], .03f)
        }
        // most rows reach both edges
        val full = (0 until l.rowCount).count { l.x(l.rows[it + 1] - 1) + l.w(l.rows[it + 1] - 1) == 1080 - 11 }
        assertTrue("$full of ${l.rowCount}", full > l.rowCount * .8f)
    }

    @Test fun squaresFillTheWidth() {
        for (l in all().drop(1)) {
            val c = l.spec.cols
            val r = (0 until l.rowCount).first { l.rows[it + 1] - l.rows[it] == c }
            assertEquals(11, l.x(l.rows[r]))
            assertEquals(1080 - 11, l.x(l.rows[r] + c - 1) + l.w(l.rows[r] + c - 1))
        }
    }

    @Test fun hitFindsTheCellItWasAskedFor() {
        for (l in all()) for (i in 0 until l.count step 37) {
            val r = l.rowOf(i)
            assertTrue(i in l.rows[r] until l.rows[r + 1])
            assertEquals(i, l.hit(l.x(i) + l.w(i) / 2f, l.top[r] + l.high[r] / 2))
            assertEquals(i, l.near(l.x(i) + l.w(i) / 2f, l.top[r] + l.high[r] / 2))
            val g = l.groupOf(i)
            assertTrue(i in l.groups[g] until l.groups[g + 1])
            assertEquals(g, l.groupAt(l.top[r]))
            assertEquals(g, l.groupAt(l.headTop(g) + 2))
            assertEquals("a date line is not a cell", -1, l.hit(200f, l.headTop(g) + l.spec.head / 2))
        }
    }

    @Test fun anchorStaysUnderTheFingers() {
        val ls = all()
        val fingers = 1310f
        for (i in intArrayOf(400, 5_000, 12_345, 19_000)) for (l in ls) {
            val part = .3f
            val scroll = l.scrollFor(i, part, fingers)
            val r = l.rowOf(i)
            assertEquals(fingers.toDouble(), l.top[r] + part.toDouble() * l.high[r] - scroll, .01)
        }
    }

    @Test fun zoomLineFollowsTheFingers() {
        for (z in listOf(0f, .25f, 1f, 1.5f, 2f, 2.9f, 3f)) assertEquals(z, Zoom.toLevel(Zoom.toLine(z)), .001f)
        // three columns to five: the cells shrink by the ratio of the finger distance
        val ls = all()
        val ratio = ls[1].high[0].toFloat() / ls[2].high[0]
        assertEquals(ln(ratio), Zoom.toLine(2f) - Zoom.toLine(1f), .05f)
        assertEquals(ls[2].high[0].toFloat() / ls[3].high[0], exp(Zoom.toLine(3f) - Zoom.toLine(2f)), .15f)
        assertEquals(3f, Zoom.toLevel(99f), 0f)
        assertEquals(0f, Zoom.toLevel(-1f), 0f)
    }

    @Test fun emptyAndSmall() {
        for (s in specs) {
            val none = WallLayout.build(FloatArray(0), intArrayOf(0), 1080, s)
            assertEquals(-1, none.hit(10f, 10))
            assertEquals(-1, none.near(10f, 10))
            assertEquals(0, none.height)
            val one = WallLayout.build(floatArrayOf(1.5f), intArrayOf(0, 1), 1080, s)
            assertEquals(1, one.rowCount)
            assertEquals(0, one.hit(one.x(0) + 5f, one.top[0] + 5))
            assertTrue(abs(one.height - one.top[0] - one.high[0] - s.gap) < 2)
        }
    }

    @Test fun fast() {
        val a = aspects(20_000)
        val g = groups(20_000, 9)
        repeat(20) { WallLayout.build(a, g, 1080, specs[0]) }
        val t = System.nanoTime()
        repeat(20) { for (s in specs) WallLayout.build(a, g, 1080, s) }
        val ms = (System.nanoTime() - t) / 20e6
        println("four levels of 20000: $ms ms")
        assertTrue("$ms ms", ms < 15)
    }

    /** In Persian every row begins at the right: the same cells, seen in a mirror, and fingers find them there. */
    @Test fun fromTheRight() {
        val g = intArrayOf(9, 9, 250, 3000)
        specs.forEachIndexed { k, sp ->
            val a = WallLayout.build(aspects(3000), groups(3000, g[k]), 1080, sp)
            val b = WallLayout.build(aspects(3000), groups(3000, g[k]), 1080, sp, true)
            for (i in 0 until 3000) {
                assertEquals(1080 - a.x(i) - a.w(i), b.x(i))
                assertEquals(a.w(i), b.w(i))
                val y = b.top[b.rowOf(i)] + b.high[b.rowOf(i)] / 2
                assertEquals(i, b.hit(b.x(i) + b.w(i) / 2f, y))
                assertEquals(i, b.near(b.x(i) + b.w(i) / 2f, y))
            }
            // over the edges: the first and the last cell of the row
            val y = b.top[0] + 5
            assertEquals(0, b.near(2000f, y))
            assertEquals(b.rows[1] - 1, b.near(-50f, y))
        }
    }
}
