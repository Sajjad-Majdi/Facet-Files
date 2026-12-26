package com.sm.ganjeh.files

import com.sm.ganjeh.design.Reads
import com.sm.ganjeh.design.Onward
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Prefs
import com.sm.ganjeh.core.Tray
import com.sm.ganjeh.core.ops.Dirs
import com.sm.ganjeh.core.ops.Reason
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.FastScroll
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Icon
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.design.LocalOnScreen
import com.sm.ganjeh.design.LocalShell
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.MenuButton
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.Pane
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Scroller
import com.sm.ganjeh.design.Selection
import com.sm.ganjeh.design.SelectionBar
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.ToTop
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.dragSelect
import com.sm.ganjeh.design.paneIcon
import com.sm.ganjeh.design.paneName
import com.sm.ganjeh.design.pinchSteps
import com.sm.ganjeh.design.rememberScroller
import com.sm.ganjeh.design.say
import com.sm.ganjeh.design.shimmer
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** The padding of a page with room at the sides. */
class SidePad(private val p: PaddingValues, private val side: Dp) : PaddingValues {
    override fun calculateTopPadding() = p.calculateTopPadding()
    override fun calculateBottomPadding() = p.calculateBottomPadding()
    override fun calculateLeftPadding(layoutDirection: LayoutDirection) = side
    override fun calculateRightPadding(layoutDirection: LayoutDirection) = side
}

/** The active pane icon was tapped: up to the top of the list, and from there to the first page. */
@Composable
fun TopTap(s: Scroller, desk: Desk, atTop: () -> Boolean) = TopTap(s, { desk.stack.root() }, atTop)

@Composable
fun TopTap(s: Scroller, root: () -> Unit, atTop: () -> Boolean) {
    if (!LocalOnScreen.current) return
    val shell = LocalShell.current
    val first = remember { shell.toTop }
    LaunchedEffect(shell.toTop) { if (shell.toTop != first && atTop()) root() }
    ToTop(s)
}

/** A page with nothing to scroll: a tap on the active pane icon goes straight to [root]. */
@Composable
fun BackHome(root: () -> Unit) {
    if (!LocalOnScreen.current) return
    val shell = LocalShell.current
    val first = remember { shell.toTop }
    LaunchedEffect(shell.toTop) { if (shell.toTop != first) root() }
}

/** Rows that wait for their content; they show only when reading takes longer than a blink. */
@Composable
fun Waiting(pad: PaddingValues) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(160); late = true }
    AnimatedVisibility(late, enter = fadeIn(M.slowFade), exit = fadeOut(M.fade)) {
        Column(Modifier.padding(top = pad.calculateTopPadding())) {
            repeat(9) {
                Row(Modifier.fillMaxWidth().height(ROW).padding(horizontal = ROW_X), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(ROW_PIC).shimmer(S.small))
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Box(Modifier.fillMaxWidth(.3f + .13f * (it * 7 % 4)).height(12.dp).shimmer())
                        Box(Modifier.fillMaxWidth(.2f).height(9.dp).shimmer())
                    }
                }
            }
        }
    }
}

private enum class Phase { WAIT, CLOSED, ERROR, EMPTY, LIST }

@Composable
fun FolderPage(path: String, mark: String?) {
    val desk = LocalDesk.current
    val go = LocalGo.current
    val st = remember(path) { FolderState.of(path) }
    val root = remember(path) { rootOf(path) }
    val volumes by Volumes.flow.collectAsStateWithLifecycle()
    val fixed = volumes?.find { it.path == root }?.readOnly == true
    val closed = remember(path) { isClosed(path, root) }
    val hidden by Prefs.showHidden.flow.collectAsStateWithLifecycle()
    val sel = rememberSelection()
    val grid = rememberLazyGridState()
    val scroller = rememberScroller(grid)
    val scope = rememberCoroutineScope()
    val morph = remember { Morph() }
    val lit = remember { mutableStateMapOf<String, Unit>() }
    val seen = LocalOnScreen.current
    var sheet by remember { mutableStateOf(false) }

    fun light(l: List<String>) {
        if (l.isEmpty() || l.size > 400) return
        l.forEach { lit[it] = Unit }
        scope.launch { delay(1500); l.forEach { lit.remove(it) } }
    }

    /** Scrolls to the first of [l] that is here, when it is out of sight, and lights them up. */
    suspend fun reveal(l: List<String>) {
        val want = l.filterTo(HashSet()) { parentOf(it) == path }
        if (want.isEmpty()) return
        val i = withTimeoutOrNull(3000) { snapshotFlow { st.items?.indexOfFirst { it.path in want } ?: -1 }.first { it >= 0 } } ?: return
        withFrameNanos { }
        val v = grid.layoutInfo.visibleItemsInfo
        if (v.none { it.index == i && it.offset.y >= 0 && it.offset.y + it.size.height < grid.layoutInfo.viewportEndOffset * 4 / 5 }) grid.animateOrJump(i)
        light(want.toList())
    }

    LaunchedEffect(path, seen, hidden) {
        if (!seen || closed) return@LaunchedEffect
        // what was on the tray and is put down here comes into sight
        var put = 0L
        var came = emptyList<String>()
        launch {
            var had = Tray.items.value.isNotEmpty()
            Tray.items.collect { l ->
                if (had && l.isEmpty()) { put = SystemClock.uptimeMillis(); if (came.isNotEmpty()) launch { reveal(came) } }
                had = l.isNotEmpty()
            }
        }
        // the first count comes with the rows, never before them
        launch { combine(Index.pics, Index.songs) { _, _ -> }.collect { if (st.items != null) withContext(Dispatchers.Default) { st.media() } } }
        // if [FolderState.ahead] already kicked off the initial scan on tap, don't scan the folder twice on entry
        val events = if (st.consumePrefetch()) Dirs.watch(path) else merge(flowOf(Unit), Dirs.watch(path))
        events.collect {
            val new = st.load()
            light(new)
            if (new.isNotEmpty()) {
                came = new
                launch { delay(1500); if (came === new) came = emptyList() }
                if (SystemClock.uptimeMillis() - put < 1500) launch { reveal(new) }
            }
        }
    }
    LaunchedEffect(desk.made) { if (desk.made.isNotEmpty()) { val m = desk.made; desk.made = emptyList(); scope.launch { reveal(m) } } }
    var marked by rememberSaveable { mutableStateOf(mark == null) }
    LaunchedEffect(Unit) { if (!marked) { marked = true; reveal(listOf(mark!!)) } }
    LaunchedEffect(st.error) {
        // the folder was deleted, renamed or pulled out while it was open
        if (st.error == Reason.Missing || st.error == Reason.VolumeGone) if (desk.stack.top.page.let { it is Place.Folder && it.path == path }) {
            Toaster.show(tr("این پوشه دیگر آنجا نیست", "This folder is no longer there"))
            desk.stack.pop()
        }
    }

    val items = st.items
    val keys = remember(items) { items?.map { it.path } ?: emptyList() }
    LaunchedEffect(keys) { if (items != null || st.error != null) sel.keep(keys) }
    // something new above the first row must come into sight instead of pushing the list down
    val last = remember { arrayOfNulls<Any>(1) }
    SideEffect { if (last[0] !== items) { if (last[0] != null && (grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset == 0 || (last[0] as? List<*>)?.isEmpty() == true)) grid.requestScrollToItem(0); last[0] = items } }
    val chosen = { st.items.orEmpty().filter { it.path in sel }.map { it.e } }
    if (seen) SelectionBar(sel, { desk.main(sel, chosen, fixed) }, { desk.more(sel, chosen, { keys }, path, fixed) }, { keys })
    TopTap(scroller, desk) { grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset == 0 }

    val above = remember(path, volumes, com.sm.ganjeh.design.Lang.fa) { crumbs(path, root, Volumes.title(root)) }
    Page(
        if (path == root) Volumes.title(root) else nameOf(path), onBack = { desk.stack.pop() },
        actions = {
            if (!closed) {
                // there from the first frame of the page, not popping in after the rows
                AnimatedVisibility(if (items == null) st.error == null else items.isNotEmpty(), enter = M.popIn, exit = M.popOut) { IconBtn(Ic.sort, tr("نمایش و ترتیب", "View and order"), active = sheet) { sheet = true } }
                if (!fixed) MenuButton(Ic.plus, tr("ساختن", "New")) {
                    listOf(
                        Entry(tr("پوشه تازه", "New folder"), Ic.folderPlus) { desk.job = Job.New(path, true) },
                        Entry(tr("فایل متنی تازه", "New text file"), Ic.filePlus) { desk.job = Job.New(path, false) },
                    )
                }
            }
            MenuButton(Ic.more, tr("بیشتر", "More")) {
                buildList {
                    if (keys.isNotEmpty()) add(Entry(tr("انتخاب همه", "Select all"), Ic.selectAll) { sel.setAll(keys) })
                    add(Entry(tr("جستجو در اینجا", "Search here"), Ic.search) { go.search(path) })
                    add(desk.pin(path))
                    if (!closed) add(Entry(tr("نقشه حافظه", "Storage map"), Ic.pie) { desk.stack.push(Place.Map(path)) })
                    add(Entry(tr("فایل‌های پنهان", "Hidden files"), Ic.eye, checked = hidden) { Prefs.showHidden.value = !hidden })
                    add(Entry(tr("کپی نشانی", "Copy path"), Ic.link) { copyText(path) })
                    add(Entry(tr("جزئیات", "Details"), Ic.info) { desk.job = Job.Details(listOf(path)) })
                }
            }
        },
        under = if (above.isEmpty() && st.pics + st.films + st.songs == 0 && !fixed) null else {
            {
                WayRow(if (fixed) 180.dp else 96.dp, way = {
                    Crumbs(above, Modifier.weight(1f)) { desk.up(it) }
                    if (fixed) Row(Modifier.padding(horizontal = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                        Glyph(Ic.lock, size = 14.dp); Txt(tr("فقط خواندنی", "Read-only"), style = T.small, color = C.dim)
                    }
                }) {
                    Flip(Pane.GALLERY, st.pics) { go.album(path) }
                    Flip(Pane.MUSIC, st.songs) { go.songs(path) }
                    Flip(Pane.VIDEO, st.films) { go.films(path) }
                }
            }
        },
    ) { pad ->
        val phase = if (closed) Phase.CLOSED else if (items == null) if (st.error != null) Phase.ERROR else Phase.WAIT else if (items.isEmpty()) Phase.EMPTY else Phase.LIST
        AnimatedContent(phase, Modifier.fillMaxSize(), { fadeIn(M.slowFade).togetherWith(fadeOut(M.fade)) }, label = "") { ph ->
            val middle = Modifier.padding(pad).fillMaxSize()
            when (ph) {
                Phase.WAIT -> Waiting(pad)
                Phase.CLOSED -> Box(middle, Alignment.Center) { Empty(Ic.lock, tr("اندروید این پوشه را بسته است و فقط خود برنامه‌ها به آن راه دارند", "Android keeps this folder closed; only the apps themselves can open it")) }
                Phase.ERROR -> Box(middle, Alignment.Center) { Empty(Ic.warning, say(st.error ?: Reason.Unknown), action = tr("دوباره", "Try again")) { scope.launch { st.load() } } }
                Phase.EMPTY -> Box(middle, Alignment.Center) { Empty(Ic.folder, tr("این پوشه خالی است", "This folder is empty")) }
                Phase.LIST -> BoxWithConstraints(Modifier.fillMaxSize()) {
                    val width = maxWidth
                    val density = LocalDensity.current
                    fun cols(l: Int) = when (l) { 0 -> if (width >= 700.dp) 2 else 1; 1 -> ((width - 24.dp) / 120.dp).toInt().coerceAtLeast(2); else -> ((width - 24.dp) / 73.dp).toInt().coerceAtLeast(4) }
                    fun side(l: Int) = if (l == 0) ROW_PIC else (width - 24.dp) / cols(l) - TILE_GAP
                    fun inX(l: Int) = if (l == 0) ROW_X else TILE_GAP / 2
                    fun inY(l: Int) = if (l == 0) ROW_Y else TILE_GAP / 2
                    fun change(w: Way) {
                        val now = st.way
                        if (w == now) return
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            if (w.level != now.level) launch(start = CoroutineStart.UNDISPATCHED) {
                                with(density) { morph.from(side(now.level).toPx(), (inX(now.level) - inX(w.level)).toPx(), (inY(now.level) - inY(w.level)).toPx()) }
                            }
                            st.show(w)
                            if (w.by != now.by || w.down != now.down) grid.requestScrollToItem(0)
                        }
                    }
                    val step by rememberUpdatedState { d: Int -> val l = (st.way.level - d).coerceIn(0, 2); change(st.way.copy(level = l)) }
                    val level = st.way.level
                    val list = st.items.orEmpty()
                    LazyVerticalGrid(
                        GridCells.Fixed(cols(level)), Modifier.fillMaxSize().pinchSteps { step(it) }.dragSelect(scroller, sel, keys), grid, SidePad(pad, if (level == 0) 0.dp else 12.dp),
                    ) {
                        items(list, { it.path }, contentType = { if (it.e.isDir) 0 else 1 }) { x ->
                            Cell(
                                x, Modifier.animateItem(M.slowFade, M.place, M.fade), level, side(level), morph, sel.active, x.path in sel, x.path in lit,
                            ) { from -> if (sel.active) sel.toggle(x.path) else desk.open(x.path, x.e.isDir, if (x.e.isDir) emptyList() else list.filter { !it.e.isDir }.map { it.path }, from) }
                        }
                    }
                    FastScroll(scroller, pad.calculateTopPadding(), pad.calculateBottomPadding()) { list.getOrNull(it)?.let { x -> tell(x, st.way.by) } ?: "" }
                    if (sheet) WaySheet(st.way, ::change) { sheet = false }
                }
            }
        }
    }
}

/**
 * The way and the doors to the other panes on one line. When the doors would leave the way less than [least] of the room it wants,
 * they move under it; doors wider than the page wrap.
 */
@Composable
private fun WayRow(least: Dp, way: @Composable RowScope.() -> Unit, doors: @Composable () -> Unit) = Reads {
    var low by remember { mutableStateOf<Boolean?>(null) }
    // known only after the first measure: the page does not open with a move
    val down = low?.let { animateFloatAsState(if (it) 1f else 0f, M.settle(), label = "") }
    Layout(
        {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, content = way)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { doors() }
        },
        Modifier.fillMaxWidth().padding(end = 12.dp),
    ) { m, c ->
        val full = c.maxWidth
        val d = m[1].measure(Constraints(maxWidth = full))
        val beside = (full - if (d.width > 0) d.width + 6.dp.roundToPx() else 0).coerceAtLeast(0)
        val crushed = beside < minOf(m[0].maxIntrinsicWidth(c.maxHeight), least.roundToPx())
        if (low != crushed) low = crushed
        val k = down?.value ?: if (crushed) 1f else 0f
        fun mix(a: Int, b: Int) = (a + (b - a) * k).roundToInt()
        val w = m[0].measure(Constraints.fixedWidth(mix(beside, full).coerceIn(0, full)))
        val line = maxOf(w.height, d.height)
        layout(full, mix(line, w.height + d.height)) {
            w.placeRelative(0, mix((line - w.height) / 2, 0))
            d.placeRelative(full - d.width, mix((line - d.height) / 2, w.height))
        }
    }
}

/** Runs to a row that is near and jumps to one that is far. */
private suspend fun LazyGridState.animateOrJump(i: Int) {
    val back = -layoutInfo.viewportSize.height / 4
    if (kotlin.math.abs(i - firstVisibleItemIndex) > 120) scrollToItem(i, back) else animateScrollToItem(i, back)
}

/** What the bubble of the scroll handle says. */
private fun tell(x: Item, by: By): String = when (by) {
    By.NAME -> x.name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: x.name.take(1)
    By.DATE -> Fmt.monthTitle(x.e.modified, System.currentTimeMillis())
    By.SIZE -> if (x.e.isDir) kindName(Kind.FOLDER) else Fmt.size(x.e.size)
    By.TYPE -> if (x.e.isDir) kindName(Kind.FOLDER) else Kinds.ext(x.name).uppercase().ifEmpty { kindName(x.kind) }
}

/** The way to this folder; every part is a door. */
@Composable
fun Crumbs(list: List<Crumb>, modifier: Modifier = Modifier, start: Dp = 14.dp, onOpen: (String) -> Unit) {
    val sc = rememberScrollState()
    LaunchedEffect(list.size, sc.maxValue) { sc.animateScrollTo(sc.maxValue, M.settle()) }
    Row(modifier.horizontalScroll(sc).padding(start = start), verticalAlignment = Alignment.CenterVertically) {
        for (c in list) {
            Box(Modifier.tap(S.small, .05f) { onOpen(c.path) }.height(38.dp).padding(horizontal = 6.dp), Alignment.Center) { Txt(c.name, style = T.small, color = C.dim) }
            Onward(size = 14.dp)
        }
    }
}

/** Flips the folder into another pane, in the colour of that pane. */
@Composable
private fun Flip(pane: Int, n: Int, onClick: () -> Unit) = AnimatedVisibility(n > 0, enter = M.popIn + expandHorizontally(M.size), exit = M.popOut + shrinkHorizontally(M.size)) {
    val c = C.tone(Pane.hues[pane])
    var shown by remember { mutableStateOf(n) }
    if (n > 0) shown = n
    val what = when (pane) { Pane.GALLERY -> tr("عکس‌ها", "Photos"); Pane.MUSIC -> tr("آهنگ‌ها", "Songs"); else -> tr("ویدیوها", "Videos") }
    Pill(paneIcon(pane), what + " " + Fmt.num(shown), c, what, onClick)
}

@Composable
fun Pill(icon: Icon, text: String, c: androidx.compose.ui.graphics.Color, label: String, onClick: () -> Unit) = Row(
    Modifier.tap(S.pill, .07f, label = label, onClick = onClick).drawBehind { drawRoundRect(c.copy(alpha = .16f), cornerRadius = CornerRadius(size.height)) }.height(32.dp).padding(horizontal = 10.dp),
    Arrangement.spacedBy(5.dp), Alignment.CenterVertically,
) {
    Glyph(icon, size = 17.dp, color = c)
    Txt(text, style = T.tiny, color = c)
}
