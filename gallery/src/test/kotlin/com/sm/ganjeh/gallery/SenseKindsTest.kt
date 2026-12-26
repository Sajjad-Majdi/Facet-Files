package com.sm.ganjeh.gallery

import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Test

class SenseKindsTest {
    /** Zebras on grass, a photo of a room or street, a girl who dances, a till receipt: as the model saw them. */
    @Test
    fun `a receipt is a paper and a dancer a person`() {
        val kinds = SenseKinds(File("src/main/assets/kinds.bin").readBytes())
        val all = ByteBuffer.wrap(javaClass.getResourceAsStream("/kinds-check.bin")!!.readBytes()).asShortBuffer()
        val got = List(4) { kinds.of(ShortArray(SenseNet.WIDE).also { all.get(it) }) }
        assertEquals(SenseKinds.NONE, got[0])
        assertEquals(SenseKinds.PEOPLE, got[2])
        assertEquals(SenseKinds.DOC, got[3])
    }
}
