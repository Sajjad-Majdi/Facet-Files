package com.sm.ganjeh.core

import android.media.MediaCodec
import android.media.MediaFormat
import androidx.annotation.OptIn
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.SoftSound
import androidx.media3.exoplayer.MediaExtractorCompat
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import com.sm.ganjeh.core.text.Align
import com.sm.ganjeh.core.text.SpeechWindow
import com.sm.ganjeh.core.text.Voice
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Listens to the sound of a film, faster than it plays, and tells where somebody speaks. */
@OptIn(UnstableApi::class)
object Speech {
    /**
     * Seeks directly to short windows centered at [centersSec] (each [windowSec] long) and extracts speech envelopes.
     * Keeps one extractor and one decoder open, skips silent/music windows adaptively using backup centers, and stops
     * as soon as [targetWindows] speech-rich windows have been gathered.
     * Returns null when seeking is unreliable so the caller can fall back to [of].
     */
    fun probe(
        path: String,
        track: Int,
        centersSec: DoubleArray,
        targetWindows: Int = 3,
        windowSec: Double = 25.0,
        durationSec: Double = 0.0,
        progress: (Float) -> Unit = {},
    ): List<SpeechWindow>? {
        if (centersSec.isEmpty() || targetWindows <= 0) return null
        val ex = MediaExtractorCompat(Core.app)
        var codec: MediaCodec? = null
        var soft: SoftSound.Session? = null
        try {
            ex.setDataSource(path)
            val sounds = (0 until ex.trackCount).filter { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            val t = sounds.getOrNull(track) ?: sounds.firstOrNull() ?: return null
            ex.selectTrack(t)
            val f = ex.getTrackFormat(t)
            val durUs = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else (durationSec * 1_000_000).toLong()
            val durS = if (durUs > 0) durUs / 1e6 else durationSec
            val windowUs = (windowSec * 1_000_000).toLong()
            val kind = MediaFormatUtil.createFormatFromMediaFormat(f)
            val c = MediaCodecUtil.getDecoderInfosSoftMatch(MediaCodecSelector.DEFAULT, kind, false, false).firstOrNull { it.isFormatSupported(Core.app, kind) }
            var outFormat: MediaFormat? = null
            if (c != null) {
                codec = MediaCodec.createByCodecName(c.name)
                f.setInteger(MediaFormat.KEY_PRIORITY, 1)
                codec.configure(f, null, null, 0)
                codec.start()
                outFormat = codec.outputFormat
            } else {
                soft = SoftSound.Session(kind)
            }
            val good = ArrayList<SpeechWindow>(targetWindows)
            val weak = ArrayList<SpeechWindow>(2)
            val skip = (0.3 / Align.BIN).toInt()
            val minActiveBins = (1.6 / Align.BIN).toInt()
            var decodedCount = 0
            for (center in centersSec) {
                if (good.size >= targetWindows) break
                val maxStart = if (durS > windowSec) durS - windowSec else 0.0
                val targetUs = ((center - windowSec * 0.5).coerceIn(0.0, maxStart) * 1_000_000).toLong()
                if (decodedCount > 0) {
                    codec?.flush()
                    soft?.flush()
                }
                ex.seekTo(targetUs, MediaExtractorCompat.SEEK_TO_PREVIOUS_SYNC)
                val actualUs = ex.sampleTime
                if (actualUs < 0) continue
                // Unindexed container where seekTo stayed near the start of the file.
                if (targetUs > 60_000_000L && actualUs < 5_000_000L) return null
                if (abs(actualUs - targetUs) > 120_000_000L) continue
                val endUs = actualUs + windowUs
                val ear = Ear(relative = true)
                var told = actualUs
                val baseDone = good.size.toFloat() / targetWindows
                val sliceWeight = (1f - baseDone) / (targetWindows - good.size).coerceAtLeast(1)
                val step = { us: Long ->
                    if (us - told > 1_000_000L) {
                        told = us
                        val frac = ((us - actualUs).toFloat() / windowUs).coerceIn(0f, 1f)
                        progress((baseDone + frac * sliceWeight).coerceIn(0f, 1f))
                    }
                }
                if (codec != null) {
                    outFormat = decodeWindow(ex, codec, outFormat ?: codec.outputFormat, ear, step, endUs)
                } else {
                    soft!!.decode(ex, step, ear::hear, endUs)
                }
                decodedCount++
                val raw = ear.voice?.finish() ?: continue
                if (ear.originUs < 0L || raw.size <= skip + 50) continue
                val startSec = ear.originUs / 1e6 + skip * Align.BIN
                if (good.any { abs(it.startSec - startSec) < windowSec * 0.5 } || weak.any { abs(it.startSec - startSec) < windowSec * 0.5 }) continue
                val speech = raw.copyOfRange(skip, raw.size)
                var activeBins = 0
                for (v in speech) if (v > 0.08f) activeBins++
                val win = SpeechWindow(startSec, speech)
                if (activeBins >= minActiveBins) {
                    good.add(win)
                    progress((good.size.toFloat() / targetWindows).coerceIn(0f, 1f))
                } else if (activeBins >= 15) {
                    weak.add(win)
                }
            }
            val result = if (good.size >= targetWindows) good else (good + weak).take(targetWindows + 1)
            return result.takeIf { it.isNotEmpty() }
        } finally {
            soft?.close()
            codec?.release()
            ex.release()
        }
    }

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
            val ear = Ear(relative = false)
            var told = 0L
            val step = { us: Long -> if (us - told > 5_000_000) { told = us; progress(if (dur > 0) (us.toFloat() / dur).coerceIn(0f, 1f) else 0f) } }
            val kind = MediaFormatUtil.createFormatFromMediaFormat(f)
            val c = MediaCodecUtil.getDecoderInfosSoftMatch(MediaCodecSelector.DEFAULT, kind, false, false).firstOrNull { it.isFormatSupported(Core.app, kind) }
            if (c != null) decode(ex, MediaCodec.createByCodecName(c.name), f, ear, step) else SoftSound.decode(ex, kind, step, ear::hear)
            return ear.voice?.takeIf { it.size > 500 }?.finish()
        } finally { ex.release() }
    }

    /** Mixes to one channel and thins out to about 8 kHz: speech needs no more. */
    private class Ear(private val relative: Boolean) {
        var voice: Voice? = null
        var originUs = -1L
        private var rate = 0
        private var every = 1
        private var n = 0
        private var sum = 0f
        private var pcm = ShortArray(4096)

        fun hear(b: ByteBuffer, rate: Int, channels: Int, us: Long) {
            val s = b.order(ByteOrder.nativeOrder()).asShortBuffer()
            val totalShorts = s.remaining()
            if (totalShorts < channels) return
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
            if (relative) {
                if (originUs < 0L) originUs = us
                v.until(((us - originUs).coerceAtLeast(0L)) / 1e6)
            } else {
                v.until(us / 1e6)
            }
            if (pcm.size < totalShorts) pcm = ShortArray(totalShorts)
            s.get(pcm, 0, totalShorts)
            val buf = pcm
            val count = totalShorts / channels
            val ev = every
            val scale = 1f / (ev * 32768f)
            var acc = sum
            var cnt = n
            if (channels == 1) {
                for (i in 0 until count) {
                    acc += buf[i].toFloat()
                    if (++cnt == ev) { v.push(acc * scale); acc = 0f; cnt = 0 }
                }
            } else if (channels >= 6) {
                var a = 0
                for (i in 0 until count) {
                    acc += buf[a + 2] + .5f * (buf[a] + buf[a + 1])
                    a += channels
                    if (++cnt == ev) { v.push(acc * scale); acc = 0f; cnt = 0 }
                }
            } else {
                var a = 0
                for (i in 0 until count) {
                    acc += .5f * (buf[a] + buf[a + 1])
                    a += channels
                    if (++cnt == ev) { v.push(acc * scale); acc = 0f; cnt = 0 }
                }
            }
            sum = acc
            n = cnt
        }
    }

    private fun decodeWindow(ex: MediaExtractorCompat, codec: MediaCodec, initialOut: MediaFormat, ear: Ear, step: (Long) -> Unit, endUs: Long): MediaFormat {
        val info = MediaCodec.BufferInfo()
        var out = initialOut
        var end = false
        var sawInput = false
        var idle = 0
        while (true) {
            while (!end) {
                val i = codec.dequeueInputBuffer(0)
                if (i < 0) break
                val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                val at = ex.sampleTime
                if (n < 0 || (sawInput && at >= endUs)) {
                    codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    end = true
                } else {
                    val pts = at.coerceAtLeast(0)
                    codec.queueInputBuffer(i, 0, n, pts, 0)
                    sawInput = true
                    ex.advance()
                    step(pts)
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { out = codec.outputFormat; continue }
            if (o < 0) { if (++idle > 800) error("the decoder stands still"); continue }
            idle = 0
            val over = info.presentationTimeUs >= endUs
            if (info.size > 0 && !over) {
                val b = codec.getOutputBuffer(o)!!
                b.position(info.offset); b.limit(info.offset + info.size)
                ear.hear(b, out.getInteger(MediaFormat.KEY_SAMPLE_RATE), out.getInteger(MediaFormat.KEY_CHANNEL_COUNT), info.presentationTimeUs)
            }
            codec.releaseOutputBuffer(o, false)
            if (over || info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return out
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
