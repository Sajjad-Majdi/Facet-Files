package com.sm.ganjeh.files

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Environment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Store
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.Go
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Selection
import com.sm.ganjeh.design.Stack
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.tell
import com.sm.ganjeh.design.tr
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.ops.Entry as Disk

/** The pages of this pane. */
sealed interface Place {
    data object Home : Place
    class Folder(val path: String, val mark: String? = null) : Place
    class Zip(val path: String, val inner: String = "") : Place
    class Type(val root: String, val group: Group) : Place
    class Map(val root: String) : Place
    data object Trash : Place
    data object Space : Place

    /** What it stands on: when that storage goes, the page goes. */
    val base get() = when (this) { is Folder -> path; is Zip -> path; is Type -> root; is Map -> root; Home, Trash, Space -> null }

    companion object {
        fun save(p: Place) = when (p) {
            Home -> "h"; Trash -> "t"; Space -> "s"
            is Folder -> "f${p.path}"
            is Zip -> "z${p.path}\u0000${p.inner}"
            is Type -> "y${p.group.ordinal}${p.root}"
            is Map -> "m${p.root}"
        }

        fun load(s: String): Place? = when (s.firstOrNull()) {
            'h' -> Home
            't' -> Trash
            's' -> Space
            'f' -> Folder(s.substring(1))
            'z' -> Zip(s.substring(1).substringBefore('\u0000'), s.substringAfter('\u0000', ""))
            'y' -> Type(s.substring(2), Group.entries[s[1] - '0'])
            'm' -> Map(s.substring(1))
            else -> null
        }
    }
}

/** A sheet that is asked for. */
sealed interface Job {
    class New(val dir: String, val folder: Boolean) : Job
    class Rename(val e: Disk) : Job
    class Many(val l: List<Disk>) : Job
    class Zip(val l: List<Disk>, val dir: String) : Job
    class Details(val l: List<String>) : Job
    class Apk(val path: String) : Job
}

/** What every page of the pane can do with files. */
@Stable
class Desk(val go: Go, val stack: Stack<Place>, private val read: (String, Boolean) -> Unit) {
    var job by mutableStateOf<Job?>(null)

    /** Where the button of the free space lies on the first page: its page grows out of it. */
    var from: Rect? = null

    /** Things that were just made or moved here by the user: the open folder scrolls to them. */
    var made by mutableStateOf<List<String>>(emptyList())

    fun open(path: String, isDir: Boolean = false, among: List<String> = emptyList(), from: Rect? = null) {
        if (isDir) { FolderState.ahead(path); stack.push(Place.Folder(path)); return }
        when (Kinds.of(nameOf(path))) {
            Kind.TEXT, Kind.SUBTITLE -> read(path, false)
            Kind.PDF -> read(path, false)
            Kind.ZIP -> if (isZip(path)) stack.push(Place.Zip(path)) else go.openWith(path)
            Kind.APK -> if (path.endsWith(".apk", true)) job = Job.Apk(path) else go.openWith(path)
            else -> go.open(path, among, from)
        }
    }

    fun edit(path: String) = read(path, true)

    /** The inside of the phone itself is what the first page shows. */
    private fun isPhone(path: String) = path == Environment.getExternalStorageDirectory().path

    /** Shows a folder and lights [mark] up in it. */
    fun show(path: String, mark: String? = null) {
        if (mark == null && isPhone(path)) { stack.root(); return }
        val t = stack.top.page
        if (t is Place.Folder && t.path == path) { if (mark != null) made = listOf(mark) } else { FolderState.ahead(path); stack.push(Place.Folder(path, mark)) }
    }

    /** Up to a folder of the path chips: back to its page when there is one below. */
    fun up(path: String) {
        if (isPhone(path)) { stack.root(); return }
        val i = stack.list.indexOfLast { (it.page as? Place.Folder)?.path == path }
        if (i >= 0) { while (stack.list.lastIndex > i) stack.pop() } else stack.reset(listOf(Place.Home, Place.Folder(path)))
    }

    /** The bar of selected things: trash, move, copy, share. A storage or a folder of Android is never moved, renamed or deleted. */
    fun main(sel: Selection<String>, chosen: () -> List<Disk>, fixed: Boolean = false): List<Entry> = buildList {
        if (!fixed && chosen().none { kept(it.path) }) {
            add(Entry(tr("حذف", "Delete"), Ic.trash, danger = true) { unkept(chosen()) { go.trash(it) { sel.clear() } } })
            add(Entry(tr("انتقال", "Move"), Ic.moveTo) { unkept(chosen()) { go.carry(it, true); sel.clear() } })
        }
        add(Entry(tr("کپی", "Copy"), Ic.copy, main = true) { go.carry(chosen().map { it.path }, false); sel.clear() })
        add(Entry(tr("فرستادن", "Share"), Ic.share) { go.share(chosen().map { it.path }) })
    }

    /** The choice may have changed without its count: looked at again at the tap. */
    private fun unkept(l: List<Disk>, act: (List<String>) -> Unit) {
        if (l.any { kept(it.path) }) Toaster.show(tr("پوشه‌های اصلی حذف یا جابه‌جا نمی‌شوند", "Main folders cannot be deleted or moved"), danger = true)
        else if (l.isNotEmpty()) act(l.map { it.path })
    }

    /** [all] = every key of the list; [dir] = the folder all chosen things lie in, null in lists over many folders. */
    fun more(sel: Selection<String>, chosen: () -> List<Disk>, all: () -> List<String>, dir: String?, fixed: Boolean = false): List<Entry> = buildList {
        val l = chosen()
        if (l.isEmpty()) return@buildList
        val one = l.singleOrNull()
        val kept = l.any { kept(it.path) }
        val store = l.any { it.path == rootOf(it.path) }
        if (one != null && !fixed && !kept) add(Entry(tr("تغییر نام", "Rename"), Ic.edit) { job = Job.Rename(one); sel.clear() })
        if (one == null && !fixed && !kept && dir != null) add(Entry(tr("تغییر نام گروهی", "Rename all"), Ic.edit) { job = Job.Many(l); sel.clear() })
        // the tray can move too
        if (!kept) add(Entry(tr("سینی", "Tray"), Ic.tray) { unkept(chosen()) { go.carry(it); sel.clear() } })
        val home = dir ?: parentOf(l[0].path)
        if (!fixed && !store) add(Entry(tr("فشرده‌سازی", "Zip"), Ic.zip) { job = Job.Zip(l, home); sel.clear() })
        if (one != null && one.isDir) {
            add(pin(one.path) { sel.clear() })
            add(Entry(tr("نقشه حافظه", "Storage map"), Ic.pie) { sel.clear(); stack.push(Place.Map(one.path)) })
        }
        if (one != null && !one.isDir) add(Entry(tr("باز کردن با", "Open with"), Ic.openWith) { go.openWith(one.path) })
        if (one != null && dir == null && !store) add(Entry(tr("نمایش در پوشه", "Show in folder"), Ic.folder) { sel.clear(); show(home, one.path) })
        add(Entry(tr("کپی نشانی", "Copy path"), Ic.link) { copyText(l.joinToString("\n") { it.path }); sel.clear() })
        add(Entry(tr("جزئیات", "Details"), Ic.info) { job = Job.Details(l.map { it.path }) })
        val keys = all()
        if (keys.size > 1) add(Entry(tr("برعکس کردن انتخاب", "Invert selection"), Ic.invert) { val s = sel.toSet(); sel.setAll(keys.filter { it !in s }) })
    }

    /** The bar of the empty folders: they can only go. */
    fun moreEmpty(sel: Selection<String>, chosen: () -> List<Disk>, all: () -> List<String>): List<Entry> = buildList {
        val l = chosen()
        if (l.isEmpty()) return@buildList
        l.singleOrNull()?.let { one -> add(Entry(tr("نمایش در پوشه", "Show in folder"), Ic.folder) { sel.clear(); show(parentOf(one.path), one.path) }) }
        add(Entry(tr("کپی نشانی", "Copy path"), Ic.link) { copyText(l.joinToString("\n") { it.path }); sel.clear() })
        add(Entry(tr("جزئیات", "Details"), Ic.info) { job = Job.Details(l.map { it.path }) })
        val keys = all()
        if (keys.size > 1) add(Entry(tr("برعکس کردن انتخاب", "Invert selection"), Ic.invert) { val s = sel.toSet(); sel.setAll(keys.filter { it !in s }) })
    }

    fun pin(path: String, then: () -> Unit = {}): Entry {
        val pins = Store.pins.value
        return if (path in pins) Entry(tr("برداشتن سنجاق", "Unpin"), Ic.pinOff) { Store.setPins(pins - path); then() }
        else Entry(tr("سنجاق کردن", "Pin"), Ic.pin) {
            Store.setPins(pins + path)
            Toaster.undo(tr("به صفحه اول سنجاق شد", "Pinned to the first page")) { Store.setPins(Store.pins.value - path) }
            then()
        }
    }
}

/** Out of the trash; the message says where it went and [show]s that folder. */
internal fun restore(ids: List<String>, show: (String, String) -> Unit) {
    FileOps.restore(ids).tell(quiet = true) { s ->
        val first = s.results.firstOrNull() ?: return@tell
        if (s.failedCount > 0) return@tell
        val n = Fmt.count(s.results.size, "مورد", "item", "items")
        val to = placeOf(first)
        Toaster.show(
            if (s.results.all { parentOf(it) == parentOf(first) }) tr("$n به «$to» برگشت", "$n restored to “$to”") else tr("$n برگشت", "$n restored"), tr("نمایش", "Show"),
        ) { show(parentOf(first), first) }
    }
}

internal fun kept(path: String) = isKept(path, rootOf(path))

val LocalDesk = compositionLocalOf<Desk> { error("no Desk") }

fun isZip(path: String) = path.endsWith(".zip", true) || path.endsWith(".jar", true) || path.endsWith(".cbz", true)

/** From Android 13 on the system itself shows what was copied. */
fun copyText(s: String) {
    Core.app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, s))
    if (Build.VERSION.SDK_INT < 33) Toaster.show(tr("کپی شد", "Copied"))
}

/** A selection that outlives the process, as long as it is not huge. */
@Composable
fun rememberSelection(): Selection<String> = rememberSaveable(
    saver = listSaver({ s -> s.toSet().let { if (it.size > 300) emptyList() else it.toList() } }, { l -> Selection<String>().apply { setAll(l) } }),
) { Selection() }
