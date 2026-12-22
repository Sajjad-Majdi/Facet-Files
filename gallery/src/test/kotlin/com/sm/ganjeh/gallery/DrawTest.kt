package com.sm.ganjeh.gallery

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.CoroutineContext

class DrawTest {
    private val w = 4000
    private val h = 3000

    private fun same(a: Offset, x: Float, y: Float) { assertEquals(x, a.x, .6f); assertEquals(y, a.y, .6f) }

    /** Animations never run here: only what is decided at once counts. */
    private object Never : CoroutineDispatcher() { override fun dispatch(context: CoroutineContext, block: Runnable) = Unit }

    private fun work(): Work {
        val u = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        val b = u.javaClass.getMethod("allocateInstance", Class::class.java).invoke(u, Bitmap::class.java) as Bitmap
        return Work(b, b, w, h, CoroutineScope(Never)).apply { areaW = 1000f; areaH = 1000f }
    }

    private fun line(vararg xy: Float, width: Float = 10f) = Ink(xy, width, 0, false)
    private fun Work.draw(m: Mark) { val e = now; slip(e.copy(marks = e.marks + m)); step(e) }

    @Test fun aPointOfTheScreenFindsItsPlaceOnThePhoto() {
        // the left top corner of the photo stands right top after a turn, and left top again when that is mirrored
        same(Edits().fromPhoto(0f, 0f, w, h), -2000f, -1500f)
        same(Edits(turns = 1).fromPhoto(0f, 0f, w, h), 1500f, -2000f)
        same(Edits(turns = 1, flip = true).fromPhoto(0f, 0f, w, h), -1500f, -2000f)
        same(Edits(angle = 90f).fromPhoto(0f, 0f, w, h), 1500f, -2000f)
        for (t in 0..3) for (f in listOf(false, true)) for (a in listOf(-45f, 0f, 12.5f)) {
            val e = Edits(turns = t, flip = f, angle = a)
            val c = e.fromPhoto(700f, 2600f, w, h)
            same(e.toPhoto(c.x, c.y, w, h), 700f, 2600f)
        }
    }

    @Test fun aMarkStaysOnItsPlaceThroughTurnMirrorAndCut() {
        val o = work()
        val box = IntSize(1000, 1000)
        same(o.spot(Offset(500f, 500f), box), 2000f, 1500f)
        same(o.spot(Offset(0f, 125f), box), 0f, 0f)
        // only a part is seen, four times larger
        o.live(Edits(cut = Cut(1000f, 500f, 1000f, 750f)))
        same(o.spot(Offset(500f, 500f), box), 3000f, 2000f)
        same(o.spot(Offset(0f, 125f), box), 2500f, 1625f)
        o.live(o.now.turn())
        same(o.spot(Offset(500f, 500f), box), 3000f, 2000f)
        o.live(o.now.mirror())
        same(o.spot(Offset(500f, 500f), box), 3000f, 2000f)
        val m = line(1f, 1f, 2f, 2f)
        val e = Edits(marks = listOf(m))
        assertTrue(e.turn().mirror().marks.single() === m)
        assertFalse("a drawing is something to save", e.plain)
    }

    @Test fun twoFingersKeepWhatIsUnderThem() {
        val o = work()
        val box = IntSize(1000, 1000)
        val at = Offset(300f, 400f)
        val p = o.spot(at, box)
        o.nudge(at + Offset(40f, -20f), Offset(40f, -20f), 3f, box)
        same(o.spot(at + Offset(40f, -20f), box), p.x, p.y)
        assertEquals(4000f / 3, o.view.w, .5f)
        val f = Cut(0f, 0f, 4000f, 3000f)
        assertEquals(Cut(1500f, 1125f, 1000f, 750f), Cut(1900f, 1400f, 1000f, 750f).within(f))
    }

    @Test fun oneStepForEachStroke() {
        val o = work()
        val a = line(0f, 0f, 9f, 9f)
        val b = line(50f, 50f, 90f, 90f)
        o.draw(a); o.draw(b)
        assertEquals(listOf(a, b), o.now.marks)
        assertEquals(2, o.past.size)
        o.back()
        assertEquals(listOf(a), o.now.marks)
        o.forth()
        assertEquals(listOf(a, b), o.now.marks)
        // rubbing out both in one go is one step
        val e = o.now
        o.now = e.copy(marks = listOf(b)); o.now = e.copy(marks = emptyList())
        o.step(e)
        assertEquals(3, o.past.size)
        o.back()
        assertEquals(listOf(a, b), o.now.marks)
        o.back(); o.back()
        assertTrue(o.now.plain && o.past.isEmpty())
        // a new stroke ends the way forward; nothing done is no step
        o.draw(b)
        assertTrue(o.future.isEmpty())
        o.step(o.now)
        assertEquals(1, o.past.size)
    }

    @Test fun theEraserTakesWhatItTouches() {
        val l = line(100f, 100f, 200f, 100f, 200f, 300f)
        assertTrue("crosses it between two points", l.hit(150f, 0f, 150f, 200f, 1f))
        assertTrue("near enough", l.hit(150f, 112f, 150f, 112f, 8f))
        assertFalse("inside its box but off the line", l.hit(130f, 250f, 130f, 250f, 20f))
        assertFalse(l.hit(500f, 0f, 500f, 400f, 20f))
        val dot = line(10f, 10f)
        assertTrue(dot.hit(0f, 12f, 30f, 12f, 1f))
        assertFalse(dot.hit(0f, 40f, 30f, 40f, 1f))
    }

    @Test fun aTiltedTextIsFoundAndStandsUpright() {
        assertTrue(inBox(100f, 190f, 100f, 100f, 90f, 100f, 20f))
        assertFalse(inBox(190f, 100f, 100f, 100f, 90f, 100f, 20f))
        for (t in 0..3) for (f in listOf(false, true)) {
            // one step along the words on the picture is one step to the right on screen (to the left inside a mirrored picture)
            val e = Edits(turns = t, flip = f, angle = 7f)
            val a = Math.toRadians(e.upright().toDouble())
            val p = e.fromPhoto(2000f, 1500f, w, h)
            val q = e.fromPhoto(2000f + 100 * kotlin.math.cos(a).toFloat(), 1500f + 100 * kotlin.math.sin(a).toFloat(), w, h)
            same(q - p, if (f) -100f else 100f, 0f)
        }
        assertEquals(90f, straight(91.5f, 0f), .001f)
        assertEquals(84f, straight(84f, 0f), .001f)
    }
}
