package com.sm.ganjeh.gallery

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.Names
import com.sm.ganjeh.core.ops.Op
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.thumb
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.Buttons
import com.sm.ganjeh.design.Check
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.Field
import com.sm.ganjeh.design.Go
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Selection
import com.sm.ganjeh.design.SelectionBar
import com.sm.ganjeh.design.Sheet
import com.sm.ganjeh.design.Thumb
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.say
import com.sm.ganjeh.design.tell
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What the gallery does with files. Everything goes through the file engine of the app. */
internal object Acts {
    /** [back] is called when the user takes it back. */
    fun trash(items: List<Pic>, back: () -> Unit = {}) = leave(items.map { it.path }, back) { FileOps.trash(it) }
    fun move(paths: List<String>, dir: String, back: () -> Unit = {}) = leave(paths.filter { it.substringBeforeLast('/') != dir }, back) { FileOps.move(it, dir) }
    fun copy(paths: List<String>, dir: String) { FileOps.copy(paths, dir).tell() }

    /** Things that go away leave the walls at once. They come back by themselves after an undo or when it did not work. */
    private fun leave(paths: List<String>, back: () -> Unit = {}, start: (List<String>) -> Op) {
        if (paths.isEmpty()) return
        val set = paths.toSet()
        Albums.leaving.update { it + set }
        val op = start(paths).tell()
        Core.scope.launch(Io.disk) {
            op.await()
            for (i in 0 until 26) {
                delay(300)
                if (set.any { File(it).exists() }) { withContext(Dispatchers.Main) { back() }; break }
                if (i < 20 && Index.pics.value?.none { it.path in set } != false) Albums.leaving.update { it - set }
            }
            Albums.leaving.update { it - set }
        }
    }

    fun favourite(items: List<Pic>, on: Boolean, back: () -> Unit = {}) {
        val new = items.filter { it.fav != on }
        if (items.size > 1 && new.isNotEmpty()) {
            val n = Fmt.count(new.size, "مورد", "item", "items")
            Toaster.undo(if (on) tr("$n به پسندیده‌ها رفت", "$n added to favourites") else tr("$n از پسندیده‌ها برداشته شد", "$n removed from favourites")) { Core.scope.launch { Index.setFavourite(new, !on) } }
        }
        Core.scope.launch {
            if (!Index.setFavourite(new, on)) withContext(Dispatchers.Main) { back(); Toaster.show(tr("انجام نشد", "It did not work"), danger = true) }
        }
    }

    /** Makes an album in the pictures folder; [then] gets its path. */
    fun newAlbum(name: String, then: (String) -> Unit) {
        FileOps.newFolder(HOME, name).tell { s -> s.results.firstOrNull()?.let { Marks.set(Marks.made, it, true); then(it) } }
    }

    const val HOME = "/storage/emulated/0/Pictures"
}

/** The selection bar of every wall in this pane. */
@Composable
internal fun PickBar(sel: Selection<Long>, items: List<Pic>, go: Go) {
    var album by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(items) { if (sel.active) { val alive = withContext(Dispatchers.Default) { items.mapTo(HashSet(items.size * 2)) { it.id } }; sel.keep(alive) } }
    fun chosen() = items.filter { it.id in sel }
    SelectionBar(
        sel,
        {
            listOf(
                Entry(tr("حذف", "Delete"), Ic.trash, danger = true) { val l = chosen(); sel.clear(); Acts.trash(l) },
                Entry(tr("سینی", "Tray"), Ic.tray) { go.carry(chosen().map { it.path }); sel.clear() },
                Entry(tr("فرستادن", "Share"), Ic.share) { go.share(chosen().map { it.path }) },
            )
        },
        {
            val l = chosen()
            val fav = l.isNotEmpty() && l.all { it.fav }
            listOfNotNull(
                Entry(tr("انتخاب همه", "Select all"), Ic.selectAll) { sel.setAll(items.map { it.id }) },
                Entry(tr("برعکس کردن انتخاب", "Invert"), Ic.invert) { val old = sel.toSet(); sel.setAll(items.mapNotNull { p -> p.id.takeIf { it !in old } }) },
                Entry(tr("افزودن به آلبوم", "Add to album"), Ic.folderPlus) { album = l.map { it.path } },
                Entry(if (fav) tr("برداشتن از پسندیده‌ها", "Remove from favourites") else tr("افزودن به پسندیده‌ها", "Add to favourites"), Ic.heart) { Acts.favourite(l, !fav); sel.clear() },
                if (l.size == 1) Entry(tr("نمایش در فایل‌ها", "Show in Files"), Ic.folder) { sel.clear(); go.folder(l[0].dir, l[0].path) } else null,
            )
        },
    )
    album?.let { paths -> AlbumSheet(paths, { album = null }) { _, _ -> sel.clear() } }
}

/** Where to? An album, or a new one; then copy or move. [back] = a moved thing is where it was again. */
@Composable
internal fun AlbumSheet(paths: List<String>, onClose: () -> Unit, back: () -> Unit = {}, onDone: (moved: Boolean, dir: String) -> Unit) {
    val lib by Albums.library.collectAsStateWithLifecycle()
    var to by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf(false) }
    val here = remember(paths) { paths.mapTo(HashSet()) { it.substringBeforeLast('/') }.singleOrNull() }
    val places = lib?.places.orEmpty().filter { it.key != here }
    Sheet(onClose, tr("افزودن به آلبوم", "Add to album"), scroll = false) {
        val close = LocalClose.current
        LazyColumn(Modifier.weight(1f, false).fillMaxWidth()) {
            item("new") { Line(tr("آلبوم تازه", "New album"), Modifier.animateItem(), Ic.plus) { naming = true } }
            items(places, { it.key }) { a ->
                Line(
                    a.name, Modifier.animateItem(), sub = Fmt.count(a.pics.size, "مورد", "item", "items"),
                    lead = { Thumb(a.covers.firstOrNull()?.thumb(), Modifier.size(40.dp), 40.dp, S.shapeSmall, Kind.IMAGE) }, tail = { Check(to == a.key) },
                ) { to = if (to == a.key) null else a.key }
            }
        }
        Buttons {
            fun go(move: Boolean) { val d = to ?: return; if (move) Acts.move(paths, d, back) else Acts.copy(paths, d); onDone(move, d); close() }
            Btn(tr("کپی", "Copy"), { go(false) }, Modifier.weight(1f), kind = BtnKind.SOFT, enabled = to != null)
            Btn(tr("انتقال", "Move"), { go(true) }, Modifier.weight(1f), Ic.moveTo, enabled = to != null)
        }
    }
    if (naming) NameSheet(tr("آلبوم تازه", "New album"), "", tr("ساختن", "Create"), Acts.HOME, { naming = false }) { n -> Acts.newAlbum(n) { to = it } }
}

/** Asks for one name. [dir] = where it must be free. The stem of a file name is selected first. */
@Composable
internal fun NameSheet(title: String, start: String, action: String, dir: String, onClose: () -> Unit, onName: (String) -> Unit) = Sheet(onClose, title) {
    val close = LocalClose.current
    val end = remember { Names.stemEnd(start, false) }
    val f = rememberTextFieldState(start, androidx.compose.ui.text.TextRange(0, end))
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { snapshotFlow { f.text.toString() }.drop(1).collect { error = null } }
    fun ok() {
        val n = f.text.toString().trim()
        val bad = Names.problem(n)
        error = when {
            n == start -> { close(); return }
            bad != null -> say(bad)
            !n.equals(start, true) && File(dir, n).exists() -> tr("این نام تکراری است", "This name is taken")
            else -> { onName(n); close(); return }
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) { Field(f, tr("نام", "Name"), Modifier.weight(1f), error = error, action = ::ok, focus = true) }
    Buttons {
        Btn(tr("انصراف", "Cancel"), close, Modifier.weight(1f), kind = BtnKind.SOFT)
        Btn(action, ::ok, Modifier.weight(1f))
    }
}
