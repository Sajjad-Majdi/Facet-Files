package com.sm.ganjeh.core.ops

import android.content.Context
import android.media.MediaScannerConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

enum class OpKind { Copy, Move, Trash, Restore, Delete, EmptyTrash, Rename, NewFolder, NewFile, Zip, Unzip, Replace, Undo }

enum class Choice { Skip, KeepBoth, Replace, Merge }

/** Two things want the same name. The operation waits until [Op.answer] or [Op.cancel] is called. */
class Clash internal constructor(
    /** What is on its way, and what is there already. */
    val new: Entry,
    val old: Entry,
    /** What can be answered here: Merge only for two folders, Replace not when it would hit the source itself. */
    val choices: List<Choice>,
) {
    internal val answer = CompletableFuture<Pair<Choice, Boolean>?>()
}

class Failure(val path: String, val reason: Reason, /** For the log, never for the user. */ val detail: String)

/** What an operation did. [results] are the new places, for selecting or showing them. */
class Summary(val files: Int, val bytes: Long, val skipped: Int, val failed: List<Failure>, val failedCount: Int, val results: List<String>)

sealed interface OpState {
    data object Queued : OpState
    data class Counting(val files: Int, val bytes: Long) : OpState
    data class Running(val bytes: Long, val total: Long, val files: Int, val filesTotal: Int, val name: String, /** Bytes per second. */ val speed: Long) : OpState {
        /** 0..1 */
        val part: Float get() = (if (total > 0) bytes.toFloat() / total else if (filesTotal > 0) files.toFloat() / filesTotal else 0f).coerceIn(0f, 1f)
    }
    data class Asking(val clash: Clash) : OpState

    sealed interface End : OpState { val summary: Summary }
    /** Finished. Look at [Summary.failed]: single files can have failed while the rest went well. */
    class Done(override val summary: Summary, val undo: Boolean) : End
    /** Nothing worked, or it had to stop in the middle. What was done until then is in [summary] and can be undone. */
    class Failed(val reason: Reason, val detail: String, override val summary: Summary) : End
    class Cancelled(override val summary: Summary) : End
}

/** One file operation. It runs by itself; look at [state]. */
class Op internal constructor(
    val id: Int,
    val kind: OpKind,
    /** The things it works on (paths, or trash ids for Restore). */
    val items: List<String>,
    /** The folder or file it writes to, if there is one. */
    val dest: String?,
    private val ops: Ops,
    /** Long data transfers wait for each other. Everything else runs at once. */
    internal val heavy: Boolean,
    /** Paths that change. Two operations on the same place never run at the same time. */
    internal val touches: Set<String>,
    internal val work: Run.() -> Unit,
) {
    internal val flow = MutableStateFlow<OpState>(OpState.Queued)
    val state: StateFlow<OpState> get() = flow

    @Volatile internal var stop = false
    @Volatile internal var started = false
    @Volatile internal var undo: List<Undo> = emptyList()
    private val undone = AtomicBoolean()

    val ended: Boolean get() = flow.value is OpState.End
    /** Also true for a cancelled or failed operation that had done a part. */
    val canUndo: Boolean get() = ended && undo.isNotEmpty() && !undone.get()

    fun cancel() {
        stop = true
        (flow.value as? OpState.Asking)?.clash?.answer?.complete(null)
        ops.cancelled(this)
    }

    /** False when the question is answered already or [choice] is not one of its [Clash.choices]. */
    fun answer(clash: Clash, choice: Choice, forAll: Boolean = false): Boolean =
        choice in clash.choices && clash.answer.complete(choice to forAll)

    /** Puts everything back. Works once; null when there is nothing to undo. */
    fun undo(): Op? = if (canUndo && undone.compareAndSet(false, true)) ops.undo(this) else null

    suspend fun await(): OpState.End = state.first { it is OpState.End } as OpState.End
}

/** The operations of the app. */
object FileOps : Ops()

/** Tests make their own; the app uses [FileOps]. */
open class Ops {
    @Volatile var fs: Fs = NioFs()
    /** Gets old and new paths after a change, so that the media library stays right. */
    @Volatile var media: (List<String>) -> Unit = {}
    /**
     * Old path to new path of everything that lives elsewhere after an operation: moved, renamed, restored
     * under another name, or put back by an undo. Not for copies, the trash and [replace]. Called once, on the
     * thread of the operation and before it ends, also when only a part was done.
     * A folder stands for everything in it. All pairs hold at the same time (names can swap): map each path
     * once, and when several pairs fit, take the one with the longest old path.
     */
    @Volatile var moved: (List<Pair<String, String>>) -> Unit = {}
    /** The roots of the mounted volumes, for the trash. */
    @Volatile var roots: () -> List<String> = { emptyList() }
    @Volatile internal var journal = Journal(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = ArrayList<Op>()
    private val ids = AtomicInteger()
    private val trashFlow = MutableStateFlow(0)
    private val activeFlow = MutableStateFlow<List<Op>>(emptyList())
    private val currentFlow = MutableStateFlow<Op?>(null)

    /** All operations that are not finished, oldest first. */
    val active: StateFlow<List<Op>> get() = activeFlow
    /** The one to show: a question first, then a long transfer, then the oldest. Null when nothing runs. */
    val current: StateFlow<Op?> get() = currentFlow
    /** Goes up whenever the content of the trash changed. */
    val trashVersion: StateFlow<Int> get() = trashFlow

    /** Once, at the start of the app. Also cleans up after a crash. */
    fun start(context: Context) {
        val app = context.applicationContext
        roots = { Dirs.roots(app) }
        media = { MediaScannerConnection.scanFile(app, it.toTypedArray(), null, null) }
        journal = Journal(File(app.filesDir, "ops-journal"))
        recover()
    }

    /** Removes half copies of a killed process. Call it again when a card comes back. */
    fun recover() { scope.launch { journal.recover(fs) } }

    // ---- operations ----

    fun copy(items: List<String>, destDir: String): Op = add(OpKind.Copy, items, destDir, true, into(items, destDir)) { transfer(items, destDir, false) }

    fun move(items: List<String>, destDir: String): Op {
        val root = fs.volume(destDir).root
        return add(OpKind.Move, items, destDir, items.any { fs.volume(it).root != root }, into(items, destDir)) { transfer(items, destDir, true) }
    }

    /** Things that lie in the trash already are deleted for good. */
    fun trash(items: List<String>): Op = add(OpKind.Trash, items, null, false, items) { trash(items) }

    fun restore(trashIds: List<String>): Op = add(OpKind.Restore, trashIds, null, false, trashFolders()) { restore(trashIds) }

    /** [items] are paths. They are gone after this. */
    fun deleteForever(items: List<String>): Op = add(OpKind.Delete, items, null, false, items) { delete(items) }

    fun deleteFromTrash(trashIds: List<String>): Op = add(OpKind.Delete, trashIds, null, false, trashFolders()) { deleteBoxes { it in trashIds } }

    fun emptyTrash(): Op {
        val now = System.currentTimeMillis()
        return add(OpKind.EmptyTrash, emptyList(), null, false, trashFolders()) { deleteBoxes { Trash.timeOf(it) <= now } }
    }

    /** Deletes what is in the trash for more than [days] days. 0 = keep for ever. Null when there is nothing to do. */
    suspend fun cleanTrash(days: Int): Op? = withContext(Dispatchers.IO) {
        val before = System.currentTimeMillis() - days * TrashItem.DAY
        val old = { id: String -> Trash.timeOf(id) in 1 until before }
        if (days <= 0 || trashFolders().none { f -> File(f).list()?.any(old) == true }) null
        else add(OpKind.EmptyTrash, emptyList(), null, false, trashFolders()) { deleteBoxes(old) }
    }

    fun rename(path: String, newName: String): Op = renameMany(listOf(path to newName))

    /** All or nothing. Names may swap or move on (a to b, b to a). */
    fun renameMany(names: List<Pair<String, String>>): Op =
        add(OpKind.Rename, names.map { it.first }, null, false, names.flatMap { listOf(it.first, "${parentOf(it.first)}/${it.second}") }) { renameAll(names) }

    fun newFolder(dir: String, name: String): Op = add(OpKind.NewFolder, listOf("$dir/$name"), dir, false, listOf("$dir/$name")) { make(dir, name, true) }

    fun newFile(dir: String, name: String): Op = add(OpKind.NewFile, listOf("$dir/$name"), dir, false, listOf("$dir/$name")) { make(dir, name, false) }

    fun zip(items: List<String>, destZip: String): Op = add(OpKind.Zip, items, destZip, true, items + destZip) { zip(items, destZip) }

    /** [entries] are paths inside the archive, null = everything. [destDir] is made when it is missing. */
    fun unzip(zip: String, entries: List<String>?, destDir: String): Op =
        add(OpKind.Unzip, listOf(zip), destDir, true, listOf(zip, destDir)) { unzip(zip, entries, destDir) }

    /** Saves an edited file: [with] (usually in the cache of the app) takes the place of [path]; the old one goes to the trash. */
    fun replace(path: String, with: String): Op = add(OpKind.Replace, listOf(with), path, false, listOf(path, with)) { replace(path, with) }

    internal fun undo(op: Op): Op {
        val list = op.undo
        val paths = list.flatMap { it.paths }
        val heavy = list.any { it is Undo.Moved && fs.volume(it.from).root != fs.volume(it.to).root }
        return add(OpKind.Undo, op.items, op.dest, heavy, paths) { undoAll(list, op.kind != OpKind.Replace) }
    }

    /** Everything in the trash of all volumes, newest first. */
    suspend fun trashItems(): List<TrashItem> = withContext(Dispatchers.IO) { Trash.list(fs, roots()) }

    internal fun trashChanged() { synchronized(trashFlow) { trashFlow.value++ } }

    // ---- queue ----

    private fun into(items: List<String>, dir: String) = items + items.map { "$dir/${nameOf(it)}" }
    private fun trashFolders() = roots().map { Trash.base(it) }

    private fun add(kind: OpKind, items: List<String>, dest: String?, heavy: Boolean, touches: List<String>, work: Run.() -> Unit): Op {
        val op = Op(ids.incrementAndGet(), kind, items, dest, this, heavy, touches.toHashSet(), work)
        synchronized(queue) {
            queue += op
            pump()
        }
        return op
    }

    private fun pump() {
        for ((i, op) in queue.withIndex()) {
            if (op.started) continue
            val before = queue.subList(0, i)
            if (op.heavy && before.any { it.heavy } || before.any { inTheWay(it, op) }) continue
            op.started = true
            scope.launch { run(op) }
        }
        refresh()
    }

    /** [b] came later. It waits when both change the same place, or when one changes the folder the other writes into. */
    private fun inTheWay(a: Op, b: Op) = overlap(a.touches, b.touches) || a.dest?.let { under(it, b.touches) } == true || b.dest?.let { under(it, a.touches) } == true
    private fun overlap(a: Set<String>, b: Set<String>) = a.any { under(it, b) } || b.any { under(it, a) }
    private fun under(path: String, set: Set<String>): Boolean {
        if (set.isEmpty()) return false
        var p = path
        while (p.isNotEmpty()) {
            if (p in set) return true
            p = p.substringBeforeLast('/', "")
        }
        return false
    }

    private fun run(op: Op) {
        val end = Run(this, op).exec()
        finish(op, end)
    }

    private fun finish(op: Op, end: OpState.End) = synchronized(queue) {
        if (queue.remove(op)) {
            op.flow.value = end
            pump()
        }
    }

    internal fun cancelled(op: Op) = synchronized(queue) {
        if (!op.started) finish(op, OpState.Cancelled(Summary(0, 0, 0, emptyList(), 0, emptyList())))
    }

    internal fun refresh() = synchronized(queue) {
        activeFlow.value = queue.toList()
        currentFlow.value = queue.firstOrNull { it.flow.value is OpState.Asking } ?: queue.firstOrNull { it.heavy && it.started } ?: queue.firstOrNull()
    }
}

/** What has to be done to take a step back. */
internal sealed interface Undo {
    val paths: List<String>

    /** [partial]: a part of the folder is still at its old place. */
    class Moved(val from: String, val to: String, var partial: Boolean = false) : Undo { override val paths get() = listOf(from, to) }
    class Renamed(val names: List<Pair<String, String>>) : Undo { override val paths get() = names.flatMap { listOf(it.first, it.second) } }
    class Trashed(val id: String, val path: String, val root: String) : Undo { override val paths get() = listOf(path, "${Trash.base(root)}/$id") }
    class Gone(val dir: String) : Undo { override val paths get() = listOf(dir) }

    /** A file or folder that was made here. For a folder it knows, as hashes, everything that was put into it. */
    class Made(val path: String, val isDir: Boolean) : Undo {
        override val paths get() = listOf(path)
        private var made = LongArray(16)
        private var n = 0
        private var sorted = false

        init { add(path) }

        fun add(p: String) {
            if (n == made.size) made = made.copyOf(n * 2)
            made[n++] = hash(p)
            sorted = false
        }

        fun has(p: String): Boolean {
            if (!sorted) { made.sort(0, n); sorted = true }
            return made.binarySearch(hash(p), 0, n) >= 0
        }

        private fun hash(s: String): Long {
            var h = -3750763034362895579L
            for (c in s) h = (h xor c.code.toLong()) * 1099511628211L
            return h
        }
    }
}
