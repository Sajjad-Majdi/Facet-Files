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
    /** Decodes all that [ex] still gives. [step] hears the time of what goes in, [out] gets 16 bit sound with its rate, channels and time. */
    fun decode(ex: MediaExtractorCompat, f: Format, step: (Long) -> Unit, out: (ByteBuffer, Int, Int, Long) -> Unit) {
        if (!FfmpegLibrary.isAvailable() || !FfmpegLibrary.supportsFormat(f.sampleMimeType!!)) error("no decoder for ${f.sampleMimeType}")
        val d = FfmpegAudioDecoder(f, 16, 16, maxOf(f.maxInputSize, 1 shl 14), false)
        try {
            var end = false
            var idle = 0
            while (true) {
                while (!end) {
                    val b = d.dequeueInputBuffer() ?: break
                    val size = ex.sampleSize
                    if (size < 0) { b.addFlag(C.BUFFER_FLAG_END_OF_STREAM); end = true } else {
                        b.ensureSpaceForWrite(size.toInt())
                        val data = b.data!!
                        val n = ex.readSampleData(data, 0)
                        data.position(0); data.limit(n.coerceAtLeast(0))
                        b.timeUs = ex.sampleTime.coerceAtLeast(0)
                        step(b.timeUs)
                        ex.advance()
                    }
                    d.queueInputBuffer(b)
                }
                val o = d.dequeueOutputBuffer()
                if (o == null) { if (++idle > 8000) error("the decoder stands still"); Thread.sleep(1); continue }
                idle = 0
                val last = o.isEndOfStream
                val data = o.data
                if (!last && data != null && data.hasRemaining() && d.channelCount > 0) out(data, d.sampleRate, d.channelCount, o.timeUs)
                o.release()
                if (last) return
            }
        } finally { d.release() }
    }
}
