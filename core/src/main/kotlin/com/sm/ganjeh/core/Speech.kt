package com.sm.ganjeh.core

import android.media.MediaCodec
import android.media.MediaFormat
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.SoftSound
import androidx.media3.exoplayer.MediaExtractorCompat
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import com.sm.ganjeh.core.text.Voice
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Listens to the whole sound of a film, faster than it plays, and tells where somebody speaks. */
@OptIn(UnstableApi::class)
object Speech {
    /**
     * The speech track of the [track]th sound of [path], see [Voice]. Null when the sound cannot be read. [progress] gets 0..1 and may throw
     * to end the work. Slow: a thread of its own.
     */
    fun of(path: String, track: Int, progress: (Float) -> Unit): FloatArray? {
        val ex = MediaExtractorCompat(Core.app)
        try {
            ex.setDataSource(path)
            val sounds = (0 until ex.trackCount).filter { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            val t = sounds.getOrNull(track) ?: sounds.firstOrNull() ?: return null
            ex.selectTrack(t)
            val f = ex.getTrackFormat(t)
            val dur = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else 0
            val ear = Ear()
            var told = 0L
            val step = { us: Long -> if (us - told > 5_000_000) { told = us; progress(if (dur > 0) (us.toFloat() / dur).coerceIn(0f, 1f) else 0f) } }
            val kind = MediaFormatUtil.createFormatFromMediaFormat(f)
            val c = MediaCodecUtil.getDecoderInfosSoftMatch(MediaCodecSelector.DEFAULT, kind, false, false).firstOrNull { it.isFormatSupported(Core.app, kind) }
            if (c != null) decode(ex, MediaCodec.createByCodecName(c.name), f, ear, step) else SoftSound.decode(ex, kind, step, ear::hear)
            return ear.voice?.takeIf { it.size > 500 }?.finish()
        } finally { ex.release() }
    }

    /** Mixes to one channel and thins out to about 8 kHz: speech needs no more. */
    private class Ear {
        var voice: Voice? = null
        private var rate = 0
        private var every = 1
        private var n = 0
        private var sum = 0f

        fun hear(b: ByteBuffer, rate: Int, channels: Int, us: Long) {
            val s = b.order(ByteOrder.nativeOrder()).asShortBuffer()
            var v = voice
            if (v == null) {
                this.rate = rate
                every = (rate / 8000).coerceAtLeast(1)
                // counted in the samples that come in: the rate stays exact
                v = Voice(rate / every.coerceAtLeast(1)).takeIf { rate % every == 0 } ?: run { every = 1; Voice(rate) }
                voice = v
            }
            // some decoders tell their true rate only later; a track never changes it in the middle
            if (rate != this.rate) return
            v.until(us / 1e6)
            val count = s.remaining() / channels
            for (i in 0 until count) {
                val a = i * channels
                // speech stands in the middle channel
                val x = when {
                    channels == 1 -> s[a].toFloat()
                    channels >= 6 -> s[a + 2] + .5f * (s[a] + s[a + 1])
                    else -> .5f * (s[a] + s[a + 1])
                }
                sum += x
                if (++n == every) { v.push(sum / (every * 32768f)); sum = 0f; n = 0 }
            }
        }
    }

    private fun decode(ex: MediaExtractorCompat, codec: MediaCodec, f: MediaFormat, ear: Ear, step: (Long) -> Unit) {
        try {
            f.setInteger(MediaFormat.KEY_PRIORITY, 1)
            codec.configure(f, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var out = codec.outputFormat
            var end = false
            var idle = 0
            while (true) {
                while (!end) {
                    val i = codec.dequeueInputBuffer(0)
                    if (i < 0) break
                    val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); end = true }
                    else { val at = ex.sampleTime.coerceAtLeast(0); codec.queueInputBuffer(i, 0, n, at, 0); ex.advance(); step(at) }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) out = codec.outputFormat
                if (o < 0) { if (++idle > 800) error("the decoder stands still"); continue }
                idle = 0
                if (info.size > 0) {
                    val b = codec.getOutputBuffer(o)!!
                    b.position(info.offset); b.limit(info.offset + info.size)
                    ear.hear(b, out.getInteger(MediaFormat.KEY_SAMPLE_RATE), out.getInteger(MediaFormat.KEY_CHANNEL_COUNT), info.presentationTimeUs)
                }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally { codec.release() }
    }
}
