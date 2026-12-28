package androidx.media3.decoder.ffmpeg

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.MediaExtractorCompat
import java.nio.ByteBuffer

/** The software sound decoder of the player (AC3, DTS …) without a player. It stands in this package because the decoder is closed to others. */
@OptIn(UnstableApi::class)
object SoftSound {
    /** Reusable software audio decoder session for multi-window probing without re-initializing FFmpeg on every seek. */
    class Session(f: Format) : AutoCloseable {
        private val d: FfmpegAudioDecoder

        init {
            if (!FfmpegLibrary.isAvailable() || !FfmpegLibrary.supportsFormat(f.sampleMimeType!!)) error("no decoder for ${f.sampleMimeType}")
            d = FfmpegAudioDecoder(f, 16, 16, maxOf(f.maxInputSize, 1 shl 14), false)
        }

        fun flush() = d.flush()

        fun decode(ex: MediaExtractorCompat, step: (Long) -> Unit, out: (ByteBuffer, Int, Int, Long) -> Unit, endUs: Long = Long.MAX_VALUE) {
            var end = false
            var sawInput = false
            var idle = 0
            while (true) {
                while (!end) {
                    val b = d.dequeueInputBuffer() ?: break
                    val size = ex.sampleSize
                    val sampleUs = ex.sampleTime
                    if (size < 0 || (sawInput && sampleUs >= endUs)) {
                        b.addFlag(C.BUFFER_FLAG_END_OF_STREAM)
                        end = true
                    } else {
                        b.ensureSpaceForWrite(size.toInt())
                        val data = b.data!!
                        val n = ex.readSampleData(data, 0)
                        data.position(0); data.limit(n.coerceAtLeast(0))
                        b.timeUs = sampleUs.coerceAtLeast(0)
                        sawInput = true
                        step(b.timeUs)
                        ex.advance()
                    }
                    d.queueInputBuffer(b)
                }
                val o = d.dequeueOutputBuffer()
                if (o == null) {
                    if (++idle > 8000) error("the decoder stands still")
                    if (idle <= 4) Thread.yield() else Thread.sleep(1)
                    continue
                }
                idle = 0
                val last = o.isEndOfStream
                val data = o.data
                val over = o.timeUs >= endUs
                if (!last && !over && data != null && data.hasRemaining() && d.channelCount > 0) out(data, d.sampleRate, d.channelCount, o.timeUs)
                o.release()
                if (last || over) return
            }
        }

        override fun close() = d.release()
    }

    /**
     * Decodes what [ex] gives up to [endUs]. [step] hears the time of what goes in, [out] gets 16 bit sound with its rate, channels and time.
     */
    fun decode(ex: MediaExtractorCompat, f: Format, step: (Long) -> Unit, out: (ByteBuffer, Int, Int, Long) -> Unit, endUs: Long = Long.MAX_VALUE) {
        Session(f).use { it.decode(ex, step, out, endUs) }
    }
}
