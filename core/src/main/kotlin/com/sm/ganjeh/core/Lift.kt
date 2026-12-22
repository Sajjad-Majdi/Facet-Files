package com.sm.ganjeh.core

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max

/**
 * Lifts sound over its own loudness, in the player itself: the loudness effect of Android is missing or does nothing on many phones. What would
 * go over the top is held down softly instead of being cut.
 */
class Lifter {
    /** 1 = as it is */
    @Volatile var gain = 1f

    /** the gain that is heard now: it glides to [gain], a jump would click */
    private var now = 1f

    /** how loud the last moments were */
    private var peak = 0f
    val idle get() = gain == 1f && now == 1f

    fun reset() { now = gain; peak = 0f }

    /** One moment of sound, one value per channel, -1..1. */
    fun frame(x: FloatArray, n: Int) {
        now += (gain - now) * .002f
        if (abs(gain - now) < 1e-3f) now = gain
        var m = 0f
        for (i in 0 until n) m = max(m, abs(x[i]))
        m *= now
        peak = max(m, peak * .9999f)
        val k = if (peak > TOP) now * TOP / peak else now
        for (i in 0 until n) x[i] *= k
    }

    companion object { const val TOP = .98f }
}

@OptIn(UnstableApi::class)
class LiftProcessor(private val lift: Lifter) : BaseAudioProcessor() {
    private var x = FloatArray(2)

    override fun onConfigure(f: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (f.encoding != C.ENCODING_PCM_16BIT && f.encoding != C.ENCODING_PCM_FLOAT) throw AudioProcessor.UnhandledAudioFormatException(f)
        return f
    }

    override fun queueInput(b: ByteBuffer) {
        // the sink asks with an empty buffer too, and that one is shared
        if (!b.hasRemaining()) return
        val out = replaceOutputBuffer(b.remaining())
        if (lift.idle) { out.put(b); out.flip(); return }
        val n = inputAudioFormat.channelCount
        if (x.size < n) x = FloatArray(n)
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) while (b.remaining() >= 2 * n) {
            for (i in 0 until n) x[i] = b.getShort() / 32768f
            lift.frame(x, n)
            for (i in 0 until n) out.putShort((x[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        } else while (b.remaining() >= 4 * n) {
            for (i in 0 until n) x[i] = b.getFloat()
            lift.frame(x, n)
            for (i in 0 until n) out.putFloat(x[i])
        }
        b.position(b.limit())
        out.flip()
    }
}

/** [renderers] whose sound goes through [lift]. */
@OptIn(UnstableApi::class)
fun renderers(lift: Lifter): DefaultRenderersFactory = object : DefaultRenderersFactory(Core.app) {
    override fun buildAudioSink(c: Context, float: Boolean, params: Boolean): AudioSink = DefaultAudioSink.Builder(c).setEnableFloatOutput(float).setAudioProcessors(arrayOf(LiftProcessor(lift))).build()
}.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON).setEnableDecoderFallback(true)
