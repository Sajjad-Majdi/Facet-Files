package com.sm.ganjeh.core.ops

import android.util.Log
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.ReadableByteChannel
import java.nio.channels.SeekableByteChannel
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32

/** The user stopped it. */
private class Stop : RuntimeException(null, null, false, false)

/** Going on makes no sense: the volume is full, gone or read-only. */
private class Fatal(val error: OpError) : RuntimeException(error)

/** Something that can be copied: a real file, or an entry of an archive. */
internal abstract class Src(val path: String, val name: String, val isDir: Boolean, val size: Long, val modified: Long, val special: Boolean) {
    abstract fun children(): List<Src>
    abstract fun open(): ReadableByteChannel
    /** The checksum that the content must have, when it is known before. */
    open val crc: Long? get() = null
    /** Still the same as at the start? */
    open fun unchanged() = true
    fun entry() = Entry(path, name, isDir, size, modified)
}

internal class FsSrc(private val fs: Fs, e: Entry) : Src(e.path, e.name, e.isDir, e.size, e.modified, e.special) {
    override fun children() = fs.list(path).map { FsSrc(fs, it) }
    override fun open() = fs.read(path)
    override fun unchanged() = fs.stat(path).let { it != null && !it.isDir && it.size == size && it.modified == modified }
}

private class ZipSrc(private val ch: SeekableByteChannel, private val node: ZipNode, private val vol: Vol) :
    Src(node.path, Names.fit(node.name, vol), node.isDir, node.size, node.modified, false) {
    override fun children() = node.children.map { ZipSrc(ch, it, vol) }
    override fun open() = Zips.data(ch, node)
    override val crc get() = node.crc
}

/**
 * The work of one operation, on one thread. The rules that keep files safe:
 * nothing is ever overwritten; a file under its final name is always complete; a source goes away only after
 * its own copy was read back and found equal; every step that changes something is written down for the undo.
 */
internal class Run(private val ops: Ops, private val op: Op) {
    private val fs = ops.fs
    private val run = System.currentTimeMillis().toString(36) + (runs.incrementAndGet() and 0xFFFF).toString(36)
    private var parts = 0

    private val undo = ArrayList<Undo>()
    private val failed = ArrayList<Failure>()
    private var failedCount = 0
    private var skipped = 0
    private val results = ArrayList<String>()
    private val seen = LinkedHashSet<String>()
    private var trashed = false
    /** Old and new places, for [Ops.moved]. */
    private val moves = ArrayList<Pair<String, String>>()

    private var moving = false
    /** Answers that hold "for all": one for files, one for folders. */
    private var forFiles: Choice? = null
    private var forDirs: Choice? = null
    /** Names that this operation itself has taken, in small letters. */
    private val mine = HashSet<String>()

    private var bytes = 0L
    private var total = 0L
    private var files = 0
    private var filesTotal = 0
    private var name = ""
    private var speed = 0L
    private var lastShow = 0L
    private var lastSpeed = System.nanoTime()
    private var lastBytes = 0L

    private val buf by lazy { ByteBuffer.allocateDirect(1 shl 19) }

    fun exec(): OpState.End {
        var error: OpError? = null
        var stopped = false
        try {
            op.work(this)
        } catch (_: Stop) {
            stopped = true
        } catch (e: Fatal) {
            error = e.error
        } catch (e: Throwable) {
            error = e.asOpError(op.items.firstOrNull().orEmpty())
        }
        ops.journal.tidy()
        if (trashed) ops.trashChanged()
        try { if (moves.isNotEmpty()) ops.moved(moves) } catch (e: RuntimeException) { Log.w("ganjeh", "moved", e) }
        try { if (seen.isNotEmpty()) seen.chunked(200).forEach(ops.media) } catch (e: RuntimeException) { Log.w("ganjeh", "media scan", e) }
        val sum = Summary(files, bytes, skipped, failed, failedCount, results)
        if (op.kind != OpKind.Undo) op.undo = undo
        if (error == null && failedCount > 0 && files == 0 && skipped == 0) error = failed[0].let { OpError(it.reason, it.detail) }
        for (f in failed) Log.w("ganjeh", "${op.kind} ${f.reason}: ${f.detail}")
        return when {
            stopped -> OpState.Cancelled(sum)
            error != null -> OpState.Failed(error.reason, error.detail, sum).also { Log.w("ganjeh", "${op.kind} failed", error) }
            else -> OpState.Done(sum, op.undo.isNotEmpty())
        }
    }

    // ---- progress, failures, questions ----

    private fun check() { if (op.stop) throw Stop() }

    private fun show(force: Boolean = false) {
        val now = System.nanoTime()
        if (!force && now - lastShow < 80_000_000) return
        lastShow = now
        val dt = now - lastSpeed
        if (dt > 500_000_000) {
            val s = ((bytes - lastBytes) * 1e9 / dt).toLong()
            speed = if (speed == 0L) s else (speed * 6 + s * 4) / 10
            lastSpeed = now
            lastBytes = bytes
        }
        op.flow.value = OpState.Running(bytes, maxOf(total, bytes), files, maxOf(filesTotal, files), name, speed)
    }

    private fun counting() {
        val now = System.nanoTime()
        if (now - lastShow < 80_000_000) return
        lastShow = now
        op.flow.value = OpState.Counting(filesTotal, total)
    }

    private fun done(path: String?) {
        files++
        if (path != null) results += path
        show()
    }

    private fun note(vararg paths: String) { seen += paths }

    /** Writes the failure down. Goes on with the next file, unless every other file would fail too. */
    private fun fail(path: String, e: Exception, vararg near: String): Boolean {
        if (e is Stop || e is Fatal) throw e
        var err = e.asOpError(path)
        if (err.reason in UNCLEAR && (near.asList() + path).any { isPlace(it) && !fs.mounted(fs.volume(it)) }) err = OpError(Reason.VolumeGone, err.detail, e)
        if (err.reason in FATAL) throw Fatal(err)
        failedCount++
        if (failed.size < 100) failed += Failure(path, err.reason, err.detail)
        return false
    }

    /** False for a path inside of an archive. */
    private fun isPlace(p: String) = p.startsWith('/') || p.length > 2 && p[1] == ':'

    private fun ask(new: Entry, old: Entry): Choice {
        val dirs = new.isDir && old.isDir
        val choices = ArrayList<Choice>(4)
        choices += Choice.Skip
        choices += Choice.KeepBoth
        if (!within(old.path, new.path)) choices += Choice.Replace
        if (dirs) choices += Choice.Merge
        (if (dirs) forDirs else forFiles)?.let { if (it in choices) return it }
        val clash = Clash(new, old, choices)
        op.flow.value = OpState.Asking(clash)
        ops.refresh()
        if (op.stop) clash.answer.complete(null)
        val a = clash.answer.get()
        show(true)
        ops.refresh()
        val (choice, all) = a ?: throw Stop()
        if (all) if (dirs) forDirs = choice else forFiles = choice
        lastSpeed = System.nanoTime()
        lastBytes = bytes
        return choice
    }

    // ---- places ----

    private fun source(path: String): Entry {
        val real = fs.real(path)
        return fs.stat(real) ?: throw OpError(Reason.Missing, path)
    }

    /** Things that must never move or go: a whole volume, its Android folder, the trash itself. */
    private fun guard(path: String) {
        val root = fs.volume(path).root
        if (within(path, root) || path.equals("$root/Android", true) || path == Trash.base(root)) throw OpError(Reason.Denied, "$path is protected")
    }

    private fun folder(path: String): String {
        val real = fs.real(path)
        val e = fs.stat(real) ?: throw OpError(if (fs.mounted(fs.volume(real))) Reason.Missing else Reason.VolumeGone, path)
        if (!e.isDir) throw OpError(Reason.Missing, "$path is not a folder")
        if (Trash.boxOf(real, fs.volume(real).root) != null) throw OpError(Reason.Denied, "$path is in the trash")
        return real
    }

    private fun inside(dir: String, path: String): Boolean {
        var p = path
        while (p.length > 1) {
            if (p == dir || p.equals(dir, true) && fs.same(p, dir)) return true
            p = p.substringBeforeLast('/', "")
        }
        return false
    }

    /** Makes [dir] with all its parents and returns the topmost one that was new. */
    private fun folders(dir: String): String? {
        val e = fs.stat(dir)
        if (e != null) return if (e.isDir) null else throw OpError(Reason.NameTaken, dir)
        if (dir.length <= fs.volume(dir).root.length) throw OpError(Reason.VolumeGone, dir)
        val top = folders(parentOf(dir))
        fs.mkdir(dir)
        note(dir)
        return top ?: dir
    }

    private fun checkName(name: String, vol: Vol) { Names.problem(name, vol)?.let { throw OpError(it, name) } }

    private fun freeIn(dir: String, name: String, isDir: Boolean) = Names.free(name, isDir) { fs.stat("$dir/$it") != null }

    private inline fun quiet(block: () -> Unit) { try { block() } catch (_: IOException) { } }

    // ---- copy and move ----

    private var need = 0L

    /** Counts [src]. [at] is the place it goes to, while something is there already: that part can still be skipped, so it does not count as needed. */
    private fun measure(src: Src, at: String?, block: Long) {
        check()
        if (src.isDir) {
            val kids = try { src.children() } catch (_: IOException) { return }
            for (c in kids) measure(c, at?.let { "$it/${c.name}" }?.takeIf { fs.stat(it) != null }, block)
        } else if (!src.special) {
            filesTotal++
            total += src.size
            if (at == null) need += (src.size + block - 1) / block * block
            counting()
        }
    }

    private fun sameVolume(a: String, b: String) = fs.volume(a).root == fs.volume(b).root

    fun transfer(items: List<String>, destDir: String, move: Boolean) {
        moving = move
        val dir = folder(destDir)
        val list = ArrayList<FsSrc>()
        for (i in items) try {
            val e = source(i)
            if (move) guard(e.path)
            if (e.isDir && inside(e.path, dir)) throw OpError(Reason.IntoItself, "$i into $dir")
            list += FsSrc(fs, e)
        } catch (e: Exception) { fail(i, e, dir) }
        val space = fs.space(dir)
        for (s in list) if (move && sameVolume(s.path, dir)) filesTotal++
            else measure(s, "$dir/${s.name}".takeIf { fs.stat(it) != null }, space.block)
        if (need > space.free) throw Fatal(OpError(Reason.NoSpace, "$need bytes needed, ${space.free} free in $dir"))
        for (s in list) put(s, dir, s.name, null)
    }

    /**
     * Brings [src] into the folder [dir] as [name]. [tree] is set while a folder is filled that did not exist
     * before. Returns true when all of it arrived.
     */
    private fun put(src: Src, dir: String, name: String, tree: Undo.Made?): Boolean {
        check()
        this.name = src.name
        try {
            if (src.special) throw OpError(if (src.size < 0) Reason.Denied else Reason.Unsupported, "${src.path} is a link or a device")
            checkName(name, fs.volume(dir))
            var target = "$dir/$name"
            var replace: Entry? = null
            var merge = false
            val old = fs.stat(target)
            if (old != null) {
                val self = src is FsSrc && (src.path == target || fs.same(src.path, target))
                if (self && moving) throw OpError(Reason.SamePlace, target)
                // A copy next to its source, and two sources with one name, need no question.
                val choice = if (self || tree != null || target.lowercase() in mine) Choice.KeepBoth else ask(src.entry(), old)
                when (choice) {
                    Choice.Skip -> { skip(src); return false }
                    Choice.KeepBoth -> target = "$dir/${freeIn(dir, name, src.isDir)}"
                    Choice.Merge -> merge = true
                    Choice.Replace -> { guard(target); replace = old }
                }
            }
            if (tree == null && !merge) mine += target.lowercase()
            return if (src.isDir) putDir(src, target, merge, replace, tree) else putFile(src, target, replace, tree)
        } catch (e: Exception) {
            return fail(src.path, e, dir)
        }
    }

    private fun skip(src: Src) {
        skipped++
        if (moving && op.kind == OpKind.Move && total == 0L) return
        val f = filesTotal
        val t = total
        val n = need
        measure(src, null, 1)
        need = n
        // measure() added it a second time: take it out twice
        filesTotal = maxOf(files, 2 * f - filesTotal)
        total = maxOf(bytes, 2 * t - total)
        show()
    }

    /** The quick way for a move: a new name on the same volume. False when it has to be copied. */
    private fun renamed(src: Src, target: String, replace: Entry?, tree: Undo.Made?): Boolean {
        if (!moving || src !is FsSrc || !sameVolume(src.path, target)) return false
        val t = replace?.let(::toTrash)
        try {
            fs.rename(src.path, target)
        } catch (e: Exception) {
            t?.let(::putBack)
            if (e is CrossVolume) return false
            throw e
        }
        if (tree == null) undo += Undo.Moved(src.path, target)
        moves += src.path to target
        note(src.path, target)
        done(target.takeIf { tree == null })
        return true
    }

    private fun putDir(src: Src, target: String, merge: Boolean, replace: Entry?, tree: Undo.Made?): Boolean {
        if (!merge && renamed(src, target, replace, tree)) return true
        val kids = src.children() // before anything is made: an unreadable folder changes nothing
        val mark = moves.size
        if (merge) {
            var all = true
            for (c in kids) all = put(c, target, c.name, null) && all
            if (moving && all) {
                fs.delete(src.path) // fails when something new came in, and that is right
                undo += Undo.Gone(src.path)
                moves += src.path to target
                note(src.path)
            }
            return all
        }
        val t = replace?.let(::toTrash)
        try { fs.mkdir(target) } catch (e: Exception) { t?.let(::putBack); throw e }
        val made = tree ?: Undo.Made(target, true)
        val step = if (moving) Undo.Moved(src.path, target, true) else made
        if (tree == null) {
            undo += step
            results += target
            note(src.path, target)
        } else if (!moving) tree.add(target)
        var all = false
        try {
            all = kids.fold(true) { ok, c -> put(c, target, c.name, made) && ok }
            quiet { fs.setModified(target, src.modified) }
            if (moving && all) {
                fs.delete(src.path)
                moves.subList(mark, moves.size).clear() // the folder stands for its files
                moves += src.path to target
            }
            if (all) (step as? Undo.Moved)?.partial = false
            if (all && kids.isEmpty()) files++
        } finally {
            if (!all) quiet {
                fs.delete(target) // works only when nothing at all arrived
                if (tree == null) { undo.remove(step); results -= target }
                t?.let(::putBack)
            }
        }
        return all
    }

    private fun putFile(src: Src, target: String, replace: Entry?, tree: Undo.Made?): Boolean {
        if (renamed(src, target, replace, tree)) return true
        val dir = parentOf(target)
        if (src.size > fs.volume(target).maxFile) throw OpError(Reason.TooBig, "${src.path}: ${src.size}")
        if (src.size > 1 shl 20 && fs.space(dir).free < src.size) throw OpError(Reason.NoSpace, "${src.path}: ${src.size}")
        val from = bytes
        val tmp = part(target)
        var placed = false
        try {
            stream(src, tmp)
            if (!src.unchanged()) throw OpError(Reason.Changed, src.path)
            // From here to the end nothing is cancelled any more.
            quiet { fs.setModified(tmp, src.modified) }
            val t = replace?.let(::toTrash)
            try { fs.rename(tmp, target) } catch (e: Exception) { t?.let(::putBack); throw e }
            placed = true
            ops.journal.partDone(tmp)
            if (moving) dropSource(src, target, t)
            if (moving) moves += src.path to target
            if (tree == null) undo += if (moving) Undo.Moved(src.path, target) else Undo.Made(target, false)
            else if (!moving) tree.add(target)
        } catch (e: Exception) {
            bytes = from
            throw e
        } finally {
            if (!placed) dropPart(tmp)
        }
        if (tree == null) note(target)
        if (moving && tree == null) note(src.path)
        done(target.takeIf { tree == null })
        return true
    }

    private fun part(target: String): String {
        val tmp = "${parentOf(target)}/${Names.part(nameOf(target), run + (parts++).toString(36))}"
        ops.journal.part(tmp)
        return tmp
    }

    /** What cannot be removed now stays in the journal for the next start. */
    private fun dropPart(tmp: String) = quiet {
        if (fs.stat(tmp) != null) fs.delete(tmp)
        if (fs.mounted(fs.volume(tmp))) ops.journal.partDone(tmp) else ops.journal.left(tmp)
    }

    /** Copies the content. Files of the user are read back piece by piece and compared before they count as copied. */
    private fun stream(src: Src, tmp: String) {
        var copied = 0L
        val piece = CRC32()
        val whole = src.crc?.let { CRC32() }
        var back: SeekableByteChannel? = null
        fs.create(tmp).use { out ->
            try {
                src.open().use { inp ->
                    while (true) {
                        piece.reset()
                        val start = copied
                        var end = false
                        while (copied - start < PIECE) {
                            check()
                            buf.clear()
                            if (inp.read(buf) < 0) { end = true; break }
                            buf.flip()
                            val n = buf.remaining()
                            if (copied + n > src.size) throw OpError(if (whole == null) Reason.Changed else Reason.BadZip, "${src.path} is longer than ${src.size}")
                            (whole ?: piece).update(buf)
                            buf.flip()
                            out.write(buf)
                            copied += n
                            bytes += n
                            show()
                        }
                        // Writing it out in pieces keeps the progress honest on slow cards.
                        if (whole == null || copied >= 1 shl 20) out.sync()
                        if (whole == null && copied > start) {
                            val b = back ?: fs.read(tmp).also { back = it }
                            compare(b, start, copied - start, piece.value, src.path)
                        }
                        if (end) break
                    }
                }
            } finally {
                back?.close()
            }
        }
        if (copied != src.size) throw OpError(if (whole == null) Reason.Changed else Reason.BadZip, "${src.path}: $copied of ${src.size}")
        if (whole != null && whole.value != src.crc) throw OpError(Reason.BadZip, "${src.path}: checksum")
        if (fs.stat(tmp)?.size != copied) throw OpError(Reason.Damaged, "$tmp: size")
    }

    private fun compare(back: SeekableByteChannel, start: Long, length: Long, crc: Long, path: String) {
        val c = CRC32()
        var left = length
        back.position(start)
        while (left > 0) {
            check()
            buf.clear()
            if (left < buf.capacity()) buf.limit(left.toInt())
            val n = back.read(buf)
            if (n < 0) break
            buf.flip()
            c.update(buf)
            left -= n
        }
        if (left != 0L || c.value != crc) throw OpError(Reason.Damaged, "$path: the copy differs after $start")
    }

    /** The end of a move between volumes. When the source cannot go, the copy goes again: one file, one place. */
    private fun dropSource(src: Src, target: String, replaced: Undo.Trashed?) {
        try {
            fs.syncDir(parentOf(target))
            if (fs.stat(target)?.size != src.size) throw OpError(Reason.Damaged, target)
            if (!src.unchanged()) throw OpError(Reason.Changed, src.path)
            fs.delete(src.path)
        } catch (e: Exception) {
            val there = try { fs.stat(src.path) != null } catch (_: IOException) { false }
            if (there) quiet {
                fs.delete(target)
                replaced?.let(::putBack)
            } else if (e !is OpError || e.reason != Reason.Damaged) return // the source is gone and the copy is good
            throw e
        }
    }

    fun replace(path: String, with: String) {
        val e = source(with)
        val target = fs.real(path)
        if (e.isDir) throw OpError(Reason.Unsupported, with)
        val dir = folder(parentOf(target))
        moving = true
        forFiles = Choice.Replace
        filesTotal = 1
        total = if (sameVolume(e.path, dir)) 0 else e.size
        put(FsSrc(fs, e), dir, nameOf(target), null)
        moves.clear() // new content for an old place, nothing has moved
    }

    // ---- trash and delete ----

    fun trash(items: List<String>) {
        filesTotal = items.size
        for (i in items) {
            check()
            name = nameOf(i)
            try {
                val e = source(i)
                guard(e.path)
                val root = fs.volume(e.path).root
                if (Trash.boxOf(e.path, root) != null) deleteOne(e, root) else {
                    toTrash(e)
                    files++
                }
                show()
            } catch (e: Exception) { fail(i, e, i) }
        }
    }

    private fun toTrash(e: Entry): Undo.Trashed {
        val root = fs.volume(e.path).root
        val id = System.currentTimeMillis().toString(36) + "-" + run + (parts++).toString(36)
        val box = "${Trash.base(root)}/$id"
        try {
            Trash.ensure(fs, root)
            fs.mkdir(box)
            Trash.write(fs, box, root, Trash.Info(e.path, System.currentTimeMillis(), if (e.isDir) -1 else e.size))
        } catch (x: Exception) {
            dropBox(box)
            val err = x.asOpError(box)
            throw if (err.reason == Reason.NoSpace || err.reason == Reason.VolumeGone || !fs.mounted(fs.volume(root))) err else OpError(Reason.NoTrash, err.detail, x)
        }
        val place = "$box/" + if (e.name.startsWith(Trash.INFO)) "_" + e.name.take(60) else e.name
        try {
            fs.rename(e.path, place)
        } catch (x: CrossVolume) {
            // A folder of the volume can be mounted from elsewhere. Then it takes a verified copy.
            val was = moving
            val mark = moves.size
            moving = true
            val all = try { put(FsSrc(fs, e), box, nameOf(place), Undo.Made(box, true)) } finally {
                moving = was
                moves.subList(mark, moves.size).clear()
                if (fs.stat(place) == null) dropBox(box)
            }
            if (!all) throw OpError(Reason.NoTrash, e.path, x)
        } catch (x: Exception) {
            dropBox(box)
            throw x
        }
        trashed = true
        note(e.path)
        return Undo.Trashed(id, e.path, root).also { undo += it }
    }

    /** Removes a box that holds nothing but its record. */
    private fun dropBox(box: String) = quiet {
        val rows = if (fs.stat(box) != null) fs.list(box) else return@quiet
        if (rows.any { !it.name.startsWith(Trash.INFO) }) return@quiet
        synchronized(Trash) { // no list writes a size into it meanwhile
            for (r in fs.list(box)) if (r.name.startsWith(Trash.INFO)) fs.delete(r.path)
            fs.delete(box)
        }
    }

    private fun putBack(t: Undo.Trashed) {
        if (unTrash(t.root, t.id, t.path) != null) undo.remove(t)
    }

    /** Back to the old place, or beside it when that is taken. What has no known place goes to a folder with a clear name. */
    private fun unTrash(root: String, id: String, from: String? = null): String? {
        val item = Trash.item(fs, root, id, from) ?: throw OpError(Reason.Missing, "trash $id")
        val home = item.original.ifEmpty { "$root/${Trash.FOUND}/${item.name}" }
        val dir = parentOf(home)
        folders(dir)
        var target = home
        if (fs.stat(target) != null) target = "$dir/${freeIn(dir, item.name, item.isDir)}"
        fs.rename(item.path, target)
        // the record stays until the thing is seen at its place
        if (fs.stat(target)?.isDir != item.isDir) throw OpError(Reason.Damaged, "$target is not there after its way back from ${item.path}")
        trashed = true
        if (item.original.isNotEmpty() && target != home) moves += home to target
        dropBox("${Trash.base(root)}/$id")
        note(target)
        return target
    }

    fun restore(ids: List<String>) {
        filesTotal = ids.size
        val roots = ops.roots()
        for (id in ids) {
            check()
            try {
                val root = roots.firstOrNull { id.isNotEmpty() && '/' !in id && fs.stat("${Trash.base(it)}/$id") != null } ?: throw OpError(Reason.Missing, "trash $id")
                done(unTrash(root, id))
            } catch (e: Exception) { fail(id, e) }
        }
    }

    fun delete(items: List<String>) {
        val list = items.mapNotNull {
            try { source(it).also { e -> guard(e.path) } } catch (e: Exception) { fail(it, e, it); null }
        }
        for (e in list) measure(FsSrc(fs, e), null, 1)
        total = 0
        for (e in list) try { deleteOne(e, fs.volume(e.path).root) } catch (x: Exception) { fail(e.path, x, e.path) }
    }

    fun deleteBoxes(which: (String) -> Boolean) {
        val boxes = ops.roots().flatMap { r -> try { fs.list(Trash.base(r)).filter { it.isDir && which(it.name) } } catch (_: IOException) { emptyList() } }
        for (b in boxes) measure(FsSrc(fs, b), null, 1)
        total = 0
        for (b in boxes) try { deleteOne(b, fs.volume(b.path).root) } catch (x: Exception) { fail(b.path, x, b.path) }
    }

    private fun deleteOne(e: Entry, root: String) {
        val id = Trash.boxOf(e.path, root)
        if (id.isNullOrEmpty()) { deleteTree(e); note(e.path); return }
        trashed = true
        val box = "${Trash.base(root)}/$id"
        if (e.path != box && parentOf(e.path) != box) { deleteTree(e); return } // something deeper in a trashed folder
        // The record goes last, so that a stopped delete still shows what is left.
        for (r in fs.list(box)) if (!r.name.startsWith(Trash.INFO)) deleteTree(r)
        dropBox(box)
    }

    private fun deleteTree(e: Entry): Boolean {
        check()
        try {
            var all = true
            if (e.isDir) for (c in fs.list(e.path)) all = deleteTree(c) && all
            if (all) fs.delete(e.path)
            if (all && (!e.isDir || files == 0)) files++
            name = e.name
            show()
            return all
        } catch (x: Exception) { return fail(e.path, x, e.path) }
    }

    // ---- names ----

    private class Step(val from: String, val to: String, val home: String = from)

    fun renameAll(names: List<Pair<String, String>>) {
        val steps = names.map { (path, new) ->
            val e = source(path)
            guard(e.path)
            checkName(new, fs.volume(e.path))
            Step(e.path, "${parentOf(e.path)}/$new")
        }
        val todo = steps.filter { it.from != it.to }
        files = steps.size - todo.size
        filesTotal = steps.size
        val leaving = todo.mapTo(HashSet()) { it.from.lowercase() }
        val coming = HashSet<String>()
        for (s in todo) {
            if (!coming.add(s.to.lowercase())) throw OpError(Reason.NameTaken, "${s.to} twice")
            if (s.to.lowercase() !in leaving && fs.stat(s.to) != null) throw OpError(Reason.NameTaken, s.to)
        }
        val made = ArrayList<Step>()
        try {
            // Deep ones first: the paths of the others stay right that way.
            for ((_, level) in todo.groupBy { s -> s.from.count { it == '/' } }.toSortedMap(reverseOrder())) {
                renameLevel(level, made)
                undo += Undo.Renamed(level.map { it.from to it.to })
            }
        } catch (e: Exception) {
            for (s in made.asReversed()) try {
                if (isHidden(s.from)) ops.journal.hidden(s.from, s.home)
                fs.rename(s.to, s.from)
                if (isHidden(s.to)) ops.journal.hiddenDone(s.to, s.from)
            } catch (x: IOException) { ops.journal.left(s.to); Log.w("ganjeh", "rename back ${s.to}", x) }
            undo.clear()
            files = 0
            throw e
        }
        // Where a path is after all of it: a renamed parent folder counts too.
        val byFrom = todo.associateBy { it.from }
        fun now(path: String): String {
            var d = parentOf(path)
            while (d.length > 1) {
                byFrom[d]?.let { return now(it.to) + path.substring(d.length) }
                d = d.substringBeforeLast('/', "")
            }
            return path
        }
        // In an undo an earlier step can have moved it already: then its old path is the one before that.
        val before = moves.toList()
        for (s in todo) {
            val to = now(s.to)
            val old = before.filter { within(it.second, s.from) }.maxByOrNull { it.second.length }
            moves += (if (old == null) s.from else old.first + s.from.substring(old.second.length)) to to
            note(s.from, to)
            results += to
        }
    }

    private fun isHidden(path: String) = nameOf(path).startsWith(".rename-$run")

    private fun renameLevel(level: List<Step>, made: ArrayList<Step>) {
        val waiting = level.associateByTo(LinkedHashMap()) { it.to.lowercase() }
        val ready = ArrayDeque<Step>()
        level.filterTo(ready) { fs.stat(it.to) == null }
        while (waiting.isNotEmpty()) {
            check()
            val s = ready.removeFirstOrNull()
            if (s == null) {
                // A circle, or only big and small letters change: one of them steps aside for a moment.
                val w = waiting.values.first()
                if (isHidden(w.from)) throw OpError(Reason.NameTaken, w.to)
                val aside = "${parentOf(w.from)}/.rename-$run${(parts++).toString(36)}"
                ops.journal.hidden(aside, w.from)
                fs.rename(w.from, aside)
                made += Step(w.from, aside)
                val moved = Step(aside, w.to, w.from)
                waiting[w.to.lowercase()] = moved
                val next = waiting[w.from.lowercase()]
                if (next != null && fs.stat(next.to) == null) ready += next
                continue
            }
            if (waiting.remove(s.to.lowercase()) == null) continue
            name = nameOf(s.to)
            fs.rename(s.from, s.to)
            made += s
            if (s.from != s.home) ops.journal.hiddenDone(s.from, s.home)
            files++
            show()
            waiting[s.from.lowercase()]?.let { if (fs.stat(it.to) == null) ready += it }
        }
    }

    fun make(dir: String, name: String, isDir: Boolean) {
        val d = folder(dir)
        checkName(name, fs.volume(d))
        val path = "$d/$name"
        if (fs.stat(path) != null) throw OpError(Reason.NameTaken, path)
        if (isDir) fs.mkdir(path) else fs.create(path).close()
        undo += Undo.Made(path, isDir)
        note(path)
        done(path)
    }

    // ---- archives ----

    fun zip(items: List<String>, destZip: String) {
        val dir = folder(parentOf(destZip))
        var target = "$dir/${nameOf(destZip)}"
        checkName(nameOf(target), fs.volume(dir))
        val list = items.mapNotNull { try { FsSrc(fs, source(it)) } catch (e: Exception) { fail(it, e, it); null } }
        if (list.isEmpty()) return
        for (s in list) measure(s, null, 1)
        val space = fs.space(dir)
        if (stored(list) > space.free) throw Fatal(OpError(Reason.NoSpace, "$need bytes, ${space.free} free in $dir"))
        var replace: Entry? = null
        fs.stat(target)?.let { old ->
            when (ask(Entry("", nameOf(target), false, total, System.currentTimeMillis()), old)) {
                Choice.KeepBoth -> target = "$dir/${freeIn(dir, nameOf(target), false)}"
                Choice.Replace -> if (list.any { within(old.path, it.path) || within(it.path, old.path) }) throw OpError(Reason.IntoItself, target) else replace = old
                else -> { skipped++; return }
            }
        }
        val tmp = part(target)
        var placed = false
        try {
            fs.create(tmp).use { out ->
                val w = ZipWriter(out)
                try {
                    val top = HashSet<String>()
                    for (s in list) {
                        val n = if (top.add(s.name.lowercase())) s.name else Names.free(s.name, s.isDir) { !top.add(it.lowercase()) }
                        pack(w, s, n, tmp)
                    }
                    if (w.count == 0) return
                    w.finish()
                    out.sync()
                } finally { w.end() }
            }
            check()
            Zips.open(fs, tmp) // reads its own table of contents back; throws when that is broken
            val t = replace?.let(::toTrash)
            try { fs.rename(tmp, target) } catch (e: Exception) { t?.let(::putBack); throw e }
            placed = true
            ops.journal.partDone(tmp)
        } finally {
            if (!placed) dropPart(tmp)
        }
        undo += Undo.Made(target, false)
        results += target
        note(target)
    }

    /** What an archive needs at least: files that are packed already do not get smaller. */
    private fun stored(list: List<Src>): Long = list.sumOf { s ->
        if (s.isDir) try { stored(s.children()) } catch (_: IOException) { 0 } else if (extOf(s.name) in Zips.PACKED) s.size else 0
    }

    private fun pack(w: ZipWriter, s: Src, path: String, self: String) {
        check()
        if (s.path == self) return
        name = s.name
        try {
            if (s.special) throw OpError(Reason.Unsupported, s.path)
            if (s.isDir) {
                val kids = s.children()
                w.add("$path/", 0, s.modified, true, null, {}, {})
                for (k in kids) pack(w, k, "$path/${k.name}", self)
                return
            }
            val from = bytes
            // A failed write breaks the archive; a failed read only leaves this file out.
            s.open().use { inp ->
                try {
                    w.add(path, s.size, s.modified, extOf(s.name) in Zips.PACKED, Reader(inp, s.path), { n ->
                        if (n != s.size || !s.unchanged()) throw Unread(OpError(Reason.Changed, s.path))
                    }) { n -> bytes += n; check(); show() }
                } catch (e: Unread) {
                    bytes = from
                    throw e.error
                } catch (e: IOException) {
                    throw Fatal(e.asOpError(self))
                }
            }
            files++
            show()
        } catch (e: Exception) { fail(s.path, e, s.path, self) }
    }

    private class Unread(val error: OpError) : RuntimeException(error)

    private class Reader(val ch: ReadableByteChannel, val path: String) : ReadableByteChannel by ch {
        override fun read(dst: ByteBuffer): Int = try { ch.read(dst) } catch (e: IOException) { throw Unread(e.asOpError(path)) }
    }

    fun unzip(zip: String, entries: List<String>?, destDir: String) {
        val file = source(zip)
        val z = Zips.open(fs, file.path)
        val nodes = entries?.mapNotNull { n -> z.find(n) ?: null.also { fail(n, OpError(Reason.Missing, n)) } } ?: z.root.children.toList()
        val dest = fs.real(destDir)
        val vol = fs.volume(dest)
        if (Trash.boxOf(dest, vol.root) != null) throw OpError(Reason.Denied, destDir)
        if (z.encrypted && nodes.all(::locked)) throw OpError(Reason.Encrypted, zip)
        if (entries == null) for (b in z.bad) fail(b, OpError(Reason.BadName, b))
        fs.read(file.path).use { ch ->
            val list = nodes.map { ZipSrc(ch, it, vol) }
            for (s in list) measure(s, "$dest/${s.name}".takeIf { fs.stat(it) != null }, 4096)
            val up = generateSequence(dest) { parentOf(it) }.first { it == "/" || fs.stat(it) != null }
            val free = fs.space(up).free
            if (need < 0 || need > free) throw Fatal(OpError(Reason.NoSpace, "$need bytes needed, $free free in $destDir"))
            val top = folders(dest)
            // A new folder for the archive goes away as a whole when this is undone.
            val made = top?.let { t -> Undo.Made(t, true).also { undo += it; results += t; if (t != dest) allBetween(t, dest).forEach(it::add) } }
            try {
                for (s in list) put(s, dest, s.name, made)
            } finally {
                if (made != null && files == 0) quiet { // nothing came out: no empty folder stays behind
                    fs.stat(made.path)?.let { unmakeDir(it, made) }
                    undo.remove(made)
                    results -= made.path
                    files = 0
                }
            }
        }
    }

    private fun allBetween(top: String, dest: String) = generateSequence(dest) { parentOf(it) }.takeWhile { it.length > top.length }

    private fun locked(n: ZipNode): Boolean = if (n.isDir) n.children.isNotEmpty() && n.children.all(::locked) else n.encrypted

    // ---- undo ----

    fun undoAll(list: List<Undo>, tell: Boolean) {
        filesTotal = list.size
        for (u in list) if (u is Undo.Moved && !sameVolume(u.from, u.to)) fs.stat(u.to)?.let { measure(FsSrc(fs, it), null, 1) }
        forFiles = Choice.KeepBoth
        for (u in list.asReversed()) {
            check()
            try {
                when (u) {
                    is Undo.Renamed -> renameAll(u.names.map { (from, to) -> to to nameOf(from) })
                    is Undo.Trashed -> done(unTrash(u.root, u.id, u.path))
                    is Undo.Gone -> folders(u.dir)
                    is Undo.Made -> unmake(u)
                    is Undo.Moved -> {
                        val e = fs.stat(u.to) ?: throw OpError(Reason.Missing, u.to)
                        folders(parentOf(u.from))
                        moving = true
                        forDirs = if (u.partial) Choice.Merge else Choice.KeepBoth
                        put(FsSrc(fs, e), parentOf(u.from), nameOf(u.from), null)
                    }
                }
            } catch (e: Exception) { fail(u.paths.first(), e, u.paths.last()) }
            if (!tell) moves.clear()
        }
    }

    /** Takes away what was made, and only that: files that came in later stay. */
    private fun unmake(u: Undo.Made) {
        val e = fs.stat(u.path) ?: return
        if (!e.isDir) { toTrash(e); files++; return }
        val (own, foreign) = count(e, u)
        if (own > 0 && foreign == 0) { toTrash(e); files++ } else unmakeDir(e, u)
        show()
    }

    /** How many files below [dir] are ours, and how many are not. */
    private fun count(dir: Entry, u: Undo.Made): Pair<Int, Int> {
        var own = 0
        var foreign = if (u.has(dir.path)) 0 else 1
        for (c in fs.list(dir.path)) if (c.isDir) count(c, u).let { own += it.first; foreign += it.second } else if (u.has(c.path)) own++ else foreign++
        return own to foreign
    }

    private fun unmakeDir(dir: Entry, u: Undo.Made) {
        for (c in fs.list(dir.path)) if (c.isDir) unmakeDir(c, u) else if (u.has(c.path)) toTrash(c)
        if (u.has(dir.path) && fs.list(dir.path).isEmpty()) { fs.delete(dir.path); note(dir.path); files++ }
    }

    private companion object {
        const val PIECE = 32L shl 20
        val runs = AtomicInteger()
        val FATAL = setOf(Reason.NoSpace, Reason.ReadOnly, Reason.VolumeGone)
        val UNCLEAR = setOf(Reason.Missing, Reason.Denied, Reason.ReadError, Reason.Unknown, Reason.NoTrash, Reason.Damaged)
    }
}
