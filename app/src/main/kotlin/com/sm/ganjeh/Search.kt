package com.sm.ganjeh

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.Finder
import com.sm.ganjeh.core.Found
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.Pref
import com.sm.ganjeh.core.Sieve
import com.sm.ganjeh.core.Song
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.SearchText
import com.sm.ganjeh.core.thumb
import com.sm.ganjeh.design.HandRow
import com.sm.ganjeh.design.fromRight
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Chip
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Field
import com.sm.ganjeh.design.FullPage
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.Head
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Icon
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.Loading
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Origin
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.Pane
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Thumb
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.origin
import com.sm.ganjeh.design.parts
import com.sm.ganjeh.design.placeName
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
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

private class Hits(val songs: List<Song>, val pics: List<Pic>, val films: List<Found>, val folders: List<Found>, val files: List<Found>) {
    val none get() = songs.isEmpty() && pics.isEmpty() && films.isEmpty() && folders.isEmpty() && files.isEmpty()
}

private suspend fun look(q: String, sieve: Sieve): Hits = coroutineScope {
    val query = SearchText.Query(q)
    fun want(k: Kind) = sieve.kinds.isEmpty() || k in sieve.kinds
    val songs = async(Dispatchers.Default) {
        if (q.isBlank() || !want(Kind.AUDIO) || sieve.minSize > 0 || sieve.since > 0 || sieve.inside.isNotEmpty()) emptyList()
        else Index.songs.value.orEmpty().asSequence().filter { !it.other && query.matches(SearchText.norm(it.title + " " + it.artist + " " + it.album)) }.take(60).toList()
    }
    val files = Finder.files(q, sieve) { query.ranges(it) != null }
    val g = files.groupBy { it.kind }
    val byPath = if (g[Kind.IMAGE] != null) Index.byDir() else emptyMap()
    // what the photo library does not know (hidden folders, rare types) is shown all the same; drawings open in another app, so they stand with the files
    fun drawing(f: Found) = f.name.endsWith(".svg", true)
    val pics = g[Kind.IMAGE].orEmpty().filter { !drawing(it) }.map { f -> byPath[f.path.substringBeforeLast('/')]?.find { it.path == f.path } ?: loosePic(f.path) }
    val known = songs.await()
    val have = known.mapTo(HashSet()) { it.path }
    Hits(
        known, pics, g[Kind.VIDEO].orEmpty(), g[Kind.FOLDER].orEmpty(),
        files.filter { (it.kind != Kind.IMAGE || drawing(it)) && it.kind != Kind.VIDEO && it.kind != Kind.FOLDER && it.path !in have },
    )
}

/** Search over everything. The field sits right above the keyboard, in reach of the thumb. [inside] = only in this folder ("" = everywhere). */
@Composable
fun SearchPage(inside: String, onClose: () -> Unit) = FullPage(onClose) {
    val go = LocalGo.current
    val p = C
    val state = rememberTextFieldState()
    var kind by rememberSaveable { mutableIntStateOf(-1) }
    var big by rememberSaveable { mutableStateOf(false) }
    var fresh by rememberSaveable { mutableStateOf(false) }
    var here by rememberSaveable { mutableStateOf(inside.isNotEmpty()) }
    var hits by remember { mutableStateOf<Hits?>(null) }
    var busy by remember { mutableStateOf(false) }
    val recentRaw by recent.flow.collectAsStateWithLifecycle()
    val keys = LocalSoftwareKeyboardController.current
    val sieve = Sieve(chips.getOrNull(kind)?.kinds ?: emptySet(), if (big) 100_000_000 else 0, if (fresh) remember { System.currentTimeMillis() - 7 * 86_400_000L } else 0, if (here) inside else "")
    val q = state.text.toString()
    LaunchedEffect(sieve) {
        snapshotFlow { state.text.toString() }.collectLatest { t ->
            if (t.isBlank() && kind < 0 && !big && !fresh) { hits = null; busy = false; return@collectLatest }
            delay(90)
            busy = true
            hits = withContext(Dispatchers.Default) { look(t, sieve) }
            busy = false
        }
    }
    fun keep() { remember(q); keys?.hide() }
    // the bar below with the keyboard: the results stand on it
    var bar by remember { mutableIntStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    Box(Modifier.fillMaxSize()) {
        // a lying phone with its keyboard leaves room for the field and little more: title and chips step aside for the results
        val tight = with(density) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() - WindowInsets.ime.getBottom(this).toDp() } < 250.dp
        Page(tr("جستجو", "Search"), onBack = LocalClose.current, bare = tight) { pad ->
            val h = hits
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = with(density) { bar.toDp() }), verticalArrangement = Arrangement.Bottom) {
                if (h == null) {
                    val old = recentRaw.split('\n').filter { it.isNotEmpty() }
                    items(old, { "r$it" }) { r ->
                        Line(r, Modifier.animateItem(), Ic.clock, end = { IconBtn(Ic.close, tr("حذف", "Remove"), size = 17.dp) { recent.value = old.filter { it != r }.joinToString("\n") } }) { state.setTextAndPlaceCursorAtEnd(r) }
                    }
                } else if (h.none) item(key = "none") { if (busy) Loading() else Empty(Ic.search, tr("چیزی پیدا نشد", "Nothing found"), Modifier.animateItem()) }
                else {
                    if (h.pics.isNotEmpty()) {
                        item("hp") { Group(Pane.GALLERY, tr("عکس‌ها", "Photos"), h.pics.size, Modifier.animateItem()) }
                        item("p") {
                            LazyRow(Modifier.animateItem(), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                itemsIndexed(h.pics, { _, x -> x.path }) { i, x ->
                                    val at = remember { Origin() }
                                    Thumb(x.thumb(), Modifier.animateItem().origin(at).tap(S.small, label = x.name) { keep(); go.photos(h.pics, i, at.rect) }.size(96.dp), 96.dp, S.shapeSmall, Kind.IMAGE)
                                }
                            }
                        }
                    }
                    if (h.songs.isNotEmpty()) {
                        item("hs") { Group(Pane.MUSIC, tr("آهنگ‌ها", "Songs"), h.songs.size, Modifier.animateItem()) }
                        itemsIndexed(h.songs, { _, x -> "s${x.id}" }) { i, x -> Hit(q, x.title, parts(x.artist, x.album), Modifier.animateItem(), { Thumb(x.thumb(), it, 44.dp, S.shapeSmall, Kind.AUDIO) }, { go.folder(x.dir, x.path) }) { keep(); go.play(h.songs, i) } }
                    }
                    files(Pane.VIDEO, tr("ویدیوها", "Videos"), h.films, q, go) { keep(); go.film(it.path) }
                    files(Pane.FILES, tr("پوشه‌ها", "Folders"), h.folders, q, go) { keep(); go.folder(it.path) }
                    files(Pane.FILES, tr("فایل‌ها", "Files"), h.files, q, go) { keep(); go.open(it.path) }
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
            androidx.compose.animation.AnimatedVisibility(!tight, enter = M.growIn, exit = M.growOut) { Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
                if (inside.isNotEmpty()) Chip(inside.substringAfterLast('/'), on = here, icon = Ic.folder) { here = !here }
                chips.forEachIndexed { i, c -> Chip(tr(c.fa, c.en), on = kind == i, icon = c.icon) { kind = if (kind == i) -1 else i } }
                Chip(tr("بزرگ‌تر از ۱۰۰ مگابایت", "Over 100 MB"), on = big) { big = !big }
                Chip(tr("این هفته", "This week"), on = fresh) { fresh = !fresh }
            } }
            Field(state, tr("نام عکس، آهنگ، ویدیو یا فایل", "Photo, song, video or file"), Modifier.padding(horizontal = 12.dp, vertical = if (tight) 3.dp else 10.dp), Ic.search, imeAction = ImeAction.Search, action = { keep() }, focus = true)
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.files(pane: Int, title: String, l: List<Found>, q: String, go: com.sm.ganjeh.design.Go, open: (Found) -> Unit) {
    if (l.isEmpty()) return
    item("h$title") { Group(pane, title, l.size, Modifier.animateItem()) }
    items(l, { "f${it.path}" }) { x ->
        Hit(
            q, x.name, parts(placeName(x.path.substringBeforeLast('/')), if (x.isDir) null else Fmt.size(x.size)), Modifier.animateItem(),
            { Thumb(if (x.isDir) null else Kinds.thumb(x.path, x.modified, x.id), it, 44.dp, S.shapeSmall, x.kind) }, if (x.isDir) null else { { go.folder(x.path.substringBeforeLast('/'), x.path) } },
        ) { open(x) }
    }
}

@Composable
private fun Group(pane: Int, title: String, n: Int, m: Modifier) = Head(title, m.padding(top = 6.dp), tail = { Txt(Fmt.num(n), style = T.strong, color = C.tone(Pane.hues[pane])) })

@Composable
private fun Hit(q: String, name: String, sub: String, m: Modifier, picture: @Composable (Modifier) -> Unit, onFolder: (() -> Unit)?, onClick: () -> Unit) {
    val p = C
    HandRow(
        m.tap(0.dp, .012f, onClick = onClick).fillMaxWidth().padding(start = 16.dp, end = if (onFolder != null) 4.dp else 16.dp).height(58.dp), 12.dp,
        hand = onFolder?.let { f -> { IconBtn(Ic.folder, tr("نمایش در پوشه", "Show in folder"), size = 19.dp, color = p.faint, onClick = f) } },
    ) {
        picture(Modifier.size(44.dp))
        Column(Modifier.weight(1f)) {
            Marked(name, q, T.body, p.text, p.accent)
            if (sub.isNotEmpty()) Txt(sub, style = T.small, color = p.dim)
        }
    }
}

/** A name with the found letters in the accent colour. */
@Composable
private fun Marked(text: String, q: String, style: TextStyle, color: Color, mark: Color) {
    val s = remember(text, q, mark) {
        val r = if (q.isBlank()) null else SearchText.match(q, text)
        buildAnnotatedString {
            append(text)
            if (r != null) for (i in r.indices step 2) addStyle(SpanStyle(mark, fontWeight = FontWeight(600)), r[i], r[i + 1])
        }
    }
    BasicText(s, Modifier.fillMaxWidth(), style = style.merge(color = color, textAlign = if (fromRight) androidx.compose.ui.text.style.TextAlign.Right else androidx.compose.ui.text.style.TextAlign.Unspecified), maxLines = 1, overflow = TextOverflow.Ellipsis)
}
