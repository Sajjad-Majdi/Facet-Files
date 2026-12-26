package com.sm.ganjeh.files

import android.os.Environment
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.sm.ganjeh.core.ops.Dirs
import com.sm.ganjeh.design.Check
import com.sm.ganjeh.design.Onward
import com.sm.ganjeh.design.SelectionBar
import com.sm.ganjeh.design.SwapIcon
import com.sm.ganjeh.design.dragSelect
import com.sm.ganjeh.core.ops.Entry as Disk
import com.sm.ganjeh.design.glyph
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.Spacer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Found
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Prefs
import com.sm.ganjeh.core.Store
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.NameOrder
import com.sm.ganjeh.core.ops.VolumeKind
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.MenuButton
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.design.LocalOnScreen
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Menu
import com.sm.ganjeh.design.Origin
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Thumb
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.origin
import com.sm.ganjeh.design.paneName
import com.sm.ganjeh.design.rememberScroller
import com.sm.ganjeh.design.shimmer
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** [store] = it is a whole storage. */
private class Shelf(val path: String, val stamp: Long, val pinned: Boolean, val store: VolumeKind? = null)

/** [quiet] = the empty folders of Android, behind one row. [files] = what lies loose in the phone itself. */
private class Shelves(val main: List<Shelf>, val quiet: List<Shelf>, val files: List<Disk>)

/** The list as it was last: coming back to the page it is simply there. */
private var known: Shelves? = null

/** The first page of the pane, which is the inside of the phone itself: what is new, the other storages, folders and loose files. The trash is in the menu. Of the space it tells only what is free. */
@Composable
fun HomePage() {
    val desk = LocalDesk.current
    val go = LocalGo.current
    val seen = LocalOnScreen.current
    val volumes by Volumes.flow.collectAsStateWithLifecycle()
    val recent by Home.recent.collectAsStateWithLifecycle()
    val pins by Store.pins.collectAsStateWithLifecycle()
    // goes up when folders may have come or gone
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(seen) {
        if (!seen) return@LaunchedEffect
        launch { FileOps.active.drop(1).collect { if (it.isEmpty()) { Volumes.refresh(); round++ } } }
        launch { Dirs.watch(Environment.getExternalStorageDirectory().path).collect { round++ } }
        Volumes.refresh()
        Home.refreshRecent()
        Home.changes().collect { Home.refreshRecent(); Volumes.refresh() }
    }
    val main = remember { Environment.getExternalStorageDirectory().path }
    val hidden by Prefs.showHidden.flow.collectAsStateWithLifecycle()
    val byDate by Prefs.foldersByDate.flow.collectAsStateWithLifecycle()
    val shelves by produceState(known, pins, volumes, seen, recent, hidden, byDate, round) {
        if (seen) value = withContext(Io.disk) {
            // the phone itself is there before the storages are read
            val stores = volumes?.sortedBy { it.kind }?.associate { it.path to it.kind }.orEmpty().ifEmpty { mapOf(main to VolumeKind.Internal) }
            val first = stores.filter { it.key != main }.map { (f, k) -> Shelf(f, File(f).lastModified(), f in pins, k) }
            val up = pins.filter { it !in stores && it != main }.mapNotNull { f -> File(f).takeIf { it.isDirectory }?.let { Shelf(f, it.lastModified(), true) } }
            val name = Comparator<Shelf> { a, b -> NameOrder.compare(nameOf(a.path), nameOf(b.path)) }
            val (dirs, loose) = File(main).listFiles { f -> f.name != ".ganjeh-trash" && (hidden || f.name[0] != '.') }.orEmpty().partition { it.isDirectory }
            val rest = dirs.filter { it.path !in pins }
                .map { Shelf(it.path, it.lastModified(), false) }.sortedWith(if (byDate) compareByDescending<Shelf> { it.stamp }.then(name) else name)
            val files = loose.map { Disk(it.path, it.name, false, it.length(), it.lastModified()) }
                .sortedWith(order(Way(if (byDate) By.DATE else By.NAME, down = byDate)))
            val (folders, quiet) = homeOrder(rest, { nameOf(it.path) }) { Dirs.count(it.path, hidden) == 0 }
            // the other storages, what is pinned, then the folders of the phone
            Shelves(first + up + folders, quiet, files)
        }.also { known = it }
    }
    var more by rememberSaveable { mutableStateOf(false) }
    val shown = remember(shelves, more) { shelves?.let { if (more) it.main + it.quiet else it.main }.orEmpty() }
    val loose = shelves?.files.orEmpty()
    val keys = remember(shown, loose) { shown.map { it.path } + loose.map { it.path } }
    val sel = rememberSelection()
    LaunchedEffect(keys) { if (shelves != null) sel.keep(keys) }
    val chosen = { shown.filter { it.path in sel }.map { Disk(it.path, if (it.store != null) Volumes.title(it.path) else nameOf(it.path), true, 0, it.stamp) } + loose.filter { it.path in sel } }
    val fixed = { chosen().any { Volumes.readOnly(it.path) } }
    if (seen) SelectionBar(
        sel, { desk.main(sel, chosen, fixed()) },
        { desk.more(sel, chosen, { keys }, chosen().map { parentOf(it.path) }.distinct().singleOrNull().takeIf { chosen().none { kept(it.path) } }, fixed()) },
        { keys },
    )
    val grid = rememberLazyGridState()
    val scroller = rememberScroller(grid)
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { ROW.toPx() }
    TopTap(scroller, desk) { false }
    val page = remember { Origin() }
    Page(paneName(0), Modifier.origin(page), actions = {
        val own = volumes?.let { l -> l.find { it.kind == VolumeKind.Internal } ?: l.firstOrNull() }
        AnimatedVisibility(own != null, enter = M.popIn, exit = M.popOut) {
            // the last number stays while the button goes
            val last = remember { longArrayOf(0, 1) }
            if (own != null) { last[0] = own.free; last[1] = own.total }
            FreeButton(last[0], last[1]) { r -> desk.from = r.translate(-page.rect.left, -page.rect.top); desk.stack.push(Place.Space) }
        }
        MenuButton(Ic.more, tr("بیشتر", "More")) {
            listOf(
                Entry(tr("پوشه تازه", "New folder"), Ic.folderPlus) { desk.job = Job.New(main, true) },
                Entry(tr("فایل متنی تازه", "New text file"), Ic.filePlus) { desk.job = Job.New(main, false) },
                Entry(tr("فایل‌های پنهان", "Hidden files"), Ic.eye, checked = Prefs.showHidden.value) { Prefs.showHidden.value = !Prefs.showHidden.value },
                Entry(tr("سطل زباله", "Trash"), Ic.trash) { desk.stack.push(Place.Trash) },
                Entry(tr("تنظیمات", "Settings"), Ic.settings) { go.settings() },
            )
        }
    }) { pad ->
        LazyVerticalGrid(GridCells.Adaptive(108.dp), Modifier.fillMaxSize().dragSelect(scroller, sel, keys), grid, SidePad(pad, 12.dp)) {
            val wide: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
            if (recent?.isEmpty() != true) item("new", wide) { Recent(recent, Modifier.animateItem()) }
            item("fh", wide) {
                Row(Modifier.animateItem().fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Title(tr("پوشه‌ها", "Folders"), Modifier.weight(1f))
                    MenuButton(Ic.sort, tr("ترتیب پوشه‌ها", "Order of the folders")) {
                        listOf(
                            Entry(tr("نام", "Name"), Ic.type, checked = !byDate) { Prefs.foldersByDate.value = false },
                            Entry(tr("تاریخ", "Date"), Ic.calendar, checked = byDate) { Prefs.foldersByDate.value = true },
                        )
                    }
                }
            }
            val row: @Composable (Shelf, Modifier) -> Unit = { x, m -> FolderLine(x, sel.active, x.path in sel, m) { if (sel.active) sel.toggle(x.path) else desk.open(x.path, true) } }
            items(shelves?.main.orEmpty(), { it.path }, { GridItemSpan(maxLineSpan) }, { "folder" }) { row(it, Modifier.animateItem()) }
            val quiet = shelves?.quiet.orEmpty()
            if (quiet.isNotEmpty()) item("quiet\u0000", wide) {
                QuietRow(quiet.size, more, Modifier.animateItem()) {
                    more = !more
                    // what opens below the last row comes into sight
                    if (more) scope.launch { withFrameNanos { }; grid.animateScrollBy(step * minOf(quiet.size, 3)) }
                }
            }
            if (more) items(quiet, { it.path }, { GridItemSpan(maxLineSpan) }, { "folder" }) { row(it, Modifier.animateItem()) }
            items(loose, { it.path }, { GridItemSpan(maxLineSpan) }, { "file" }) { x ->
                val at = remember { Origin() }
                FileLine(x, at, sel.active, x.path in sel, Modifier.animateItem()) { if (sel.active) sel.toggle(x.path) else desk.open(x.path, false, loose.map { it.path }, at.rect) }
            }
        }
    }
}

/** What is free, and the way to what takes the rest. */
@Composable
private fun FreeButton(free: Long, total: Long, onClick: (Rect) -> Unit) {
    val p = C
    val at = remember { Origin() }
    val full by animateFloatAsState(if (total > 0) 1f - (free.toFloat() / total).coerceIn(0f, 1f) else 0f, M.settle(), label = "")
    val ink by animateColorAsState(if (lowSpace(free, total)) p.danger else p.text, M.color, label = "")
    // the gap is towards the title
    Box(Modifier.padding(start = 10.dp).heightIn(min = 44.dp).tap(S.pill, .06f, label = Fmt.size(free).let { tr("$it آزاد", "$it free") }) { onClick(at.rect) }.padding(horizontal = 6.dp), Alignment.Center) {
        // a drive as full as the storage, and the space still free
        Row(Modifier.origin(at), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            Spacer(
                Modifier.size(22.dp).drawBehind {
                    clipRect(top = size.height * (20f - 16f * full) / 24f) { scale(size.width / 24f, Offset.Zero) { drawPath(Ic.storage.path, p.accent, alpha = .38f) } }
                    glyph(Ic.storage, ink)
                },
            )
            // the word says that this is what is left, not what is used; English like the unit
            Free(free, T.strong, ink, "free")
        }
    }
}

@Composable
private fun Recent(list: List<Found>?, modifier: Modifier) = Column(modifier.fillMaxWidth()) {
    Title(tr("تازه‌ها", "New"))
    val row = rememberLazyListState()
    val last = remember { arrayOfNulls<Any>(1) }
    SideEffect { if (last[0] !== list) { if (last[0] != null && row.firstVisibleItemIndex == 0) row.requestScrollToItem(0); last[0] = list } }
    LazyRow(Modifier.height(RECENT + 26.dp), row, PaddingValues(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (list == null) items(5) { Box(Modifier.size(RECENT).shimmer(S.small)) }
        else items(list, { it.path }) { New(it, list, Modifier.animateItem(M.slowFade, M.place, M.fade)) }
    }
}

private val RECENT = 92.dp

/** The head of a group, in line with the title of the page. */
@Composable
private fun Title(text: String, modifier: Modifier = Modifier) = Txt(text, modifier.padding(start = 4.dp, top = 8.dp, bottom = 6.dp), T.strong, C.dim)

@Composable
private fun New(x: Found, all: List<Found>, modifier: Modifier) {
    val desk = LocalDesk.current
    val go = LocalGo.current
    val at = remember { Origin() }
    var menu by remember { mutableStateOf<Rect?>(null) }
    Column(modifier.width(RECENT).tap(S.small, .04f, label = x.name, onLong = { menu = at.rect }) { desk.open(x.path, false, all.filter { it.kind == x.kind }.map { it.path }, at.rect) }) {
        Thumb(remember(x) { Kinds.thumb(x.path, x.modified, x.id) }, Modifier.size(RECENT).origin(at), RECENT, S.shapeSmall, x.kind)
        Txt(x.name, Modifier.padding(start = 3.dp, top = 3.dp), T.tiny, C.dim, middle = true)
    }
    menu?.let { r ->
        Menu(r, { menu = null }) {
            listOf(
                Entry(tr("نمایش در پوشه", "Show in folder"), Ic.folder) { desk.show(parentOf(x.path), x.path) },
                Entry(tr("به سینی", "To the tray"), Ic.tray) { go.carry(listOf(x.path)) },
                Entry(tr("فرستادن", "Share"), Ic.share) { go.share(listOf(x.path)) },
                Entry(tr("جزئیات", "Details"), Ic.info) { desk.job = Job.Details(listOf(x.path)) },
                Entry(tr("حذف فایل", "Delete file"), Ic.trash, danger = true) { go.trash(listOf(x.path)) },
            )
        }
    }
}

/** A folder on the first page: its inside looks out, its name and how much is in it stand beside. While folders are chosen it carries the mark. */
@Composable
private fun FolderLine(x: Shelf, picking: Boolean, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val peek = rememberPeek(x.path, x.stamp)
    val p = C
    val mark by animateFloatAsState(if (on) 1f else 0f, M.slowFade, label = "")
    Line(
        if (x.path == rootOf(x.path)) Volumes.title(x.path) else nameOf(x.path),
        modifier.semantics { selected = on }.drawBehind { if (mark > 0f) drawRoundRect(p.soft, cornerRadius = CornerRadius(S.small.toPx()), alpha = mark * .75f) },
        sub = things(peek), pad = 8.dp,
        lead = {
            Box(Modifier.size(48.dp, 43.dp)) {
                FolderArt(peek, Modifier.fillMaxSize(), 48.dp)
                // the sign of the storage on the front of its folder
                if (x.store != null) Glyph(x.store.icon, Modifier.align(BiasAlignment(0f, .5f)), 17.dp, C.text)
            }
        },
        tail = {
            AnimatedVisibility(x.pinned, enter = M.popIn, exit = M.popOut) { Glyph(Ic.pin, size = 14.dp, color = C.accent) }
            EndSign(picking, on)
        },
        onClick = onClick,
    )
}

/** A file that lies loose in the phone itself, a row like the folders above it. */
@Composable
private fun FileLine(x: Disk, at: Origin, picking: Boolean, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = C
    val mark by animateFloatAsState(if (on) 1f else 0f, M.slowFade, label = "")
    val kind = Kinds.of(x.name)
    Line(
        x.name,
        modifier.semantics { selected = on }.drawBehind { if (mark > 0f) drawRoundRect(p.soft, cornerRadius = CornerRadius(S.small.toPx()), alpha = mark * .75f) },
        sub = Fmt.size(x.size), pad = 8.dp,
        lead = {
            Box(Modifier.size(48.dp, 43.dp), Alignment.Center) {
                Thumb(remember(x) { Kinds.thumb(x.path, x.modified) }, Modifier.size(43.dp).origin(at), 43.dp, S.shapeSmall, kind)
            }
        },
        tail = { AnimatedVisibility(picking, enter = M.popIn, exit = M.popOut) { Check(on) } },
        onClick = onClick,
    )
}

/** The arrow of a row that opens, or its mark while folders are chosen. */
@Composable
private fun EndSign(picking: Boolean, on: Boolean) = Box(contentAlignment = Alignment.Center) {
    AnimatedVisibility(!picking, enter = M.popIn, exit = M.popOut) { Onward() }
    AnimatedVisibility(picking, enter = M.popIn, exit = M.popOut) { Check(on) }
}

/** The one row that the empty folders of Android wait behind. */
@Composable
private fun QuietRow(n: Int, open: Boolean, modifier: Modifier, onClick: () -> Unit) = Line(
    tr("پوشه‌های دیگر", "Other folders"), modifier, sub = Fmt.count(n, "پوشه خالی", "empty folder", "empty folders"), pad = 8.dp,
    lead = { Box(Modifier.size(48.dp, 43.dp)) { FolderArt(remember { Peek(0, emptyList()) }, Modifier.fillMaxSize(), 48.dp) } },
    tail = { SwapIcon(if (open) Ic.chevronUp else Ic.chevronDown, 18.dp, C.faint) },
    onClick = onClick,
)
