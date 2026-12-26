package com.sm.ganjeh.core

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min

/**
 * What a small picture is made from. [id] > 0 = known to the phone's media database (fast path), else [path] is decoded by type.
 * [stamp] changes when the file changes.
 */
class ThumbKey(@JvmField val kind: Int, @JvmField val id: Long, @JvmField val path: String, @JvmField val stamp: Long) {
    override fun equals(other: Any?) = other is ThumbKey && other.kind == kind && other.id == id && other.stamp == stamp && (id > 0 || other.path == path)
    override fun hashCode() = (if (id > 0) id.hashCode() else path.hashCode()) * 31 + kind

    companion object {
        const val IMAGE = 0
        const val VIDEO = 1

        /** cover of one song file */
        const val AUDIO = 2

        /** cover of an album, [id] = album id */
        const val ALBUM = 3
        const val APK = 4
        const val PDF = 5
    }
}

fun Pic.thumb() = ThumbKey(if (isVideo) ThumbKey.VIDEO else ThumbKey.IMAGE, id, path, modified)

/** The cover of the song itself. */
fun Song.thumb() = ThumbKey(ThumbKey.AUDIO, id, path, modified)

/**
 * Small pictures: memory cache, a packed store of tiny ones, and a few background workers that serve the newest wish first.
 * Three sizes: [S] ~96 px (dense walls, from the packed store), [M] ~256 px, [L] ~512 px (short side).
 */
object Thumbs {
    const val S = 0
    const val M = 1
    const val L = 2
    private val px = intArrayOf(96, 256, 512)

    private class Slot(val key: ThumbKey, val size: Int) {
        override fun equals(other: Any?) = other is Slot && other.size == size && other.key == key
        override fun hashCode() = key.hashCode() * 3 + size
    }

    private val budget = min(Runtime.getRuntime().maxMemory() / 5, 96L shl 20).toInt()
    private val big = object : LruCache<Slot, Bitmap>(budget) {
        override fun sizeOf(key: Slot, value: Bitmap) = value.allocationByteCount
    }
    private val small = object : LruCache<Slot, Bitmap>(24 shl 20) {
        override fun sizeOf(key: Slot, value: Bitmap) = value.allocationByteCount
    }

    /**
     * Things without a picture (a song without cover, a broken file). A failure can also be a passing one (file still being written,
     * media service busy), so it is tried again after a while; from the third time on only every ten minutes. Value: tries * 2^48 + time of the last one.
     */
    private val none = ConcurrentHashMap<ThumbKey, Long>()

    /** Covers of films that cost a decoder, and films without one. */
    private val films by lazy { FilmStore(File(Core.app.noBackupFilesDir, "films")) }

    /** Its picture comes out of a film. */
    private fun isFilm(key: ThumbKey) = key.kind == ThumbKey.VIDEO || key.kind == ThumbKey.AUDIO && Kinds.of(key.path.substringAfterLast('/')) == Kind.VIDEO

    /** It may need a decoder: only one of these runs at a time. The phone gives them out one by one, and other apps wait for them too. */
    private fun heavy(s: Slot) = isFilm(s.key) && films.knows(s.key.path, s.key.stamp) == null && !(s.size == S && s.key.id > 0 && Tiny.hasCached(s.key))
    private var filming = false
    private fun failed(key: ThumbKey) { none.merge(key, 1L shl 48 or System.currentTimeMillis()) { a, b -> (a ushr 48) + 1 shl 48 or (b and (1L shl 48) - 1) } }

    /** The size class for a cell whose short side is [sidePx]. */
    fun sizeFor(sidePx: Int) = when {
        sidePx <= 130 -> S
        sidePx <= 300 -> M
        else -> L
    }

    private fun cache(size: Int) = if (size == S) small else big

    /** From memory only, main thread safe. */
    fun peek(key: ThumbKey, size: Int): Bitmap? = cache(size).get(Slot(key, size))

    /** The best one in memory for now: the wanted size, else a larger, else a smaller one. */
    fun peekAny(key: ThumbKey, size: Int): Bitmap? {
        peek(key, size)?.let { return it }
        for (s in size + 1..L) peek(key, s)?.let { return it }
        for (s in size - 1 downTo S) peek(key, s)?.let { return it }
        return null
    }

    fun hasNone(key: ThumbKey): Boolean {
        if (isFilm(key) && films.ready && films.knows(key.path, key.stamp) == false) return true
        val f = none[key] ?: return false
        return System.currentTimeMillis() - (f and (1L shl 48) - 1) < if (f ushr 48 >= 3) 600_000 else 12_000
    }

    // ---- wishes: the newest is served first, a cancelled one is never started ----

    private val lock = Object()
    private val wishes = LinkedHashMap<Slot, ArrayList<(Bitmap?) -> Unit>>()
    private val running = HashMap<Slot, ArrayList<(Bitmap?) -> Unit>>()
    private var workers = 0
    private val maxWorkers = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)

    /** Asks for a picture. [done] runs on a worker thread, with null when there is none. */
    fun want(key: ThumbKey, size: Int, done: (Bitmap?) -> Unit) {
        val s = Slot(key, size)
        cache(size).get(s)?.let { done(it); return }
        if (hasNone(key)) { done(null); return }
        synchronized(lock) {
            val r = running[s]
            if (r != null) { r.add(done); return }
            val l = wishes.remove(s) ?: ArrayList(1)
            l.add(done)
            wishes[s] = l
            if (workers < maxWorkers) {
                workers++
                Thread(::work, "thumb").start()
            } else lock.notify()
        }
    }

    fun cancel(key: ThumbKey, size: Int, done: (Bitmap?) -> Unit) = synchronized(lock) {
        val s = Slot(key, size)
        val l = wishes[s]
        if (l != null) { l.remove(done); if (l.isEmpty()) wishes.remove(s) } else running[s]?.remove(done)
        Unit
    }

    private fun work() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND + Process.THREAD_PRIORITY_MORE_FAVORABLE * 4)
        Tiny.open()
        films.open()
        while (true) {
            val s: Slot
            val film: Boolean
            synchronized(lock) {
                var w = wishes.keys.toList()
                var i = Queue.next(w, filming, ::heavy)
                if (i < 0) { lock.wait(8000); w = wishes.keys.toList(); i = Queue.next(w, filming, ::heavy) }
                // what is left waits for the film that is running: its worker takes it
                if (i < 0) { workers--; return }
                s = w[i]
                film = heavy(s)
                if (film) filming = true
                running[s] = wishes.remove(s)!!
            }
            var tight = false
            val b = try {
                load(s.key, s.size)
            } catch (e: Throwable) {
                if (e is OutOfMemoryError) { tight = true; trim() }
                null
            }
            if (b != null) { cache(s.size).put(s, b); none.remove(s.key) } else if (!tight) failed(s.key)
            val l = synchronized(lock) { if (film) { filming = false; lock.notify() }; running.remove(s) }
            l?.forEach { it(b) }
        }
    }

    /** Loads now, on the calling (background) thread. */
    fun load(key: ThumbKey, size: Int): Bitmap? {
        cache(size).get(Slot(key, size))?.let { return it }
        if (size == S && key.id > 0) Tiny.get(key)?.let { return it }
        val raw = decode(key, if (size == S) M else size) ?: return null
        if (size == S) {
            val t = shrink(raw, px[S], false)
            if (key.id > 0) Tiny.enqueue(key, t)
            cache(M).put(Slot(key, M), raw)
            return t
        }
        if (key.id > 0 && key.kind <= ThumbKey.VIDEO && !Tiny.has(key)) Tiny.enqueue(key, raw)
        return if (raw.config == Bitmap.Config.HARDWARE) raw else raw.copy(Bitmap.Config.HARDWARE, false) ?: raw
    }

    /** The mean colour of a picture for the first moment, 0 = not known yet. Main thread safe. */
    fun colour(key: ThumbKey): Int = Tiny.colour(key)

    fun trim() {
        big.evictAll()
        small.trimToSize(6 shl 20)
    }

    /** What is kept of a film: null = nothing is known, else its picture or the word that there is none. */
    private class Kept(private val b: Bitmap?) { fun orNull() = b }

    private fun kept(key: ThumbKey, side: Int): Kept? {
        films.open()
        if (films.knows(key.path, key.stamp) == false) return Kept(null)
        val b = films.get(key.path, key.stamp) ?: return null
        return runCatching { Kept(image(ImageDecoder.createSource(ByteBuffer.wrap(b)), side)) }.getOrNull()
    }

    /** Makes the cover once, in the largest size, and keeps it. [own] = the system is not asked. */
    private fun film(key: ThumbKey, side: Int, own: Boolean): Bitmap? {
        val most = px[L]
        val b = (if (own) null else runCatching { ThumbnailUtils.createVideoThumbnail(File(key.path), Size(most, most), null) }.getOrNull()?.let { shrink(it, most) })
            ?: try { FilmFrame.of(key.path, most) } catch (e: FilmFrame.Busy) { warn("no decoder free for a cover", e); return null }
        val plain = if (b?.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
        films.put(key.path, key.stamp, plain?.let { p -> java.io.ByteArrayOutputStream(1 shl 16).also { p.compress(Bitmap.CompressFormat.WEBP_LOSSY, 82, it) }.toByteArray() })
        return plain?.let { shrink(it, side) }
    }

    /** The cover of a film the system cannot read, for [SystemCovers]: the kept one, or made now. */
    internal fun filmCover(path: String, stamp: Long): Bitmap? {
        val key = ThumbKey(ThumbKey.VIDEO, 0, path, stamp)
        films.open()
        films.get(path, stamp)?.let { b -> return runCatching { image(ImageDecoder.createSource(ByteBuffer.wrap(b)), px[L]) }.getOrNull() }
        return film(key, px[L], true)
    }

    /** After a look at the library: covers of films that are gone go too. */
    internal fun tidy(all: List<Pic>) { if (all.isNotEmpty()) runCatching { films.tidy(all.filter { it.isVideo }.map { it.path }) }.onFailure { warn("film covers", it) } }

    private fun decode(key: ThumbKey, size: Int): Bitmap? {
        val side = px[size]
        val cr = Core.app.contentResolver
        return when (key.kind) {
            ThumbKey.IMAGE, ThumbKey.VIDEO -> {
                // of a film with 10 bits the system makes no picture on many phones, and says so only after a long try
                if (key.kind == ThumbKey.VIDEO) kept(key, side)?.let { return it.orNull() }
                val own = key.kind == ThumbKey.VIDEO && FilmFrame.isDeep(key.path)
                if (key.id > 0 && !own) {
                    val base = if (key.kind == ThumbKey.VIDEO) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    runCatching { cr.loadThumbnail(ContentUris.withAppendedId(base, key.id), Size(side, side), null) }.getOrNull()?.let { return shrink(it, side) }
                }
                if (key.kind == ThumbKey.IMAGE) image(ImageDecoder.createSource(File(key.path)), side)
                else film(key, side, own)
            }

            // the sound of a film has the picture of the film
            ThumbKey.AUDIO -> if (Kinds.of(key.path.substringAfterLast('/')) == Kind.VIDEO) kept(key, side)?.orNull() ?: film(key, side, FilmFrame.isDeep(key.path)) else cover(key.path)?.let { image(ImageDecoder.createSource(ByteBuffer.wrap(it)), side) } ?: folderCover(File(key.path).parentFile, side)
            ThumbKey.ALBUM -> runCatching {
                cr.loadThumbnail(ContentUris.withAppendedId(MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, key.id), Size(side, side), null)
            }.getOrNull()?.let { shrink(it, side) }

            ThumbKey.APK -> {
                val pm = Core.app.packageManager
                val ai = pm.getPackageArchiveInfo(key.path, 0)?.applicationInfo ?: return null
                ai.sourceDir = key.path
                ai.publicSourceDir = key.path
                val d = ai.loadIcon(pm)
                val b = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888)
                d.setBounds(0, 0, 144, 144)
                d.draw(Canvas(b))
                b
            }

            ThumbKey.PDF -> ParcelFileDescriptor.open(File(key.path), ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { r ->
                    r.openPage(0).use { p ->
                        val k = side.toFloat() / min(p.width, p.height)
                        val b = Bitmap.createBitmap(max(1, (p.width * k).toInt()), max(1, min((p.height * k).toInt(), side * 3)), Bitmap.Config.ARGB_8888)
                        b.eraseColor(-1)
                        p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        b
                    }
                }
            }

            else -> null
        }
    }

    /** Raw bytes of the picture inside a sound file. */
    fun cover(path: String): ByteArray? = MediaMetadataRetriever().use { r ->
        runCatching { r.setDataSource(path); r.embeddedPicture }.getOrNull()
    }

    private fun folderCover(dir: File?, side: Int): Bitmap? {
        dir ?: return null
        for (n in arrayOf("cover.jpg", "folder.jpg", "Cover.jpg", "Folder.jpg", "cover.png", "AlbumArt.jpg")) {
            val f = File(dir, n)
            if (f.exists()) return image(ImageDecoder.createSource(f), side)
        }
        return null
    }

    /** Decodes a still picture so that its short side is about [side]. */
    fun image(src: ImageDecoder.Source, side: Int): Bitmap = ImageDecoder.decodeBitmap(src) { d, info, _ ->
        val k = side.toFloat() / min(info.size.width, info.size.height)
        if (k < 1f) d.setTargetSize(max(1, (info.size.width * k).toInt()), max(1, (info.size.height * k).toInt()))
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        d.setOnPartialImageListener { true }
    }

    private fun shrink(b: Bitmap, side: Int, loose: Boolean = true): Bitmap {
        val s = min(b.width, b.height)
        if (s <= side || loose && s < side * 3 / 2) return b
        val k = side.toFloat() / s
        val src = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
        return Bitmap.createScaledBitmap(src, max(1, (b.width * k).toInt()), max(1, (b.height * k).toInt()), true)
    }

    /**
     * The packed store: one file with ~2 KB WebP pictures one after another and a small table in memory (id -> place, colour).
     * Opening 200 files for a dense wall costs seconds; reading 200 pieces of one file costs milliseconds.
     */
    private object Tiny {
        private const val REC = 32
        private val dir by lazy { File(Core.app.cacheDir, "tiny").apply { mkdirs() } }
        private class At(val stamp: Long, val pos: Long, val len: Int, val colour: Int)

        private val map = ConcurrentHashMap<Long, At>()
        private val data by lazy { RandomAccessFile(File(dir, "data"), "rw") }
        private val table by lazy { RandomAccessFile(File(dir, "table"), "rw") }
        @Volatile private var ready = false

        private fun k(key: ThumbKey) = key.id * 8 + key.kind

        fun open() {
            if (ready) return
            synchronized(this) {
                if (ready) return
                try {
                    val end = data.length()
                    val n = (table.length() / REC).toInt()
                    if (end > 96L shl 20) { data.setLength(0); table.setLength(0) } else {
                        val buf = ByteArray(n * REC)
                        table.seek(0)
                        table.readFully(buf)
                        val b = ByteBuffer.wrap(buf)
                        repeat(n) {
                            val id = b.getLong(); val st = b.getLong(); val pos = b.getLong(); val len = b.getInt(); val col = b.getInt()
                            if (len in 1..200_000 && pos + len <= end) map[id] = At(st, pos, len, col)
                        }
                    }
                } catch (e: Exception) {
                    warn("tiny store", e)
                }
                ready = true
            }
        }

        fun has(key: ThumbKey): Boolean { open(); return map[k(key)]?.stamp == key.stamp }

        /** Non-blocking check safe to call while holding the queue lock. */
        fun hasCached(key: ThumbKey): Boolean = ready && map[k(key)]?.stamp == key.stamp

        fun colour(key: ThumbKey): Int = if (ready) map[k(key)]?.colour ?: 0 else 0

        fun get(key: ThumbKey): Bitmap? {
            open()
            val a = map[k(key)] ?: return null
            if (a.stamp != key.stamp) return null
            val b = ByteArray(a.len)
            val got = data.channel.read(ByteBuffer.wrap(b), a.pos)
            return if (got == a.len) BitmapFactory.decodeByteArray(b, 0, a.len) else null
        }

        private val pending = LinkedHashMap<ThumbKey, Bitmap>()
        private val writeLock = Object()
        private var writing = false

        /** Queues WebP compression and disk persistence off the thumbnail worker thread so visible images deliver first. */
        fun enqueue(key: ThumbKey, bmp: Bitmap) {
            synchronized(writeLock) {
                if (pending.size >= 48 && key !in pending) return
                pending[key] = bmp
                if (!writing) {
                    writing = true
                    Thread(::drain, "tiny-write").start()
                } else writeLock.notify()
            }
        }

        private fun drain() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST)
            while (true) {
                val next = synchronized(writeLock) {
                    if (pending.isEmpty()) {
                        writeLock.wait(5000)
                        if (pending.isEmpty()) { writing = false; return }
                    }
                    val it = pending.entries.iterator()
                    val e = it.next()
                    it.remove()
                    e.key to e.value
                }
                val (key, src) = next
                if (has(key)) continue
                put(key, shrink(src, px[S], false))
            }
        }

        /** A full storage must not cost the picture itself: then it is only not kept. */
        fun put(key: ThumbKey, bmp: Bitmap) { runCatching { store(key, bmp) }.onFailure { warn("tiny store", it) } }

        private fun store(key: ThumbKey, bmp: Bitmap) {
            open()
            val o = java.io.ByteArrayOutputStream(4096)
            bmp.compress(Bitmap.CompressFormat.WEBP_LOSSY, 62, o)
            val one = Bitmap.createScaledBitmap(bmp, 1, 1, true).getPixel(0, 0) or (0xFF shl 24)
            synchronized(this) {
                val pos = data.length()
                data.seek(pos)
                data.write(o.toByteArray())
                val r = ByteBuffer.allocate(REC).putLong(k(key)).putLong(key.stamp).putLong(pos).putInt(o.size()).putInt(one)
                table.seek(table.length())
                table.write(r.array())
                map[k(key)] = At(key.stamp, pos, o.size(), one)
            }
        }
    }

    /** Reads the table of the packed store early, off the main thread. */
    fun warm() { Tiny.open(); films.open() }
}
