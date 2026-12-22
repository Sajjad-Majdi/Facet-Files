package com.sm.ganjeh.core.ops

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.channels.ReadableByteChannel
import java.nio.channels.SeekableByteChannel
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/** One file or folder inside an archive. */
class ZipNode internal constructor(
    val path: String,
    val isDir: Boolean,
    val size: Long = 0,
    val packed: Long = 0,
    val modified: Long = 0,
    val encrypted: Boolean = false,
    internal val method: Int = 0,
    internal val crc: Long = 0,
    internal val offset: Long = 0,
) {
    val name: String get() = nameOf(path)
    internal val kids: LinkedHashMap<String, ZipNode>? = if (isDir) LinkedHashMap() else null
    internal var twins = 1
    val children: Collection<ZipNode> get() = kids?.values.orEmpty()
}

/** The table of contents of one archive. Nothing is unpacked. */
class Zip internal constructor(val path: String, val root: ZipNode, val files: Int, val size: Long, val encrypted: Boolean, internal val bad: List<String>) {
    /** [inner] is a path in the archive, "" for its top. */
    fun find(inner: String): ZipNode? = inner.split('/').filter { it.isNotEmpty() }.fold(root as ZipNode?) { n, s -> n?.kids?.get(s) }

    /** The content of one folder of the archive. The paths of the rows are paths in the archive. */
    fun list(inner: String = ""): List<Entry> = find(inner)?.children.orEmpty().map { Entry(it.path, it.name, it.isDir, it.size, it.modified) }
}

object Zips {
    private const val MAX_DEPTH = 64
    private const val MAX_TABLE = 128L shl 20

    /** Reads the contents of an archive. Throws [OpError] with BadZip when it is broken. */
    suspend fun open(path: String): Zip = withContext(Dispatchers.IO) { open(FileOps.fs, path) }

    /** Unpacks one file of the archive into [cacheDir] and returns it. The same file is not unpacked twice. */
    suspend fun extract(zip: Zip, inner: String, cacheDir: File): File = withContext(Dispatchers.IO) {
        try { unpack(zip, inner, cacheDir) } catch (e: OpError) { throw e } catch (e: IOException) { throw e.asOpError(zip.path) }
    }

    private suspend fun unpack(zip: Zip, inner: String, cacheDir: File): File {
        val node = zip.find(inner)?.takeIf { !it.isDir } ?: throw OpError(Reason.Missing, inner)
        val fs = FileOps.fs
        val stamp = fs.stat(zip.path)?.modified ?: throw OpError(Reason.Missing, zip.path)
        val dir = File(cacheDir, "zip-" + "${zip.path}|$stamp|$inner".hashCode().toUInt().toString(36) + "-" + node.crc.toString(36))
        val vol = Vol("/", fat = true)
        val out = File(dir, Names.fit(node.name, vol))
        if (out.length() == node.size && out.exists()) return out
        dir.mkdirs()
        if (dir.usableSpace < node.size) throw OpError(Reason.NoSpace, inner)
        val tmp = File(dir, "part-" + System.nanoTime().toString(36))
        try {
            fs.read(zip.path).use { ch ->
                val crc = CRC32()
                tmp.outputStream().use { o ->
                    val b = ByteBuffer.allocate(1 shl 16)
                    data(ch, node).use { src ->
                        while (src.read(b) >= 0) {
                            currentCoroutineContext().ensureActive()
                            crc.update(b.array(), 0, b.position())
                            o.write(b.array(), 0, b.position())
                            b.clear()
                        }
                    }
                }
                if (tmp.length() != node.size || crc.value != node.crc) throw OpError(Reason.BadZip, inner)
            }
            if (!tmp.renameTo(out)) throw OpError(Reason.Unknown, "$out")
        } finally {
            tmp.delete()
        }
        return out
    }

    // ---- reading ----

    private class Raw(val name: ByteArray, var text: String?, val node: ZipNode)

    internal fun open(fs: Fs, path: String): Zip = try {
        fs.read(path).use { read(it, path) }
    } catch (e: OpError) {
        throw e
    } catch (e: IOException) {
        throw e.asOpError(path)
    } catch (e: RuntimeException) { // a table that points outside of itself
        throw OpError(Reason.BadZip, path, e)
    }

    private fun SeekableByteChannel.bytes(at: Long, n: Int): ByteBuffer {
        if (at < 0 || n < 0 || at + n > size()) throw OpError(Reason.BadZip, "$n bytes at $at of ${size()}")
        val b = ByteBuffer.allocate(n).order(LITTLE_ENDIAN)
        position(at)
        while (b.hasRemaining()) if (read(b) < 0) throw OpError(Reason.BadZip, "short read")
        b.flip()
        return b
    }

    private fun ByteBuffer.u16(i: Int) = getShort(i).toInt() and 0xFFFF
    private fun ByteBuffer.u32(i: Int) = getInt(i).toLong() and 0xFFFFFFFFL

    private fun read(ch: SeekableByteChannel, path: String): Zip {
        val len = ch.size()
        val tailAt = (len - 65557).coerceAtLeast(0)
        val tail = ch.bytes(tailAt, (len - tailAt).toInt())
        var end = tail.limit() - 22
        while (end >= 0 && !(tail.getInt(end) == 0x06054b50 && end + 22 + tail.u16(end + 20) <= tail.limit())) end--
        if (end < 0) throw OpError(Reason.BadZip, "$path: no table of contents")
        var count = tail.u16(end + 10).toLong()
        var size = tail.u32(end + 12)
        var at = tail.u32(end + 16)
        var endAt = tailAt + end
        if (count == 0xFFFFL || size == 0xFFFFFFFFL || at == 0xFFFFFFFFL) {
            val loc = if (endAt >= 20) ch.bytes(endAt - 20, 20) else null
            if (loc != null && loc.getInt(0) == 0x07064b50) {
                val z = ch.bytes(loc.getLong(8), 56)
                if (z.getInt(0) != 0x06064b50) throw OpError(Reason.BadZip, "$path: zip64")
                endAt = loc.getLong(8)
                count = z.getLong(32)
                size = z.getLong(40)
                at = z.getLong(48)
            }
        }
        if (size < 0 || size > endAt || size > MAX_TABLE) throw OpError(Reason.BadZip, "$path: table of $size bytes")
        val right = size == 0L || at in 0..endAt - size && ch.bytes(at, 4).getInt(0) == 0x02014b50
        val shift = if (right) 0 else endAt - size - at // data in front of the archive (self-extracting files)
        if (shift < 0) throw OpError(Reason.BadZip, "$path: table at $at")
        val t = ch.bytes(at + shift, size.toInt())
        val raws = ArrayList<Raw>()
        var p = 0
        while (p + 46 <= t.limit() && t.getInt(p) == 0x02014b50) {
            val nameLen = t.u16(p + 28)
            val extraLen = t.u16(p + 30)
            raws += entry(t, p, nameLen, extraLen, shift)
            p += 46 + nameLen + extraLen + t.u16(p + 32)
        }
        if (raws.size.toLong() != count && raws.size and 0xFFFF != (count and 0xFFFF).toInt()) throw OpError(Reason.BadZip, "$path: ${raws.size} of $count entries")
        decode(raws)
        return tree(path, raws)
    }

    private fun entry(t: ByteBuffer, p: Int, nameLen: Int, extraLen: Int, shift: Long): Raw {
        val flags = t.u16(p + 8)
        val raw = t.array().copyOfRange(p + 46, p + 46 + nameLen)
        var packed = t.u32(p + 20)
        var size = t.u32(p + 24)
        var offset = t.u32(p + 42)
        var time = dosTime(t.u16(p + 14), t.u16(p + 12))
        var text: String? = if (flags and 0x800 != 0) String(raw) else null
        var x = p + 46 + nameLen
        val xEnd = x + extraLen
        while (x + 4 <= xEnd) {
            val n = t.u16(x + 2)
            val d = x + 4
            if (d + n > xEnd) break
            when (t.u16(x)) {
                0x0001 -> {
                    var q = d
                    if (size == 0xFFFFFFFFL && q + 8 <= d + n) { size = t.getLong(q); q += 8 }
                    if (packed == 0xFFFFFFFFL && q + 8 <= d + n) { packed = t.getLong(q); q += 8 }
                    if (offset == 0xFFFFFFFFL && q + 8 <= d + n) offset = t.getLong(q)
                }
                0x5455 -> if (n >= 5 && t.get(d).toInt() and 1 != 0) time = t.getInt(d + 1) * 1000L
                0x7075 -> if (n > 5 && t.u32(d + 1) == CRC32().run { update(raw); value }) text = String(t.array(), d + 5, n - 5)
            }
            x = d + n
        }
        if (size < 0 || packed < 0 || offset < 0) throw OpError(Reason.BadZip, "sizes of an entry")
        val last = raw.lastOrNull()?.toInt()?.toChar()
        val dir = last == '/' || last == '\\' && size == 0L
        return Raw(raw, text, ZipNode("", dir, size, packed, time, flags and 1 != 0, t.u16(p + 10), t.u32(p + 16), offset + shift))
    }

    private fun dosTime(date: Int, time: Int): Long = try {
        LocalDateTime.of(1980 + (date shr 9), date shr 5 and 15, date and 31, time shr 11, time shr 5 and 63, (time and 31) * 2)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    } catch (_: DateTimeException) { 0 }

    /**
     * Old tools write names without saying in which encoding. Names that are valid UTF-8 are UTF-8. For the rest:
     * Persian and Arabic words in windows-1256 are runs of high bytes, accents of western names in cp437 stand alone.
     */
    private fun decode(raws: List<Raw>) {
        val open = raws.filter { it.text == null }
        var utf = 0
        var other = 0
        var high = 0
        var runs = 0
        for (r in open) {
            if (r.name.all { it >= 0 }) { r.text = String(r.name); continue }
            r.text = utf8(r.name)
            if (r.text != null) utf++ else other++
            for (i in r.name.indices) if (r.name[i] < 0) {
                high++
                if (i > 0 && r.name[i - 1] < 0 || i + 1 < r.name.size && r.name[i + 1] < 0) runs++
            }
        }
        if (other == 0) return
        val set = charset(if (runs * 10 >= high * 6) "windows-1256" else "IBM437")
        for (r in open) if (r.text == null || utf <= other && r.name.any { it < 0 }) r.text = String(r.name, set)
    }

    private fun charset(name: String): Charset = try { Charset.forName(name) } catch (_: IllegalArgumentException) { Charsets.ISO_8859_1 }

    private fun utf8(b: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString()
    } catch (_: java.nio.charset.CharacterCodingException) { null }

    private fun tree(path: String, raws: List<Raw>): Zip {
        val root = ZipNode("", true)
        val bad = ArrayList<String>()
        var files = 0
        var total = 0L
        var locked = false
        val windows = raws.none { '/' in it.text!! } // some old tools write a\b
        for (r in raws) {
            val parts = (if (windows) r.text!!.replace('\\', '/') else r.text!!).split('/').filter { it.isNotEmpty() && it != "." }
            if (parts.isEmpty()) continue
            // ".." is how an archive tries to write outside of the chosen folder.
            if (parts.size > MAX_DEPTH || r.text!!.split('/', '\\').any { it == ".." || '\u0000' in it }) { bad += r.text!!.take(200); continue }
            var dir = root
            for (i in 0 until if (r.node.isDir) parts.size else parts.size - 1) {
                val kid = dir.kids!![parts[i]]
                dir = if (kid != null && kid.isDir) kid
                    else ZipNode(join(dir.path, if (kid == null) parts[i] else free(dir, parts[i], true)), true, modified = r.node.modified).also { dir.kids!![it.name] = it }
            }
            if (r.node.isDir) continue
            val n = r.node
            val name = if (parts.last() in dir.kids!!) free(dir, parts.last(), false) else parts.last()
            dir.kids!![name] = ZipNode(join(dir.path, name), false, n.size, n.packed, n.modified, n.encrypted, n.method, n.crc, n.offset)
            files++
            total = if (total + n.size < 0) Long.MAX_VALUE else total + n.size
            locked = locked || n.encrypted
        }
        return Zip(path, root, files, total, locked, bad)
    }

    private fun join(dir: String, name: String) = if (dir.isEmpty()) name else "$dir/$name"

    /** The counter keeps an archive with 60,000 equal names from taking minutes. */
    private fun free(dir: ZipNode, name: String, isDir: Boolean): String {
        val end = Names.stemEnd(name, isDir)
        val twin = dir.kids!!.getValue(name)
        while (true) {
            val s = "${name.substring(0, end)} (${++twin.twins})${name.substring(end)}"
            if (s !in dir.kids!!) return s
        }
    }

    /** The unpacked content of [node]. Never gives more bytes than the table of contents promises. */
    internal fun data(ch: SeekableByteChannel, node: ZipNode): ReadableByteChannel {
        if (node.encrypted) throw OpError(Reason.Encrypted, node.path)
        if (node.method != 0 && node.method != 8) throw OpError(Reason.Unsupported, "${node.path}: method ${node.method}")
        val h = ch.bytes(node.offset, 30)
        if (h.getInt(0) != 0x04034b50) throw OpError(Reason.BadZip, "${node.path}: header")
        val start = node.offset + 30 + h.u16(26) + h.u16(28)
        if (start + node.packed > ch.size() || node.method == 0 && node.packed != node.size) throw OpError(Reason.BadZip, "${node.path}: size")
        return if (node.method == 0) Stored(ch, start, node.packed) else Inflated(ch, start, node)
    }

    private class Stored(val ch: SeekableByteChannel, var at: Long, var left: Long) : ReadableByteChannel {
        override fun read(b: ByteBuffer): Int {
            if (left == 0L) return -1
            val limit = b.limit()
            if (b.remaining() > left) b.limit(b.position() + left.toInt())
            ch.position(at)
            val n = ch.read(b)
            b.limit(limit)
            if (n < 0) throw OpError(Reason.BadZip, "short data")
            at += n
            left -= n
            return n
        }
        override fun isOpen() = true
        override fun close() = Unit
    }

    private class Inflated(val ch: SeekableByteChannel, var at: Long, val node: ZipNode) : ReadableByteChannel {
        val inflater = Inflater(true)
        val packed = ByteBuffer.allocate(1 shl 16)
        val plain = ByteArray(1 shl 16)
        var left = node.packed
        var given = 0L

        override fun read(b: ByteBuffer): Int {
            if (inflater.finished()) return -1
            while (true) {
                val n = try { inflater.inflate(plain, 0, minOf(plain.size, b.remaining())) }
                    catch (e: DataFormatException) { throw OpError(Reason.BadZip, node.path, e) }
                if (n > 0) {
                    given += n
                    if (given > node.size) throw OpError(Reason.BadZip, "${node.path}: more data than announced")
                    b.put(plain, 0, n)
                    return n
                }
                if (inflater.finished()) return -1
                if (inflater.needsDictionary() || left == 0L) throw OpError(Reason.BadZip, "${node.path}: cut off")
                packed.clear()
                if (left < packed.capacity()) packed.limit(left.toInt())
                ch.position(at)
                val r = ch.read(packed)
                if (r <= 0) throw OpError(Reason.BadZip, "${node.path}: short data")
                at += r
                left -= r
                inflater.setInput(packed.array(), 0, r)
            }
        }
        override fun isOpen() = true
        override fun close() = inflater.end()
    }

    /** Files that are packed already; packing them again only costs time. */
    internal val PACKED = ("jpg jpeg png gif webp heic heif avif mp4 m4v mkv webm mov avi 3gp ts flv wmv mp3 m4a aac ogg opus flac wma " +
        "zip apk apks xapk aab jar rar 7z gz bz2 xz zst br docx xlsx pptx epub odt woff2").split(' ').toHashSet()
}

/** Writes an archive with UTF-8 names. Sizes are patched into the headers afterwards, so every file is read only once. */
internal class ZipWriter(private val out: Sink) {
    private val buf = ByteBuffer.allocate(1 shl 19).order(LITTLE_ENDIAN)
    private var base = 0L // file position of the start of buf
    private val table = ByteArrayOutputStream()
    private val packed = ByteArray(1 shl 16)
    private val deflater = Deflater(4, true)
    var count = 0
        private set

    private val pos get() = base + buf.position()

    private fun flush() {
        base += buf.position()
        buf.flip()
        out.write(buf)
        buf.clear()
    }

    private fun put(b: ByteArray, off: Int = 0, len: Int = b.size) {
        var at = off
        while (at < off + len) {
            if (!buf.hasRemaining()) flush()
            val n = minOf(buf.remaining(), off + len - at)
            buf.put(b, at, n)
            at += n
        }
    }

    private fun patch(at: Long, b: ByteArray) {
        if (at >= base) {
            for (i in b.indices) buf.put((at - base).toInt() + i, b[i])
        } else {
            flush()
            out.seek(at)
            out.write(ByteBuffer.wrap(b))
            out.seek(base)
        }
    }

    private fun le(size: Int, fill: ByteBuffer.() -> Unit) = ByteBuffer.allocate(size).order(LITTLE_ENDIAN).apply(fill).array()

    /** [from] = null adds a folder. When reading fails, the half entry is taken back and the archive stays good. */
    fun add(name: String, size: Long, modified: Long, stored: Boolean, from: ReadableByteChannel?, check: (Long) -> Unit, tick: (Int) -> Unit) {
        val start = pos
        val bytes = name.toByteArray()
        val big = size > 0xF0000000L
        val method = if (from == null || stored) 0 else 8
        val t = java.time.Instant.ofEpochMilli(modified).atZone(ZoneId.systemDefault())
        val dos = if (t.year in 1980..2107) (t.year - 1980 shl 25) or (t.monthValue shl 21) or (t.dayOfMonth shl 16) or
            (t.hour shl 11) or (t.minute shl 5) or (t.second shr 1) else 0x210000
        val time = le(9) { putShort(0x5455); putShort(5); put(1); putInt((modified / 1000).toInt()) }
        try {
            put(le(30) {
                putInt(0x04034b50); putShort(if (big) 45 else 20); putShort(0x800); putShort(method.toShort()); putInt(dos)
                putInt(0); putInt(if (big) -1 else 0); putInt(if (big) -1 else 0)
                putShort(bytes.size.toShort()); putShort(if (big) 29 else 9)
            })
            put(bytes)
            put(time)
            if (big) put(le(20) { putShort(1); putShort(16) })
            val data = pos
            val crc = CRC32()
            var read = 0L
            if (from != null) {
                val b = ByteBuffer.allocate(1 shl 16)
                deflater.reset()
                while (from.read(b) >= 0) {
                    val n = b.position()
                    crc.update(b.array(), 0, n)
                    read += n
                    if (method == 0) put(b.array(), 0, n) else {
                        deflater.setInput(b.array(), 0, n)
                        while (!deflater.needsInput()) put(packed, 0, deflater.deflate(packed))
                    }
                    b.clear()
                    tick(n)
                }
                check(read)
                if (method == 8) {
                    deflater.finish()
                    while (!deflater.finished()) put(packed, 0, deflater.deflate(packed))
                }
            }
            val csize = pos - data
            if (from != null) {
                patch(start + 14, le(12) { putInt(crc.value.toInt()); putInt(if (big) -1 else csize.toInt()); putInt(if (big) -1 else read.toInt()) })
                if (big) patch(start + 30 + bytes.size + 9 + 4, le(16) { putLong(read); putLong(csize) })
            }
            val far = start >= 0xFFFFFFFFL
            val x64 = (if (big) 16 else 0) + if (far) 8 else 0
            table.write(le(46) {
                putInt(0x02014b50); putShort(0x33F); putShort(if (x64 > 0) 45 else 20); putShort(0x800); putShort(method.toShort()); putInt(dos)
                putInt(crc.value.toInt()); putInt(if (big) -1 else csize.toInt()); putInt(if (big) -1 else read.toInt())
                putShort(bytes.size.toShort()); putShort((9 + if (x64 > 0) 4 + x64 else 0).toShort()); putShort(0); putShort(0); putShort(0)
                putInt(if (from == null) (0x41ED shl 16) or 0x10 else 0x81A4 shl 16)
                putInt(if (far) -1 else start.toInt())
            })
            table.write(bytes)
            table.write(time)
            if (x64 > 0) table.write(le(4 + x64) {
                putShort(1); putShort(x64.toShort())
                if (big) { putLong(read); putLong(csize) }
                if (far) putLong(start)
            })
            count++
        } catch (e: Throwable) {
            if (start >= base) buf.position((start - base).toInt()) else {
                buf.clear()
                out.truncate(start)
                base = start
            }
            throw e
        }
    }

    fun finish() {
        val at = pos
        val size = table.size().toLong()
        put(table.toByteArray())
        if (count >= 0xFFFF || at >= 0xFFFFFFFFL || size >= 0xFFFFFFFFL) {
            val end = pos
            put(le(76) {
                putInt(0x06064b50); putLong(44); putShort(0x33F); putShort(45); putInt(0); putInt(0)
                putLong(count.toLong()); putLong(count.toLong()); putLong(size); putLong(at)
                putInt(0x07064b50); putInt(0); putLong(end); putInt(1)
            })
        }
        val n = count.coerceAtMost(0xFFFF).toShort()
        put(le(22) {
            putInt(0x06054b50); putShort(0); putShort(0); putShort(n); putShort(n)
            putInt(if (size >= 0xFFFFFFFFL) -1 else size.toInt()); putInt(if (at >= 0xFFFFFFFFL) -1 else at.toInt()); putShort(0)
        })
        flush()
    }

    fun end() = deflater.end()
}
