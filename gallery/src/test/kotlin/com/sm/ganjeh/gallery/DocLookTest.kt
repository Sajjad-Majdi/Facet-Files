package com.sm.ganjeh.gallery

import kotlin.random.Random
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocLookTest {
    private val w = 288
    private val h = 384
    private fun grey(v: Int) = -0x1000000 or (v shl 16) or (v shl 8) or v
    private fun picture(of: (x: Int, y: Int) -> Int) = IntArray(w * h) { of(it % w, it / w) }

    /** lines of short words: strokes of two pixels */
    private fun written(x: Int, y: Int) = x in 20 until w - 20 && y in 30 until h - 90 && y % 14 < 8 && x % 5 < 2 && x % 40 < 32

    @Test fun aPageOfWriting() = assertTrue(docLike(picture { x, y -> grey(if (written(x, y)) 30 else 232) }, w, h))

    @Test fun aPageWithAShadow() = assertTrue(docLike(picture { x, y -> grey((if (written(x, y)) 30 else 232) * (2 * w - x) / (2 * w)) }, w, h))

    @Test fun aBareWall() = assertFalse(docLike(picture { _, _ -> grey(214) }, w, h))

    @Test fun rubble() = Random(3).let { r -> assertFalse(docLike(picture { _, _ -> grey(r.nextInt(60, 256)) }, w, h)) }

    @Test fun somethingColoured() = assertFalse(docLike(picture { x, y -> if (written(x, y)) grey(30) else 0xFF30C050.toInt() }, w, h))

    private val carpet = Random(9)
    private fun colour(r: Int, g: Int, b: Int) = -0x1000000 or (r shl 16) or (g shl 8) or b

    /** a pale blue card with its photo at the left and lines of writing beside it, on a dark red carpet */
    private fun card(x: Int, y: Int): Int = when {
        x !in 20 until 268 || y !in 120 until 270 -> colour(carpet.nextInt(60, 140), carpet.nextInt(10, 50), carpet.nextInt(20, 60))
        x in 34 until 94 && y in 150 until 230 -> grey(90 + (x + y) % 60)
        x in 120 until 250 && y in 140 until 250 && y % 16 < 9 && x % 6 < 2 -> grey(40)
        else -> colour(196, 222, 236)
    }

    @Test fun theFaceOnACard() = assertTrue(writingBeside(picture(::card), w, h, 34, 150, 60, 80))

    @Test fun aFaceBeforeAWall() = assertFalse(writingBeside(picture { x, y -> grey(if (x in 120 until 180 && y in 150 until 230) 90 + (x + y) % 60 else 214) }, w, h, 120, 150, 60, 80))

    @Test fun aChartOnWhite() = assertTrue(drawnByComputer(picture { x, y -> if (x % 60 < 20 && y > 100 + x % 90) colour(30, 100, 200) else grey(255) }))

    @Test fun aPhotoOfAWall() = Random(5).let { r -> assertFalse(drawnByComputer(picture { x, _ -> colour(180 + x / 20 + r.nextInt(5), 170 + r.nextInt(5), 160 + r.nextInt(5)) })) }
}
