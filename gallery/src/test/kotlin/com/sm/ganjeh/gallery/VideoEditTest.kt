package com.sm.ganjeh.gallery

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoEditTest {
    private val wide = IntSize(1920, 1080)

    @Test fun mirrorAndTurnsKeepTheSelectedContent() {
        val take = Take(100, 1100, cut = Cut(-300f, 100f, 800f, 600f), ratio = 4f / 3, speed = 2f)
        val mirror = take.mirror()
        assertTrue(mirror.flip)
        assertEquals(Cut(300f, 100f, 800f, 600f), mirror.cut)
        assertEquals(take, mirror.mirror())
        val turn = mirror.turn()
        assertEquals(3, turn.turns)
        assertEquals(.75f, turn.ratio, .0001f)
        assertEquals(Cut(-100f, 300f, 600f, 800f), turn.cut)
        assertEquals(mirror.cut, turn.turn().turn().turn().cut)
        assertEquals(Take(100, 1100, speed = 2f), turn.unframed())
    }

    @Test fun onlyRealEditsNeedSaving() {
        val original = Take(0, 1000)
        assertFalse(original.changed(1000))
        assertFalse(original.shaped(16f / 9, wide).changed(1000))
        assertFalse(original.turn().turn().turn().turn().mirror().mirror().changed(1000))
        for (edit in listOf(
            original.copy(from = 10), original.copy(to = 950), original.turn(), original.mirror(), original.copy(mute = true),
            original.shaped(1f, wide), original.copy(speed = .75f), original.copy(volume = 1.25f),
            original.copy(tone = Edits(look = 3)), original.copy(tone = Edits(contrast = .25f)),
        )) assertTrue("$edit", edit.changed(1000))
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

    @Test fun theWriterGetsTheEdgesOfTheCut() {
        assertNull(Take(0, 1000).edges(wide))
        val e = Take(0, 1000, cut = Cut(-480f, 270f, 960f, 540f)).edges(wide)!!
        for ((i, x) in listOf(-1f, 0f, -1f, 0f).withIndex()) assertEquals("side $i", x, e[i], 1e-5f)
        // after a quarter turn the sides are the other ones
        val t = Take(0, 1000, turns = 1, cut = Cut(0f, -480f, 1080f, 960f)).edges(wide)!!
        for ((i, x) in listOf(-1f, 1f, 0f, 1f).withIndex()) assertEquals("side $i", x, t[i], 1e-5f)
    }

    @Test fun aLighterCopyIsNamedByItsShortSideAndNeverGrows() {
        val take = Take(0, 1000)
        assertEquals(wide, take.output(wide, 0))
        assertEquals(wide, take.output(wide, 1080))
        assertEquals(IntSize(1280, 720), take.output(wide, 720))
        assertEquals(IntSize(720, 1280), take.turn().output(wide, 720))
        assertEquals(IntSize(480, 480), take.shaped(1f, wide).output(wide, 480))
        assertEquals(IntSize(1920, 540), take.copy(cut = Cut(0f, 0f, 1920f, 540f)).output(wide, 720))
        assertEquals(listOf(720, 480), take.caps(wide))
        assertEquals(listOf(1080, 720, 480), take.caps(IntSize(2160, 3840)))
        assertEquals(emptyList<Int>(), take.caps(IntSize(640, 480)))
    }

    @Test fun glAppliesTheSameChannelMixAndOffsetsAsTheTexture() {
        val pixel = floatArrayOf(170f, 43f, 94f)
        for (look in Looks.all.indices) {
            val preview = Edits(light = .2f, contrast = -.3f, saturation = .6f, warmth = .4f, look = look, strength = .8f).colours()
            val gl = glMatrix(preview)
            for (i in 0..2) {
                var expected = preview[i * 5 + 4]
                var actual = gl[12 + i] * 255f
                for (j in 0..2) {
                    expected += preview[i * 5 + j] * pixel[j]
                    actual += gl[4 * j + i] * pixel[j]
                }
                assertEquals(expected, actual, .001f)
            }
        }
    }
}
