package com.sm.ganjeh.gallery

import java.nio.ByteBuffer

/**
 * What the search model says of a photo for the albums "People" and "Documents" (Sajjad, 2026-12-26: from the model, once it is there).
 * [file] (assets/kinds.bin, made by tools/sense_kinds.py) holds what the model makes of words in three groups: kinds of papers, people, and
 * everything else. The group of the nearest word is the answer. On 409 test photos every one of 118 papers was found with one wrong among them;
 * PEOPLE found 131 of 171 without a wrong one (mostly small figures far away were missed); the rest needs a face that [Finds] saw (MAYBE).
 */
internal class SenseKinds(file: ByteArray) {
    private val head = ByteBuffer.wrap(file)
    private val sizes = IntArray(3) { head.get().toInt() }
    private val scale = head.float
    private val words = Array(sizes.sum()) { ByteArray(SenseNet.WIDE).also { b -> head.get(b) } }

    /** [v]: the 768 numbers of the photo, as [Sense] keeps them */
    fun of(v: ShortArray): Int {
        val best = FloatArray(3) { -1f }
        var at = 0
        for (g in 0..2) repeat(sizes[g]) {
            val w = words[at++]
            var sum = 0
            for (i in w.indices) sum += w[i] * v[i]
            best[g] = maxOf(best[g], sum * scale / Short.MAX_VALUE)
        }
        val (paper, person, other) = best
        return when {
            paper > maxOf(person, other) -> DOC
            person > maxOf(paper, other) - ALMOST -> PEOPLE
            person > maxOf(paper, other) - NEAR -> MAYBE
            else -> NONE
        }
    }

    companion object {
        const val NONE = 0
        const val DOC = 1
        const val PEOPLE = 2
        /** people, if there is a face */
        const val MAYBE = 3
        private const val ALMOST = .01f
        private const val NEAR = .06f
    }
}
