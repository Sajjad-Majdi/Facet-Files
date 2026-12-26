package com.sm.ganjeh.gallery

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun presetsUsePixelsAndClampTheCentre() {
        val wide = 16f / 9
        same(Window().fitted(1f, wide), Window(.21875f, 0f, .78125f, 1f))
        val edge = Window(.8f, .6f, 1f, .9f)
        same(edge.fitted(1f, wide), Window(.4375f, 0f, 1f, 1f))
        same(edge.fitted(0f, wide), edge)
        val portrait = Window().fitted(wide, 1f / wide)
        same(portrait.moved(2f, -2f), Window(0f, 0f, 1f, 81f / 256))
        same(portrait.moved(-2f, 2f), Window(0f, 1f - 81f / 256, 1f, 1f))
    }

    @Test fun resizingKeepsTheOppositeSideAndTheLockedRatio() {
        val w = Window(.25f, 0f, .75f, 1f)
        same(w.pulled(1, 0, -.25f, 0f, .5f), Window(.25f, .25f, .5f, .75f))
        same(w.pulled(-1, -1, 0f, .5f, .5f), Window(.5f, .5f, .75f, 1f))
        same(w.pulled(-1, -1, -4f, -2f, .5f), w)
        for (aspect in listOf(9f / 16, 1f, 16f / 9, 5f)) for (q in listOf(1f, 4f / 3, 3f / 4, 16f / 9, 9f / 16)) {
            val fitted = Window().fitted(q, aspect)
            for (x in -1..1) for (y in -1..1) for (d in listOf(-8f, -.03f, .1f, 8f)) {
                val a = fitted.pulled(x, y, d, -d, q / aspect)
                assertTrue("$a", a.l >= 0f && a.r <= 1f && a.t >= 0f && a.b <= 1f && a.width > 0f && a.height > 0f)
                assertEquals(q, aspect * a.width / a.height, 1e-5f)
            }
        }
    }

    @Test fun mirrorAndTurnsKeepTheSelectedContent() {
        val take = Take(100, 1100, window = Window(.1f, .2f, .6f, .8f), ratio = 4f / 3, speed = 2f)
        val mirror = take.mirror()
        assertTrue(mirror.flip)
        same(mirror.window, Window(.4f, .2f, .9f, .8f))
        same(mirror.mirror().window, take.window)
        val turn = mirror.turn()
        assertEquals(3, turn.turns)
        assertEquals(.75f, turn.ratio, .0001f)
        same(turn.window, Window(.2f, .4f, .8f, .9f))
        same(turn.turn().turn().turn().window, mirror.window)
        assertEquals(Take(100, 1100, speed = 2f), turn.resetTransform())
    }

    @Test fun onlyRealEditsNeedSaving() {
        val original = Take(0, 1000)
        val size = IntSize(1280, 720)
        assertFalse(original.changed(1000))
        assertFalse(original.withRatio(16f / 9, size).changed(1000))
        assertFalse(original.copy(cap = 1080).changed(1000, size))
        assertFalse(original.turn().turn().turn().turn().mirror().mirror().changed(1000))
        for (edit in listOf(
            original.copy(from = 10), original.copy(to = 950), original.turn(), original.mirror(), original.copy(mute = true),
            original.withRatio(1f, size), original.copy(speed = .75f), original.copy(volume = 1.25f), original.copy(cap = 480),
            original.copy(colour = VideoColour(VideoLook.COOL)), original.copy(colour = VideoColour(contrast = .25f)),
        )) assertTrue("$edit", edit.changed(1000, size))
    }

    @Test fun speedUsesOnlyTheTrimmedSpanAndGainCanExceedUnity() {
        val cut = Take(1500, 4500, volume = 1.8f)
        for ((speed, duration) in listOf(.5f to 6000L, .75f to 4000L, 1f to 3000L, 1.25f to 2400L, 1.5f to 2000L, 2f to 1500L)) {
            assertEquals(duration, cut.copy(speed = speed).duration)
            assertEquals(duration, cut.copy(speed = speed, mute = true).duration)
        }
        assertEquals(1.8f, cut.gain, 0f)
        assertEquals(0f, cut.copy(mute = true).gain, 0f)
        assertEquals(0f, cut.copy(volume = -1f).gain, 0f)
        assertEquals(2f, cut.copy(volume = 3f).gain, 0f)
    }

    @Test fun theHeightCapNeverEnlargesACrop() {
        val input = IntSize(1920, 1080)
        val take = Take(0, 1000)
        assertEquals(input, take.output(input))
        assertEquals(input, take.copy(cap = 1080).output(input))
        assertEquals(IntSize(1280, 720), take.copy(cap = 720).output(input))
        assertEquals(IntSize(405, 720), take.turn().copy(cap = 720).output(input))
        assertEquals(IntSize(1920, 540), take.copy(window = Window(0f, .25f, 1f, .75f), cap = 720).output(input))
        assertEquals(IntSize(480, 480), take.withRatio(1f, input).copy(cap = 480).output(input))
    }

    @Test fun glAppliesTheSameChannelMixAndOffsetsAsTheTexture() {
        val pixel = floatArrayOf(170f, 43f, 94f)
        for (look in VideoLook.entries) {
            val colour = VideoColour(look, brightness = .2f, contrast = -.3f, saturation = .6f)
            val preview = colour.matrix()
            val gl = colour.glMatrix()
            for (i in 0..2) {
                var expected = preview[i * 5 + 4]
                var actual = gl[12 + i] * 255f
                for (j in 0..2) {
                    expected += preview[i * 5 + j] * pixel[j]
                    actual += gl[4 * j + i] * pixel[j]
                }
                assertEquals(expected, actual, .0001f)
            }
        }
        assertTrue(VideoColour().matrix().contentEquals(Colours.ONE))
        val mono = VideoColour(VideoLook.MONO).glMatrix()
        for (i in 0..2) assertEquals(mono[4 * i], mono[4 * i + 2], 0f)
    }
}
