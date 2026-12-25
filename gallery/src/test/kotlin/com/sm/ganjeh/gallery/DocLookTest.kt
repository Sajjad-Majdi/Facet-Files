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
}
