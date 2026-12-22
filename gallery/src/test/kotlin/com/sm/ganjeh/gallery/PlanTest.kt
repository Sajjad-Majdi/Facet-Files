package com.sm.ganjeh.gallery

import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.Jalali
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.TimeZone

class PlanTest {
    private val zone = TimeZone.getDefault()

    @Before fun utc() { TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tehran")) }
    @After fun back() { TimeZone.setDefault(zone); Fmt.fa = true }

    /** noon of a Persian date */
    private fun at(y: Int, m: Int, d: Int, hour: Int = 12) = Jalali.toEpochDay(y, m, d) * 86_400_000L + hour * 3_600_000L
    private fun pic(id: Long, time: Long) = Pic(id, "/a", "$id.jpg", time, time, 1, 400, 300, -1, false)
    private fun make(l: List<Pic>, dated: Boolean = true, before: Plan? = null) = Plan.make(l, dated, 1080, 2.75f, before)

    private val list = listOf(
        pic(9, at(1404, 1, 2)), pic(8, at(1404, 1, 1)), pic(7, at(1403, 12, 30)), pic(6, at(1403, 12, 30, 8)), pic(5, at(1403, 12, 1)), pic(4, at(1402, 5, 5)),
    )

    @Test fun groupsFollowThePersianCalendar() {
        Fmt.fa = true
        val p = make(list)
        assertEquals("days", listOf(0, 1, 2, 4, 5, 6), p.level(Level.DAY).groups.toList())
        assertEquals("months: Farvardin, Esfand, Mordad", listOf(0, 2, 5, 6), p.level(Level.MONTH).groups.toList())
        assertEquals("years", listOf(0, 2, 5, 6), p.level(Level.YEAR).groups.toList())
        assertTrue(p.title(Level.YEAR, 1).contains("۱۴۰۳"))
        assertTrue(p.title(Level.MONTH, 1).contains("اسفند"))
    }

    @Test fun groupsFollowTheOtherCalendar() {
        Fmt.fa = false
        // 21 and 22 March 2025, 20 March, 20 February, July 2023
        val p = make(list)
        assertEquals(listOf(0, 4, 5, 6), p.level(Level.MONTH).groups.toList())
        assertEquals(listOf(0, 5, 6), p.level(Level.YEAR).groups.toList())
    }

    @Test fun oldAndNewPlacesOfAChangedList() {
        val a = make(list)
        assertNull(a.was)
        val next = listOf(pic(10, at(1404, 1, 3))) + list.filter { it.id != 7L }
        val b = make(next, before = a)
        assertEquals(listOf(-1, 0, 1, 3, 4, 5), b.was!!.toList())
        assertEquals(listOf(1, 2, -1, 3, 4, 5), b.now!!.toList())
        assertNull("the same list has nothing to move", make(list, before = make(list).let { Plan.make(it.items, true, 1080, 2.75f, null) }).was)
    }

    @Test fun plainGridHasNoDates() {
        val p = make(list, dated = false)
        for (l in (0..Level.LAST).map(p::level)) { assertEquals(1, l.groupCount); assertEquals(0, l.spec.head) }
        val none = make(emptyList())
        assertTrue((0..Level.LAST).all { none.level(it).height == 0 })
    }

    @Test fun theStepsBetweenThreeAndEleven() {
        val p = make(list)
        assertEquals(listOf(0, 3, 4, 5, 6, 8, 11), (0..Level.LAST).map { p.level(it).spec.cols })
        val day = p.level(Level.DAY).groups
        for (l in 1..3) assertTrue("days in $l", p.level(l).groups === day)
        for (l in 4..5) { assertTrue("months in $l", p.level(l).groups === p.months); assertEquals(p.title(Level.MONTH, 1), p.title(l, 1)) }
        assertTrue(p.level(Level.YEAR).groups === p.years)
        for (i in list.indices) assertEquals(p.level(Level.MONTH).groupOf(i), p.monthOf(i))
        // every width: each level has more cells than the one before
        for (w in listOf(720, 1080, 1440, 2400, 2960)) Plan.make(list, true, w, 2.75f, null).let { q -> for (l in 2..Level.LAST) assertTrue(q.level(l).spec.cols > q.level(l - 1).spec.cols) }
    }

    @Test fun levelsAreMadeWhenAsked() {
        val p = Plan.make(list, true, 1080, 2.75f, null, Level.MONTH)
        assertEquals(listOf(Level.MONTH), (0..Level.LAST).filter(p::has))
        p.level(Level.YEAR); p.level(5); p.keep(4, 5)
        assertEquals(listOf(4, 5), (0..Level.LAST).filter(p::has))
    }

    @Test fun aLevelOfTheOldFour() {
        assertEquals(listOf(Level.WHOLE, Level.DAY, Level.MONTH, Level.YEAR), (0..3).map(Level::ofOld))
        assertEquals(Level.DAY, Level.ofOld(99))
        assertEquals("the menu knows each of the new ones", listOf(Level.WHOLE, Level.DAY, Level.DAY, Level.DAY, Level.MONTH, Level.MONTH, Level.YEAR), (0..Level.LAST).map(Level::kind))
    }
}
