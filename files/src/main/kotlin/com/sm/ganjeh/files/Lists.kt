package com.sm.ganjeh.files

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.design.SafeOrWipe
import com.sm.ganjeh.design.BackBtn
import com.sm.ganjeh.design.FullPage
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.HandRow
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.Lang
import com.sm.ganjeh.design.Loading
import com.sm.ganjeh.design.Reads
import com.sm.ganjeh.design.tap
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Finder
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Prefs
import com.sm.ganjeh.core.Sieve
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.Names
import com.sm.ganjeh.core.ops.OpError
import com.sm.ganjeh.core.ops.Reason
import com.sm.ganjeh.core.ops.TrashItem
import com.sm.ganjeh.core.ops.Zip
import com.sm.ganjeh.core.ops.Zips
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Ask
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.Buttons
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Chip
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.FastScroll
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.LocalOnScreen
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Selection
import com.sm.ganjeh.design.SelectionBar
import com.sm.ganjeh.design.Sheet
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Thumb
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.dragSelect
import com.sm.ganjeh.design.rememberScroller
import com.sm.ganjeh.design.say
import com.sm.ganjeh.design.tell
import com.sm.ganjeh.design.parts
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.sm.ganjeh.core.ops.Entry as Disk

/** Rows from many folders: the second line says where each one is. */
@Composable
fun FileRows(
    items: List<Item>, sel: Selection<String>, pad: PaddingValues, note: (Item) -> String, bubble: (Item) -> String, list: LazyListState = rememberLazyListState(), root: (() -> Unit)? = null,
    /** a line above the first row, and a button at the end of each row */
    head: (@Composable () -> Unit)? = null, end: (@Composable (Item) -> Unit)? = null, onOpen: (Item, Rect) -> Unit,
) {
    val scroller = rememberScroller(list)
    val keys = remember(items) { items.map { it.path } }
    LaunchedEffect(keys) { sel.keep(keys) }
    TopTap(scroller, root ?: LocalDesk.current.let { d -> { d.stack.root() } }) { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0 }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().dragSelect(scroller, sel, keys), list, pad) {
            if (head != null) item("head\u0000") { Box(Modifier.animateItem()) { head() } }
            items(items, { it.path }) { x ->
                val tail: (@Composable () -> Unit)? = if (end == null) null else ({ end(x) })
                Cell(x, Modifier.animateItem(M.slowFade, M.place, M.fade), picking = sel.active, on = x.path in sel, note = note(x), end = tail) { if (sel.active) sel.toggle(x.path) else onOpen(x, it) }
            }
        }
        FastScroll(scroller, pad.calculateTopPadding(), pad.calculateBottomPadding()) { items.getOrNull(it - if (head != null) 1 else 0)?.let(bubble) ?: "" }
    }
}

/** The folder a file lies in, as people say it. */
fun placeOf(path: String): String = parentOf(path).let { if (it == rootOf(it)) Volumes.title(it) else nameOf(it) }

/** Crossfade between reading, empty and full. */
@Composable
fun <S> Swap(state: S, modifier: Modifier = Modifier, content: @Composable (S) -> Unit) =
    AnimatedContent(state, modifier.fillMaxSize(), { fadeIn(M.slowFade).togetherWith(fadeOut(M.fade)) }, label = "") { content(it) }

/** All files of one type on one storage, the biggest first. */
@Composable
fun TypePage(root: String, group: Group) {
    val desk = LocalDesk.current
    val sel = rememberSelection()
    val seen = LocalOnScreen.current
    val fixed = Volumes.flow.collectAsStateWithLifecycle().value?.find { it.path == rootOf(root) }?.readOnly == true
    var items by remember { mutableStateOf<List<Item>?>(null) }
    suspend fun read() = withContext(Io.disk) {
        try {
            val old = items?.associateBy { it.path }
            val kinds = if (group == Group.REST) emptySet() else group.kinds.toSet()
            items = Finder.files("", Sieve(kinds, inside = root, since = 1), Int.MAX_VALUE) { true }.filter { !it.isDir && it.size > 0 && Group.of[it.kind.ordinal] == group.ordinal }
                .sortedByDescending { it.size }.map { f -> Disk(f.path, f.name, false, f.size, f.modified).let { e -> old?.get(f.path)?.takeIf { it.e == e } ?: Item(e, f.id) } }
        } catch (e: RuntimeException) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            warn("type list", e)
            if (items == null) items = emptyList()
        }
    }
    LaunchedEffect(seen) {
        if (!seen) return@LaunchedEffect
        launch { FileOps.active.drop(1).collect { a -> if (a.isEmpty()) items = withContext(Io.disk) { items?.filter { File(it.path).exists() } } } }
        read()
        Home.changes().collect { read() }
    }
    val chosen = { items.orEmpty().filter { it.path in sel }.map { it.e } }
    if (seen) SelectionBar(sel, { desk.main(sel, chosen, fixed) }, { desk.more(sel, chosen, { items.orEmpty().map { it.path } }, null, fixed) }, { items.orEmpty().map { it.path } })
    Page(
        group.title, onBack = { desk.stack.pop() },
        under = { SwapText(items?.let { l -> parts(Fmt.count(l.size, "فایل", "file", "files"), Fmt.size(l.sumOf { it.e.size })) } ?: " ", Modifier.padding(start = 20.dp), T.small, C.dim) },
    ) { pad ->
        Swap(items?.isEmpty()) { none ->
            if (none != false) BackHome { desk.stack.root() }
            when (none) {
                null -> Waiting(pad)
                true -> Box(Modifier.padding(pad).fillMaxSize(), Alignment.Center) { Empty(group.icon, tr("چیزی از این نوع نیست", "Nothing of this type")) }
                else -> FileRows(items.orEmpty(), sel, pad, { parts(Fmt.size(it.e.size), placeOf(it.path)) }, { Fmt.size(it.e.size) }) { x, r -> desk.open(x.path, false, items.orEmpty().map { it.path }, r) }
            }
        }
    }
}

// ---- trash ----

/** Every pane can have it: it knows nothing of the desk. [first] = the filters it starts with, [root] = to the first page of the pane, [show] = a folder with something to light up in it. */
@Composable
fun TrashPage(onBack: () -> Unit, root: () -> Unit, show: (String, String) -> Unit, first: Int = 0) {
    val seen = LocalOnScreen.current
    val sel = rememberSelection()
    var all by remember { mutableStateOf<List<TrashItem>?>(null) }
    // ids to delete for good; an empty list stands for the whole trash
    var ask by remember { mutableStateOf<List<String>?>(null) }
    // the question came from the head button while a filter is on: it must say that only what is seen goes
    var seenOnly by remember { mutableStateOf(false) }
    // ids to bring back together
    var back by remember { mutableStateOf<List<String>?>(null) }
    var look by remember { mutableStateOf<TrashItem?>(null) }
    var one by remember { mutableStateOf<TrashItem?>(null) }
    val keep by Prefs.trashDays.flow.collectAsStateWithLifecycle()
    LaunchedEffect(seen) { if (seen) FileOps.trashVersion.collect { all = FileOps.trashItems() } }
    val whole = remember(all) { all?.map { t -> Item(Disk(t.path, t.name, t.isDir, t.size, t.trashed)) } }
    // one bit per [Bin]; none = everything
    var bins by rememberSaveable { mutableIntStateOf(first) }
    val list = rememberLazyListState()
    val items = remember(whole, bins) { whole?.filter { Bin.shows(bins, it.kind) } }
    val byPath = remember(all) { all.orEmpty().associateBy { it.path } }
    fun shown() = items.orEmpty().mapNotNull { byPath[it.path] }
    fun ids() = shown().filter { it.path in sel }.map { it.id }
    if (seen) SelectionBar(
        sel, {
            listOf(
                Entry(tr("حذف همیشگی", "Delete forever"), Ic.trash, danger = true, wipe = true) { ids().let { if (it.isNotEmpty()) { seenOnly = false; ask = it } } },
                Entry(tr("برگرداندن", "Restore"), Ic.undo) { restore(ids(), show); sel.clear() },
            )
        }, all = { items.orEmpty().map { it.path } },
    )
    Page(
        tr("سطل زباله", "Trash"), onBack = onBack,
        actions = { AnimatedVisibility(!items.isNullOrEmpty() && !sel.active, enter = M.popIn, exit = M.popOut) {
            // with a filter only what is seen goes; an empty list would mean the whole trash
            Btn(tr("خالی کردن", "Empty"), {
                seenOnly = bins != 0
                if (bins == 0) ask = emptyList() else shown().map { it.id }.let { if (it.isNotEmpty()) ask = it }
            }, Modifier.padding(horizontal = 8.dp), kind = BtnKind.DANGER)
        } },
        under = {
            AnimatedVisibility(!whole.isNullOrEmpty(), enter = M.growIn, exit = M.growOut) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
                    for (b in Bin.entries) Chip(b.title, on = bins and b.bit != 0, icon = b.icon) { bins = bins xor b.bit; list.requestScrollToItem(0) }
                }
            }
        },
    ) { pad ->
        Swap(if (whole == null) 0 else if (whole.isEmpty()) 1 else if (items.isNullOrEmpty()) 2 else 3) { state ->
            if (state != 3) BackHome(root)
            when (state) {
                0 -> Waiting(pad)
                1 -> Box(Modifier.padding(pad).fillMaxSize(), Alignment.Center) { Empty(Ic.trash, tr("سطل زباله خالی است", "The trash is empty")) }
                2 -> Box(Modifier.padding(pad).fillMaxSize(), Alignment.Center) { Empty(Ic.trash, tr("چیزی از این نوع نیست", "Nothing of this type")) }
                else -> FileRows(
                    items.orEmpty(), sel, pad, { x -> byPath[x.path]?.let { parts(from(it), left(it, keep)) } ?: "" }, { Fmt.dayTitle(it.e.modified, System.currentTimeMillis()) }, list, root,
                    head = {
                        HandRow(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 4.dp), 8.dp, hand = {
                            AnimatedVisibility(!sel.active, enter = M.popIn, exit = M.popOut) {
                                Btn(tr("برگرداندن همه", "Restore all"), {
                                    val l = shown().map { it.id }
                                    if (l.size == 1) restore(l, show) else if (l.isNotEmpty()) back = l
                                }, kind = BtnKind.SOFT, icon = Ic.undo)
                            }
                        }) {
                            SwapText(Fmt.count(items.orEmpty().size, "مورد", "item", "items"), Modifier.weight(1f), T.small, C.dim)
                        }
                    },
                    end = { x -> IconBtn(Ic.undo, tr("برگرداندن", "Restore")) { byPath[x.path]?.let { restore(listOf(it.id), show) } } },
                ) { x, _ -> one = byPath[x.path] }
            }
        }
    }
    one?.let { t -> TrashSheet(t, keep, { seenOnly = false; ask = listOf(t.id) }, { restore(listOf(t.id), show) }, { look = t }) { one = null } }
    look?.let { t -> BigLook(t.path, Kinds.of(t.name)) { look = null } }
    ask?.let { l ->
        val n = Fmt.count(if (l.isEmpty()) all.orEmpty().size else l.size, "مورد", "item", "items")
        val head = l.isEmpty() || seenOnly
        Ask(
            if (l.isEmpty()) tr("سطل زباله خالی شود؟", "Empty the trash?") else tr("$n برای همیشه حذف شود؟", "Delete $n forever?"),
            if (head) tr("خالی کردن", "Empty") else tr("حذف", "Delete"), { ask = null },
            text = if (l.isEmpty()) tr("$n برای همیشه حذف می‌شود", "$n will be gone for good") else if (seenOnly) tr("فقط همین‌ها که دیده می‌شوند حذف می‌شوند و بقیه می‌مانند", "Only what is shown now goes, the rest stays") else null,
        ) { (if (l.isEmpty()) FileOps.emptyTrash() else FileOps.deleteFromTrash(l)).tell(); sel.clear(); one = null }
    }
    back?.let { l ->
        val n = Fmt.count(l.size, "مورد", "item", "items")
        Ask(
            tr("$n به جای پیشین برگردد؟", "Restore $n to where they were?"), tr("برگرداندن", "Restore"), { back = null }, danger = false,
            text = if (bins != 0) tr("فقط همین‌ها که دیده می‌شوند برمی‌گردند", "Only what is shown now comes back") else null,
        ) { restore(l, show) }
    }
}

private fun from(t: TrashItem) = if (t.original.isEmpty()) tr("جای پیشین ناشناخته", "Old place unknown") else placeOf(t.original)

private fun left(t: TrashItem, keep: Int): String = when (val d = t.daysLeft(keep)) {
    -1 -> ""
    0 -> tr("امروز پاک می‌شود", "goes today")
    else -> Fmt.count(d, "روز", "day", "days").let { tr("$it مانده", "$it left") }
}

@Composable
private fun TrashSheet(t: TrashItem, keep: Int, onDelete: () -> Unit, onRestore: () -> Unit, onLook: () -> Unit, onClose: () -> Unit) = Sheet(onClose) {
    val close = LocalClose.current
    val x = remember(t) { Item(Disk(t.path, t.name, t.isDir, t.size, t.trashed)) }
    val p = C
    val big = !t.isDir && x.thumb != null && (x.kind == Kind.IMAGE || x.kind == Kind.VIDEO)
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (t.isDir) FolderArt(rememberPeek(t.path, t.trashed), Modifier.size(72.dp), 72.dp)
        else Box(if (big) Modifier.tap(S.small, .04f, label = tr("بزرگ دیدن", "See it large"), onClick = onLook) else Modifier, Alignment.BottomEnd) {
            Thumb(x.thumb, Modifier.size(72.dp), 72.dp, S.shapeSmall, x.kind)
            if (big) Box(Modifier.padding(4.dp).size(22.dp).drawBehind { drawCircle(p.scrim) }, Alignment.Center) { Glyph(Ic.maximize, size = 14.dp, color = Color.White) }
        }
        Column(Modifier.weight(1f)) {
            // one line, cut in the middle: the ending stays whole
            Txt(t.name, style = T.head, middle = true)
            Txt(parts(Fmt.size(t.size), left(t, keep)), style = T.small, color = C.dim)
        }
    }
    val was = if (t.original.isEmpty()) from(t) else parentOf(t.original).let { wayText(it, rootOf(it), Volumes.title(rootOf(it)), Lang.fa) }
    Line(was, icon = Ic.folder, sub = tr("جای پیشین", "Where it was"), lines = 3)
    SafeOrWipe(
        tr("برگرداندن", "Restore"), Ic.undo, { onRestore(); close() }, tr("حذف همیشگی", "Delete forever"), onDelete,
        Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
    )
}

/** A picture or a frame of a film over the whole window, to be sure before it is brought back. There is nothing to do with it here. */
@Composable
private fun BigLook(path: String, kind: Kind, onClose: () -> Unit) = FullPage(onClose) {
    val close = LocalClose.current
    val screen = LocalContext.current.resources.displayMetrics
    var failed by remember { mutableStateOf(false) }
    val pic by produceState<Bitmap?>(null) {
        val side = maxOf(screen.widthPixels, screen.heightPixels)
        value = withContext(Io.disk) { whole(path, kind, side) }
        failed = value == null
    }
    val shown by animateFloatAsState(if (pic != null) 1f else 0f, M.slowFade, label = "")
    Box(Modifier.fillMaxSize().tap(0.dp, 0f, label = tr("بستن", "Close"), lit = false) { close() }, Alignment.Center) {
        if (failed) Empty(Ic.warning, tr("نمایش داده نشد", "It could not be shown"))
        else if (pic == null) Loading()
        Spacer(
            Modifier.fillMaxSize().safeDrawingPadding().drawBehind {
                val b = pic ?: return@drawBehind
                val k = minOf(size.width / b.width, size.height / b.height)
                val w = (b.width * k).toInt()
                val h = (b.height * k).toInt()
                drawImage(b.asImageBitmap(), dstOffset = IntOffset((size.width.toInt() - w) / 2, (size.height.toInt() - h) / 2), dstSize = IntSize(w, h), alpha = shown)
            },
        )
        Reads { Box(Modifier.fillMaxSize().statusBarsPadding().padding(4.dp), Alignment.TopStart) { BackBtn(close) } }
    }
}

/** Off the main thread. Null when it cannot be read. */
private fun whole(path: String, kind: Kind, side: Int): Bitmap? = try {
    if (kind == Kind.VIDEO) MediaMetadataRetriever().use { r -> r.setDataSource(path); r.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side, side) }
    else ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(path))) { d, info, _ -> d.setTargetSampleSize((maxOf(info.size.width, info.size.height) / side).coerceAtLeast(1)) }
} catch (e: Exception) {
    warn("look $path", e)
    null
}

// ---- archives ----

/** The table of contents of the last archive, so that its folders open at once. */
private object Opened { @Volatile var last: Pair<String, Zip>? = null }

@Composable
fun ZipPage(path: String, inner: String) {
    val desk = LocalDesk.current
    val seen = LocalOnScreen.current
    val scope = rememberCoroutineScope()
    val sel = rememberSelection()
    var error by remember { mutableStateOf<Reason?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    // what to take out; an empty list stands for everything
    var out by remember { mutableStateOf<List<String>?>(null) }
    val zip by produceState(Opened.last?.takeIf { it.first.startsWith("$path|") }?.second) {
        try {
            val stamp = withContext(Io.disk) { path + "|" + File(path).lastModified() }
            value = Opened.last?.takeIf { it.first == stamp }?.second ?: Zips.open(path).also { Opened.last = stamp to it }
        } catch (e: OpError) { warn("zip", e); error = e.reason }
    }
    val items = remember(zip, inner) { zip?.list(inner)?.sortedWith(order(Way()))?.map { Item(it, real = false) } }
    val counts = remember(zip, inner) { zip?.find(inner)?.children?.filter { it.isDir }?.associate { it.path to Peek(it.children.size, emptyList()) } ?: emptyMap() }
    if (seen) SelectionBar(
        sel, { listOf(Entry(tr("بیرون آوردن", "Extract"), Ic.restore) { out = sel.toSet().toList(); sel.clear() }) },
        all = { items.orEmpty().map { it.path } },
    )
    val first = nameOf(path)
    // the archive counts as the first folder of the way
    val above = remember(inner, first) { if (inner.isEmpty()) emptyList() else crumbs("/z/$inner", "/z", first) }
    Page(
        if (inner.isEmpty()) first else nameOf(inner), onBack = { desk.stack.pop() },
        under = {
            if (above.isNotEmpty()) Crumbs(above) { p ->
                val to = p.removePrefix("/z").removePrefix("/")
                val i = desk.stack.list.indexOfLast { val z = it.page as? Place.Zip; z != null && z.path == path && z.inner == to }
                if (i >= 0) while (desk.stack.list.lastIndex > i) desk.stack.pop() else desk.stack.swap(Place.Zip(path, to))
            } else SwapText(
                zip?.let { parts(Fmt.count(it.files, "فایل", "file", "files"), Fmt.size(it.size), if (it.encrypted) tr("رمزدار", "Locked") else null) } ?: " ",
                Modifier.padding(start = 20.dp), T.small, C.dim,
            )
        },
    ) { pad ->
        Swap(if (error != null) 3 else if (items == null) 0 else if (items.isEmpty()) 1 else 2) { ph ->
            val middle = Modifier.padding(pad).fillMaxSize()
            if (ph != 2) BackHome { desk.stack.root() }
            when (ph) {
                0 -> Waiting(pad)
                1 -> Box(middle, Alignment.Center) { Empty(Ic.zip, tr("اینجا خالی است", "Nothing in here")) }
                3 -> Box(middle, Alignment.Center) { Empty(Ic.zip, say(error ?: Reason.BadZip), action = tr("باز کردن با", "Open with")) { desk.go.openWith(path) } }
                else -> Box(Modifier.fillMaxSize()) {
                    val list = items.orEmpty()
                    val state = rememberLazyListState()
                    val scroller = rememberScroller(state)
                    val keys = remember(list) { list.map { it.path } }
                    TopTap(scroller, desk) { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0 }
                    LazyColumn(Modifier.fillMaxSize().dragSelect(scroller, sel, keys), state, PlusPad(pad, 64.dp)) {
                        items(list, { it.path }) { x ->
                            Cell(x, Modifier.animateItem(), picking = sel.active, on = x.path in sel, inside = counts[x.path], note = if (busy == x.path) tr("در حال باز کردن", "Opening") else null) { r ->
                                when {
                                    sel.active -> sel.toggle(x.path)
                                    x.e.isDir -> desk.stack.push(Place.Zip(path, x.path))
                                    busy == null -> scope.launch {
                                        busy = x.path
                                        try { desk.open(Zips.extract(zip!!, x.path, unpacked).path, false, emptyList(), r) } catch (e: OpError) { warn("unpack", e); Toaster.show(say(e.reason), danger = true) } finally { busy = null }
                                    }
                                }
                            }
                        }
                    }
                    FastScroll(scroller, pad.calculateTopPadding(), pad.calculateBottomPadding()) { list.getOrNull(it)?.name?.take(1)?.uppercase() ?: "" }
                    AnimatedVisibility(
                        !sel.active, Modifier.align(androidx.compose.ui.AbsoluteAlignment.BottomRight).absolutePadding(bottom = pad.calculateBottomPadding(), right = 16.dp),
                        enter = M.popIn + slideInVertically(M.place) { it / 2 }, exit = M.popOut + slideOutVertically(M.place) { it / 2 },
                    ) {
                        Btn(if (inner.isEmpty()) tr("بیرون آوردن همه", "Extract all") else tr("بیرون آوردن پوشه", "Extract folder"), { out = if (inner.isEmpty()) emptyList() else listOf(inner) }, icon = Ic.restore)
                    }
                }
            }
        }
    }
    out?.let { l -> OutSheet(path, l.ifEmpty { null }) { out = null } }
}

/** The list padding with more room at the end, for a button that floats there. */
private class PlusPad(private val p: PaddingValues, private val more: Dp) : PaddingValues by p {
    override fun calculateBottomPadding() = p.calculateBottomPadding() + more
}

/** Where the content of an archive goes. */
@Composable
private fun OutSheet(path: String, entries: List<String>?, onClose: () -> Unit) = Sheet(onClose, tr("کجا بیرون بیاید؟", "Extract to")) {
    val desk = LocalDesk.current
    val close = LocalClose.current
    val near = path.startsWith("/storage/") && !Volumes.readOnly(path)
    // an archive from another app (in our cache) or on a locked card: its content goes to the downloads
    val dir = remember { if (near) parentOf(path) else android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).path }
    val own by produceState<String?>(null) {
        value = withContext(Io.disk) {
            val n = nameOf(path).let { it.substring(0, Names.stemEnd(it, false)) }
            val have = File(dir).list()?.mapTo(HashSet()) { it.lowercase() } ?: HashSet()
            if (n.lowercase() in have) Names.free(n, true) { it.lowercase() in have } else n
        }
    }
    val o = own
    Line(tr("پوشه تازه", "New folder"), icon = Ic.folderPlus, sub = o ?: " ") {
        if (o != null) { FileOps.unzip(path, entries, "$dir/$o").tell { desk.show("$dir/$o") }; close() }
    }
    Line(if (dir == rootOf(dir)) Volumes.title(dir) else nameOf(dir), icon = Ic.folder, sub = if (near) tr("کنار فایل فشرده", "Beside the archive") else null) {
        FileOps.unzip(path, entries, dir).tell { s -> desk.show(dir, s.results.firstOrNull()) }
        close()
    }
}
