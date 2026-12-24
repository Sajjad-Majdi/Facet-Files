package com.sm.ganjeh.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.exp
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

    private val cells = floatArrayOf(486f, 347f, 258.5f, 205.2f, 171.3f, 127f, 93.5f)
    private val zoom = Zoom(cells)

    @Test fun zoomLineFollowsTheFingers() {
        for (i in cells.indices) {
            assertEquals(i.toFloat(), zoom.level(zoom.at[i]), 0f)
            assertEquals(cells[i], cells[0] * exp(-zoom.at[i]), .1f)
        }
        // there and back, also between two levels
        var u = 0f
        while (u < zoom.at[6]) { assertEquals(u, zoom.line(zoom.fingers(u)), .0001f); u += .0137f }
        assertEquals(zoom.at[6], zoom.line(99f), 0f)
        assertEquals(0f, zoom.line(-1f), 0f)
        assertTrue(zoom.beyond(-.5f) < 0 && zoom.beyond(9f) > 0 && zoom.beyond(.7f) == 0f)
    }

    @Test fun aSlowPinchStopsAtEveryLevel() {
        val stops = ArrayList<Int>()
        var f = zoom.fingers(zoom.at[1])
        while (f < 3f) { f += .005f; val l = zoom.line(f); val k = zoom.before(l); if (l == zoom.at[k] && stops.lastOrNull() != k) stops.add(k) }
        assertEquals(listOf(1, 2, 3, 4, 5, 6), stops)
        // and it never runs backwards
        var last = -1f
        f = -.2f
        while (f < 3f) { val l = zoom.line(f); assertTrue(l >= last && l - last < .06f || last < 0); last = l; f += .003f }
    }

    @Test fun whereAPinchComesToRest() {
        assertEquals("hardly moved", 2, zoom.goal(2f, 2.1f, 2))
        assertEquals("a clear move", 3, zoom.goal(2f, 2.3f, 2))
        assertEquals(1, zoom.goal(2f, 1.7f, 2))
        assertEquals("a long one passes several", 5, zoom.goal(1f, 4.8f, 1))
        assertEquals("a long one back", 1, zoom.goal(5f, 1.2f, 5))
        assertEquals("caught between two", 2, zoom.goal(1.5f, 1.8f, 1))
        assertEquals(1, zoom.goal(1.5f, 1.2f, 2))
        assertEquals(6, zoom.goal(6f, 6f, 6))
        assertEquals(0, zoom.goal(0f, 0f, 0))
    }

    /** What is under the fingers in one level is under them in the next, at the size of the cells of that moment. */
    @Test fun anchorThroughAllLevels() {
        val a = aspects(20_000)
        val g = groups(20_000, 40)
        val ls = Level.across.drop(1).map { WallLayout.build(a, g, 1080, LevelSpec(it, 6, 11, 120)) }
        val z = Zoom(FloatArray(ls.size) { ls[it].w(0).toFloat() })
        val y = 1310f
        for (i in intArrayOf(700, 9_999, 19_000)) for (k in 0 until ls.size - 1) for (t in listOf(0f, .3f, 1f)) {
            val line = z.at[k] + (z.at[k + 1] - z.at[k]) * t
            fun seen(l: Int): Pair<Float, Float> {
                val s = exp(z.at[l] - line)
                val top = y + (ls[l].top[ls[l].rowOf(i)] - ls[l].scrollFor(i, .4f, y) - y).toFloat() * s
                return top to ls[l].high[ls[l].rowOf(i)] * s
            }
            val (t0, h0) = seen(k)
            val (t1, h1) = seen(k + 1)
            assertEquals("size", h0, h1, h0 * .02f)
            assertEquals("fingers", y, t0 + .4f * h0, .5f)
            assertEquals("fingers", y, t1 + .4f * h1, .5f)
        }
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

    /** Days with few pictures stand side by side, each with the part of the date line that is above it. */
    @Test fun shortGroupsShareALine() {
        val s = LevelSpec(3, 8, 11, 121, share = 1)
        // 1, 2 | 1 | 6 (alone) | 1 (nothing after it)
        val g = intArrayOf(0, 1, 3, 4, 10, 11)
        for (rtl in listOf(false, true)) {
            val l = WallLayout.build(aspects(11), g, 1080, s, rtl)
            assertTrue(l.shares)
            assertEquals(listOf(0, 0, 1, 2, 4, 5), l.groupRow.toList())
            assertEquals(listOf(0, 3, 4, 7, 10, 11), l.rows.toList())
            assertEquals(l.headTop(0), l.headTop(1))
            assertEquals(l.headTop(2), l.nextHead(0))
            assertEquals(l.height, l.nextHead(4))
            assertTrue(l.shared(0) && l.shared(1) && !l.shared(2) && !l.shared(3) && !l.shared(4))
            assertEquals("the first of a line", 0, l.groupAt(l.top[0]))
            assertEquals(2, l.groupAt(l.headTop(2)))
            for (i in 0 until 11) {
                val r = l.rowOf(i)
                val px = l.x(i) + l.w(i) / 2f
                assertEquals(i, l.hit(px, l.top[r] + l.high[r] / 2))
                assertEquals(l.groupOf(i), l.partAt(l.groupAt(l.top[r]), px))
            }
            // the parts follow each other in the direction of reading and do not overlap
            val way = if (rtl) -1 else 1
            assertEquals(if (rtl) 1069 else 11, l.lineStart(0))
            assertTrue((l.lineEnd(0) - l.lineStart(0)) * way > 0)
            assertTrue((l.lineStart(1) - l.lineEnd(0)) * way > 0)
            assertEquals(if (rtl) 11 else 1069, l.lineEnd(1))
        }
        // a full row stands alone, and a part keeps the room of its date
        assertEquals(2, WallLayout.build(aspects(4), intArrayOf(0, 3, 4), 1080, s).rowCount)
        assertEquals(2, WallLayout.build(aspects(2), intArrayOf(0, 1, 2), 1080, LevelSpec(3, 8, 11, 121, share = 2)).rowCount)
        assertEquals(1, WallLayout.build(aspects(2), intArrayOf(0, 1, 2), 1080, LevelSpec(5, 6, 11, 121, share = 2)).rowCount)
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
