package com.sm.ganjeh.music

import com.sm.ganjeh.design.HandRow
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.M
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Music
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.thumb
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.FastScroll
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.LocalOnScreen
import com.sm.ganjeh.design.LocalShell
import com.sm.ganjeh.design.MenuButton
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Scroller
import com.sm.ganjeh.design.Tabs
import com.sm.ganjeh.design.Thumb
import com.sm.ganjeh.design.ToTop
import com.sm.ganjeh.design.paneName
import com.sm.ganjeh.design.rememberScroller
import com.sm.ganjeh.design.rememberStack
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.flow.first
import androidx.compose.ui.platform.LocalDensity
import com.sm.ganjeh.core.Thumbs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How the rest of the app sends the user into this pane. The pane takes the request and sets it back to null. */
object MusicDoor {
    /** a folder whose songs are to be shown */
    var folder by mutableStateOf<String?>(null)

    /** a page of this pane; wins over [folder] */
    internal var page by mutableStateOf<Place?>(null)
}

/** The pages of the pane. */
sealed interface Place {
    data object Root : Place
    data class OfAlbum(val key: String) : Place
    data class OfArtist(val key: String) : Place
    data class OfFolder(val dir: String) : Place

    /** an own list, or [HEARTS], [RECENT], [MOST] */
    data class OfList(val id: Long) : Place

    fun save() = when (this) { Root -> "r"; is OfAlbum -> "a$key"; is OfArtist -> "p$key"; is OfFolder -> "f$dir"; is OfList -> "l$id" }

    companion object {
        const val HEARTS = -1L
        const val RECENT = -2L
        const val MOST = -3L
        fun load(s: String): Place? {
            val v = s.drop(1)
            return when (s.firstOrNull()) { 'r' -> Root; 'a' -> OfAlbum(v); 'p' -> OfArtist(v); 'f' -> OfFolder(v); 'l' -> v.toLongOrNull()?.let(::OfList); else -> null }
        }
    }
}

/** The list on screen, for "tap the pane icon again": to its top first, then to the root page. */
private var topList: Scroller? = null

/** Goes to the top on a second tap on the pane icon, only for the list that is really on screen. */
@Composable
fun Top(s: Scroller, active: Boolean) {
    if (!active || !LocalOnScreen.current) return
    // given back when the list goes: it holds the whole window
    DisposableEffect(s) { topList = s; onDispose { if (topList === s) topList = null } }
    ToTop(s)
}

@Composable
fun MusicPane(active: Boolean) {
    val stack = rememberStack<Place>(Place.Root, { it.save() }, Place::load)
    val acts = rememberActs()
    val shell = LocalShell.current
    val from = remember { arrayOf<Rect?>(null) }
    val open = remember(stack) { { p: Place, r: Rect? -> if (stack.top.page != p) { from[0] = r?.takeIf { it.width > 0f }; stack.push(p) } } }
    LaunchedEffect(MusicDoor.page, MusicDoor.folder) {
        val p = MusicDoor.page ?: MusicDoor.folder?.let { Place.OfFolder(it) } ?: return@LaunchedEffect
        MusicDoor.page = null
        MusicDoor.folder = null
        open(p, null)
    }
    val seen = remember { intArrayOf(shell.toTop) }
    LaunchedEffect(shell.toTop) {
        if (seen[0] == shell.toTop) return@LaunchedEffect
        seen[0] = shell.toTop
        if (active && stack.depth > 1 && topList?.let { it.first == 0 && !it.moving } == true) stack.root()
    }
    GrowHost(stack, active, { from[0].also { from[0] = null } }) { p, on ->
        when (p) {
            Place.Root -> Root(on, acts, open)
            is Place.OfAlbum -> AlbumPage(p.key, on, acts, { stack.pop() }, open)
            is Place.OfArtist -> ArtistPage(p.key, on, acts, { stack.pop() }, open)
            is Place.OfFolder -> FolderPage(p.dir, on, acts) { stack.pop() }
            is Place.OfList -> ListPage(p.id, on, acts) { stack.pop() }
        }
    }
    ActsHost(acts)
}

@Composable
private fun Root(active: Boolean, acts: Acts, open: (Place, Rect?) -> Unit) {
    val pager = rememberPagerState { 5 }
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    var tuning by remember { mutableStateOf(false) }
    val short by Library.short.flow.collectAsStateWithLifecycle()
    val size = Thumbs.sizeFor(with(LocalDensity.current) { 170.dp.roundToPx() })
    // the other tabs are ready before they slide in, else they come empty and fill a moment later
    LaunchedEffect(Unit) {
        Library.songs.first { it != null }
        launch {
            val l = Library.albums.first { it != null }.orEmpty()
            // the covers of the first screen too, after the list that is on screen now: whether an album has one is known only when its file was opened
            delay(700)
            for (a in l.take(10).asReversed()) Thumbs.want(a.songs[0].thumb(), size) { }
        }
        launch { Library.artists.first { it != null } }
        launch { Library.folders.first { it != null } }
    }
    Page(
        paneName(2),
        actions = {
            val sort = when (pager.targetPage) { 0 -> Library.songSort; 1 -> Library.albumSort; 2 -> Library.artistSort; 3 -> Library.folderSort; else -> null }
            // on its way out it still shows the last order
            var last by remember { mutableStateOf(Library.songSort) }
            if (sort != null) last = sort
            AnimatedVisibility(sort != null, enter = M.popIn, exit = M.popOut) { SortButton(last) }
            MenuButton(Ic.more, tr("بیشتر", "More")) {
                listOf(
                    Entry(tr("اکولایزر", "Equalizer"), Ic.eq) { tuning = true },
                    Entry(tr("نمایش صداهای کوتاه", "Show short sounds"), Ic.vibrate, short) { Library.short.value = !short },
                    Entry(tr("تنظیمات", "Settings"), Ic.settings) { acts.go.settings() },
                )
            }
        },
        under = {
            Tabs(
                listOf(tr("آهنگ‌ها", "Songs"), tr("آلبوم‌ها", "Albums"), tr("هنرمندان", "Artists"), tr("پوشه‌ها", "Folders"), tr("فهرست‌های پخش", "Playlists")), pager.targetPage,
            ) { i -> scope.launch { pager.animateScrollToPage(i, animationSpec = M.settle()) } }
        },
    ) { pad ->
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { it }) { i ->
            val on = active && pager.currentPage == i
            when (i) {
                0 -> SongsTab(on, acts, pad)
                1 -> AlbumsTab(on, acts, pad, open)
                2 -> ArtistsTab(on, acts, pad, open)
                3 -> FoldersTab(on, acts, pad, open)
                else -> ListsTab(on, acts, pad, open) { importing = true }
            }
        }
    }
    if (importing) ImportSheet { importing = false }
    if (tuning) EqSheet { tuning = false }
}

@Composable
private fun NoSongs() {
    val lib by Library.lib.collectAsStateWithLifecycle()
    if ((lib?.hidden ?: 0) > 0) Empty(Ic.music, tr("آهنگی نیست", "No songs"), action = tr("نمایش صداهای کوتاه", "Show short sounds")) { Library.short.value = true }
    else Empty(Ic.music, tr("آهنگی نیست", "No songs"))
}

@Composable
private fun SongsTab(active: Boolean, acts: Acts, pad: PaddingValues) {
    val songs by Library.songs.collectAsStateWithLifecycle()
    val sort by Library.songSort.pref.flow.collectAsStateWithLifecycle()
    val by = Library.songSort.by(sort)
    val now = remember { System.currentTimeMillis() }
    SongList(
        songs, active, acts, pad, label = { songLabel(it, by, now) },
        head = if (songs?.isEmpty() == true) null else { m ->
            HandRow(
                m.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = S.margin), 10.dp,
                hand = { Btn(tr("پخش درهم", "Shuffle all"), { songs?.let(Music::shuffleAll) }, icon = Ic.shuffle, enabled = songs != null) },
            ) {
                SwapText(songsText(songs?.size ?: 0), Modifier.weight(1f), T.small, C.dim)
            }
        },
        empty = { NoSongs() },
    )
}

@Composable
private fun AlbumsTab(active: Boolean, acts: Acts, pad: PaddingValues, open: (Place, Rect?) -> Unit) {
    val list = Library.albums.collectAsStateWithLifecycle().value
    val sort by Library.albumSort.pref.flow.collectAsStateWithLifecycle()
    val by = Library.albumSort.by(sort)
    val now = Music.now.collectAsStateWithLifecycle().value
    val song = now?.song
    val gs = rememberLazyGridState()
    val sc = rememberScroller(gs)
    Top(sc, active)
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            GridCells.Adaptive(150.dp), Modifier.fillMaxSize().padding(horizontal = 10.dp), gs, pad, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (list != null && list.isEmpty()) item("none", { GridItemSpan(maxLineSpan) }) { Empty(Ic.album, tr("آلبومی نیست", "No albums")) }
            items(list ?: emptyList(), { it.key }, contentType = { 0 }) { a ->
                AlbumTile(
                    a, 170.dp, Modifier.animateItem(), if (by == By.YEAR && a.year > 0) Fmt.digits(a.year.toString()) else a.artist, song != null && a.songs.any { it.id == song.id }, now?.playing == true,
                    { r -> acts.menu(r) { acts.group(a.songs) } }, { r -> open(Place.OfAlbum(a.key), r) },
                )
            }
        }
        if (list != null) FastScroll(sc, pad.calculateTopPadding(), pad.calculateBottomPadding()) { i ->
            val a = list.getOrNull(i)
            if (a == null) "" else when (by) { By.ARTIST -> letterOf(a.artist); By.YEAR -> if (a.year > 0) Fmt.digits(a.year.toString()) else "•"; By.ADDED -> Fmt.monthTitle(a.added, System.currentTimeMillis()); else -> letterOf(a.title) }
        }
    }
}

@Composable
private fun ArtistsTab(active: Boolean, acts: Acts, pad: PaddingValues, open: (Place, Rect?) -> Unit) {
    val list = Library.artists.collectAsStateWithLifecycle().value
    val sort by Library.artistSort.pref.flow.collectAsStateWithLifecycle()
    val by = Library.artistSort.by(sort)
    val ls = rememberLazyListState()
    val sc = rememberScroller(ls)
    Top(sc, active)
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), ls, pad) {
            if (list == null) waiting()
            else if (list.isEmpty()) item("none") { NoSongs() }
            items(list ?: emptyList(), { it.key }, { 0 }) { a ->
                GroupRow(
                    a.name.ifEmpty { tr("هنرمند ناشناس", "Unknown artist") }, if (a.albums > 0) albumsText(a.albums) + tr("، ", ", ") + songsText(a.songs.size) else songsText(a.songs.size), Modifier.animateItem(),
                    { r -> acts.menu(r) { acts.group(a.songs) } }, picture = { Thumb(a.songs[0].thumb(), Modifier.size(52.dp), 52.dp, S.shapePill, Kind.AUDIO, Ic.person) },
                ) { open(Place.OfArtist(a.key), null) }
            }
        }
        if (list != null) FastScroll(sc, pad.calculateTopPadding(), pad.calculateBottomPadding()) { i ->
            list.getOrNull(i)?.let { if (by == By.COUNT) Fmt.num(it.songs.size) else letterOf(it.name) } ?: ""
        }
    }
}

@Composable
private fun FoldersTab(active: Boolean, acts: Acts, pad: PaddingValues, open: (Place, Rect?) -> Unit) {
    val list = Library.folders.collectAsStateWithLifecycle().value
    val sort by Library.folderSort.pref.flow.collectAsStateWithLifecycle()
    val by = Library.folderSort.by(sort)
    val ls = rememberLazyListState()
    val sc = rememberScroller(ls)
    Top(sc, active)
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), ls, pad) {
            if (list == null) waiting()
            else if (list.isEmpty()) item("none") { NoSongs() }
            items(list ?: emptyList(), { it.dir }, { 0 }) { f ->
                GroupRow(
                    f.name, songsText(f.songs.size), Modifier.animateItem(),
                    { r -> acts.menu(r) { acts.group(f.songs, listOf(Entry(tr("نمایش در فایل‌ها", "Show in files"), Ic.folder) { acts.go.folder(f.dir) })) } },
                    picture = { Mosaic(f.songs, 52.dp, icon = Ic.folder) },
                ) { open(Place.OfFolder(f.dir), null) }
            }
        }
        if (list != null) FastScroll(sc, pad.calculateTopPadding(), pad.calculateBottomPadding()) { i ->
            list.getOrNull(i)?.let { when (by) { By.COUNT -> Fmt.num(it.songs.size); By.ADDED -> Fmt.monthTitle(it.added, System.currentTimeMillis()); else -> letterOf(it.name) } } ?: ""
        }
    }
}
