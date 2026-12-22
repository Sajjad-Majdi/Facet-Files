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
import kotlin.math.sqrt

/** The loudness picture of a song, computed once and kept (200 bytes per song). */
object Waves {
    const val N = 200

    /** places of a long song that are listened to: more than the bars a phone shows, half of the values kept */
    private const val PLACES = 100

    /** packets that are decoded for one bar of a long song */
    private const val PIECES = 5

    /** sound values that make one step of the loudness */
    private const val BLOCK = 1152
    private val one = Executors.newSingleThreadExecutor { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 5); r.run() }, "wave")
    }.asCoroutineDispatcher()

    private fun file(s: Song) = File(File(Core.app.cacheDir, "waves").apply { mkdirs() }, "${s.path.hashCode()}-${s.modified}-${s.size}")

    /** [N] values 0..1, or null when the file cannot be read. Cancellable. */
    suspend fun of(s: Song): FloatArray? = withContext(one) {
        val f = file(s)
        if (f.length() == N.toLong()) return@withContext f.readBytes().let { b -> FloatArray(N) { (b[it].toInt() and 255) / 255f } }
        val t0 = System.nanoTime()
        val r = try {
            compute(s).also { val ms = (System.nanoTime() - t0) / 1_000_000; if (ms > 2000) warn("waveform of ${s.dur / 1000} s took $ms ms") }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            warn("waveform", e); null
        } ?: return@withContext null
        runCatching { f.writeBytes(ByteArray(N) { (r[it] * 255).toInt().toByte() }) }
        r
    }

    /** Decodes short pieces spread over the song: about N * 5 packets instead of all of them. */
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
            val info = MediaCodec.BufferInfo()
            // short songs are read whole, long ones in short pieces, one per bar. The decoder gets the pieces as one stream and its own clock
            // runs on over the gaps, so the place in the song comes from the order of the sound, not from its time stamps.
            val hop = durUs > 40_000_000
            var pcm = ShortArray(0)
            var loud = FloatArray(4096)
            var blocks = 0
            var bin = -1
            var left = 0
            var end = false
            while (true) {
                coroutineContext.ensureActive()
                val i = if (end) -1 else codec.dequeueInputBuffer(1000)
                if (i >= 0) {
                    if (hop && left == 0 && ++bin < PLACES) { ex.seekTo(bin * (durUs / PLACES) + durUs / PLACES / 2, MediaExtractor.SEEK_TO_CLOSEST_SYNC); left = PIECES }
                    val n = if (hop && bin >= PLACES) -1 else ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); end = true }
                    else { codec.queueInputBuffer(i, 0, n, ex.sampleTime.coerceAtLeast(0), 0); ex.advance(); left-- }
                }
                val o = codec.dequeueOutputBuffer(info, if (end) 4000 else 0)
                if (o < 0) continue
                val n = info.size / 2
                if (n > 0) {
                    if (pcm.size < n) pcm = ShortArray(n)
                    val buf = codec.getOutputBuffer(o)!!
                    buf.position(info.offset)
                    buf.order(ByteOrder.nativeOrder()).asShortBuffer().get(pcm, 0, n)
                    var at = 0
                    while (at < n) {
                        val to = minOf(at + BLOCK, n)
                        var e = 0f
                        var k = 0
                        while (at < to) { val v = pcm[at] / 32768f; e += v * v; k++; at += 7 }
                        at = to
                        if (blocks == loud.size) loud = loud.copyOf(blocks * 2)
                        loud[blocks++] = sqrt(e / k)
                    }
                }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            if (blocks == 0) return null
            val r = FloatArray(N) { x ->
                val from = x * blocks / N
                val to = maxOf(from + 1, (x + 1) * blocks / N)
                var e = 0f
                for (y in from until to) e += loud[y]
                e / (to - from)
            }
            val top = r.max()
            if (top <= 0f) return null
            for (x in r.indices) r[x] = (r[x] / top).coerceIn(0f, 1f)
            return r
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            ex.release()
        }
    }
}
