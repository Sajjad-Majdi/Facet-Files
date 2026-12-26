package com.sm.ganjeh.gallery

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Process
import android.provider.MediaStore
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.warn
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What the albums "People" and "Documents" hold. [seen] of [of] photos were looked at. */
internal data class Kept(val faces: Set<Long> = emptySet(), val docs: Set<Long> = emptySet(), val seen: Int = 0, val of: Int = 0)

/**
 * Looks into the photos for faces and documents, on the phone and nowhere else. One after the other on a quiet thread, the newest first;
 * what was seen is kept, so every photo is looked at once.
 */
internal object Finds {
    private const val FACE = 1
    private const val DOC = 2
    private const val FORMAT = 2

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

    /** Looks at one picture after the other; the face model (BlazeFace, full range, of MediaPipe) and its buffers live for one round. */
    private class Eye {
        private val side = FaceNet.SIDE
        private val net = FaceNet.open(Core.app.assets.open("face.net").use { it.readBytes() }).also { check(it != 0L) { "face.net" } }
        private val square = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        private val canvas = Canvas(square)
        private val px = IntArray(side * side)
        private val out = FloatArray(32 * 5)
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        fun look(p: Pic): Int {
            val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, p.id)
            val got = Core.app.contentResolver.loadThumbnail(uri, Size(512, 512), null)
            val b = if (got.config == Bitmap.Config.ARGB_8888) got else (got.copy(Bitmap.Config.ARGB_8888, false).also { got.recycle() } ?: return 0)
            try {
                val all = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
                // what a computer drew is neither a person nor a paper; a camera signs its photos
                if (drawnByComputer(all) && !fromCamera(uri)) return 0
                val long = max(b.width, b.height)
                val faces = candidates(b).filter { again(b, it) }
                val k = min(1f, DOC_SIDE.toFloat() / long)
                val s = if (k < 1f) Bitmap.createScaledBitmap(b, max(1, (b.width * k).roundToInt()), max(1, (b.height * k).roundToInt()), true) else b
                val small = IntArray(s.width * s.height).also { s.getPixels(it, 0, s.width, 0, 0, s.width, s.height) }
                val w = s.width
                val h = s.height
                if (s !== b) s.recycle()
                // a face with writing beside it is the photo of a card: that is a document, not a person
                val card = faces.any { f -> f.width() < long * .3f && writingBeside(small, w, h, (f.left * k).toInt(), (f.top * k).toInt(), (f.width() * k).toInt(), (f.height() * k).toInt()) }
                if (card || docLike(small, w, h)) return DOC
                // one face that is large enough, or several smaller ones of a group
                val near = faces.any { max(it.width(), it.height()) >= long * .08f }
                return if (near || faces.count { max(it.width(), it.height()) >= long * .05f } >= 3) FACE else 0
            } finally { b.recycle() }
        }

        private fun fromCamera(uri: Uri) = runCatching {
            Core.app.contentResolver.openInputStream(uri)!!.use { !ExifInterface(it).getAttribute(ExifInterface.TAG_MAKE).isNullOrBlank() }
        }.getOrDefault(false)

        /** What may be a face: seen in the whole picture or, the small ones of a group, in one of its four corners. */
        private fun candidates(b: Bitmap): List<RectF> {
            val w = b.width * 3 / 5
            val h = b.height * 3 / 5
            val parts = listOf(Rect(0, 0, b.width, b.height)) + listOf(0 to 0, b.width - w to 0, 0 to b.height - h, b.width - w to b.height - h).map { (x, y) -> Rect(x, y, x + w, y + h) }
            return apart(parts.filter { it.width() >= 64 && it.height() >= 64 }.flatMap { find(b, it, MAYBE) }).take(MOST)
        }

        /** A closer look: what may be a face has to be one for sure when the picture is mostly it and its surroundings. */
        private fun again(b: Bitmap, f: RectF): Boolean {
            val half = max(f.width(), f.height()) * 2
            val part = Rect((f.centerX() - half).toInt(), (f.centerY() - half).toInt(), (f.centerX() + half).toInt(), (f.centerY() + half).toInt())
            if (!part.intersect(0, 0, b.width, b.height)) return false
            return find(b, part, SURE).any { abs(it.centerX() - f.centerX()) < f.width() / 2 + 4 && abs(it.centerY() - f.centerY()) < f.height() / 2 + 4 && it.width() > f.width() / 2 }
        }

        /** The faces in [part] of the picture, in pixels of the picture. */
        private fun find(b: Bitmap, part: Rect, least: Float): List<RectF> {
            val k = side.toFloat() / max(part.width(), part.height())
            val w = max(1, (part.width() * k).roundToInt())
            val h = max(1, (part.height() * k).roundToInt())
            val left = (side - w) / 2
            val top = (side - h) / 2
            canvas.run {
                drawColor(Color.BLACK)
                drawBitmap(b, part, Rect(left, top, left + w, top + h), paint)
            }
            square.getPixels(px, 0, side, 0, 0, side, side)
            return List(FaceNet.find(net, px, least, out)) { i ->
                val x = part.left + (out[i * 5 + 1] * side - left) / k
                val y = part.top + (out[i * 5 + 2] * side - top) / k
                val halfW = out[i * 5 + 3] * side / k / 2
                val halfH = out[i * 5 + 4] * side / k / 2
                RectF(x - halfW, y - halfH, x + halfW, y + halfH)
            }.let(::apart)
        }

        /** The net says one face several times; one of each is enough. */
        private fun apart(l: List<RectF>): List<RectF> {
            val out = ArrayList<RectF>()
            for (f in l.sortedByDescending { it.width() * it.height() }) if (out.none { it.contains(f.centerX(), f.centerY()) }) out.add(f)
            return out
        }

        fun close() { FaceNet.close(net); square.recycle() }
    }

    /** how sure the model has to be for a second look, and then to call it a face */
    private const val MAYBE = .5f
    private const val SURE = .7f

    /** faces of one picture that are looked at again */
    private const val MOST = 12
}
