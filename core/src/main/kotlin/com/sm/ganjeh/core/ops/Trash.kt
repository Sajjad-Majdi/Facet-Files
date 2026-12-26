package com.sm.ganjeh.core.ops

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/** One thing in the trash. [path] is where it lies now, [original] is where it came from, "" when that is not known. */
data class TrashItem(
    val id: String,
    val name: String,
    val path: String,
    val original: String,
    val isDir: Boolean,
    val size: Long,
    val trashed: Long,
    val volume: String,
) {
    /** Whole days until it is cleaned, for a keep time of [keepDays] days. -1 = never. */
    fun daysLeft(keepDays: Int, now: Long = System.currentTimeMillis()): Int =
        if (keepDays <= 0) -1 else ((trashed + keepDays * DAY - now + DAY - 1) / DAY).coerceIn(0, keepDays.toLong()).toInt()

    internal companion object { const val DAY = 86_400_000L }
}

/** `<volume>/.ganjeh-trash/<id>/` holds the thing itself and a small record of where it came from. */
internal object Trash {
    const val DIR = ".ganjeh-trash"

    /** The folder for things whose old place is not known. */
    const val FOUND = "Restored"
    /** Everything of ours in a box starts with this. */
    const val INFO = ".ganjeh-info"
    private const val SIZE = "$INFO.size"

    class Info(val original: String, val time: Long, val size: Long)

    fun base(root: String) = "$root/$DIR"

    /** The id of the box that [path] lies in, "" for the trash folder itself, null outside of the trash. */
    fun boxOf(path: String, root: String): String? {
        val base = base(root)
        return if (!within(base, path)) null else path.substring(base.length).trimStart('/').substringBefore('/')
    }

    fun timeOf(id: String): Long = id.substringBefore('-').toLongOrNull(36)?.takeIf { it in 946_684_800_000L..4_102_444_800_000L } ?: 0

    fun ensure(fs: Fs, root: String) {
        val base = base(root)
        val e = fs.stat(base)
        if (e == null) {
            fs.mkdir(base)
            try { fs.create("$base/.nomedia").close() } catch (_: IOException) { } // the dot already hides it
        } else if (!e.isDir) throw OpError(Reason.NoTrash, "$base is not a folder")
    }

    /** The path is kept relative to the volume: a card can come back under another mount point. */
    fun write(fs: Fs, box: String, root: String, info: Info) {
        val rel = info.original.removePrefix(root).replace("\\", "\\\\").replace("\n", "\\n")
        fs.create("$box/$INFO").use { it.write(ByteBuffer.wrap("1\n${info.time}\n${info.size}\n$rel\n".toByteArray())) }
    }

    private fun read(fs: Fs, box: String, root: String): Info? = try {
        val l = readText(fs, "$box/$INFO").split('\n')
        Info(root + unescape(l[3]), l[1].toLong(), l[2].toLong()).takeIf { l[0] == "1" && l[3].startsWith('/') && l.size > 4 }
    } catch (_: IOException) { null } catch (_: RuntimeException) { null }

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i++]
            if (c == '\\' && i < s.length) out.append(if (s[i++] == 'n') '\n' else '\\') else out.append(c)
        }
        return out.toString()
    }

    private fun readText(fs: Fs, path: String): String = fs.read(path).use { ch ->
        val b = ByteBuffer.allocate(ch.size().coerceAtMost(65536).toInt())
        while (b.hasRemaining() && ch.read(b) >= 0) Unit
        String(b.array(), 0, b.position())
    }

    /** [from] = its old place, for one who knows it without the record. */
    fun item(fs: Fs, root: String, id: String, from: String? = null): TrashItem? {
        val box = "${base(root)}/$id"
        val e = try { fs.list(box).firstOrNull { !it.name.startsWith(INFO) } } catch (_: IOException) { null } catch (_: RuntimeException) { null } ?: return null
        val info = read(fs, box, root) ?: Info(from ?: "", timeOf(id), if (e.isDir) -1 else e.size)
        return TrashItem(id, nameOf(info.original).ifEmpty { e.name }, e.path, info.original, e.isDir, info.size, info.time, root)
    }

    /**
     * Folders get their size on the first look, so that putting them into the trash stays instant. It goes into a file of its own:
     * the record says where a thing came from, and it is never written twice, moved or taken away while the thing lies here.
     */
    fun list(fs: Fs, roots: List<String>): List<TrashItem> = roots.flatMap { root ->
        val boxes = try { fs.list(base(root)) } catch (_: IOException) { emptyList() } catch (_: RuntimeException) { emptyList() }
        boxes.mapNotNull { b ->
            val t = (if (b.isDir) item(fs, root, b.name) else null) ?: return@mapNotNull null
            if (t.size >= 0) return@mapNotNull t
            val known = try { readText(fs, "${b.path}/$SIZE") } catch (_: IOException) { "" } catch (_: RuntimeException) { "" }
            // the line end tells that it was written to its end
            if (known.endsWith('\n')) known.trim().toLongOrNull()?.let { return@mapNotNull t.copy(size = it) }
            val size = size(fs, t.path)
            synchronized(this) {
                try {
                    if (known.isNotEmpty()) fs.delete("${b.path}/$SIZE")
                    if (fs.stat(t.path) != null) fs.create("${b.path}/$SIZE").use { it.write(ByteBuffer.wrap("$size\n".toByteArray())) }
                } catch (_: IOException) { } catch (_: RuntimeException) { } // somebody else was quicker, or the thing is on its way back
            }
            t.copy(size = size)
        }
    }.sortedByDescending { it.trashed }

    private fun size(fs: Fs, dir: String): Long =
        try { fs.list(dir).sumOf { if (it.isDir) size(fs, it.path) else it.size.coerceAtLeast(0) } } catch (_: IOException) { 0 } catch (_: RuntimeException) { 0 }
}

/**
 * A small list, in the private folder of the app, of the files that are half written right now. After a crash
 * [recover] uses it to clean up; nothing on the storage is ever searched for.
 */
internal class Journal(private val file: File?) {
    private val open = LinkedHashSet<String>()
    /** Left by a run before this one and not to be reached now (the card is out): tried again at every [recover]. */
    private val deferred = LinkedHashSet<String>()
    private var out: FileOutputStream? = null
    private var written = 0

    /** [tmp] is a half copy: it is worthless after a crash. */
    @Synchronized fun part(tmp: String) = add("P\t${esc(tmp)}")
    @Synchronized fun partDone(tmp: String) = remove("P\t${esc(tmp)}")
    /** [tmp] is a real file of the user under a passing name; it belongs to [home]. */
    @Synchronized fun hidden(tmp: String, home: String) { add("R\t${esc(tmp)}\t${esc(home)}"); try { out?.fd?.sync() } catch (_: IOException) { } }
    @Synchronized fun hiddenDone(tmp: String, home: String) = remove("R\t${esc(tmp)}\t${esc(home)}")

    /** The work is over but [tmp] could not be cleaned up (the card was pulled out): [recover] sees to it when it is back. */
    @Synchronized fun left(tmp: String) { val l = open.filter { it.split('\t')[1] == esc(tmp) }; open -= l.toSet(); deferred += l }

    private fun add(line: String) {
        file ?: return
        open += line
        try {
            val o = out ?: FileOutputStream(file, true).also { out = it }
            o.write("$line\n".toByteArray())
            written += line.length
        } catch (_: IOException) { } // no journal is no reason to refuse a copy
    }

    private fun remove(line: String) {
        if (open.remove(line) && written > 65536) rewrite()
    }

    /** Lines of finished files do no harm, so they go only now and then: here at the end of an operation. */
    @Synchronized fun tidy() { if (open.isEmpty() && deferred.isEmpty() && written > 0) rewrite() }

    private fun rewrite() {
        written = 0
        try {
            out?.close()
            out = null
            val f = file ?: return
            if (open.isEmpty() && deferred.isEmpty()) FileOutputStream(f).close() else f.writeText((open + deferred).joinToString("") { "$it\n" })
        } catch (_: IOException) { }
    }

    @Synchronized fun recover(fs: Fs) {
        val f = file ?: return
        val lines = try { if (f.exists()) f.readLines() else return } catch (_: IOException) { return }
        val todo = lines.toSet() + deferred - open
        deferred.clear()
        for (line in todo) {
            val a = line.split('\t').map(::unesc)
            val tmp = a.getOrNull(1) ?: continue
            try {
                if (!fs.mounted(fs.volume(tmp))) { deferred += line; continue } // the card is out: try again next time
                val e = fs.stat(tmp) ?: continue
                if (a[0] == "P" && !e.isDir && Names.isPart(nameOf(tmp))) fs.delete(tmp)
                if (a[0] == "R" && a.size > 2) {
                    val dir = parentOf(a[2])
                    val home = if (fs.stat(a[2]) == null) a[2]
                        else "$dir/" + Names.free(nameOf(a[2]), e.isDir) { fs.stat("$dir/$it") != null }
                    fs.rename(tmp, home)
                }
            } catch (_: IOException) {
                deferred += line
            }
        }
        rewrite()
    }

    private fun esc(s: String) = s.replace("%", "%25").replace("\n", "%0A").replace("\r", "%0D").replace("\t", "%09")
    private fun unesc(s: String) = s.replace("%09", "\t").replace("%0D", "\r").replace("%0A", "\n").replace("%25", "%")
}
