package com.sm.ganjeh.core.ops

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

/** One block of the storage map. [children] are the biggest ones, by size; the small rest is only a sum. */
class DiskNode internal constructor(
    val name: String,
    val isDir: Boolean,
    val size: Long,
    /** Number of files in it, 1 for a file. */
    val files: Int,
    val children: List<DiskNode>,
    val restSize: Long,
    val restFiles: Int,
    /** False while the scan is still running. */
    val complete: Boolean,
) {
    var parent: DiskNode? = null
        private set
    /** The name of the top node is its whole path. */
    val path: String get() = parent?.let { "${it.path}/$name" } ?: name

    init { for (c in children) c.parent = this }
}

object DiskMap {
    private const val KEEP = 48

    private class Dir(val name: String, val up: Dir?) {
        var size = 0L
        var files = 0
        val dirs = ArrayList<Dir>(0)
        /** The biggest files, by size. */
        var top: List<Entry> = emptyList()
    }

    /** The sizes of everything below [root]. Gives a rough map every 300 ms and the whole one at the end. */
    fun scan(root: String): Flow<DiskNode> = channelFlow {
        val top = Dir(root.trimEnd('/'), null)
        val fs = FileOps.fs
        val ticker = launch { while (true) { delay(300); send(synchronized(top) { node(top, 3, false) }) } }
        walk(fs, top.name, top) { dir, _, rows ->
            val files = rows.filter { !it.isDir && !it.special }
            val best = if (files.size > KEEP) files.sortedByDescending { it.size }.subList(0, KEEP).toList() else files.sortedByDescending { it.size }
            val size = files.sumOf { it.size }
            val kids = rows.mapNotNull { if (it.isDir) Dir(it.name, dir) else null }
            synchronized(top) {
                dir.top = best
                dir.dirs += kids
                var d: Dir? = dir
                while (d != null) { d.size += size; d.files += files.size; d = d.up }
            }
            kids
        }
        ticker.cancel()
        send(synchronized(top) { node(top, Int.MAX_VALUE, true) })
    }.buffer(Channel.CONFLATED).flowOn(Dispatchers.IO)

    private fun node(d: Dir, depth: Int, complete: Boolean): DiskNode {
        val kids = ArrayList<DiskNode>()
        if (depth > 0) {
            // Merges two sorted lists, so that only the blocks that are kept are built.
            val dirs = d.dirs.sortedByDescending { it.size }
            var i = 0
            var j = 0
            while (kids.size < KEEP && (i < dirs.size || j < d.top.size)) {
                val dir = dirs.getOrNull(i)
                val file = d.top.getOrNull(j)
                val size = maxOf(dir?.size ?: -1L, file?.size ?: -1L)
                if (size <= d.size / 1000 && kids.size >= 8) break // too small to be seen
                if (file == null || dir != null && dir.size >= file.size) { kids += node(dir!!, depth - 1, complete); i++ } else {
                    kids += DiskNode(file.name, false, file.size, 1, emptyList(), 0, 0, complete)
                    j++
                }
            }
        }
        return DiskNode(d.name, true, d.size, d.files, kids, d.size - kids.sumOf { it.size }, d.files - kids.sumOf { it.files }, complete)
    }

    /**
     * Reads every folder below [root] with four workers. [visit] gets the rows of one folder and gives
     * back one tag for each folder among them, in the same order. A folder that cannot be read has one special row.
     */
    internal suspend fun <T> walk(fs: Fs, root: String, tag: T, visit: (T, String, List<Entry>) -> List<T>) = coroutineScope {
        val todo = Channel<Pair<String, T>>(Channel.UNLIMITED)
        val open = AtomicInteger(1)
        todo.send(root to tag)
        repeat(4) {
            launch(Dispatchers.IO) {
                for ((path, t) in todo) {
                    ensureActive()
                    val rows = try { fs.list(path) } catch (_: IOException) { listOf(Entry("$path/?", "?", false, -1, 0, true)) }
                    val tags = visit(t, path, rows)
                    var k = 0
                    open.addAndGet(tags.size)
                    for (r in rows) if (r.isDir) todo.trySend(r.path to tags[k++])
                    if (open.decrementAndGet() == 0) todo.close()
                }
            }
        }
    }
}

/** What [Cleaner.scan] found so far. */
class CleanResult(
    val files: Int,
    /** The largest files, biggest first. */
    val largest: List<Entry>,
    /** Groups of files with exactly the same content, the biggest gain first. */
    val duplicates: List<List<Entry>>,
    /** Folders without a single file in them, only the topmost of each branch. */
    val empty: List<Entry>,
    /** 0..1 */
    val progress: Float,
) {
    val done: Boolean get() = progress >= 1f
}

object Cleaner {
    private const val EDGE = 16 * 1024
    private val SYSTEM = setOf("Android", "Alarms", "Audiobooks", "DCIM", "Documents", "Download", "Movies", "Music", "Notifications",
        "Pictures", "Podcasts", "Recordings", "Ringtones", Trash.DIR)

    private class Dir(val entry: Entry?, val up: Dir?) {
        @Volatile var used = false
        fun use() { var d: Dir? = this; while (d != null && !d.used) { d.used = true; d = d.up } }
    }

    /** Looks through a volume or a folder. The trash and the Android folder stay out of it. */
    fun scan(root: String, keepLargest: Int = 200): Flow<CleanResult> = channelFlow {
        val fs = FileOps.fs
        val base = root.trimEnd('/')
        val files = ArrayList<Entry>()
        val dirs = ArrayList<Dir>()
        DiskMap.walk(fs, base, Dir(null, null)) { dir, path, rows ->
            val kids = ArrayList<Dir>()
            val mine = ArrayList<Entry>()
            for (r in rows) if (r.isDir) kids += Dir(r, dir) else { dir.use(); if (!r.special) mine += r }
            if (path == base) for (k in kids) if (k.entry!!.name in SYSTEM) k.use()
            synchronized(files) { files += mine; dirs += kids }
            kids
        }
        files.removeAll { skipped(it.path, base) }
        files.sortWith(compareByDescending<Entry> { it.size }.thenBy { it.path })
        val largest = files.take(keepLargest)
        val empty = dirs.filter { !it.used && it.up!!.let { u -> u.used || u.entry == null } && !skipped(it.entry!!.path, base) && "/." !in it.entry.path }.map { it.entry!! }
        send(CleanResult(files.size, largest, emptyList(), empty, 0.1f))
        val found = ArrayList<List<Entry>>()
        same(fs, files) { group, part ->
            if (group != null) found += group
            trySend(CleanResult(files.size, largest, found.sortedByDescending { it[0].size * (it.size - 1) }, empty, 0.1f + 0.89f * part))
        }
        send(CleanResult(files.size, largest, found.sortedByDescending { it[0].size * (it.size - 1) }, empty, 1f))
    }.buffer(Channel.CONFLATED).flowOn(Dispatchers.IO)

    private fun skipped(path: String, base: String) = path.startsWith("$base/${Trash.DIR}/") || path.startsWith("$base/Android/")

    /** [files] by size. First the size, then both ends, and only then the whole content is compared. */
    private suspend fun ProducerScope<CleanResult>.same(fs: Fs, files: List<Entry>, found: (List<Entry>?, Float) -> Unit) {
        val groups = ArrayList<List<Entry>>()
        var i = 0
        while (i < files.size) {
            var j = i + 1
            while (j < files.size && files[j].size == files[i].size) j++
            if (j - i > 1 && files[i].size > 0) groups += files.subList(i, j)
            i = j
        }
        val total = groups.sumOf { it[0].size * it.size }.coerceAtLeast(1)
        var done = 0L
        for (g in groups) {
            val size = g[0].size
            for (g1 in g.split { edges(fs, it) }) {
                val sure = if (size <= 2 * EDGE) listOf(g1) else g1.split { whole(fs, it) }
                for (s in sure) found(s, done.toFloat() / total)
            }
            done += size * g.size
            found(null, done.toFloat() / total)
        }
    }

    private suspend fun List<Entry>.split(key: suspend (Entry) -> String?): List<List<Entry>> {
        val map = LinkedHashMap<String, ArrayList<Entry>>()
        for (e in this) {
            currentCoroutineContext().ensureActive()
            val k = try { key(e) } catch (_: IOException) { null } ?: continue // gone or locked: no duplicate
            map.getOrPut(k) { ArrayList(2) } += e
        }
        return map.values.filter { it.size > 1 }
    }

    /** Small files are read as a whole here. */
    private fun edges(fs: Fs, e: Entry): String? = fs.read(e.path).use { ch ->
        if (ch.size() != e.size) return null
        val b = ByteBuffer.allocate(minOf(e.size, 2L * EDGE).toInt())
        if (e.size > 2 * EDGE) b.limit(EDGE)
        while (b.hasRemaining()) if (ch.read(b) < 0) return null
        if (e.size > 2 * EDGE) {
            b.limit(2 * EDGE)
            ch.position(e.size - EDGE)
            while (b.hasRemaining()) if (ch.read(b) < 0) return null
        }
        hex(MessageDigest.getInstance("SHA-256").digest(b.array()))
    }

    private suspend fun whole(fs: Fs, e: Entry): String? {
        var sum: String? = null
        Checksums.run(fs, e.path, "SHA-256") { sum = it.value }
        return sum
    }
}

/** [value] is set when it is done. */
class Checksum(val bytes: Long, val total: Long, val value: String?)

object Checksums {
    fun md5(path: String): Flow<Checksum> = of(path, "MD5")
    fun sha256(path: String): Flow<Checksum> = of(path, "SHA-256")

    private fun of(path: String, kind: String): Flow<Checksum> = flow {
        try { run(FileOps.fs, path, kind) { emit(it) } } catch (e: IOException) { throw e.asOpError(path) }
    }.buffer(Channel.CONFLATED).flowOn(Dispatchers.IO)

    internal suspend fun run(fs: Fs, path: String, kind: String, tell: suspend (Checksum) -> Unit) {
        val md = MessageDigest.getInstance(kind)
        fs.read(path).use { ch ->
            val total = ch.size()
            val b = ByteBuffer.allocateDirect(1 shl 18)
            var n = 0L
            while (ch.read(b) >= 0) {
                currentCoroutineContext().ensureActive()
                n += b.position()
                b.flip()
                md.update(b)
                b.clear()
                tell(Checksum(n, total, null))
            }
            tell(Checksum(n, total, hex(md.digest())))
        }
    }
}

private fun hex(b: ByteArray): String {
    val s = StringBuilder(b.size * 2)
    for (x in b) s.append("0123456789abcdef"[x.toInt() shr 4 and 15]).append("0123456789abcdef"[x.toInt() and 15])
    return s.toString()
}
