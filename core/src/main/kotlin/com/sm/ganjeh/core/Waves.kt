package com.sm.ganjeh.core

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Process
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** The loudness picture of a song, computed once and kept (200 bytes per song). */
object Waves {
    const val N = 200
    private val one = Executors.newSingleThreadExecutor { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "wave")
    }.asCoroutineDispatcher()

    private fun file(s: Song) = File(File(Core.app.cacheDir, "waves").apply { mkdirs() }, "${s.path.hashCode()}-${s.modified}-${s.size}")

    /** [N] values 0..1, or null when the file cannot be read. Cancellable. */
    suspend fun of(s: Song): FloatArray? = withContext(one) {
        val f = file(s)
        if (f.length() == N.toLong()) return@withContext f.readBytes().let { b -> FloatArray(N) { (b[it].toInt() and 255) / 255f } }
        val r = try {
            compute(s)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            warn("waveform", e); null
        } ?: return@withContext null
        runCatching { f.writeBytes(ByteArray(N) { (r[it] * 255).toInt().toByte() }) }
        r
    }

    /** Decodes short pieces spread over the song: about N * 3 packets instead of all of them. */
    private suspend fun compute(s: Song): FloatArray? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(Core.app, s.uri, null)
            val t = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") } ?: return null
            val fmt = ex.getTrackFormat(t)
            ex.selectTrack(t)
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else s.dur * 1000L
            if (durUs <= 0) return null
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(fmt, null, null, 0)
            codec.start()
            val sum = FloatArray(N)
            val cnt = IntArray(N)
            val info = MediaCodec.BufferInfo()
            // short songs are read whole, long ones in steps
            val step = durUs / N
            val hop = durUs > 90_000_000
            var inBin = -1
            var left = 0
            var end = false
            while (true) {
                coroutineContext.ensureActive()
                if (!end) {
                    val i = codec.dequeueInputBuffer(4000)
                    if (i >= 0) {
                        if (hop && left <= 0) {
                            inBin++
                            if (inBin < N) ex.seekTo(inBin * step + step / 2, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                            left = 5
                        }
                        val n = if (hop && inBin >= N) -1 else ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); end = true }
                        else { codec.queueInputBuffer(i, 0, n, ex.sampleTime.coerceAtLeast(0), 0); ex.advance(); left-- }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 4000)
                if (o >= 0) {
                    if (info.size > 0) {
                        val b = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                        val n = info.size / 2
                        var e = 0f
                        var k = 0
                        var i = 0
                        while (i < n) { val v = abs(b.get(i).toInt()) / 32768f; e += v * v; k++; i += 7 }
                        val bin = (info.presentationTimeUs * N / durUs).toInt().coerceIn(0, N - 1)
                        if (k > 0) { sum[bin] += sqrt(e / k); cnt[bin]++ }
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            var top = 0f
            var last = 0f
            for (i in 0 until N) {
                if (cnt[i] > 0) last = sum[i] / cnt[i]
                sum[i] = last
                top = max(top, last)
            }
            if (top <= 0f) return null
            for (i in 0 until N) sum[i] = (sum[i] / top).coerceIn(0f, 1f)
            return sum
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            ex.release()
        }
    }
}
