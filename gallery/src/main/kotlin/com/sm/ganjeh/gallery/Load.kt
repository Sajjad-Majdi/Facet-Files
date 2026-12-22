package com.sm.ganjeh.gallery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.view.animation.AnimationUtils
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.warn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A picture of another app: [Pic.dir] holds the start of a content link instead of a folder. */
internal val Pic.isLink get() = dir.startsWith("content:")
internal val Pic.link: Uri get() = if (isLink) Uri.parse(path) else Uri.fromFile(File(path))

/** The name the other app gives its link. Off the main thread. */
internal fun Pic.shownName(): String = runCatching {
    Core.app.contentResolver.query(link, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull() ?: name

/** Opens the bytes of a picture, file or link. */
internal fun Pic.open(): ParcelFileDescriptor =
    if (isLink) Core.app.contentResolver.openFileDescriptor(link, "r")!! else ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)

internal fun Pic.source(): ImageDecoder.Source = if (isLink) ImageDecoder.createSource(Core.app.contentResolver, link) else ImageDecoder.createSource(File(path))

@OptIn(ExperimentalCoroutinesApi::class)
internal object Lanes {
    /** whole pictures: the one on screen and its neighbours */
    val whole = Dispatchers.IO.limitedParallelism(2)
    val tiles = Dispatchers.IO.limitedParallelism(1)

    /** opening and letting go of films, in order */
    val film = Dispatchers.IO.limitedParallelism(1)
}

/** A decoded picture: [w] x [h] is its full size as seen, the bitmap may be smaller. */
internal class Big(val w: Int, val h: Int, val still: Bitmap?, val moving: AnimatedImageDrawable? = null) {
    companion object {
        /** Decodes for a screen of [sw] x [sh]. Very long pictures get more pixels, so that the first zoom is not mud. Null = broken. */
        fun load(pic: Pic, sw: Int, sh: Int): Big? = guarded(pic) {
            if (pic.isVideo) frame(pic, sw, sh) else image(pic) { w, h ->
                val fit = min(sw.toFloat() / w, sh.toFloat() / h)
                val fill = max(sw.toFloat() / w, sh.toFloat() / h)
                if (fill > fit * 2.4f) min(fill, min(sqrt(6e6f / w / h), 4096f / max(w, h))).coerceAtLeast(fit) else fit
            }
        }

        /** The whole picture with at most [pixels] pixels, for zooming into types that cannot be read in pieces. */
        fun large(pic: Pic, pixels: Float): Big? = guarded(pic) { image(pic) { w, h -> min(sqrt(pixels / w / h), 8192f / max(w, h)) } }

        private inline fun guarded(pic: Pic, f: () -> Big?): Big? = try { f() } catch (e: Exception) { warn("picture ${pic.name}", e); null } catch (e: OutOfMemoryError) { warn("picture ${pic.name}", e); null }

        private fun image(pic: Pic, scale: (Int, Int) -> Float): Big {
            var w = 0
            var h = 0
            val d = ImageDecoder.decodeDrawable(pic.source()) { d, info, _ ->
                w = info.size.width
                h = info.size.height
                val k = scale(w, h)
                if (k < 1f) d.setTargetSize(max(1, (w * k).toInt()), max(1, (h * k).toInt()))
                // half a picture is better than none
                d.setOnPartialImageListener { true }
            }
            return if (d is AnimatedImageDrawable) Big(w, h, null, d) else Big(w, h, (d as BitmapDrawable).bitmap)
        }

        private fun frame(pic: Pic, sw: Int, sh: Int): Big? = MediaMetadataRetriever().use { r ->
            pic.open().use { r.setDataSource(it.fileDescriptor) }
            val b = r.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, sw, sh) ?: return null
            Big(b.width, b.height, b.copy(Bitmap.Config.HARDWARE, false) ?: b)
        }
    }
}

/** Turns the stored pixels of a photo into the way it is seen. [w] x [h] = stored size. */
internal fun orient(o: Int, w: Float, h: Float): Matrix = Matrix().apply {
    when (o) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> { setScale(-1f, 1f); postTranslate(w, 0f) }
        ExifInterface.ORIENTATION_ROTATE_180 -> { setRotate(180f); postTranslate(w, h) }
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> { setScale(1f, -1f); postTranslate(0f, h) }
        ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> { setRotate(90f); postTranslate(h, 0f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f); postTranslate(h, w) }
        ExifInterface.ORIENTATION_ROTATE_270 -> { setRotate(270f); postTranslate(0f, w) }
    }
}

/** A picture that can be read piece by piece, whatever its size. [turn] = from the stored to the seen pixels. */
internal class Pieces private constructor(private val fd: ParcelFileDescriptor, private val dec: BitmapRegionDecoder, val orientation: Int) {
    /** stored size */
    val w = dec.width
    val h = dec.height
    val turn = orient(orientation, w.toFloat(), h.toFloat())

    @Synchronized
    fun read(r: Rect, sample: Int, soft: Boolean = false): Bitmap? = if (dec.isRecycled) null else dec.decodeRegion(r, BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = if (soft) Bitmap.Config.ARGB_8888 else Bitmap.Config.HARDWARE
    })

    @Synchronized
    fun close() { dec.recycle(); runCatching { fd.close() } }

    companion object {
        /** Null for types without pieces (animations, broken files). */
        fun open(pic: Pic): Pieces? {
            val fd = try { pic.open() } catch (e: Exception) { return null }
            return try {
                @Suppress("DEPRECATION") val d = BitmapRegionDecoder.newInstance(fd.fileDescriptor, false)!!
                // HEIF and AVIF come out turned already
                val turned = pic.name.substringAfterLast('.').lowercase() in setOf("heic", "heif", "avif")
                Pieces(fd, d, if (turned) 1 else pic.open().use { ExifInterface(it.fileDescriptor).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) })
            } catch (e: Exception) {
                runCatching { fd.close() }
                null
            }
        }
    }
}

/**
 * The sharp tiles of a zoomed picture. [draw] says which part is on screen and how large; a worker reads what is missing, the middle first.
 * At most [KEEP] tiles stay in memory.
 */
internal class Tiles(pic: Pic, scope: CoroutineScope, private val onNews: () -> Unit) {
    private class Tile(val b: Bitmap, val at: RectF, val sample: Int, val born: Long)

    /** key = sample, column, row; the oldest used goes first */
    private val map = object : LinkedHashMap<Long, Tile>(64, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Long, Tile>) = size > KEEP
    }
    @Volatile private var need = LongArray(0)
    private val signal = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var pieces: Pieces? = null

    /** this type cannot be read in pieces */
    @Volatile var failed = false
        private set
    private val back = Matrix()
    private val total = Matrix()
    private val view = RectF()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    init {
        scope.launch(Lanes.tiles) {
            val p = Pieces.open(pic)
            if (p == null) failed = true
            pieces = p
            Core.main.post(onNews)
            if (p != null) try {
                for (x in signal) while (true) {
                    val k = need.firstOrNull { synchronized(map) { !map.containsKey(it) } } ?: break
                    val s = (k ushr 48).toInt()
                    val z = SIZE * s
                    val c = (k ushr 24 and 0xFFFFFF).toInt()
                    val r = (k and 0xFFFFFF).toInt()
                    val at = Rect(c * z, r * z, min(p.w, (c + 1) * z), min(p.h, (r + 1) * z))
                    val b = try { p.read(at, s) } catch (e: Throwable) { warn("tile", e); null }
                    if (b == null) { need = need.filter { it != k }.toLongArray(); continue }
                    synchronized(map) { map[k] = Tile(b, RectF(at), s, AnimationUtils.currentAnimationTimeMillis()) }
                    Core.main.post(onNews)
                }
            } finally { p.close() }
        }
    }

    /**
     * Draws the tiles over a picture that fills [dst] of the screen, and asks for missing ones when [ask]. [seenW] = full width of the
     * picture as seen. Returns true while tiles fade in.
     */
    fun draw(c: Canvas, dst: RectF, seenW: Float, screenW: Int, screenH: Int, now: Long, ask: Boolean): Boolean {
        val p = pieces ?: return false
        val k = dst.width() / seenW
        total.set(p.turn)
        total.postScale(k, k)
        total.postTranslate(dst.left, dst.top)
        if (!total.invert(back)) return false
        view.set(0f, 0f, screenW.toFloat(), screenH.toFloat())
        back.mapRect(view)
        if (!view.intersect(0f, 0f, p.w.toFloat(), p.h.toFloat())) return false
        var s = 1
        while (s * 2 <= 1 / k && s < 64) s *= 2
        if (ask) want(s, p)
        var fading = false
        c.save()
        c.concat(total)
        synchronized(map) {
            // rough ones first, the right ones over them
            var q = 64
            while (q >= s) {
                for (t in map.values) if (t.sample == q && RectF.intersects(t.at, view)) {
                    val f = ((now - t.born) / 140f).coerceIn(0f, 1f)
                    if (f < 1f) fading = true
                    paint.alpha = (255 * f).toInt()
                    c.drawBitmap(t.b, null, t.at, paint)
                }
                q /= 2
            }
        }
        c.restore()
        return fading
    }

    private fun want(s: Int, p: Pieces) {
        val z = SIZE * s
        val c0 = (view.left / z).toInt()
        val c1 = (ceil(view.right / z).toInt() - 1).coerceAtLeast(c0)
        val r0 = (view.top / z).toInt()
        val r1 = (ceil(view.bottom / z).toInt() - 1).coerceAtLeast(r0)
        val l = ArrayList<Long>()
        for (r in r0..r1) for (c in c0..c1) if (c * z < p.w && r * z < p.h) l.add((s.toLong() shl 48) or (c.toLong() shl 24) or r.toLong())
        val mx = view.centerX() / z - .5f
        val my = view.centerY() / z - .5f
        l.sortBy { k -> val dx = (k ushr 24 and 0xFFFFFF) - mx; val dy = (k and 0xFFFFFF) - my; dx * dx + dy * dy }
        val n = l.take(KEEP - 6).toLongArray()
        if (!n.contentEquals(need)) {
            // what is wanted now must not be thrown away for what comes
            synchronized(map) { for (k in n) map[k] }
            need = n
            signal.trySend(Unit)
        }
    }

    fun close() {
        need = LongArray(0)
        signal.close()
        synchronized(map) { map.clear() }
    }

    private companion object {
        const val SIZE = 512
        const val KEEP = 40
    }
}
