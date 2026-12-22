package com.sm.ganjeh.files

import com.sm.ganjeh.design.HandRow
import com.sm.ganjeh.design.fromRight
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Found
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Prefs
import com.sm.ganjeh.core.Store
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.Volume
import com.sm.ganjeh.core.ops.VolumeKind
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.FitTxt
import com.sm.ganjeh.design.MenuButton
import com.sm.ganjeh.design.parts
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.design.LocalOnScreen
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Menu
import com.sm.ganjeh.design.Origin
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.SwapText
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

/** The folders every phone has, in the order people look for them. */
private val usual = arrayOf("Download", "Documents", "DCIM", "Pictures", "Movies", "Music", "Recordings")

private class Shelf(val path: String, val stamp: Long, val pinned: Boolean)

/** The first page of the pane: what is new, where the space went, the folders, the trash. */
@Composable
fun HomePage() {
    val desk = LocalDesk.current
    val go = LocalGo.current
    val seen = LocalOnScreen.current
    val volumes by Volumes.flow.collectAsStateWithLifecycle()
    val recent by Home.recent.collectAsStateWithLifecycle()
    val types by Home.types.collectAsStateWithLifecycle()
    val trash by Home.trash.collectAsStateWithLifecycle()
    val pins by Store.pins.collectAsStateWithLifecycle()
    LaunchedEffect(seen) {
        if (!seen) return@LaunchedEffect
        launch { FileOps.trashVersion.collect { Home.refreshTrash() } }
        launch { FileOps.active.drop(1).collect { if (it.isEmpty()) Volumes.refresh() } }
        Volumes.refresh()
        Home.refreshRecent()
        Home.refreshTypes()
        Home.changes().collect { Home.refreshRecent(); Home.refreshTypes(); Volumes.refresh() }
    }
    val main = remember { android.os.Environment.getExternalStorageDirectory().path }
    val shelves by produceState<List<Shelf>?>(null, pins, volumes, seen, recent) {
        if (seen) value = withContext(Io.disk) {
            val p = pins.mapNotNull { f -> File(f).takeIf { it.isDirectory }?.let { Shelf(f, it.lastModified(), true) } }
            p + usual.mapNotNull { n -> File(main, n).takeIf { it.isDirectory && it.path !in pins }?.let { Shelf(it.path, it.lastModified(), false) } }
        }
    }
    val grid = rememberLazyGridState()
    TopTap(rememberScroller(grid), desk) { false }
    Page(paneName(0), actions = {
        MenuButton(Ic.more, tr("بیشتر", "More")) {
            listOf(
                Entry(tr("فایل‌های پنهان", "Hidden files"), Ic.eye, checked = Prefs.showHidden.value) { Prefs.showHidden.value = !Prefs.showHidden.value },
                Entry(tr("تنظیمات", "Settings"), Ic.settings) { go.settings() },
            )
        }
    }) { pad ->
        LazyVerticalGrid(GridCells.Adaptive(108.dp), Modifier.fillMaxSize(), grid, SidePad(pad, 12.dp)) {
            val wide: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
            if (recent?.isEmpty() != true) item("new", wide) { Recent(recent, Modifier.animateItem()) }
            val v = volumes
            if (v == null) item("vol", wide) { Box(Modifier.animateItem().padding(4.dp).fillMaxWidth().height(150.dp).shimmer(S.card)) }
            else items(v, { "v" + it.path }, { GridItemSpan(maxLineSpan) }) { x -> Storage(x, types[x.path], Modifier.animateItem()) }
            item("fh", wide) { Title(tr("پوشه‌ها", "Folders"), Modifier.animateItem()) }
            items(shelves.orEmpty(), { it.path }) { x -> Tile(x, Modifier.animateItem()) }
            item("trash", wide) {
                val t = trash
                Line(
                    tr("سطل زباله", "Trash"), Modifier.animateItem().padding(top = 6.dp), Ic.trash, pad = 8.dp,
                    sub = if (t == null) null else if (t.first == 0) tr("خالی", "Empty") else parts(Fmt.count(t.first, "مورد", "item", "items"), Fmt.size(t.second)),
                    onward = true,
                ) { desk.stack.push(Place.Trash) }
            }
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

/** One storage: tap its name to walk in, a colour to see those files, the band to see the map. */
@Composable
private fun Storage(v: Volume, types: LongArray?, modifier: Modifier) {
    val desk = LocalDesk.current
    val p = C
    Column(modifier.fillMaxWidth().padding(vertical = 5.dp, horizontal = 2.dp).drawBehind { drawRoundRect(p.card, cornerRadius = CornerRadius(S.card.toPx())) }) {
        HandRow(
            Modifier.fillMaxWidth().tap(S.card, .015f) { desk.stack.push(Place.Folder(v.path)) }.heightIn(min = 60.dp).padding(start = 14.dp, end = 6.dp),
            12.dp, hand = { IconBtn(Ic.pie, tr("نقشه حافظه", "Storage map")) { desk.stack.push(Place.Map(v.path)) } },
        ) {
            Glyph(when (v.kind) { VolumeKind.Internal -> Ic.phone; VolumeKind.Sd -> Ic.memoryStick; VolumeKind.Usb -> Ic.usb }, color = p.accent)
            Column(Modifier.weight(1f)) {
                Txt(v.title(), style = T.strong)
                SwapText(tr("${Fmt.size(v.free)} آزاد از ${Fmt.size(v.total)}", "${Fmt.size(v.free)} free of ${Fmt.size(v.total)}"), style = T.small, color = p.dim)
            }
        }
        Band(v, types, Modifier.padding(horizontal = 14.dp)) { g -> desk.stack.push(if (g == null) Place.Map(v.path) else Place.Type(v.path, g)) }
        // two columns; the parts and the rest of the system add up to the used space
        val wide = if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f) 1 else 2
        val rest = if (types == null) 0 else (v.total - v.free - types.sum()).coerceAtLeast(0)
        val rows = Group.entries.filter { (types?.get(it.ordinal) ?: 0) > 0 }.map { Triple(it.title, p.of(it.kind), types!![it.ordinal]) to it } +
            if (rest > 0) listOf(Triple(tr("سیستم و برنامه‌ها", "System and apps"), p.faint, rest) to null) else emptyList()
        Column(Modifier.animateContentSize(M.size).padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 8.dp)) {
            // the long name gets a line of its own
            for (two in rows.filter { it.second != null }.chunked(wide) + rows.filter { it.second == null }.map { listOf(it) }) Row(Modifier.fillMaxWidth()) {
                for ((x, g) in two) Row(
                    Modifier.weight(1f).then(if (g != null) Modifier.tap(S.small, .03f) { desk.stack.push(Place.Type(v.path, g)) } else Modifier).height(32.dp).padding(horizontal = 6.dp),
                    Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
                ) {
                    Spacer(Modifier.size(9.dp).drawBehind { drawRoundRect(x.second, cornerRadius = CornerRadius(size.width * .3f)) })
                    FitTxt(x.first, Modifier.weight(1f, false), T.small)
                    SwapText(Fmt.size(x.third), style = T.small, color = p.dim)
                }
                if (two.size < wide && two[0].second != null) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** The used space as panes of coloured glass, the free space as the empty frame. Parts slide to their new width. */
@Composable
private fun Band(v: Volume, types: LongArray?, modifier: Modifier, onPart: (Group?) -> Unit) {
    val p = C
    val n = Group.entries.size
    // parts: the groups, then what the system and the apps use
    val goal = remember(v.total, v.free, types) {
        val total = v.total.coerceAtLeast(1).toFloat()
        FloatArray(n + 1) { if (it < n) (types?.get(it) ?: 0) / total else ((v.total - v.free - (types?.sum() ?: 0)).coerceAtLeast(0)) / total }
    }
    val from = remember { arrayOf(FloatArray(n + 1), goal) }
    val t = remember { Animatable(0f) }
    LaunchedEffect(goal) {
        val k = t.value
        if (from[1] !== goal) { from[0] = FloatArray(n + 1) { from[0][it] + (from[1][it] - from[0][it]) * k }; from[1] = goal }
        t.snapTo(0f)
        t.animateTo(1f, M.settle())
    }
    val part by rememberUpdatedState(onPart)
    // the first part lies where the reading begins
    val rtl = fromRight
    val name = tr("نقشه حافظه", "Storage map")
    Spacer(
        modifier.fillMaxWidth().height(26.dp).semantics { contentDescription = name }.pointerInput(rtl) {
            detectTapGestures { o ->
                val at = if (rtl) size.width - o.x else o.x
                var x = 0f
                var hit: Group? = null
                for (i in 0 until n) { val w = from[1][i] * size.width; if (at >= x && at < x + w && w >= 18.dp.toPx()) hit = Group.entries[i]; x += w }
                part(hit)
            }
        }.drawWithCache {
            val shape = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(S.small.toPx()))) }
            val gap = 2.dp.toPx()
            onDrawBehind {
                clipPath(shape) {
                    drawRect(p.line)
                    var x = 0f
                    val k = t.value
                    for (i in 0..n) {
                        val w = (from[0][i] + (from[1][i] - from[0][i]) * k) * size.width
                        if (w > gap) drawRect(if (i < n) p.of(Group.entries[i].kind) else p.faint, Offset(if (rtl) size.width - x - w + gap else x, 0f), Size(w - gap, size.height), alpha = if (i < n) 1f else .7f)
                        x += w
                    }
                }
            }
        },
    )
}

/** A folder on the first page with its inside looking out. */
@Composable
private fun Tile(x: Shelf, modifier: Modifier) {
    val desk = LocalDesk.current
    val peek = rememberPeek(x.path, x.stamp)
    val at = remember { Origin() }
    var menu by remember { mutableStateOf(false) }
    Column(modifier.tap(S.card, .04f, onLong = { menu = true }) { desk.open(x.path, true) }.padding(horizontal = 8.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        FolderArt(peek, Modifier.fillMaxWidth(.86f).aspectRatio(1.12f).origin(at), 92.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            AnimatedVisibility(x.pinned, enter = M.popIn, exit = M.popOut) { Glyph(Ic.pin, size = 12.dp, color = C.accent) }
            Txt(if (x.path == rootOf(x.path)) Volumes.title(x.path) else nameOf(x.path), Modifier.weight(1f, false), T.strong, middle = true)
        }
        SwapText(things(peek), style = T.tiny, color = C.dim)
    }
    if (menu) Menu(at.rect, { menu = false }) {
        listOf(
            desk.pin(x.path),
            Entry(tr("نقشه حافظه", "Storage map"), Ic.pie) { desk.stack.push(Place.Map(x.path)) },
            Entry(tr("جزئیات", "Details"), Ic.info) { desk.job = Job.Details(listOf(x.path)) },
        )
    }
}
