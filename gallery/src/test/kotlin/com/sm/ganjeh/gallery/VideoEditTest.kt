package com.sm.ganjeh.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoEditTest {
    private fun same(a: Window, b: Window) {
        for ((x, y) in listOf(a.l to b.l, a.t to b.t, a.r to b.r, a.b to b.b)) assertEquals(x, y, 1e-5f)
    }

    @Test
    fun theFrameTurnsWithThePicture() {
        // the left upper part goes to the right upper part with a turn to the right
        same(Window(0f, 0f, .5f, .25f).turned(), Window(.75f, 0f, 1f, .5f))
        val w = Window(.1f, .2f, .7f, .9f)
        same(w.turned().turned().turned().turned(), w)
    }

    @Test
    fun aSideNeverCrossesItsOpposite() {
        val w = Window().pulled(-1, -1, 2f, 2f)
        same(w, Window(1f - Window.LEAST, 1f - Window.LEAST, 1f, 1f))
        same(Window().pulled(1, 0, -2f, .5f), Window(0f, 0f, Window.LEAST, 1f))
        assertTrue(Window().pulled(1, 1, 3f, 3f).whole)
    }
}
