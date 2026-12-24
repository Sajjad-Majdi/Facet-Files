package com.sm.ganjeh.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReachTest {
    @Test fun aQuickPhoneGetsCloserAndASlowOneGoesFurther() {
        assertEquals(6_000, Reach.next(12_000, 20))
        assertEquals(6_000, Reach.next(6_000, 60))
        assertEquals(12_000, Reach.next(6_000, 300))
        assertEquals(480, Reach.next(120, 300))
        var r = Reach.START
        repeat(40) { r = Reach.next(r, 10) }
        assertEquals(120, r)
    }

    @Test fun theEndOfADragStaysNearTheFinger() {
        assertEquals(5_000, Reach.end(12_000, 600_000))
        assertEquals(400, Reach.end(12_000, -1_000))
        assertEquals(120, Reach.end(120, 600_000))
        assertEquals(0, Reach.end(12_000, 0))
    }

    @Test fun aJumpAlwaysGoesItsWay() {
        for (by in listOf(10_000L, -10_000L, 30_000L)) assertTrue(Reach.hop(by) * 2 < kotlin.math.abs(by))
    }
}
