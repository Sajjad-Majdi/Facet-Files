package com.sm.ganjeh

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Finder
import com.sm.ganjeh.core.Found
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Music
import com.sm.ganjeh.core.Now
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.Pref
import com.sm.ganjeh.core.Sieve
import com.sm.ganjeh.core.Song
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.SearchText
import com.sm.ganjeh.core.text.Spans
import com.sm.ganjeh.core.thumb
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Chip
import com.sm.ganjeh.design.Dancing
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.Field
import com.sm.ganjeh.design.FullPage
import com.sm.ganjeh.design.Go
import com.sm.ganjeh.design.HandRow
import com.sm.ganjeh.design.Head
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Icon
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.Lang
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.Loading
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.design.LocalShell
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Menu
import com.sm.ganjeh.design.MicButton
import com.sm.ganjeh.design.Origin
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.Pane
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Sheet
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Thumb
import com.sm.ganjeh.design.ToastStrip
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.fromRight
import com.sm.ganjeh.design.hush
import com.sm.ganjeh.design.lying
import com.sm.ganjeh.design.origin
import com.sm.ganjeh.design.parts
import com.sm.ganjeh.design.placeName
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import com.sm.ganjeh.gallery.Sense
import com.sm.ganjeh.files.FilesDoor
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val recent = Pref("search.recent", "")
private fun remember(q: String) {
    val s = q.trim()
    if (s.length > 1) recent.value = (listOf(s) + recent.value.split('\n').filter { it.isNotEmpty() && it != s }).take(8).joinToString("\n")
}

private class Kindred(val fa: String, val en: String, val icon: Icon, val kinds: Set<Kind>)

private val chips = listOf(
    Kindred("عکس", "Photos", Ic.image, setOf(Kind.IMAGE)), Kindred("ویدیو", "Videos", Ic.video, setOf(Kind.VIDEO)), Kindred("آهنگ", "Songs", Ic.music, setOf(Kind.AUDIO)),
    Kindred("سند", "Documents", Ic.doc, setOf(Kind.DOC, Kind.PDF, Kind.TEXT)), Kindred("پوشه", "Folders", Ic.folder, setOf(Kind.FOLDER)),
    Kindred("فشرده", "Archives", Ic.zip, setOf(Kind.ZIP)), Kindred("برنامه", "Apps", Ic.box, setOf(Kind.APK)),
)

/** The photo and video filters in [chips]. */
private const val PHOTOS = 0
private const val VIDEOS = 1

private val sizes = longArrayOf(0, 10_000_000, 100_000_000, 1_000_000_000)

/** What one question found. [near] and [nearSongs] come from the forgiving search, made when the exact hits are few. */
internal class Hits(
    val songs: List<Song>, val pics: List<Pic>, val films: List<Found>, val folders: List<Found>, val files: List<Found>,
    val near: List<Found>, val nearSongs: List<Song>,
) {
    val none get() = songs.isEmpty() && pics.isEmpty() && films.isEmpty() && folders.isEmpty() && files.isEmpty() && near.isEmpty() && nearSongs.isEmpty()
}

/** The folder the Files pane showed last, "" = none; it outlives one search. */
private var filesAt = ""

/** The search beside its page: everything the page needs to come back as it was. A new search gets a new one. */
@Stable
internal class Seek {
    val field = TextFieldState()
    var kind by mutableIntStateOf(-1)
    var size by mutableIntStateOf(0)
    var date by mutableIntStateOf(Spans.ANY)
    var month by mutableIntStateOf(0)

    /** the filter "in this folder" was taken off */
    var anywhere by mutableStateOf(false)

    /** all photos are shown, not only the first rows */
    var wide by mutableStateOf(false)
    val list = LazyListState()
    val chipRow = LazyListState()
    var hits by mutableStateOf<Hits?>(null)

    /** photos and videos that show what was asked for, whatever their names */
    var meant by mutableStateOf(Sense.Answer())

    /** the question [hits] answer */
    var asked = ""

    /** the page has been away: it comes back without the keyboard */
    var back = false

    /** the search that waits behind a result which is looked at in a pane */
    var parked by mutableStateOf<Parked?>(null)

    private var every: Triple<Sieve, Any?, List<Found>>? = null

    /** Every file of the filters, read once while the library stays the same. */
    suspend fun every(sieve: Sieve): List<Found> {
        val lib = Index.pics.value
        every?.let { if (it.first == sieve && it.second === lib) return it.third }
        return Finder.all(sieve).also { every = Triple(sieve, lib, it) }
    }

    /** Steps aside for [ask]; the caller shows the Files pane. */
    fun park(inside: String, from: Int, ask: FilesDoor.Ask) {
        back = true
        parked = Parked(inside, from, ask, ask.kind == FilesDoor.Ask.Kind.ZIP || ask.kind == FilesDoor.Ask.Kind.FOLDER && ask.path != filesAt)
    }
}

/** [pop] = the result puts a page of its own on the Files pane. */
internal class Parked(val inside: String, val from: Int, val ask: FilesDoor.Ask, val pop: Boolean) {
    /** the folder of the first page of the result */
    var first: String? = null
    var settled by mutableStateOf(false)
}

/** A text or PDF of a result lies over the search: the hidden Files pane under it must live. */
internal var readerUp by mutableStateOf(false)

/** Brings the parked search back with Back on the first page of its result; gives it up when the user goes on somewhere else. */
@Composable
internal fun ParkedSearch(seek: Seek, pane: Int, search: String?, settings: Boolean, onReturn: (inside: String, pane: Int) -> Unit) {
    val shell = LocalShell.current
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val scope = rememberCoroutineScope()
    val on by rememberUpdatedState(pane)
    LaunchedEffect(Unit) { snapshotFlow { if (on == Pane.FILES) shell.folder.orEmpty() else null }.collect { if (it != null) filesAt = it } }
    val w = seek.parked ?: return
    LaunchedEffect(pane, search, settings) { if (pane != Pane.FILES || search != null || settings) seek.parked = null }
    key(w) {
        var armed by remember { mutableStateOf(false) }
        val top = remember { shell.toTop }
        if (shell.toTop != top) SideEffect { seek.parked = null }
        LaunchedEffect(Unit) {
            // first the pane, then this Back, then the question: what the result opens has the say before this one
            withFrameNanos { }
            withFrameNanos { }
            armed = true
            withFrameNanos { }
            FilesDoor.ask = w.ask
            delay(350)
            w.first = shell.folder
            w.settled = true
        }
        if (armed) BackHandler(w.settled && shell.folder == w.first && shell.selection == null) {
            seek.parked = null
            scope.launch {
                // this handler is gone after two frames
                withFrameNanos { }
                withFrameNanos { }
                // the page that the result pushed goes with it
                if (w.pop && dispatcher?.hasEnabledCallbacks() == true) { dispatcher.onBackPressed(); delay(60) }
                onReturn(w.inside, w.from)
            }
        }
    }
}

/** How deep one is in an archive cannot be seen from here: a tap in it means the user goes on by themself. */
internal fun Modifier.goesOn(seek: () -> Seek) = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(false, PointerEventPass.Initial)
        while (true) {
            val c = awaitPointerEvent(PointerEventPass.Initial).changes.find { it.id == down.id } ?: return@awaitEachGesture
            if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
            if (!c.pressed) break
        }
        val s = seek()
        if (s.parked?.let { it.settled && it.ask.kind == FilesDoor.Ask.Kind.ZIP } == true) s.parked = null
    }
}

/** Whether a photo or video passes the filters of date, size and folder. */
private fun fits(p: Pic, s: Sieve) = p.size >= s.minSize && (s.since == 0L || p.modified >= s.since) && (s.until == 0L || p.modified < s.until) &&
    (s.inside.isEmpty() || p.dir == s.inside || p.dir.startsWith(s.inside + "/"))

private suspend fun look(q: String, sieve: Sieve, seek: Seek): Hits = coroutineScope {
    val query = SearchText.Query(q)
    val job = coroutineContext
    fun want(k: Kind) = sieve.kinds.isEmpty() || k in sieve.kinds
    // the tags of songs know no size, date or folder
    val tags = q.isNotBlank() && want(Kind.AUDIO) && sieve.minSize == 0L && sieve.since == 0L && sieve.until == 0L && sieve.inside.isEmpty()
    fun library() = Index.songs.value.orEmpty().asSequence().filter { !it.other }
    val songs = async(Dispatchers.Default) {
        if (!tags) emptyList() else library().filter { query.matches(SearchText.norm(it.title + " " + it.artist + " " + it.album)) }.take(60).toList()
    }
    val files = Finder.files(q, sieve, 2000) { query.ranges(it) != null }
    val g = files.groupBy { it.kind }
    val byPath = if (g[Kind.IMAGE] != null) Index.byDir() else emptyMap()
    val dirs = HashMap<String, Map<String, Pic>>()
    // what the photo library does not know (hidden folders, rare types) is shown all the same; drawings open in another app, so they stand with the files
    fun drawing(f: Found) = f.name.endsWith(".svg", true)
    val pics = g[Kind.IMAGE].orEmpty().filter { !drawing(it) }.map { f ->
        val dir = f.path.substringBeforeLast('/')
        dirs.getOrPut(dir) { byPath[dir].orEmpty().associateBy { it.name } }[f.name] ?: loosePic(f.path)
    }
    val known = songs.await()
    val have = known.mapTo(HashSet()) { it.path }
    var near = emptyList<Found>()
    var nearSongs = emptyList<Song>()
    if (q.isNotBlank() && known.size + files.count { it.path !in have } < 4) {
        val forgiving = SearchText.Near(q)
        if (forgiving.useful) {
            val seen = files.mapTo(HashSet()) { it.path }.apply { addAll(have) }
            if (tags) nearSongs = library().filter { job.ensureActive(); it.path !in seen && forgiving.ranges(it.title + " " + it.artist + " " + it.album) != null }.take(10).toList()
            nearSongs.forEach { seen.add(it.path) }
            near = seek.every(sieve).asSequence().filter { job.ensureActive(); it.path !in seen && forgiving.ranges(it.name) != null }.take(40).toList()
        }
    }
    Hits(
        known, pics, g[Kind.VIDEO].orEmpty(), g[Kind.FOLDER].orEmpty(),
        files.filter { (it.kind != Kind.IMAGE || drawing(it)) && it.kind != Kind.VIDEO && it.kind != Kind.FOLDER && it.path !in have },
        near, nearSongs,
    )
}

/** Search over everything. The field sits right above the keyboard, in reach of the thumb. [inside] = only in this folder ("" = everywhere). */
@Composable
internal fun SearchPage(inside: String, seek: Seek, onClose: () -> Unit) = FullPage(onClose) {
    val go = LocalGo.current
    val p = C
    val state = seek.field
    var busy by remember { mutableStateOf(false) }
    var months by remember { mutableStateOf(false) }
    val recentRaw by recent.flow.collectAsStateWithLifecycle()
    val now by Music.now.collectAsStateWithLifecycle()
    val library by Index.pics.collectAsStateWithLifecycle()
    val keys = LocalSoftwareKeyboardController.current
    val focus = remember { !seek.back }
    val here = inside.isNotEmpty() && !seek.anywhere
    val span = remember(seek.date, seek.month, Lang.fa) { Spans.of(seek.date, seek.month, System.currentTimeMillis(), Lang.fa) }
    val kinds = chips.getOrNull(seek.kind)?.kinds ?: emptySet()
    val sieve = Sieve(kinds, sizes[seek.size], span[0], if (here) inside else "", span[1])
    val filtered = seek.kind >= 0 || seek.size != 0 || seek.date != Spans.ANY
    val q = state.text.toString()
    LaunchedEffect(sieve, library) {
        snapshotFlow { state.text.toString() }.collectLatest { t ->
            if (t.isBlank() && sieve.kinds.isEmpty() && sieve.minSize == 0L && sieve.since == 0L) { seek.hits = null; seek.asked = ""; busy = false; return@collectLatest }
            delay(90)
            busy = true
            seek.hits = withContext(Dispatchers.Default) { look(t, sieve, seek) }
            busy = false
            val question = "$t\n$sieve"
            if (question != seek.asked) { seek.asked = question; seek.wide = false; seek.list.scrollToItem(0) }
        }
    }
    val smart by Sense.on.flow.collectAsStateWithLifecycle()
    // the model takes a moment for a question: it is asked when the typing rests
    LaunchedEffect(sieve, library, smart) {
        snapshotFlow { state.text.toString() }.collectLatest { t ->
            seek.meant = Sense.Answer()
            if (!smart || t.isBlank() || seek.kind >= 0 && seek.kind != PHOTOS && seek.kind != VIDEOS) return@collectLatest
            delay(450)
            seek.meant = Sense.find(t, library.orEmpty().filter { fits(it, sieve) && (seek.kind < 0 || it.isVideo == (seek.kind == VIDEOS)) })
        }
    }
    fun keep() { hush(); remember(q); keys?.hide() }
    // the bar below with the keyboard: the results stand on it
    var bar by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize()) {
        // a lying phone with its keyboard leaves room for the field and little more: title and chips step aside for the results
        val window = LocalWindowInfo.current.containerSize
        val tight = with(density) { window.height.toDp() - WindowInsets.ime.getBottom(this).toDp() } < 250.dp
        val columns = if (lying) 8 else 4
        val cell = with(density) { (window.width.toDp() - 32.dp - 3.dp * (columns - 1)) / columns }
        Page(tr("جستجو", "Search"), onBack = LocalClose.current, bare = tight) { pad ->
            val h = seek.hits
            val meant = seek.meant
            val rows = remember(h, columns) { h?.pics.orEmpty().chunked(columns) }
            val seenRows = remember(h, meant) { val named = h?.pics.orEmpty().mapTo(HashSet()) { it.path }; meant.photos.filter { it.path !in named } }
            val seenFilms = remember(h, meant) { val named = h?.films.orEmpty().mapTo(HashSet()) { it.path }; meant.videos.filter { it.first.path !in named } }
            LazyColumn(Modifier.fillMaxSize(), seek.list, contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = with(density) { bar.toDp() }), verticalArrangement = Arrangement.Bottom) {
                if (h == null) {
                    val old = recentRaw.split('\n').filter { it.isNotEmpty() }
                    items(old, { "r$it" }) { r ->
                        Line(r, Modifier.animateItem(), Ic.clock, end = { IconBtn(Ic.close, tr("حذف", "Remove"), size = 17.dp) { recent.value = old.filter { it != r }.joinToString("\n") } }) { state.setTextAndPlaceCursorAtEnd(r) }
                    }
                } else if (h.none && seenRows.isEmpty() && seenFilms.isEmpty()) item(key = "none") {
                    if (busy) Loading() else Empty(
                        Ic.search, tr("چیزی پیدا نشد", "Nothing found"), Modifier.animateItem(),
                        action = if (filtered || here) tr("حذف فیلترها", "Remove filters") else null,
                    ) { seek.kind = -1; seek.size = 0; seek.date = Spans.ANY; seek.anywhere = true }
                } else {
                    if (h.pics.isNotEmpty()) {
                        // with the photo filter the whole grid is there at once
                        val all = seek.kind == PHOTOS || seek.wide
                        item("hp") {
                            Group(
                                Pane.GALLERY, tr("عکس‌ها", "Photos"), h.pics.size, Modifier.animateItem(),
                                end = if (seek.kind == PHOTOS || rows.size <= 3) null else ({
                                    AnimatedContent(seek.wide, transitionSpec = { fadeIn(M.slowFade).togetherWith(fadeOut(M.fade)).using(SizeTransform(false)) }, label = "") { wide ->
                                        Chip(if (wide) tr("کمتر", "Less") else tr("همه", "All"), on = wide) { seek.wide = !wide }
                                    }
                                }),
                            )
                        }
                        itemsIndexed(if (all) rows else rows.take(3), { _, r -> "p${r[0].path}" }) { i, row ->
                            Row(Modifier.animateItem().fillMaxWidth().padding(horizontal = 16.dp, vertical = 1.5.dp), Arrangement.spacedBy(3.dp)) {
                                for (j in 0 until columns) {
                                    val x = row.getOrNull(j)
                                    if (x == null) Spacer(Modifier.weight(1f)) else key(x.path) {
                                        val at = remember { Origin() }
                                        Thumb(x.thumb(), Modifier.weight(1f).aspectRatio(1f).origin(at).tap(S.small, label = x.name) { keep(); go.photos(h.pics, i * columns + j, at.rect) }, cell, S.shapeSmall, Kind.IMAGE)
                                    }
                                }
                            }
                        }
                    }
                    if (seenRows.isNotEmpty()) {
                        val all = seek.kind == PHOTOS || seek.wide
                        val lines = seenRows.chunked(columns)
                        item("hm") {
                            Group(
                                Pane.GALLERY, tr("توی عکس‌ها", "Seen in photos"), seenRows.size, Modifier.animateItem(),
                                end = if (seek.kind == PHOTOS || lines.size <= 3) null else ({ Chip(if (seek.wide) tr("کمتر", "Less") else tr("همه", "All"), on = seek.wide) { seek.wide = !seek.wide } }),
                            )
                        }
                        itemsIndexed(if (all) lines else lines.take(3), { _, r -> "m${r[0].path}" }) { i, row ->
                            Row(Modifier.animateItem().fillMaxWidth().padding(horizontal = 16.dp, vertical = 1.5.dp), Arrangement.spacedBy(3.dp)) {
                                for (j in 0 until columns) {
                                    val x = row.getOrNull(j)
                                    if (x == null) Spacer(Modifier.weight(1f)) else key(x.path) {
                                        val at = remember { Origin() }
                                        Thumb(x.thumb(), Modifier.weight(1f).aspectRatio(1f).origin(at).tap(S.small, label = x.name) { keep(); go.photos(seenRows, i * columns + j, at.rect) }, cell, S.shapeSmall, Kind.IMAGE)
                                    }
                                }
                            }
                        }
                    }
                    if (seenFilms.isNotEmpty()) {
                        val all = seek.kind == VIDEOS || seek.wide
                        val lines = seenFilms.chunked(columns)
                        item("hw") {
                            Group(
                                Pane.VIDEO, tr("توی ویدیوها", "Seen in videos"), seenFilms.size, Modifier.animateItem(),
                                end = if (seek.kind == VIDEOS || lines.size <= 3) null else ({ Chip(if (seek.wide) tr("کمتر", "Less") else tr("همه", "All"), on = seek.wide) { seek.wide = !seek.wide } }),
                            )
                        }
                        itemsIndexed(if (all) lines else lines.take(3), { _, r -> "w${r[0].first.path}" }) { _, row ->
                            Row(Modifier.animateItem().fillMaxWidth().padding(horizontal = 16.dp, vertical = 1.5.dp), Arrangement.spacedBy(3.dp)) {
                                for (j in 0 until columns) {
                                    val x = row.getOrNull(j)
                                    if (x == null) Spacer(Modifier.weight(1f)) else key(x.first.path) {
                                        val (film, time) = x
                                        val at = remember { Origin() }
                                        Box(Modifier.weight(1f).aspectRatio(1f).origin(at).tap(S.small, label = film.name) { keep(); go.film(film.path, from = at.rect, at = time) }) {
                                            Thumb(film.thumb(), Modifier.fillMaxSize(), cell, S.shapeSmall, Kind.VIDEO)
                                            // where in the video it was seen
                                            Txt(Fmt.time(time), Modifier.align(Alignment.BottomStart).padding(4.dp).background(Color(0x99000000), S.shapeSmall).padding(horizontal = 4.dp), T.small, Color.White)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (h.songs.isNotEmpty()) {
                        item("hs") { Group(Pane.MUSIC, tr("آهنگ‌ها", "Songs"), h.songs.size, Modifier.animateItem()) }
                        songs("s", h.songs, q, false, now, go, ::keep)
                    }
                    files("v", Pane.VIDEO, tr("ویدیوها", "Videos"), h.films, q, false, now) { keep(); go.film(it.path) }
                    files("d", Pane.FILES, tr("پوشه‌ها", "Folders"), h.folders, q, false, now) { keep(); go.folder(it.path) }
                    files("f", Pane.FILES, tr("فایل‌ها", "Files"), h.files, q, false, now) { keep(); go.open(it.path) }
                    if (h.near.isNotEmpty() || h.nearSongs.isNotEmpty()) {
                        item("hn") { Head(tr("نتیجه‌های نزدیک", "Close matches"), Modifier.animateItem().padding(top = 6.dp)) }
                        songs("m", h.nearSongs, q, true, now, go, ::keep)
                        items(h.near, { "n${it.path}" }) { x ->
                            FoundRow(x, q, true, now, Modifier.animateItem()) { keep(); if (x.isDir) go.folder(x.path) else if (x.kind == Kind.VIDEO) go.film(x.path) else go.open(x.path) }
                        }
                    }
                }
            }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { bar = it.height }.drawBehind {
                // the results fade out above the chips; behind the chips and the field nothing shines through
                val fade = 18.dp.toPx().coerceAtMost(size.height)
                drawRect(Brush.verticalGradient(listOf(p.bg.copy(alpha = 0f), p.bg), 0f, fade))
            }
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)).padding(top = if (tight) 0.dp else 18.dp, bottom = if (tight) 0.dp else 10.dp),
        ) {
            // messages of the page itself: those of the app lie under it
            Box(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp), Alignment.Center) { ToastStrip() }
            androidx.compose.animation.AnimatedVisibility(!tight, enter = M.growIn, exit = M.growOut) { Filters(seek, inside, span[0]) { months = true } }
            Field(state, tr("نام عکس، آهنگ، ویدیو یا فایل", "Photo, song, video or file"), Modifier.padding(horizontal = 12.dp, vertical = if (tight) 3.dp else 10.dp), Ic.search, imeAction = ImeAction.Search, action = { keep() }, focus = focus, plain = true, end = { MicButton(state) })
        }
    }
    if (months) Months(seek, Sieve(kinds, sizes[seek.size], 0, if (here) inside else "")) { months = false }
}

/** The filters: date and size are always there; the others roll in a row where the chosen ones stand first. */
@Composable
private fun Filters(seek: Seek, inside: String, since: Long, onMonths: () -> Unit) {
    val dates = listOf(tr("هر زمانی", "Any time"), tr("امروز", "Today"), tr("این هفته", "This week"), tr("این ماه", "This month"), tr("امسال", "This year"), tr("پارسال", "Last year"))
    fun over(i: Int) = tr("بیشتر از ", "Over ") + Fmt.size(sizes[i])
    // -1 = the folder the search was opened in
    fun on(i: Int) = if (i < 0) !seek.anywhere else seek.kind == i
    LaunchedEffect(seek.kind, seek.anywhere) { seek.chipRow.animateScrollToItem(0) }
    Row(Modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        val date = when (seek.date) {
            Spans.ANY -> tr("تاریخ", "Date")
            // a day and a half into the month, clear of any change of the clock
            Spans.PICKED -> Fmt.monthTitle(since + 129_600_000, System.currentTimeMillis(), TimeZone.getDefault())
            else -> dates[seek.date]
        }
        Pick(date, Ic.calendar, seek.date != Spans.ANY) {
            dates.mapIndexed { i, d -> Entry(d, null, seek.date == i) { seek.date = i } } + Entry(tr("انتخاب ماه…", "Choose a month…"), Ic.calendar, seek.date == Spans.PICKED, onClick = onMonths)
        }
        Pick(if (seek.size == 0) tr("حجم", "Size") else over(seek.size), Ic.pie, seek.size != 0) {
            sizes.indices.map { i -> Entry(if (i == 0) tr("هر حجمی", "Any size") else over(i), null, seek.size == i) { seek.size = i } }
        }
        val order = ((if (inside.isEmpty()) emptyList() else listOf(-1)) + chips.indices).sortedBy { if (on(it)) 0 else 1 }
        LazyRow(Modifier.weight(1f), seek.chipRow, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(order, { it }) { i ->
                if (i < 0) Chip(placeName(inside), Modifier.animateItem(), on(i), Ic.folder) { seek.anywhere = !seek.anywhere }
                else chips[i].let { c -> Chip(tr(c.fa, c.en), Modifier.animateItem(), on(i), c.icon) { seek.kind = if (seek.kind == i) -1 else i } }
            }
        }
    }
}

/** A chip that opens a menu and tells what was chosen in it. */
@Composable
private fun Pick(text: String, icon: Icon, on: Boolean, entries: () -> List<Entry>) {
    var open by remember { mutableStateOf(false) }
    var at by remember { mutableStateOf(Rect.Zero) }
    val keys = LocalSoftwareKeyboardController.current
    AnimatedContent(text, Modifier.onGloballyPositioned { at = it.boundsInRoot() }, { fadeIn(M.slowFade).togetherWith(fadeOut(M.fade)).using(SizeTransform(false) { _, _ -> M.size }) }, label = "") {
        // the menu needs the room of the keyboard
        Chip(it, on = on, icon = icon) { keys?.hide(); open = true }
    }
    if (open) Menu(at, { open = false }, entries)
}

private class Month(val key: Int, val at: Long, var count: Int = 0)

/** The months that have files, newest first. */
@Composable
private fun Months(seek: Seek, sieve: Sieve, onClose: () -> Unit) = Sheet(onClose, tr("انتخاب ماه", "Choose a month"), scroll = false) {
    val close = LocalClose.current
    val months by produceState<List<Month>?>(null) {
        val fa = Lang.fa
        value = withContext(Dispatchers.Default) {
            val zone = TimeZone.getDefault()
            val out = HashMap<Int, Month>()
            for (f in seek.every(sieve)) if (!f.isDir) Spans.monthOf(f.modified, fa, zone).let { k -> out.getOrPut(k) { Month(k, f.modified) }.count++ }
            out.values.sortedByDescending { it.key }
        }
    }
    val list = months
    when {
        list == null -> Loading()
        list.isEmpty() -> Empty(Ic.calendar, tr("چیزی پیدا نشد", "Nothing found"))
        else -> LazyColumn(Modifier.weight(1f, false)) {
            items(list, { it.key }) { m ->
                val on = seek.date == Spans.PICKED && seek.month == m.key
                Line(
                    Fmt.monthTitle(m.at, System.currentTimeMillis()), Modifier.animateItem(), if (on) Ic.check else Ic.calendar,
                    tail = { Txt(Fmt.num(m.count), style = T.small, color = C.dim) },
                ) { seek.month = m.key; seek.date = Spans.PICKED; close() }
            }
        }
    }
}

/** The short way to a folder, its last pieces only: it tells two equal names apart. */
private fun shortPath(dir: String): String {
    val name = placeName(dir)
    if (name != dir.substringAfterLast('/')) return name
    val rest = dir.removePrefix("/storage/").let { if (it.startsWith("emulated/0/")) it.removePrefix("emulated/0/") else it.substringAfter('/') }
    // a path reads left to right, whatever letters its names have
    return "\u2066" + rest.split('/').takeLast(3).joinToString(" \u200E> ") + "\u2069"
}

private fun LazyListScope.songs(tag: String, l: List<Song>, q: String, near: Boolean, now: Now?, go: Go, keep: () -> Unit) =
    itemsIndexed(l, { _, x -> "$tag${x.id}" }) { i, x ->
        val playing = if (x.path == now?.song?.path) now.playing else null
        Hit(
            q, x.title, parts(x.artist, x.album).ifEmpty { shortPath(x.dir) }, Modifier.animateItem(), near, playing,
            { Thumb(x.thumb(), it, 44.dp, S.shapeSmall, Kind.AUDIO) }, { go.folder(x.dir, x.path) },
        ) { if (playing != null) Music.toggle() else { keep(); go.play(l, i) } }
    }

private fun LazyListScope.files(tag: String, pane: Int, title: String, l: List<Found>, q: String, near: Boolean, now: Now?, open: (Found) -> Unit) {
    if (l.isEmpty()) return
    item("h$tag") { Group(pane, title, l.size, Modifier.animateItem()) }
    items(l, { "$tag${it.path}" }) { x -> FoundRow(x, q, near, now, Modifier.animateItem()) { open(x) } }
}

/** A file or folder of the results. A song that is there already plays or pauses at a tap. */
@Composable
private fun FoundRow(x: Found, q: String, near: Boolean, now: Now?, m: Modifier, open: () -> Unit) {
    val go = LocalGo.current
    val dir = x.path.substringBeforeLast('/')
    val playing = if (x.path == now?.song?.path) now.playing else null
    Hit(
        q, x.name, parts(shortPath(dir), if (x.isDir) null else Fmt.size(x.size)), m, near, playing,
        { Thumb(if (x.isDir) null else Kinds.thumb(x.path, x.modified, x.id), it, 44.dp, S.shapeSmall, x.kind) }, if (x.isDir) null else { { go.folder(dir, x.path) } },
    ) { if (playing != null) Music.toggle() else open() }
}

@Composable
private fun Group(pane: Int, title: String, n: Int, m: Modifier, end: (@Composable () -> Unit)? = null) =
    Head(title, m.padding(top = 6.dp), tail = { Txt(Fmt.num(n), style = T.strong, color = C.tone(Pane.hues[pane])) }, end = end?.let { e -> { e() } })

/** [near] = found by the forgiving search; [playing] = this song is the present one, and whether it sounds. */
@Composable
private fun Hit(
    q: String, name: String, sub: String, m: Modifier, near: Boolean, playing: Boolean?,
    picture: @Composable (Modifier) -> Unit, onFolder: (() -> Unit)?, onClick: () -> Unit,
) {
    val p = C
    HandRow(
        m.tap(0.dp, .012f, onClick = onClick).fillMaxWidth().padding(start = 16.dp, end = if (onFolder != null) 4.dp else 16.dp).height(58.dp), 12.dp,
        hand = onFolder?.let { f -> { IconBtn(Ic.folder, tr("نمایش در پوشه", "Show in folder"), size = 19.dp, color = p.faint, onClick = f) } },
    ) {
        Box(Modifier.size(44.dp)) {
            picture(Modifier.size(44.dp))
            androidx.compose.animation.AnimatedVisibility(playing != null, enter = M.popIn, exit = M.popOut) {
                Box(Modifier.size(44.dp).clip(S.shapeSmall).background(p.bg.copy(alpha = .7f)), Alignment.Center) { Dancing(playing == true) }
            }
        }
        Column(Modifier.weight(1f)) {
            val color by animateColorAsState(if (playing != null) p.accent else p.text, M.color, label = "")
            Marked(name, q, near, color, p.accent)
            if (sub.isNotEmpty()) Txt(sub, style = T.small, color = p.dim)
        }
    }
}

/** A name with the found letters in the accent colour; a long one is cut in the middle and keeps its ending. */
@Composable
private fun Marked(text: String, q: String, near: Boolean, color: Color, mark: Color) {
    val s = remember(text, q, near, mark) {
        val r = if (q.isBlank()) null else if (near) SearchText.Near(q).ranges(text) else SearchText.match(q, text)
        buildAnnotatedString {
            append(text)
            if (r != null) for (i in r.indices step 2) addStyle(SpanStyle(mark, fontWeight = FontWeight(600)), r[i], r[i + 1])
        }
    }
    BasicText(
        s, Modifier.fillMaxWidth(), style = T.body.merge(color = color, textDirection = TextDirection.Content, textAlign = if (fromRight) TextAlign.Right else TextAlign.Left),
        maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
    )
}
