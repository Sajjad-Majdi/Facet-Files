package com.sm.ganjeh.core

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

class LifterTest {
    /** The loudest value of the last tenth of a second of [level] loud sound, lifted [gain] times. */
    private fun loud(level: Float, gain: Float): Float {
        val l = Lifter().apply { this.gain = gain }
        val x = FloatArray(2)
        var top = 0f
        for (i in 0 until 48_000) {
            x[0] = level * sin(2 * PI * 440 * i / 48_000).toFloat(); x[1] = -x[0]
            l.frame(x, 2)
            assertTrue("never over the top", abs(x[0]) <= Lifter.TOP + 1e-4f && x[0] == -x[1])
            if (i > 43_200) top = max(top, abs(x[0]))
        }
        return top
    }

    @Test fun quiet_sound_gets_its_full_lift() { assertEquals(.4f, loud(.05f, 8f), .005f); assertEquals(.05f, loud(.05f, 1f), .001f) }
    @Test fun loud_sound_stays_under_the_top() { assertTrue(loud(.9f, 8f) in .9f..Lifter.TOP + 1e-4f) }
    @Test fun nothing_to_do_costs_nothing() { val l = Lifter(); assertTrue(l.idle); l.gain = 2f; assertTrue(!l.idle); l.reset(); l.gain = 1f; repeat(9000) { l.frame(FloatArray(1), 1) }; assertTrue(l.idle) }

    /** The way the player drives it. */
    @Test fun in_the_player() {
        val l = Lifter()
        val p = LiftProcessor(l)
        p.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)); p.flush()
        assertTrue(p.isActive)
        p.queueInput(AudioProcessor.EMPTY_BUFFER); assertEquals(0, p.output.remaining())
        fun run(v: Short): ShortArray {
            val b = ByteBuffer.allocateDirect(4 * 20_000).order(ByteOrder.nativeOrder())
            repeat(40_000) { b.putShort(v) }
            b.flip(); p.queueInput(b); assertEquals(0, b.remaining())
            return p.output.order(ByteOrder.nativeOrder()).asShortBuffer().let { o -> ShortArray(o.remaining()).also { o.get(it) } }
        }
        run(1000).let { assertEquals(40_000, it.size); assertTrue(it.all { x -> x == 1000.toShort() }) }
        l.gain = 4f
        run(1000).let { assertEquals(40_000, it.size); assertEquals(4000f, it.last().toFloat(), 10f) }
        p.queueInput(AudioProcessor.EMPTY_BUFFER); p.queueEndOfStream(); p.output; assertTrue(p.isEnded)
    }
}
