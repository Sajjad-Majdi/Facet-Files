package com.sm.ganjeh.gallery

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.TrashItem
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.thumb
import com.sm.ganjeh.design.Ask
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.Go
import com.sm.ganjeh.design.Head
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Icon
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.Loading
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.design.LocalShell
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Menu
import com.sm.ganjeh.design.MenuButton
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Selection
import com.sm.ganjeh.design.SelectionBar
import com.sm.ganjeh.design.Stack
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Thumb
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.rememberScroller
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tell
import com.sm.ganjeh.design.tr

private fun count(n: Int) = Fmt.count(n, "مورد", "item", "items")

/** The albums: the camera and the pinned ones large, four shortcuts, then every folder. */
@Composable
internal fun AlbumsTab(lib: Library, pad: PaddingValues, stack: Stack<String>, active: Boolean) {
    val go = LocalGo.current
    val gs = rememberLazyGridState()
    Climb(rememberScroller(gs), stack, active)
    val trash by FileOps.trashVersion.collectAsStateWithLifecycle()
    var gone by remember { mutableStateOf(0) }
    LaunchedEffect(trash) { gone = trashed().size }
    var menu by remember { mutableStateOf<Pair<Album, Rect>?>(null) }
    LazyVerticalGrid(
        GridCells.Fixed(6), Modifier.fillMaxSize(), gs,
        PaddingValues(S.margin, pad.calculateTopPadding() + 4.dp, S.margin, pad.calculateBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(lib.big, { _, a -> a.key }, { i, _ -> GridItemSpan(if (i == lib.big.lastIndex && i % 2 == 0) 6 else 3) }, { _, _ -> 0 }) { i, a ->
            Card(a, i == lib.big.lastIndex && i % 2 == 0, Modifier.animateItem(), { menu = a to it }) { stack.push(a.key) }
        }
        item("quick", { GridItemSpan(6) }, 1) {
            Row(Modifier.animateItem().fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                Quick(Ic.heart, lib.favourites.name, lib.favourites.pics.size, Modifier.weight(1f)) { stack.push(Albums.FAV) }
                Quick(Ic.video, lib.videos.name, lib.videos.pics.size, Modifier.weight(1f)) { stack.push(Albums.VIDEOS) }
                Quick(Ic.phone, lib.shots.name, lib.shots.pics.size, Modifier.weight(1f)) { stack.push(Albums.SHOTS) }
                Quick(Ic.trash, tr("حذف‌شده‌ها", "Deleted"), gone, Modifier.weight(1f)) { stack.push(Albums.TRASH) }
            }
        }
        itemsIndexed(lib.rest, { _, a -> a.key }, { _, _ -> GridItemSpan(2) }, { _, _ -> 2 }) { _, a -> Card(a, false, Modifier.animateItem(), { menu = a to it }) { stack.push(a.key) } }
        if (lib.hidden.isNotEmpty()) {
            item("hidden", { GridItemSpan(6) }, 3) { Head(tr("پنهان از «همه»", "Hidden from All"), Modifier.animateItem()) }
            itemsIndexed(lib.hidden, { _, a -> a.key }, { _, _ -> GridItemSpan(2) }, { _, _ -> 2 }) { _, a -> Card(a, false, Modifier.animateItem(), { menu = a to it }) { stack.push(a.key) } }
        }
    }
    menu?.let { (a, r) -> Menu(r, { menu = null }) { albumMenu(a, go) } }
}

private fun albumMenu(a: Album, go: Go, onGone: () -> Unit = {}): List<Entry> = listOfNotNull(
    if (a.pinned) Entry(tr("برداشتن سنجاق", "Unpin"), Ic.pinOff) { Marks.set(Marks.pinned, a.key, false) } else Entry(tr("سنجاق کردن", "Pin"), Ic.pin) { Marks.set(Marks.pinned, a.key, true) },
    if (a.hidden) Entry(tr("نمایش در «همه»", "Show in All"), Ic.eye) { Marks.set(Marks.hidden, a.key, false) } else Entry(tr("پنهان از «همه»", "Hide from All"), Ic.eyeOff) { Marks.set(Marks.hidden, a.key, true) },
    Entry(tr("نمایش در فایل‌ها", "Show in Files"), Ic.folder) { go.folder(a.key) },
    if (a.pics.isEmpty()) Entry(tr("حذف آلبوم", "Delete album"), Ic.trash, danger = true) { Marks.set(Marks.made, a.key, false); FileOps.trash(listOf(a.key)).tell(); onGone() }
    else Entry(tr("حذف همه عکس‌ها", "Delete all photos"), Ic.trash, danger = true) { Acts.trash(a.pics); onGone() },
)

@Composable
private fun Card(a: Album, wide: Boolean, modifier: Modifier, onMenu: (Rect) -> Unit, onClick: () -> Unit) {
    val p = C
    val at = remember { arrayOf(Rect.Zero) }
    Column(modifier.onGloballyPositioned { at[0] = it.boundsInRoot() }.tap(S.card, .03f, onLong = { onMenu(at[0]) }, onClick = onClick)) {
        Cover(a.covers, wide, Modifier.fillMaxWidth().aspectRatio(if (wide) 2.1f else 1f))
        Row(Modifier.padding(start = 3.dp, end = 3.dp, top = 5.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            Txt(a.name, Modifier.weight(1f, false), T.strong, middle = true)
            if (a.pinned) Glyph(Ic.pin, size = 13.dp, color = p.accent)
        }
        Txt(count(a.pics.size), Modifier.padding(horizontal = 3.dp), T.small, p.dim)
    }
}

/** The newest picture large, the next ones beside it: a look into the album. */
@Composable
private fun Cover(l: List<Pic>, wide: Boolean, modifier: Modifier) {
    val p = C
    Row(modifier.clip(S.shapeCard).background(p.card), Arrangement.spacedBy(2.dp)) {
        when {
            l.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) { Glyph(Ic.image, color = p.faint, size = 28.dp) }
            l.size < 3 -> Pic1(l[0], Modifier.fillMaxSize(), 170.dp)
            else -> {
                Pic1(l[0], Modifier.weight(if (wide) 1.5f else 2f).fillMaxHeight(), 130.dp)
                Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(2.dp)) {
                    Pic1(l[1], Modifier.weight(1f).fillMaxWidth(), 60.dp)
                    Pic1(l[2], Modifier.weight(1f).fillMaxWidth(), 60.dp)
                }
                if (wide && l.size > 4) Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(2.dp)) {
                    Pic1(l[3], Modifier.weight(1f).fillMaxWidth(), 60.dp)
                    Pic1(l[4], Modifier.weight(1f).fillMaxWidth(), 60.dp)
                }
            }
        }
    }
}

@Composable
private fun Pic1(x: Pic, modifier: Modifier, side: Dp) = androidx.compose.animation.Crossfade(x, modifier, label = "") { Thumb(it.thumb(), Modifier.fillMaxSize(), side, androidx.compose.ui.graphics.RectangleShape, Kind.IMAGE) }

@Composable
private fun Quick(icon: Icon, name: String, n: Int, modifier: Modifier, onClick: () -> Unit) {
    val p = C
    Column(
        modifier.tap(S.card, .04f, onClick = onClick).background(p.soft.copy(alpha = .55f), S.shapeCard).height(78.dp).padding(horizontal = 6.dp),
        Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Glyph(icon, color = p.accent, size = 21.dp)
        com.sm.ganjeh.design.FitTxt(name, style = T.tiny, color = p.onSoft)
        com.sm.ganjeh.design.Rolling(Fmt.num(n), style = T.tiny, color = p.dim)
    }
}

/** One album: the same wall. */
@Composable
internal fun AlbumPage(key: String, lib: Library?, active: Boolean, stack: Stack<String>) {
    val go = LocalGo.current
    val a = lib?.album(key)
    val wall = rememberWallState(Level.DAY)
    val sel = remember { Selection<Long>() }
    var adding by remember { mutableStateOf(false) }
    val shell = LocalShell.current
    if (active) {
        PickBar(sel, a?.pics.orEmpty(), go)
        // the tray can be put down in an album as in a folder
        if (key.startsWith("/")) DisposableEffect(key) { shell.folder = key; onDispose { if (shell.folder == key) shell.folder = null } }
    }
    Page(
        a?.name ?: Albums.name(key), onBack = { stack.pop() },
        actions = {
            if (key.startsWith("/")) IconBtn(Ic.plus, tr("افزودن عکس", "Add photos")) { adding = true }
            if (a != null && (a.isDir || a.pics.isNotEmpty())) MenuButton(Ic.more, tr("بیشتر", "More")) {
                (if (a.pics.isEmpty()) emptyList() else levels(wall)) + if (a.isDir) albumMenu(a, go) { stack.pop() } else emptyList()
            }
        },
    ) { pad ->
        Climb(wall, stack, active)
        when {
            lib == null -> Box(Modifier.padding(pad)) { Late { Loading() } }
            a == null || a.pics.isEmpty() -> Box(Modifier.fillMaxSize().padding(pad), Alignment.Center) {
                Empty(
                    when (key) { Albums.FAV -> Ic.heart; Albums.VIDEOS -> Ic.video; else -> Ic.image }, tr("این آلبوم خالی است", "This album is empty"),
                    action = if (key.startsWith("/")) tr("افزودن عکس", "Add photos") else null,
                ) { adding = true }
            }

            else -> PhotoWall(a.pics, pad, state = wall, sel = sel) { n, r -> go.photos(a.pics, n, r) }
        }
    }
    if (adding) AddPage(key) { adding = false }
}

/** The pictures in the trash of the app. [Pic.id] is below zero: they are not in the phone's library. */
private class Binned(val item: TrashItem, val pic: Pic)

private suspend fun trashed(): List<Binned> = FileOps.trashItems().filter { !it.isDir && Kinds.of(it.name).let { k -> k == Kind.IMAGE || k == Kind.VIDEO } }.map {
    Binned(it, Pic(-(it.id.hashCode().toLong() and 0xFFFFFFFFL) - 2, it.path.substringBeforeLast('/'), it.path.substringAfterLast('/'), it.trashed, it.trashed, it.size, 0, 0, if (Kinds.of(it.name) == Kind.VIDEO) 0 else -1, false))
}

@Composable
internal fun TrashPage(active: Boolean, stack: Stack<String>) {
    val go = LocalGo.current
    val v by FileOps.trashVersion.collectAsStateWithLifecycle()
    var items by remember { mutableStateOf<List<Binned>?>(null) }
    LaunchedEffect(v) { items = trashed() }
    val pics = remember(items) { items?.map { it.pic } }
    val wall = rememberWallState(Level.DAY)
    val sel = remember { Selection<Long>() }
    var ask by remember { mutableStateOf<List<String>?>(null) }
    val keep by com.sm.ganjeh.core.Prefs.trashDays.flow.collectAsStateWithLifecycle()
    fun chosen() = items.orEmpty().filter { it.pic.id in sel }.map { it.item.id }
    LaunchedEffect(pics) { pics?.let { l -> sel.keep(l.map { it.id }) } }
    if (active) SelectionBar(sel, {
        listOf(
            Entry(tr("حذف همیشگی", "Delete forever"), Ic.trash, danger = true) { ask = chosen() },
            Entry(tr("برگرداندن", "Restore"), Ic.restore) { FileOps.restore(chosen()).tell(); sel.clear() },
        )
    })
    Page(tr("حذف‌شده‌ها", "Deleted"), onBack = { stack.pop() }, actions = {
        AnimatedVisibility(!pics.isNullOrEmpty(), enter = M.popIn, exit = M.popOut) {
            MenuButton(Ic.more, tr("بیشتر", "More")) { levels(wall) + Entry(tr("خالی کردن", "Empty"), Ic.trash, danger = true) { ask = items.orEmpty().map { it.item.id } } }
        }
    }, under = if (pics.isNullOrEmpty() || keep <= 0) null else ({
        Txt(Fmt.count(keep, "روز", "day", "days").let { tr("هر مورد پس از $it پاک می‌شود", "Each item goes after $it") }, Modifier.padding(start = 20.dp, bottom = 4.dp), T.small, C.dim)
    })) { pad ->
        Climb(wall, stack, active)
        when {
            pics == null -> Box(Modifier.padding(pad)) { Late { Loading() } }
            pics.isEmpty() -> Box(Modifier.fillMaxSize().padding(pad), Alignment.Center) { Empty(Ic.trash, tr("سطل زباله خالی است", "The trash is empty")) }
            else -> PhotoWall(pics, pad, state = wall, sel = sel) { n, r -> go.photos(pics, n, r) }
        }
    }
    ask?.let { ids -> Ask(tr("${count(ids.size)} برای همیشه حذف شود؟", "Delete ${count(ids.size)} forever?"), tr("حذف", "Delete"), { ask = null }) { FileOps.deleteFromTrash(ids).tell(); sel.clear() } }
}
