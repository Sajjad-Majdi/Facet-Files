package com.sm.ganjeh.core

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import kotlin.math.max
import kotlin.math.min

/**
 * One picture out of a film, for the films whose picture Android itself cannot make (above all x265 with 10 bits: its frame reader gives up
 * although the decoder can do it). Decodes only from the nearest key frame to the first picture. Slow: worker threads only.
 */
internal object FilmFrame {
    /** A picture whose short side is about [side], null = the phone cannot decode this film. */
    fun of(path: String, side: Int): Bitmap? {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: return null
            ex.selectTrack(track)
            val f = ex.getTrackFormat(track)
            val mime = f.getString(MediaFormat.KEY_MIME)!!
            val dur = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else 0
            // software decoders hand out plain pictures; those of the chip often only draw on a surface
            val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { c -> !c.isEncoder && !c.isAlias && c.supportedTypes.any { it.equals(mime, true) } }
            var dark: Bitmap? = null
            // 8 bits first; some decoders give a film with 10 bits only as P010
            val ways = all.sortedByDescending { it.isSoftwareOnly }.take(3).flatMap { c ->
                val p010 = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUVP010
                listOf(c to MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible) + if (p010 in c.getCapabilitiesForType(mime).colorFormats) listOf(c to p010) else emptyList()
            }
            for ((c, colour) in ways) {
                // a black picture says nothing: then one from another place
                for (part in longArrayOf(2, 4, 8)) {
                    ex.seekTo(dur / part, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    val b = try { decode(ex, f, c.name, colour, side) } catch (e: Exception) { warn("frame ${c.name} $colour", e); null } ?: break
                    if (b.second > 34) return b.first
                    if (dark == null) dark = b.first
                }
                if (dark != null) return dark
            }
            return null
        } catch (e: Exception) {
            warn("frame", e)
            return null
        } finally { ex.release() }
    }

    /** The first picture after the present place, and how bright it is (0..255). */
    private fun decode(ex: MediaExtractor, track: MediaFormat, name: String, colour: Int, side: Int): Pair<Bitmap, Int>? {
        val codec = MediaCodec.createByCodecName(name)
        try {
            val f = MediaFormat(track).apply { setInteger(MediaFormat.KEY_COLOR_FORMAT, colour) }
            codec.configure(f, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            val end = SystemClock.elapsedRealtime() + 5000
            var fed = false
            while (SystemClock.elapsedRealtime() < end) {
                if (!fed) {
                    val i = codec.dequeueInputBuffer(5000)
                    if (i >= 0) {
                        val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
                        else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 5000)
                if (o < 0) continue
                if (info.size > 0) {
                    val m = codec.getOutputImage(o) ?: return null
                    val turn = if (track.containsKey(MediaFormat.KEY_ROTATION)) track.getInteger(MediaFormat.KEY_ROTATION) else 0
                    return m.use { bitmap(it, side, turn) }
                }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return null
            }
            return null
        } finally { codec.release() }
    }

    private fun bitmap(m: Image, side: Int, turn: Int): Pair<Bitmap, Int>? {
        if (m.format != ImageFormat.YUV_420_888 && m.format != ImageFormat.YCBCR_P010) { warn("frame format ${m.format}"); return null }
        // 10 bits lie in the upper part of two bytes: the higher byte is all that a small picture needs
        val high = if (m.format == ImageFormat.YCBCR_P010) 1 else 0
        val r = m.cropRect
        // twice as fine as wanted, the filter makes it smooth
        val k = min(1f, 2f * side / min(r.width(), r.height()))
        val w = max(1, (r.width() * k).toInt())
        val h = max(1, (r.height() * k).toInt())
        val (y, u, v) = m.planes
        val yb = y.buffer; val ub = u.buffer; val vb = v.buffer
        val hd = r.height() >= 720
        val rv = if (hd) 1.793f else 1.596f
        val gu = if (hd) .213f else .392f
        val gv = if (hd) .533f else .813f
        val bu = if (hd) 2.112f else 2.017f
        val px = IntArray(w * h)
        var sum = 0L
        for (j in 0 until h) {
            val sy = r.top + (j / k).toInt().coerceAtMost(r.height() - 1)
            for (i in 0 until w) {
                val sx = r.left + (i / k).toInt().coerceAtMost(r.width() - 1)
                val l = yb.get(sy * y.rowStride + sx * y.pixelStride + high).toInt() and 255
                val cb = (ub.get(sy / 2 * u.rowStride + sx / 2 * u.pixelStride + high).toInt() and 255) - 128
                val cr = (vb.get(sy / 2 * v.rowStride + sx / 2 * v.pixelStride + high).toInt() and 255) - 128
                sum += l
                val a = 1.164f * (l - 16)
                val red = (a + rv * cr).toInt().coerceIn(0, 255)
                val green = (a - gu * cb - gv * cr).toInt().coerceIn(0, 255)
                val blue = (a + bu * cb).toInt().coerceIn(0, 255)
                px[j * w + i] = -0x1000000 or (red shl 16) or (green shl 8) or blue
            }
        }
        val b = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        val s = min(1f, side.toFloat() / min(w, h))
        val out = if (s == 1f && turn == 0) b else Bitmap.createBitmap(b, 0, 0, w, h, Matrix().apply { postScale(s, s); postRotate(turn.toFloat()) }, true)
        return out to (sum / px.size).toInt()
    }
}
