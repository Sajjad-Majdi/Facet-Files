package com.sm.ganjeh.video

import com.sm.ganjeh.design.ViewSwitch
import com.sm.ganjeh.design.HandRow
import com.sm.ganjeh.design.Onward
import com.sm.ganjeh.design.nameAlign
import com.sm.ganjeh.design.Toaster
import androidx.compose.ui.text.style.TextAlign
import com.sm.ganjeh.design.pathText
import com.sm.ganjeh.design.parts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.Pref
import com.sm.ganjeh.core.Store
import com.sm.ganjeh.core.Watch
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.thumb
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.Buttons
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Check
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.FastScroll
import com.sm.ganjeh.design.Field
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.Go
import com.sm.ganjeh.design.Head
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Menu
import com.sm.ganjeh.design.MenuButton
import com.sm.ganjeh.design.Origin
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Selection
import com.sm.ganjeh.design.SelectionBar
import com.sm.ganjeh.design.Sheet
import com.sm.ganjeh.design.StackHost
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Tabs
import com.sm.ganjeh.design.Thumb
import com.sm.ganjeh.design.ToTop
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.dragSelect
import com.sm.ganjeh.design.origin
import com.sm.ganjeh.design.paneName
import com.sm.ganjeh.design.pinchSteps
import com.sm.ganjeh.design.placeName
import com.sm.ganjeh.design.rememberScroller
import com.sm.ganjeh.design.rememberStack
import com.sm.ganjeh.design.shimmer
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How the rest of the app sends the user into this pane. The pane takes the request and sets it back to null. */
object VideoDoor {
    /** a folder whose films are to be shown */
    var folder by mutableStateOf<String?>(null)
}

private val sortBy = Pref("video.sort", Shelves.NEWEST)

/** columns of the film grid, 1 = a list with details */
private val columns = Pref("video.columns", 2)

private const val HOME = "home"
private const val SHOW = "show:"
private const val DIR = "dir:"
private const val CLIPS = "clips:"

/** What all pages of the pane share. */
@Stable
private class Room(val go: Go, val shelf: Shelf, val watched: Map<String, Watch>, val sel: Selection<String>, val open: (String) -> Unit, val details: (Pic) -> Unit)

@Composable
fun VideoPane(active: Boolean) {
    val pics by Index.pics.collectAsStateWithLifecycle()
    val watched by Store.watched.collectAsStateWithLifecycle()
    val sort by sortBy.flow.collectAsStateWithLifecycle()
    val stack = rememberStack(HOME, { it }, { it })
    val sel = remember { Selection<String>() }
    var shelf by remember { mutableStateOf<Shelf?>(null) }
    var details by remember { mutableStateOf<Pic?>(null) }
    val go = LocalGo.current
    LaunchedEffect(pics, sort) {
        val l = pics ?: return@LaunchedEffect
        shelf = withContext(Dispatchers.Default) { Shelves.build(l, sort) }
        if (sel.active) sel.keep(withContext(Dispatchers.Default) { l.mapTo(HashSet()) { it.path } })
    }
    // what is chosen is what is seen: nothing stays chosen behind another page or tab
    LaunchedEffect(stack.top.id) { sel.clear() }
    LaunchedEffect(VideoDoor.folder) { VideoDoor.folder?.let { stack.root(); stack.push(DIR + it); VideoDoor.folder = null } }
    val s = shelf
    val room = remember(s, watched, go) { s?.let { Room(go, it, watched, sel, stack::push) { p -> details = p } } }
    StackHost(stack, active) { place ->
        val back: () -> Unit = { stack.pop() }
        when {
            place == HOME -> Home(room, sort)
            place.startsWith(SHOW) -> ShowPage(room, place.substring(SHOW.length), back)
            place.startsWith(DIR) -> FolderPage(room, place.substring(DIR.length), sort, back)
            else -> ClipsPage(room, place.substring(CLIPS.length).toIntOrNull() ?: Shelves.CAMERA, back)
        }
    }
    if (active && room != null) SelectionBar(
        sel,
        {
            listOf(
                Entry(tr("حذف", "Delete"), Ic.trash, danger = true) { go.trash(sel.toSet().toList()) { sel.clear() } },
                Entry(tr("سینی", "Tray"), Ic.tray) { go.carry(sel.toSet().toList()); sel.clear() },
                Entry(tr("فرستادن", "Share"), Ic.share) { go.share(sel.toSet().toList()) },
            )
        },
        {
            val l = sel.toSet().toList()
            val one = if (l.size == 1) pics?.find { it.path == l[0] } else null
            listOf(watchEntry(l, Store.watched.value) { sel.clear() }) + if (one == null) emptyList() else listOf(
                Entry(tr("نمایش در فایل‌ها", "Show in files"), Ic.folder) { sel.clear(); go.folder(one.dir, one.path) },
                Entry(tr("جزئیات", "Details"), Ic.info) { details = one },
            )
        },
    )
    details?.let { DetailsSheet(it, watched[it.path], go) { details = null } }
}

/** «دیده‌شده» or the way back. */
private fun watchEntry(paths: List<String>, watched: Map<String, Watch>, then: () -> Unit = {}): Entry {
    val all = paths.all { watched[it]?.finished == true }
    return Entry(if (all) tr("نشان دیده‌نشده", "Mark as not watched") else tr("نشان دیده‌شده", "Mark as watched"), if (all) Ic.eyeOff else Ic.eye) {
        for (p in paths) {
            val w = watched[p]
            val setup = w?.setup ?: ""
            // a length of 1 stands for "seen" until the film is played again
            if (all) Store.setWatch(Watch(p, 0, w?.dur ?: 0, 0, setup))
            else { val d = w?.dur?.takeIf { it > 0 } ?: 1L; Store.setWatch(Watch(p, d, d, System.currentTimeMillis(), setup)) }
        }
        then()
    }
}

private fun menu(p: Pic, room: Room): List<Entry> = listOf(
    watchEntry(listOf(p.path), room.watched),
    Entry(tr("به سینی", "Put on the tray"), Ic.tray) { room.go.carry(listOf(p.path)) },
    Entry(tr("فرستادن", "Share"), Ic.share) { room.go.share(listOf(p.path)) },
    Entry(tr("نمایش در فایل‌ها", "Show in files"), Ic.folder) { room.go.folder(p.dir, p.path) },
    Entry(tr("جزئیات", "Details"), Ic.info) { room.details(p) },
    Entry(tr("حذف فایل", "Delete file"), Ic.trash, danger = true) { room.go.trash(listOf(p.path)) },
)

private fun clipName(kind: Int) = when (kind) {
    Shelves.CAMERA -> tr("ویدیوهای دوربین", "Camera videos")
    Shelves.CHAT -> tr("ویدیوهای پیام‌رسان‌ها", "Messenger videos")
    else -> tr("ویدیوهای کوتاه", "Short videos")
}

/** A name people can read: the numbers of cameras and messengers become a date. */
private fun label(p: Pic): String { val n = Shelves.name(p); return if (Shelves.isNumber(n.title)) Fmt.dateTime(p.time) else n.title }

private fun name(f: Film): String = if (f.name.isEpisode) parts(f.title, partName(f.name)) else label(f.pic)

private fun length(p: Pic) = if (p.dur > 0) Fmt.time(p.dur.toLong()) else ""

// ---- the grid of all pages ----

private sealed interface Cell { val key: String }
private class HeadCell(override val key: String, val text: String, val count: Int, val place: String? = null) : Cell
private class ResumeCell(val list: List<Resume>) : Cell { override val key get() = "resume" }
private class ShowCell(val show: Show) : Cell { override val key = "s:" + show.key }
private class FilmCell(val film: Film, val next: List<String>) : Cell { override val key get() = film.path }
private class StripCell(val clips: Clips) : Cell { override val key = "strip${clips.kind}" }
private class ClipCell(val pic: Pic, val index: Int) : Cell { override val key: String = pic.path }

/** Heads, shows, films and clips in one scroller. [cols] 1 = rows with details. [clips] = the list the clip cells come from. */
@Composable
private fun Wall(room: Room, cells: List<Cell>, cols: Int, clips: List<Pic>, pad: PaddingValues, onStep: ((Int) -> Unit)?) {
    // other tiles start where the last ones stood
    var at by rememberSaveable { mutableIntStateOf(0) }
    AnimatedContent(
        cols, Modifier.fillMaxSize().then(if (onStep != null) Modifier.pinchSteps(onStep) else Modifier),
        {
            val near = targetState < initialState
            (fadeIn(M.slowFade) + scaleIn(M.settle(), if (near) .86f else 1.14f)).togetherWith(fadeOut(M.fade) + scaleOut(M.settle(), if (near) 1.14f else .86f))
        }, label = "",
    ) { n ->
        val state = rememberLazyGridState(at)
        LaunchedEffect(state, n == cols) { if (n == cols) snapshotFlow { state.firstVisibleItemIndex }.collect { at = it } }
        val scroller = rememberScroller(state)
        val keys = remember(cells) { cells.mapNotNull { if (it is FilmCell || it is ClipCell) it.key else null } }
        ToTop(scroller)
        Box(Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                GridCells.Fixed(6), Modifier.fillMaxSize().dragSelect(scroller, room.sel, keys), state,
                PaddingValues(start = 10.dp, end = 10.dp, top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding()),
            ) {
                itemsIndexed(
                    cells, { _, c -> c.key }, { _, c -> GridItemSpan(when (c) { is ShowCell, is FilmCell -> 6 / n; is ClipCell -> 2; else -> 6 }) }, { _, c -> c.javaClass },
                ) { _, c ->
                    when (c) {
                        is HeadCell -> SectionHead(c, room)
                        is ResumeCell -> ResumeRow(c.list, room)
                        is ShowCell -> if (n == 1) ShowRow(c.show, room, Modifier.animateItem()) else ShowTile(c.show, room, Modifier.animateItem())
                        is FilmCell -> if (n == 1) FilmRow(c.film, c.next, room, Modifier.animateItem()) else FilmTile(c.film, c.next, room, n < 3, Modifier.animateItem())
                        is StripCell -> ClipStrip(c.clips, room)
                        is ClipCell -> ClipTile(c.pic, clips, c.index, room, Modifier.animateItem())
                    }
                }
            }
            FastScroll(scroller, pad.calculateTopPadding(), pad.calculateBottomPadding()) { i -> place(cells.getOrNull(i)) }
        }
    }
}

/** What the scroll bubble says at a cell. */
private fun place(c: Cell?): String = when (c) {
    is FilmCell -> when (sortBy.value and 3) {
        Shelves.NAME -> c.film.title.take(1)
        Shelves.SIZE -> Fmt.size(c.film.pic.size)
        Shelves.LENGTH -> Fmt.time(c.film.pic.dur.toLong())
        else -> Fmt.monthTitle(c.film.pic.time, System.currentTimeMillis())
    }
    is ClipCell -> Fmt.monthTitle(c.pic.time, System.currentTimeMillis())
    is ShowCell -> c.show.title.take(1)
    is HeadCell -> c.text
    else -> paneName(3)
}

/** Lets something run to the edges of the window although its grid has a margin. */
private fun Modifier.outside(by: Dp = 10.dp) = layout { m, c ->
    val e = by.roundToPx()
    val p = m.measure(c.copy(minWidth = c.maxWidth + 2 * e, maxWidth = c.maxWidth + 2 * e))
    layout(c.maxWidth, p.height) { p.place(-e, 0) }
}

@Composable
private fun LazyGridItemScope.SectionHead(c: HeadCell, room: Room) {
    val m = Modifier.animateItem().outside()
    Head(c.text, (if (c.place != null) m.tap(0.dp, .012f) { room.open(c.place) } else m).padding(top = 6.dp), c.place != null, tail = if (c.count > 0) ({ SwapText(Fmt.num(c.count), style = T.small, color = C.faint) }) else null)
}

// ---- pages ----

@Composable
private fun Home(room: Room?, sort: Int) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val cols by columns.flow.collectAsStateWithLifecycle()
    var link by remember { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    val resumeEnabled by VideoPrefs.resume.flow.collectAsStateWithLifecycle()
    val go = LocalGo.current
    Page(
        paneName(3),
        actions = {
            SortButton(sort)
            val views = listOf(Triple(1, Ic.list, tr("فهرست", "List")), Triple(2, Ic.image, tr("کاشی بزرگ", "Large tiles")), Triple(3, Ic.grid, tr("کاشی کوچک", "Small tiles")))
            ViewSwitch(views, views[cols.coerceIn(1, 3) - 1], { it.third }, { columns.value = it.first }) { v, ink -> Glyph(v.second, size = 18.dp, color = ink) }
            MenuButton(Ic.more, tr("بیشتر", "More")) {
                listOf(
                    Entry(tr("باز کردن پیوند", "Open a link"), Ic.link) { link = true },
                    Entry(playerSettingsTitle(), Ic.eq) { settings = true },
                    Entry(tr("تنظیمات برنامه", "App settings"), Ic.settings) { go.settings() },
                )
            }
        },
        under = { Tabs(listOf(tr("همه", "All"), tr("پوشه‌ها", "Folders")), tab) { if (it != tab) room?.sel?.clear(); tab = it } },
    ) { pad ->
        val places = rememberSaveableStateHolder()
        AnimatedContent(
            if (room == null) -1 else if (room.shelf.isEmpty) -2 else tab, Modifier.fillMaxSize(), { fadeIn(M.slowFade).togetherWith(fadeOut(M.fade)) }, label = "",
        ) { t ->
            // each tab keeps its scroll place
            places.SaveableStateProvider(t) { when (t) {
                -1 -> Reading(pad)
                -2 -> Box(Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding()), Alignment.Center) {
                    Empty(Ic.video, tr("ویدیویی در گوشی نیست", "There are no videos on this phone"), action = tr("باز کردن پیوند", "Open a link")) { link = true }
                }
                0 -> if (room != null) {
                    val resume = remember(room, resumeEnabled) { if (resumeEnabled) Shelves.resume(room.shelf, room.watched) else emptyList() }
                    val (cells, spread) = remember(room.shelf, resume, Fmt.fa) { home(room.shelf, resume) }
                    Wall(room, cells, cols, spread, pad, ::step)
                }
                else -> if (room != null) Folders(room, pad)
            } }
        }
    }
    if (link) LinkSheet { link = false }
    if (settings) PlayerSettings(side = false) { settings = false }
}

/** A pinch: +1 = bigger things. */
private fun step(d: Int) { columns.value = (columns.value - d).coerceIn(1, 3) }

/** What stands on the first page, top to bottom. Without films the largest group of clips is spread out instead of a strip. */
private fun home(s: Shelf, resume: List<Resume>): Pair<List<Cell>, List<Pic>> {
    val out = ArrayList<Cell>()
    if (resume.isNotEmpty()) { out.add(HeadCell("h:resume", tr("ادامه تماشا", "Continue watching"), 0)); out.add(ResumeCell(resume)) }
    if (s.shows.isNotEmpty()) { out.add(HeadCell("h:shows", tr("سریال‌ها", "Shows"), 0)); s.shows.mapTo(out) { ShowCell(it) } }
    if (s.films.isNotEmpty()) { out.add(HeadCell("h:films", tr("فیلم‌ها", "Films"), 0)); s.films.mapTo(out) { FilmCell(it, emptyList()) } }
    val spread = if (s.films.isEmpty() && s.shows.isEmpty()) s.clips.maxByOrNull { it.list.size } else null
    for (c in s.clips) if (c !== spread) { out.add(HeadCell("h:clips${c.kind}", clipName(c.kind), 0, CLIPS + c.kind)); out.add(StripCell(c)) }
    if (spread != null) { out.add(HeadCell("h:spread", clipName(spread.kind), 0)); spread.list.forEachIndexed { i, p -> out.add(ClipCell(p, i)) } }
    return out to (spread?.list ?: emptyList())
}

@Composable
private fun SortButton(sort: Int) = MenuButton(Ic.sort, tr("مرتب‌سازی", "Sort")) {
    // the chosen order carries an arrow (up = from small to big), a tap on it turns it
    val up = (sort and 3 == Shelves.NAME) != (sort and 4 != 0)
    listOf(tr("تاریخ", "Date") to Ic.calendar, tr("نام", "Name") to Ic.text, tr("مدت", "Length") to Ic.clock, tr("اندازه", "Size") to Ic.storage)
        .mapIndexed { i, (t, icon) -> Entry(t, if (i == sort and 3) (if (up) Ic.arrowUp else Ic.arrowDown) else icon, i == sort and 3) { sortBy.value = if (i == sort and 3) sort xor 4 else i } }
}

@Composable
private fun Reading(pad: PaddingValues) = Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding() + 10.dp).padding(horizontal = S.margin), Arrangement.spacedBy(16.dp)) {
    repeat(4) { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { repeat(2) { Spacer(Modifier.weight(1f).aspectRatio(1.6f).shimmer(S.small)) } } }
}

@Composable
private fun Folders(room: Room, pad: PaddingValues) {
    val state = rememberLazyListState()
    val s = rememberScroller(state)
    val l = room.shelf.folders
    ToTop(s)
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state, pad) {
            items(l, { it.dir }) { f ->
                Row(
                    Modifier.animateItem().tap(0.dp, .012f) { room.open(DIR + f.dir) }.fillMaxWidth().padding(horizontal = S.margin, vertical = 7.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
                ) {
                    Heap(f.list, Modifier.size(88.dp, 58.dp), 50.dp)
                    Column(Modifier.weight(1f)) {
                        Txt(placeName(f.dir), style = T.strong)
                        Txt(remember(f, Fmt.fa) { parts(Fmt.count(f.list.size, "ویدیو", "video", "videos"), Fmt.size(f.list.sumOf { it.size })) }, style = T.small, color = C.dim)
                    }
                    Onward()
                }
            }
        }
        FastScroll(s, pad.calculateTopPadding(), pad.calculateBottomPadding()) { l.getOrNull(it)?.name?.take(1) ?: "" }
    }
}

/** Reading, nothing here, or the things themselves; one fades into the other. */
@Composable
private fun Filled(room: Room?, cells: List<Cell>?, pad: PaddingValues, none: String, content: @Composable (Room, List<Cell>) -> Unit) = AnimatedContent(
    if (room == null || cells == null) 0 else if (cells.isEmpty()) 1 else 2, Modifier.fillMaxSize(), { fadeIn(M.slowFade).togetherWith(fadeOut(M.fade)) }, label = "",
) {
    // the page that leaves keeps its last look
    var last by remember { mutableStateOf(cells) }
    if (!cells.isNullOrEmpty()) last = cells
    val l = last
    if (it == 0) Reading(pad)
    else if (it == 1) Box(Modifier.fillMaxSize(), Alignment.Center) { Empty(Ic.video, none) }
    else if (room != null && l != null) content(room, l)
}

@Composable
private fun FolderPage(room: Room?, dir: String, sort: Int, back: () -> Unit) {
    val cols by columns.flow.collectAsStateWithLifecycle()
    val list = remember(room?.shelf, dir) { room?.shelf?.folders?.find { it.dir == dir }?.list }
    var cells by remember { mutableStateOf<List<Cell>?>(null) }
    LaunchedEffect(room != null, list, sort) {
        if (room != null) cells = withContext(Dispatchers.Default) {
            val films = Shelves.sortFilms((list ?: emptyList()).map { Film(it, Shelves.name(it)) }, sort)
            val paths = films.map { it.path }
            // short things run on into each other, a long film stands alone (the player finds the episodes by itself)
            films.mapIndexed { i, f -> FilmCell(f, if (f.pic.dur < 900_000 && !f.name.isEpisode) paths.subList(i + 1, minOf(paths.size, i + 101)) else emptyList()) }
        }
    }
    Page(
        placeName(dir), onBack = back,
        actions = { if (room != null) IconBtn(Ic.folder, tr("نمایش در فایل‌ها", "Show in files")) { room.go.folder(dir) }; SortButton(sort) },
    ) { pad ->
        Filled(room, cells, pad, tr("ویدیویی در این پوشه نیست", "There are no videos in this folder")) { r, l -> Wall(r, l, cols, emptyList(), pad, ::step) }
    }
}

@Composable
private fun ClipsPage(room: Room?, kind: Int, back: () -> Unit) {
    val list = remember(room?.shelf, kind) { room?.shelf?.clips?.find { it.kind == kind }?.list }
    var cells by remember { mutableStateOf<List<Cell>?>(null) }
    LaunchedEffect(room != null, list, Fmt.fa) {
        if (room != null) cells = withContext(Dispatchers.Default) {
            val now = System.currentTimeMillis()
            val out = ArrayList<Cell>()
            var month = ""
            list?.forEachIndexed { i, p ->
                val m = Fmt.monthTitle(p.time, now)
                if (m != month) { month = m; out.add(HeadCell("m:$m", m, 0)) }
                out.add(ClipCell(p, i))
            }
            out
        }
    }
    Page(clipName(kind), onBack = back) { pad ->
        Filled(room, cells, pad, tr("ویدیویی اینجا نیست", "There are no videos here")) { r, l -> Wall(r, l, 3, list ?: emptyList(), pad, null) }
    }
}

@Composable
private fun ShowPage(room: Room?, key: String, back: () -> Unit) {
    val resumeEnabled by VideoPrefs.resume.flow.collectAsStateWithLifecycle()
    val show = remember(room?.shelf, key) { room?.shelf?.shows?.find { it.key == key } }
    // the show may shrink to nothing while its page is open: its last look stays until the page has left
    var last by remember { mutableStateOf(show) }
    if (show != null) last = show
    if (room != null && show == null) LaunchedEffect(Unit) { back() }
    val s = last
    val up = remember(s, room?.watched) { if (s != null && room != null) Shelves.nextUp(s.parts, room.watched) else null }
    // the season of the next episode comes first; a tap on a tab chooses another one
    var chosen by rememberSaveable(key) { mutableIntStateOf(Int.MIN_VALUE) }
    val season = if (s == null) 0 else if (chosen in s.seasons) chosen else up?.name?.season ?: s.seasons.first()
    Page(
        s?.title ?: "", onBack = back,
        actions = {
            if (s != null && room != null) MenuButton(Ic.more, tr("بیشتر", "More")) {
                val all = s.parts.map { it.path }
                listOf(
                    watchEntry(all, room.watched), Entry(tr("همه به سینی", "Put all on the tray"), Ic.tray) { room.go.carry(all) },
                    Entry(tr("نمایش در فایل‌ها", "Show in files"), Ic.folder) { room.go.folder(s.parts[0].pic.dir, s.parts[0].path) },
                )
            }
        },
        under = if (s != null && s.seasons.size > 1) ({
            Tabs(s.seasons.map { if (it > 0) Fmt.num(it).let { n -> tr("فصل $n", "Season $n") } else tr("بدون فصل", "Specials") }, s.seasons.indexOf(season).coerceAtLeast(0)) { chosen = s.seasons[it] }
        }) else null,
    ) { pad ->
        if (room == null || s == null) Reading(pad) else AnimatedContent(season, transitionSpec = { fadeIn(M.slowFade).togetherWith(fadeOut(M.fade)) }, label = "") { sn ->
            val parts = remember(s, sn) { s.parts.filter { it.name.season == sn } }
            val keys = remember(parts) { parts.map { it.path } }
            val state = rememberLazyListState()
            val sc = rememberScroller(state)
            ToTop(sc)
            Box(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize().dragSelect(sc, room.sel, keys), state, pad) {
                    if (up != null) item("up") {
                        Btn(
                            (if (resumeEnabled && Shelves.begun(room.watched[up.path])) tr("ادامه ", "Continue ") else tr("پخش ", "Play ")) + partName(up.name, s.seasons.size > 1), { play(room, s, up, null) },
                            Modifier.animateItem().fillMaxWidth().padding(horizontal = S.margin, vertical = 8.dp), Ic.play,
                        )
                    }
                    items(parts, { it.path }) { f -> PartRow(f, room, Modifier.animateItem()) { play(room, s, f, it) } }
                }
                FastScroll(sc, pad.calculateTopPadding(), pad.calculateBottomPadding()) { i -> parts.getOrNull(i - if (up != null) 1 else 0)?.let { Fmt.num(it.name.episode) } ?: "" }
            }
        }
    }
}

private fun play(room: Room, s: Show, f: Film, from: Origin?) = room.go.film(f.path, rest(s, f), from?.rect)
private fun rest(s: Show, f: Film) = s.parts.subList(s.parts.indexOfFirst { it.path == f.path } + 1, s.parts.size).map { it.path }

// ---- cards, tiles, rows ----

/** Text and marks on a picture are light in both themes. */
private val onPicture @Composable get() = if (C.dark) C.text else C.bg

/** How far a film was watched, as a line at the lower edge of its picture; finished ones step back behind a full line. */
@Composable
private fun Modifier.seen(w: Watch?): Modifier {
    val p = C
    val done = w?.finished == true
    val part by animateFloatAsState(if (done) 1f else if (Shelves.begun(w)) w!!.part else 0f, M.settle(), label = "")
    val dim by animateFloatAsState(if (done) .42f else 0f, M.slowFade, label = "")
    return drawWithContent {
        drawContent()
        if (dim > 0f) drawRect(p.bg, alpha = dim)
        if (part > 0f) {
            val h = 3.5.dp.toPx()
            val x = 7.dp.toPx()
            val y = size.height - h - x
            val r = CornerRadius(h)
            drawRoundRect(p.scrim, Offset(x, y), Size(size.width - 2 * x, h), r)
            drawRoundRect(p.accent, Offset(x, y), Size(((size.width - 2 * x) * part).coerceAtLeast(h), h), r)
        }
    }
}

@Composable
private fun Length(ms: Int, modifier: Modifier) {
    val p = C
    if (ms > 0) Txt(
        Fmt.time(ms.toLong()), modifier.padding(6.dp).drawBehind { drawRoundRect(p.scrim, alpha = .9f, cornerRadius = CornerRadius(S.tile.toPx())); drawRoundRect(p.scrim, cornerRadius = CornerRadius(S.tile.toPx())) }.padding(horizontal = 6.dp, vertical = 1.dp),
        T.tiny, onPicture,
    )
}

/** The first picture of a group; two more frames look out behind it. */
@Composable
private fun Heap(list: List<Pic>, modifier: Modifier, side: Dp, front: @Composable () -> Unit = {}) {
    val p = C
    val n = list.size
    Box(
        modifier.drawBehind {
            val r = CornerRadius(S.small.toPx())
            val e = 7.dp.toPx()
            if (n > 2) drawRoundRect(p.line, Offset(2 * e, 0f), Size(size.width - 4 * e, size.height / 2), r)
            if (n > 1) drawRoundRect(p.soft, Offset(e, if (n > 2) e * .57f else 0f), Size(size.width - 2 * e, size.height / 2), r)
        }.padding(top = if (n > 2) 8.dp else if (n > 1) 4.dp else 0.dp),
    ) {
        Thumb(list.firstOrNull()?.thumb(), Modifier.fillMaxSize(), side, S.shapeSmall, Kind.VIDEO)
        front()
    }
}

@Composable
private fun LazyGridItemScope.ResumeRow(list: List<Resume>, room: Room) = LazyRow(
    Modifier.animateItem().outside().padding(bottom = 6.dp), contentPadding = PaddingValues(horizontal = S.margin), horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    items(list, { it.show?.key ?: it.film.path }) { r ->
        val f = r.film
        val p = C
        val o = remember { Origin() }
        val w = room.watched[f.path]
        var menu by remember { mutableStateOf(false) }
        if (menu) Menu(o.rect, { menu = false }) { resumeMenu(r, room) }
        Column(Modifier.animateItem().width(224.dp).tap(S.card, .03f, onLong = { menu = true }) { room.go.film(f.path, r.show?.let { rest(it, f) } ?: emptyList(), o.rect) }) {
            Box(Modifier.origin(o).fillMaxWidth().height(126.dp).clip(S.shapeCard)) {
                Thumb(f.pic.thumb(), Modifier.fillMaxSize().seen(w), 126.dp, S.shapeCard, Kind.VIDEO)
                Box(Modifier.align(Alignment.Center).size(42.dp).drawBehind { drawCircle(p.scrim) }, Alignment.Center) { Glyph(Ic.play, size = 20.dp, color = onPicture, filled = true) }
            }
            SwapText(f.title, Modifier.padding(start = 4.dp, top = 6.dp, end = 4.dp), T.strong)
            val left = if (Shelves.begun(w)) Fmt.time(w!!.dur - w.pos).let { tr("$it مانده", "$it left") } else ""
            SwapText(parts(if (r.show != null) partName(f.name) else "", left), Modifier.padding(horizontal = 4.dp), T.small, C.dim)
        }
    }
}

private fun resumeMenu(r: Resume, room: Room): List<Entry> {
    val paths = r.show?.parts?.map { it.path } ?: listOf(r.film.path)
    return listOfNotNull(
        // without a time it is not "going on" any more; what was seen stays marked
        Entry(tr("برداشتن از این فهرست", "Remove from this list"), Ic.close) {
            val old = paths.mapNotNull { room.watched[it] }
            for (w in old) Store.setWatch(w.copy(at = 0, pos = if (w.finished) w.pos else 0))
            Toaster.undo(tr("از ادامه تماشا برداشته شد", "Removed from this list")) { old.forEach(Store::setWatch) }
        },
        watchEntry(listOf(r.film.path), room.watched),
        r.show?.let { s -> Entry(tr("همه قسمت‌ها", "All episodes"), Ic.list) { room.open(SHOW + s.key) } },
        Entry(tr("جزئیات", "Details"), Ic.info) { room.details(r.film.pic) },
    )
}

private fun showLine(s: Show, watched: Map<String, Watch>): String {
    val all = Fmt.count(s.parts.size, "قسمت", "episode", "episodes")
    val left = s.parts.count { watched[it.path]?.finished != true }
    return parts(all, if (left == 0) tr("دیده‌شده", "watched") else if (left < s.parts.size) Fmt.num(left).let { tr("$it مانده", "$it left") } else "")
}

private fun Room.take(s: Show) { val l = s.parts.map { it.path }; if (l.all { it in sel }) sel.removeAll(l) else sel.addAll(l) }

@Composable
private fun ShowTile(s: Show, room: Room, modifier: Modifier) = Column(
    modifier.tap(S.card, .03f, onLong = { room.take(s) }) { if (room.sel.active) room.take(s) else room.open(SHOW + s.key) }.padding(6.dp),
) {
    // the picture is the episode that comes next, so the tile changes as the show goes on
    val pics = remember(s, room.watched) { (listOfNotNull(Shelves.nextUp(s.parts, room.watched)) + s.parts).distinct().take(3).map { it.pic } }
    Heap(pics, Modifier.fillMaxWidth().aspectRatio(1.5f), 110.dp) { Picked(s.parts.all { it.path in room.sel }, room.sel.active) }
    Txt(s.title, Modifier.padding(start = 2.dp, top = 6.dp), T.strong)
    SwapText(remember(s, room.watched, Fmt.fa) { showLine(s, room.watched) }, Modifier.padding(start = 2.dp, bottom = 4.dp), T.small, C.dim)
}

@Composable
private fun ShowRow(s: Show, room: Room, modifier: Modifier) = Row(
    modifier.tap(S.card, .012f, onLong = { room.take(s) }) { if (room.sel.active) room.take(s) else room.open(SHOW + s.key) }.fillMaxWidth().padding(6.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Heap(remember(s) { s.parts.take(3).map { it.pic } }, Modifier.size(104.dp, 68.dp), 60.dp) { Picked(s.parts.all { it.path in room.sel }, room.sel.active) }
    Column(Modifier.weight(1f)) {
        Txt(s.title, style = T.strong)
        SwapText(remember(s, room.watched, Fmt.fa) { showLine(s, room.watched) }, style = T.small, color = C.dim)
    }
    Onward(Modifier.padding(end = 8.dp))
}

/** The selection mark in the corner of a picture. */
@Composable
private fun Picked(on: Boolean, active: Boolean) = Box(Modifier.fillMaxSize()) {
    AnimatedVisibility(active, Modifier.align(Alignment.TopEnd).padding(6.dp), M.popIn, M.popOut) { Check(on, onPicture = true) }
}

/** Chosen things step back a little. */
@Composable
private fun Modifier.chosen(on: Boolean): Modifier { val t by animateFloatAsState(if (on) .9f else 1f, M.move(), label = ""); return graphicsLayer { scaleX = t; scaleY = t } }

/** A small light before names never opened. */
@Composable
private fun Fresh(w: Watch?) {
    val p = C
    AnimatedVisibility(w == null || w.pos == 0L, enter = M.popIn, exit = M.popOut) { Spacer(Modifier.padding(end = 6.dp).size(6.dp).drawBehind { drawCircle(p.accent) }) }
}

/** The picture of a film with everything it says. */
@Composable
private fun Still(p: Pic, w: Watch?, on: Boolean, active: Boolean, side: Dp, modifier: Modifier, length: Boolean = true, name: String = "") = Box(modifier.chosen(on)) {
    val c = C
    Thumb(p.thumb(), Modifier.fillMaxSize().clip(S.shapeSmall).seen(w), side, S.shapeSmall, Kind.VIDEO)
    if (name.isNotEmpty()) Txt(
        name, Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(6.dp).padding(bottom = if (w != null && w.pos > 0) 8.dp else 0.dp)
            .drawBehind { drawRoundRect(c.scrim, alpha = .9f, cornerRadius = CornerRadius(S.tile.toPx())) }.padding(horizontal = 6.dp, vertical = 1.dp), T.tiny, onPicture,
    )
    if (length) Length(p.dur, Modifier.align(Alignment.TopStart))
    Picked(on, active)
}

@Composable
private fun FilmTile(f: Film, next: List<String>, room: Room, large: Boolean, modifier: Modifier) {
    val o = remember { Origin() }
    val w = room.watched[f.path]
    Column(modifier.tap(S.card, .03f) { if (room.sel.active) room.sel.toggle(f.path) else room.go.film(f.path, next, o.rect) }.padding(6.dp)) {
        Still(f.pic, w, f.path in room.sel, room.sel.active, if (large) 110.dp else 72.dp, Modifier.origin(o).fillMaxWidth().aspectRatio(1.6f))
        HandRow(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(start = 2.dp, top = 2.dp), hand = if (!large) null else ({
            AnimatedVisibility(!room.sel.active, enter = M.popIn, exit = M.popOut) { MenuButton(Ic.more, tr("بیشتر", "More"), Modifier.width(34.dp)) { menu(f.pic, room) } }
        })) {
            Fresh(w)
            Txt(remember(f, Fmt.fa) { name(f) }, Modifier.weight(1f), if (large) T.body else T.small, lines = 2, align = nameAlign)
        }
    }
}

@Composable
private fun FilmRow(f: Film, next: List<String>, room: Room, modifier: Modifier) {
    val o = remember { Origin() }
    val w = room.watched[f.path]
    HandRow(
        modifier.tap(S.card, .012f) { if (room.sel.active) room.sel.toggle(f.path) else room.go.film(f.path, next, o.rect) }.fillMaxWidth().padding(start = 6.dp, top = 5.dp, bottom = 5.dp),
        12.dp, hand = { MenuButton(Ic.more, tr("بیشتر", "More")) { menu(f.pic, room) } },
    ) {
        Still(f.pic, w, f.path in room.sel, room.sel.active, 62.dp, Modifier.origin(o).size(104.dp, 62.dp), false)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Fresh(w); Txt(remember(f, Fmt.fa) { name(f) }, lines = 2, align = nameAlign) }
            Txt(remember(f, Fmt.fa) { parts(length(f.pic), Fmt.size(f.pic.size), Fmt.digits(f.name.quality)) }, style = T.small, color = C.dim)
        }
    }
}

/** One episode on the page of its show. */
@Composable
private fun PartRow(f: Film, room: Room, modifier: Modifier, onPlay: (Origin) -> Unit) {
    val o = remember { Origin() }
    val w = room.watched[f.path]
    HandRow(
        modifier.tap(0.dp, .012f) { if (room.sel.active) room.sel.toggle(f.path) else onPlay(o) }.fillMaxWidth().padding(start = S.margin, end = 4.dp, top = 5.dp, bottom = 5.dp),
        12.dp, hand = { MenuButton(Ic.more, tr("بیشتر", "More")) { menu(f.pic, room) } },
    ) {
        Still(f.pic, w, f.path in room.sel, room.sel.active, 62.dp, Modifier.origin(o).size(104.dp, 62.dp), false)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Fresh(w); Txt(partName(f.name, false), style = T.strong) }
            if (f.name.episodeTitle.isNotEmpty()) Txt(f.name.episodeTitle, style = T.small)
            Txt(remember(f, Fmt.fa) { parts(length(f.pic), Fmt.digits(f.name.quality), Fmt.size(f.pic.size)) }, style = T.small, color = C.dim)
        }
    }
}

@Composable
private fun ClipTile(p: Pic, all: List<Pic>, i: Int, room: Room, modifier: Modifier) {
    val o = remember { Origin() }
    Still(
        p, room.watched[p.path], p.path in room.sel, room.sel.active, 112.dp,
        modifier.padding(2.dp).aspectRatio(1f).origin(o).tap(S.small, .03f, label = remember(p, Fmt.fa) { label(p) }) { if (room.sel.active) room.sel.toggle(p.path) else room.go.film(p.path, after(all, i), o.rect) },
        name = remember(p) { called(p) },
    )
}

/** The name of a clip that has a real one; the number of a camera says nothing. */
private fun called(p: Pic): String = Shelves.name(p).title.let { if (Shelves.isNumber(it)) "" else it }

private fun after(all: List<Pic>, i: Int) = all.subList(minOf(i + 1, all.size), minOf(i + 101, all.size)).map { it.path }

@Composable
private fun LazyGridItemScope.ClipStrip(c: Clips, room: Room) = LazyRow(
    Modifier.animateItem().outside().height(104.dp), contentPadding = PaddingValues(horizontal = S.margin), horizontalArrangement = Arrangement.spacedBy(6.dp),
) {
    items(c.list.subList(0, minOf(14, c.list.size)), { it.id }) { p ->
        val o = remember { Origin() }
        Still(
            p, room.watched[p.path], false, false, 100.dp,
            Modifier.animateItem().size(100.dp).origin(o).tap(S.small, .03f, label = remember(p, Fmt.fa) { label(p) }) { room.go.film(p.path, after(c.list, c.list.indexOf(p)), o.rect) },
            name = remember(p) { called(p) },
        )
    }
}

// ---- sheets ----

@Composable
private fun DetailsSheet(p: Pic, w: Watch?, go: Go, onClose: () -> Unit) = Sheet(onClose, label(p)) {
    val close = LocalClose.current
    Line(p.name, icon = Ic.file, lines = 4)
    Line(pathText(p.dir.removePrefix("/storage/emulated/0/")), icon = Ic.folder, lines = 3, ltr = true, onward = true) { close(); go.folder(p.dir, p.path) }
    if (p.dur > 0) Line(Fmt.time(p.dur.toLong()), icon = Ic.clock, sub = if (Shelves.begun(w)) Fmt.time(w!!.pos).let { tr("دیده‌شده تا $it", "Watched up to $it") } else null)
    Line(Fmt.size(p.size), icon = Ic.storage, sub = if (p.w > 0) Fmt.digits("${p.w} × ${p.h}") else null)
    Line(Fmt.dateTime(p.time), icon = Ic.calendar)
}

/** Plays a film from the net. */
@Composable
private fun LinkSheet(onClose: () -> Unit) = Sheet(onClose, tr("باز کردن پیوند", "Open a link")) {
    val go = LocalGo.current
    val close = LocalClose.current
    val text = rememberTextFieldState()
    var bad by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { snapshotFlow { text.text.toString() }.collect { bad = false } }
    fun start() {
        val t = text.text.toString().trim()
        val u = if ("://" in t) t else "https://$t"
        if (!(u.startsWith("http://") || u.startsWith("https://")) || '.' !in u.substringAfter("://").substringBefore('/') || ' ' in u) bad = true else { close(); go.film(u) }
    }
    Field(
        text, tr("نشانی ویدیو", "Address of the video"), Modifier.padding(horizontal = 16.dp), Ic.link, error = if (bad) tr("این نشانی درست نیست", "This address is not right") else null,
        type = KeyboardType.Uri, imeAction = ImeAction.Go, action = ::start, focus = true,
    )
    Buttons { Btn(tr("انصراف", "Cancel"), close, Modifier.weight(1f), kind = BtnKind.SOFT); Btn(tr("پخش", "Play"), ::start, Modifier.weight(1f), Ic.play) }
}
