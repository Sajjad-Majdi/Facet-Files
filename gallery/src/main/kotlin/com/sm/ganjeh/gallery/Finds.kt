package com.sm.ganjeh.gallery

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Process
import android.provider.MediaStore
import android.util.Size
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.warn
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.tensorflow.lite.Interpreter

/** What the albums "People" and "Documents" hold. [seen] of [of] photos were looked at. */
internal data class Kept(val faces: Set<Long> = emptySet(), val docs: Set<Long> = emptySet(), val seen: Int = 0, val of: Int = 0)

/**
 * Looks into the photos for faces and documents, on the phone and nowhere else. One after the other on a quiet thread, the newest first;
 * what was seen is kept, so every photo is looked at once.
 */
internal object Finds {
    private const val FACE = 1
    private const val DOC = 2
    private const val FORMAT = 1

    private class Seen(val modified: Long, val flags: Int)

    private val _found = MutableStateFlow(Kept())
    val found: StateFlow<Kept> get() = _found

    private val quiet = Executors.newSingleThreadExecutor { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "finds") }.asCoroutineDispatcher()
    private val file by lazy { File(Core.app.noBackupFilesDir, "finds.bin") }
    private var seen: HashMap<Long, Seen>? = null
    private var job: Job? = null

    /** The photos that are there now; screenshots and videos are no matter. */
    @Volatile private var wanted = emptyList<Pic>()

    @Synchronized
    fun wake(pics: List<Pic>) {
        wanted = pics
        if (job?.isActive == true) return
        job = Core.scope.launch(quiet) { runCatching { work() }.onFailure { warn("finds", it) } }
    }

    private fun work() {
        val kept = seen ?: read().also { seen = it }
        var eye: Eye? = null
        try {
            do {
                val pics = wanted
                val l = pics.filter { !it.isVideo && it.id > 0 && !it.isShot }
                val todo = l.filter { kept[it.id]?.modified != it.modified }
                var done = l.size - todo.size
                publish(l, kept, done)
                var told = System.currentTimeMillis()
                var fresh = 0
                for (p in todo) {
                    val e = eye ?: Eye().also { eye = it }
                    // a picture that cannot be read is noted too: it is not tried again until it changes
                    val flags = runCatching { e.look(p) }.onFailure { warn("finds " + p.name, it) }.getOrDefault(0)
                    kept[p.id] = Seen(p.modified, flags)
                    done++
                    if (++fresh % 100 == 0) write(kept)
                    if (System.currentTimeMillis() - told > 2000) { publish(l, kept, done); told = System.currentTimeMillis() }
                    if (wanted !== pics) break
                }
                if (fresh > 0) write(kept)
                publish(l, kept, done)
            } while (wanted !== pics)
        } finally { eye?.close() }
    }

    private fun publish(l: List<Pic>, kept: Map<Long, Seen>, done: Int) {
        val faces = HashSet<Long>()
        val docs = HashSet<Long>()
        for (p in l) {
            val f = kept[p.id]?.flags ?: continue
            if (f and FACE != 0) faces.add(p.id)
            if (f and DOC != 0) docs.add(p.id)
        }
        _found.value = Kept(faces, docs, done, l.size)
    }

    private fun read(): HashMap<Long, Seen> {
        val out = HashMap<Long, Seen>()
        runCatching {
            DataInputStream(file.inputStream().buffered()).use { s ->
                if (s.readInt() != FORMAT) return out
                repeat(s.readInt()) { out[s.readLong()] = Seen(s.readLong(), s.readByte().toInt()) }
            }
        }.onFailure { if (file.exists()) warn("finds cache", it) }
        return out
    }

    private fun write(m: Map<Long, Seen>) = runCatching {
        val new = File(file.path + ".new")
        DataOutputStream(new.outputStream().buffered()).use { s ->
            s.writeInt(FORMAT)
            s.writeInt(m.size)
            for ((id, v) in m) { s.writeLong(id); s.writeLong(v.modified); s.writeByte(v.flags) }
        }
        check(new.renameTo(file))
    }.onFailure { warn("finds cache", it) }

    /** The face model (BlazeFace, full range, of MediaPipe) and its buffers; lives for one round. */
    private class Eye {
        private val side = 192
        private val model = Core.app.assets.open("face.tflite").use { it.readBytes() }.let { b -> ByteBuffer.allocateDirect(b.size).order(ByteOrder.nativeOrder()).put(b) }
        private val net = Interpreter(model, Interpreter.Options().setNumThreads(2))
        private val scores = (0 until net.outputTensorCount).first { net.getOutputTensor(it).shape().last() == 1 }
        private val out = (0 until net.outputTensorCount).associateWith { ByteBuffer.allocateDirect(net.getOutputTensor(it).numBytes()).order(ByteOrder.nativeOrder()) }
        private val input = ByteBuffer.allocateDirect(side * side * 3 * 4).order(ByteOrder.nativeOrder())
        private val square = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        private val px = IntArray(side * side)
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        fun look(p: Pic): Int {
            val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, p.id)
            val got = Core.app.contentResolver.loadThumbnail(uri, Size(512, 512), null)
            val b = if (got.config == Bitmap.Config.ARGB_8888) got else got.copy(Bitmap.Config.ARGB_8888, false).also { got.recycle() }
            try {
                return (if (face(b)) FACE else 0) or (if (doc(b)) DOC else 0)
            } finally { b.recycle() }
        }

        /** The whole picture first, then its four corners: small faces of a group are found there. */
        private fun face(b: Bitmap): Boolean {
            if (sees(b, Rect(0, 0, b.width, b.height))) return true
            val w = b.width * 3 / 5
            val h = b.height * 3 / 5
            if (w < 64 || h < 64) return false
            return listOf(0 to 0, b.width - w to 0, 0 to b.height - h, b.width - w to b.height - h).any { (x, y) -> sees(b, Rect(x, y, x + w, y + h)) }
        }

        private fun sees(b: Bitmap, part: Rect): Boolean {
            val k = side.toFloat() / max(part.width(), part.height())
            val w = (part.width() * k).roundToInt()
            val h = (part.height() * k).roundToInt()
            Canvas(square).run {
                drawColor(Color.BLACK)
                drawBitmap(b, part, Rect((side - w) / 2, (side - h) / 2, (side - w) / 2 + w, (side - h) / 2 + h), paint)
            }
            square.getPixels(px, 0, side, 0, 0, side, side)
            input.rewind()
            for (c in px) {
                input.putFloat((c shr 16 and 255) / 127.5f - 1f)
                input.putFloat((c shr 8 and 255) / 127.5f - 1f)
                input.putFloat((c and 255) / 127.5f - 1f)
            }
            input.rewind()
            out.values.forEach { it.rewind() }
            net.runForMultipleInputsOutputs(arrayOf<Any>(input), HashMap<Int, Any>(out))
            val s = out.getValue(scores).also { it.rewind() }.asFloatBuffer()
            while (s.hasRemaining()) if (1f / (1f + exp(-s.get())) > SURE) return true
            return false
        }

        private fun doc(b: Bitmap): Boolean {
            val k = DOC_SIDE.toFloat() / max(b.width, b.height)
            val s = if (k < 1f) Bitmap.createScaledBitmap(b, max(1, (b.width * k).roundToInt()), max(1, (b.height * k).roundToInt()), true) else b
            val p = IntArray(s.width * s.height)
            s.getPixels(p, 0, s.width, 0, 0, s.width, s.height)
            return docLike(p, s.width, s.height).also { if (s !== b) s.recycle() }
        }

        fun close() { net.close(); square.recycle() }
    }

    /** how sure the model has to be */
    private const val SURE = .7f
}
