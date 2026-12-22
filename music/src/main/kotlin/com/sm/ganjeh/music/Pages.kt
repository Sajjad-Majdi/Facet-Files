package com.sm.ganjeh.music

import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.nameAlign
import com.sm.ganjeh.design.fileText
import androidx.compose.ui.geometry.Offset
import com.sm.ganjeh.design.placeName
import com.sm.ganjeh.design.parts
import com.sm.ganjeh.design.Scroller
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Finder
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Music
import com.sm.ganjeh.core.Playlist
import com.sm.ganjeh.core.Song
import com.sm.ganjeh.core.Store
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.SearchText
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.FastScroll
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.Head
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Icon
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.Loading
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.MenuButton
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Selection
import com.sm.ganjeh.design.SelectionBar
import com.sm.ganjeh.design.Sheet
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.dragSelect
import com.sm.ganjeh.design.rememberScroller
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** How a list that belongs to the user can be changed. */
class Edit(val onOrder: ((List<Song>) -> Unit)?, val onRemove: (List<Song>) -> Unit, val word: String)

/**
 * The songs of any page: play, select, menu, scrubber. [songs] null = still being read. [number] >= 0 stands in place of the cover (album);
 * [part] = a heading before a song (disc). [head] is the first row and scrolls away.
 */
@Composable
fun SongList(
    songs: List<Song>?, active: Boolean, acts: Acts, pad: PaddingValues, label: (Song) -> String = { letterOf(it.title) }, number: (Song) -> Int = { -1 }, sub: (Song) -> String = ::artistText,
    part: (Int) -> String? = { null }, edit: Edit? = null, head: (@Composable (Modifier) -> Unit)? = null, empty: @Composable () -> Unit = { Empty(Ic.music, tr("آهنگی نیست", "No songs")) },
) {
    val ls = rememberLazyListState()
    val sc = rememberScroller(ls)
    val sel = remember { Selection<Long>() }
    val now by Music.now.collectAsStateWithLifecycle()
    // a list that is put in order by hand changes here first
    var shown by remember(songs) { mutableStateOf(songs) }
    val list = shown
    val ids = remember(list) { list?.map { it.id } ?: emptyList() }
    LaunchedEffect(ids) { if (list != null) sel.keep(ids) }
    val sorter = remember(ls) { Sorter(ls) }
    if (edit?.onOrder != null) {
        sorter.first = if (head != null) 1 else 0
        sorter.count = list?.size ?: 0
        sorter.onMove = { a, b -> shown = shown?.toMutableList()?.apply { add(b, removeAt(a)) } }
        sorter.onDrop = { shown?.let { if (it !== songs) edit.onOrder.invoke(it) } }
    }
    // a finger that rests on a handle never starts a selection
    val picker = remember(sc, sorter) { object : Scroller by sc { override fun keyAt(o: Offset) = if (sorter.held) null else sc.keyAt(o) } }
    Top(sc, active)
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().dragSelect(picker, sel, ids), ls, pad) {
            if (head != null) item("head", "head") { head(Modifier.animateItem()) }
            if (list == null) waiting()
            else if (list.isEmpty()) item("none") { empty() }
            itemsIndexed(list ?: emptyList(), { _, s -> s.id }, { _, _ -> 0 }) { i, s ->
                val m = if (edit?.onOrder != null) sortable(sorter, s.id) else Modifier.animateItem()
                val here = now?.song?.id == s.id
                Column(m.arriving()) {
                    part(i)?.let { Head(it) }
                    val spot = remember { Spot() }
                    SongRow(
                        s, Modifier.spot(spot).then(if (edit != null) Modifier.swipeOff(!sel.active) { edit.onRemove(listOf(s)) }.background(if (sorter.key == s.id) C.raised else C.bg) else Modifier),
                        sel.active, s.id in sel, here, here && now?.playing == true, number(s), sub(s),
                        onMenu = { r -> acts.menu(r) { acts.song(s, if (edit != null) listOf(Entry(edit.word, Ic.minus) { edit.onRemove(listOf(s)) }) else emptyList()) } },
                        grip = if (edit?.onOrder != null) { { Grip(sorter, s.id, Modifier.size(40.dp, 56.dp)) } } else null,
                    ) { if (sel.active) sel.toggle(s.id) else if (here) acts.go.nowPlaying(spot.rect) else Music.play(list ?: return@SongRow, i) }
                }
            }
        }
        if (list != null) FastScroll(sc, pad.calculateTopPadding(), pad.calculateBottomPadding()) { i -> list.getOrNull((i - if (head != null) 1 else 0).coerceAtLeast(0))?.let(label) ?: "" }
    }
    if (active) {
        fun picked() = (list ?: emptyList()).filter { it.id in sel }
        SelectionBar(
            sel,
            {
                listOf(
                    Entry(tr("حذف", "Delete"), Ic.trash, danger = true) { acts.go.trash(picked().map { it.path }); sel.clear() },
                    Entry(tr("سینی", "Tray"), Ic.tray) { acts.go.carry(picked().map { it.path }); sel.clear() },
                    Entry(tr("فهرست", "Playlist"), Ic.listPlus) { acts.toPlaylist(picked()); sel.clear() },
                    Entry(tr("پخش بعدی", "Play next"), Ic.playNext) { acts.playNext(picked()); sel.clear() },
                )
            },
            {
                listOfNotNull(
                    Entry(tr("انتخاب همه", "Select all"), Ic.selectAll) { sel.setAll(ids) },
                    Entry(tr("برعکس کردن انتخاب", "Invert selection"), Ic.invert) { sel.setAll(ids.filter { it !in sel }) },
                    Entry(tr("افزودن به صف", "Add to queue"), Ic.enqueue) { acts.enqueue(picked()); sel.clear() },
                    Entry(tr("محبوب", "Favourite"), Ic.heart) { acts.heart(picked()); sel.clear() },
                    Entry(tr("فرستادن", "Share"), Ic.share) { acts.go.share(picked().map { it.path }) },
                    edit?.let { e -> Entry(e.word, Ic.minus) { e.onRemove(picked()); sel.clear() } },
                )
            },
        )
    }
}

/** Closes a page whose thing is gone (its songs were deleted). */
@Composable
private fun Gone(gone: Boolean, onBack: () -> Unit) { LaunchedEffect(gone) { if (gone) onBack() } }

@Composable
fun AlbumPage(key: String, active: Boolean, acts: Acts, onBack: () -> Unit, open: (Place, Rect?) -> Unit) {
    val lib by Library.lib.collectAsStateWithLifecycle()
    // the page keeps its last picture while it leaves
    var a by remember { mutableStateOf<Album?>(null) }
    lib?.byAlbum?.get(key)?.let { a = it }
    Gone(active && lib != null && lib?.byAlbum?.get(key) == null, onBack)
    val album = a
    val discs = remember(album) { album?.songs?.map { it.track / 1000 }?.distinct()?.size ?: 0 }
    Page(album?.title ?: "", onBack = onBack, actions = { if (album != null) MenuButton(Ic.more, tr("بیشتر", "More")) { acts.group(album.songs) } }) { pad ->
        SongList(
            album?.songs, active, acts, pad, { Fmt.num(it.track % 1000) }, { it.track % 1000 }, { if (it.artist == album?.artist) "" else it.artist },
            { i -> val s = album!!.songs; val d = s[i].track / 1000; if (discs > 1 && (i == 0 || s[i - 1].track / 1000 != d)) tr("دیسک ${Fmt.num(d.coerceAtLeast(1))}", "Disc ${d.coerceAtLeast(1)}") else null },
            head = { m ->
                if (album != null) Column(m) {
                    Row(Modifier.padding(horizontal = S.margin, vertical = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                        BigCover(album.songs[0], 156.dp, Modifier.grown().size(156.dp))
                        Column(Modifier.weight(1f).arriving(), Arrangement.spacedBy(2.dp)) {
                            val artist = artistsOf(album.artist).firstOrNull()?.let { SearchText.norm(it) }?.takeIf { lib?.byArtist?.containsKey(it) == true }
                            if (album.artist.isNotEmpty()) Txt(
                                album.artist, if (artist != null) Modifier.tap(S.small) { open(Place.OfArtist(artist), null) }.padding(vertical = 4.dp) else Modifier, T.head, if (artist != null) C.accent else C.text, 3,
                                nameAlign,
                            )
                            if (album.year > 0) Txt(Fmt.digits(album.year.toString()), color = C.dim)
                            Txt(sumText(album.songs), style = T.small, color = C.dim, lines = 2, align = nameAlign)
                        }
                    }
                    PlayRow(album.songs, Modifier.arriving())
                }
            },
        )
    }
}

@Composable
fun ArtistPage(key: String, active: Boolean, acts: Acts, onBack: () -> Unit, open: (Place, Rect?) -> Unit) {
    val lib by Library.lib.collectAsStateWithLifecycle()
    var a by remember { mutableStateOf<Artist?>(null) }
    lib?.byArtist?.get(key)?.let { a = it }
    Gone(active && lib != null && lib?.byArtist?.get(key) == null, onBack)
    val artist = a
    val albums = remember(artist, lib) { val mine = artist?.songs?.mapTo(HashSet()) { it.id }; lib?.albums?.filter { x -> mine != null && x.songs.any { it.id in mine } }?.let { sortAlbums(it, By.YEAR, false) } ?: emptyList() }
    val name = artist?.name?.ifEmpty { tr("هنرمند ناشناس", "Unknown artist") } ?: ""
    Page(name, onBack = onBack, actions = { if (artist != null) MenuButton(Ic.more, tr("بیشتر", "More")) { acts.group(artist.songs) } }) { pad ->
        SongList(artist?.songs, active, acts, pad, sub = { it.album }, head = { m ->
            if (artist != null) Column(m) {
                Txt(sumText(artist.songs), Modifier.padding(horizontal = S.margin), T.small, C.dim)
                if (albums.isNotEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = S.margin, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(albums, { it.key }) { x ->
                        AlbumTile(x, 128.dp, Modifier.animateItem().width(128.dp), if (x.year > 0) Fmt.digits(x.year.toString()) else songsText(x.songs.size), onLong = { r -> acts.menu(r) { acts.group(x.songs) } }) { r -> open(Place.OfAlbum(x.key), r) }
                    }
                }
                PlayRow(artist.songs)
            }
        })
    }
}

@Composable
fun FolderPage(dir: String, active: Boolean, acts: Acts, onBack: () -> Unit) {
    val lib by Library.lib.collectAsStateWithLifecycle()
    val all by Index.songs.collectAsStateWithLifecycle()
    // a folder that was asked for shows everything in it, also short sounds
    val songs = remember(lib, all) { lib?.folders?.find { it.dir == dir }?.songs ?: all?.filter { it.dir == dir }?.sortedWith { x, y -> com.sm.ganjeh.core.ops.NameOrder.compare(x.name, y.name) } }
    Page(
        dir.substringAfterLast('/'), onBack = onBack,
        actions = {
            IconBtn(Ic.folder, tr("نمایش در فایل‌ها", "Show in files")) { acts.go.folder(dir) }
            if (songs?.isNotEmpty() == true) MenuButton(Ic.more, tr("بیشتر", "More")) { acts.group(songs) }
        },
    ) { pad ->
        SongList(songs, active, acts, pad, { letterOf(it.name) }, head = if (songs?.isEmpty() == true) null else { m ->
            Column(m) {
                Txt(sumText(songs ?: emptyList()), Modifier.padding(horizontal = S.margin), T.small, C.dim)
                PlayRow(songs ?: emptyList())
            }
        })
    }
}

// ---- playlists ----

fun listName(id: Long) = when (id) {
    Place.HEARTS -> tr("محبوب‌ها", "Favourites")
    Place.RECENT -> tr("تازه‌ها", "Recently added")
    else -> tr("پرشنیده‌ها", "Most played")
}

fun listIcon(id: Long): Icon = when (id) { Place.HEARTS -> Ic.heart; Place.RECENT -> Ic.sparkles; else -> Ic.audioTrack }

/** The songs of a list that makes itself, null = not read yet. */
@Composable
private fun ownSongs(id: Long): List<Song>? {
    val lib by Library.lib.collectAsStateWithLifecycle()
    val l = lib ?: return null
    return when (id) {
        Place.HEARTS -> { val h by Store.hearts.collectAsStateWithLifecycle(); remember(l, h) { h.mapNotNull { l.byPath[it] } } }
        Place.RECENT -> remember(l) { l.songs.take(100) }
        else -> { val p by Store.plays.collectAsStateWithLifecycle(); remember(l, p) { p.entries.sortedWith(compareByDescending<Map.Entry<String, com.sm.ganjeh.core.Plays>> { it.value.count }.thenByDescending { it.value.last }).asSequence().mapNotNull { e -> l.byPath[e.key]?.takeIf { l.hidden == 0 || isMusic(it) } }.take(100).toList() } }
    }
}

@Composable
fun ListsTab(active: Boolean, acts: Acts, pad: PaddingValues, open: (Place, Rect?) -> Unit, onImport: () -> Unit) {
    val stored by Store.playlists.collectAsStateWithLifecycle()
    val lib by Library.lib.collectAsStateWithLifecycle()
    var lists by remember(stored) { mutableStateOf(stored) }
    val ls = rememberLazyListState()
    val sorter = remember(ls) { Sorter(ls) }
    sorter.first = 2
    sorter.count = lists.size
    sorter.onMove = { a, b -> lists = lists.toMutableList().apply { add(b, removeAt(a)) } }
    sorter.onDrop = { if (lists !== stored) Store.orderLists(lists.map { it.id }) }
    val sc = rememberScroller(ls)
    Top(sc, active)
    LazyColumn(Modifier.fillMaxSize(), ls, pad) {
        item("own") {
            Row(Modifier.animateItem().fillMaxWidth().padding(horizontal = S.margin, vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
                for (id in longArrayOf(Place.RECENT, Place.MOST, Place.HEARTS)) {
                    val songs = ownSongs(id)
                    val p = C
                    Column(
                        Modifier.weight(1f).tap(S.card, .03f, onLong = { acts.newList(songs.orEmpty()) }) { open(Place.OfList(id), null) }.background(p.soft, S.shapeCard).heightIn(min = 96.dp).padding(12.dp),
                        Arrangement.SpaceBetween,
                    ) {
                        Glyph(listIcon(id), size = 24.dp, color = p.onSoft, filled = id == Place.HEARTS)
                        Column { com.sm.ganjeh.design.FitTxt(listName(id), style = T.strong, color = p.onSoft); SwapText(if (songs == null) " " else songsText(songs.size), style = T.small, color = p.dim) }
                    }
                }
            }
        }
        item("new") {
            Hands { Row(Modifier.animateItem().fillMaxWidth().padding(horizontal = S.margin, vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
                Btn(tr("وارد کردن فهرست", "Import"), onImport, Modifier.weight(1f), Ic.download, BtnKind.SOFT)
                Btn(tr("فهرست تازه", "New playlist"), { acts.newList { open(Place.OfList(it), null) } }, Modifier.weight(1f), Ic.plus)
            } }
        }
        items(lists, { it.id }, { 0 }) { l ->
            val songs = remember(l, lib) { l.paths.mapNotNull { lib?.byPath?.get(it) } }
            GroupRow(
                l.name, songsText(songs.size), sortable(sorter, l.id).background(if (sorter.key == l.id) C.raised else C.bg.copy(alpha = 0f)), { r -> acts.menu(r) { listMenu(acts, l, songs) } },
                { Grip(sorter, l.id, Modifier.size(40.dp, 60.dp)) }, { Mosaic(songs, 52.dp) },
            ) { r -> open(Place.OfList(l.id), r) }
        }
    }
}

private fun listMenu(acts: Acts, l: Playlist, songs: List<Song>, after: () -> Unit = {}): List<Entry> = acts.group(
    songs,
    listOf(
        Entry(tr("تغییر نام", "Rename"), Ic.edit) { acts.rename(l) },
        Entry(tr("خروجی گرفتن", "Export"), Ic.save) { acts.export(l.name, songs) },
        Entry(tr("حذف فهرست", "Delete the playlist"), Ic.trash, danger = true) { after(); drop(l) },
    ),
)

/** Deletes a list; undo puts it back in its place. */
private fun drop(l: Playlist) {
    val order = Store.playlists.value.map { it.id }
    Store.deleteList(l.id)
    Toaster.undo(tr("فهرست «${l.name}» حذف شد", "“${l.name}” deleted")) {
        Core.scope.launch {
            val id = runCatching { Store.newList(l.name, l.paths) }.onFailure { warn("playlist back", it) }.getOrNull()
            withContext(Dispatchers.Main) { if (id == null) Toaster.show(tr("انجام نشد", "It did not work"), danger = true) else Store.orderLists(order.map { if (it == l.id) id else it }) }
        }
    }
}

@Composable
fun ListPage(id: Long, active: Boolean, acts: Acts, onBack: () -> Unit) {
    val lists by Store.playlists.collectAsStateWithLifecycle()
    val lib by Library.lib.collectAsStateWithLifecycle()
    var last by remember { mutableStateOf<Playlist?>(null) }
    val mine = id > 0
    if (mine) lists.find { it.id == id }?.let { last = it }
    Gone(active && mine && last != null && lists.none { it.id == id }, onBack)
    val l = last
    val songs = if (!mine) ownSongs(id) else remember(l, lib) { if (l == null) null else lib?.let { b -> l.paths.mapNotNull { b.byPath[it] } } }
    var picking by remember { mutableStateOf(false) }
    val edit = remember(l, songs) {
        when {
            l != null -> Edit(
                { new ->
                    // songs that are not on the phone now keep their place in the list
                    val seen = new.mapTo(HashSet()) { it.path }
                    Store.setList(l.id, new.map { it.path } + l.paths.filter { it !in seen })
                },
                { gone ->
                    val set = gone.mapTo(HashSet()) { it.path }
                    Store.setList(l.id, l.paths.filter { it !in set })
                    Toaster.undo(tr("${songsText(gone.size)} از فهرست برداشته شد", "${songsText(gone.size)} removed")) { Store.setList(l.id, l.paths) }
                },
                tr("برداشتن از فهرست", "Remove from the list"),
            )

            id == Place.HEARTS -> Edit(
                null,
                { gone -> Store.setHearts(gone.map { it.path }, false); Toaster.undo(tr("از محبوب‌ها برداشته شد", "Removed from favourites")) { Store.setHearts(gone.map { it.path }, true) } },
                tr("برداشتن از محبوب‌ها", "Remove from favourites"),
            )

            else -> null
        }
    }
    Page(
        if (mine) l?.name ?: "" else listName(id), onBack = onBack,
        actions = {
            if (l != null) IconBtn(Ic.plus, tr("افزودن آهنگ", "Add songs")) { picking = true }
            MenuButton(Ic.more, tr("بیشتر", "More")) { if (l != null) listMenu(acts, l, songs.orEmpty()) else acts.group(songs.orEmpty(), listOf(Entry(tr("خروجی گرفتن", "Export"), Ic.save) { acts.export(listName(id), songs.orEmpty()) })) }
        },
    ) { pad ->
        SongList(
            songs, active, acts, pad, edit = edit, sub = if (id == Place.MOST) { s -> Store.plays.value[s.path]?.let { tr("${Fmt.num(it.count)} بار", "${it.count} plays") } ?: "" } else ::artistText,
            head = if (songs?.isEmpty() == true) null else { m ->
                Column(m) {
                    Row(Modifier.padding(horizontal = S.margin, vertical = 6.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                        Mosaic(songs ?: emptyList(), 104.dp, Modifier.grown(), if (mine) Ic.queue else listIcon(id))
                        Txt(sumText(songs ?: emptyList()), Modifier.arriving(), color = C.dim, lines = 2, align = nameAlign)
                    }
                    PlayRow(songs ?: emptyList(), Modifier.arriving())
                }
            },
            empty = {
                if (l != null) Empty(Ic.queue, tr("این فهرست خالی است", "This playlist is empty"), action = tr("افزودن آهنگ", "Add songs")) { picking = true }
                else Empty(listIcon(id), when (id) { Place.HEARTS -> tr("هنوز آهنگ محبوبی نیست", "No favourites yet"); Place.MOST -> tr("هنوز آهنگی پخش نشده", "Nothing played yet"); else -> tr("آهنگی نیست", "No songs") })
            },
        )
    }
    if (picking && l != null) PickSheet(l) { picking = false }
}

/** The m3u files of the phone; a tap brings one in. */
@Composable
fun ImportSheet(onClose: () -> Unit) = Sheet(onClose, tr("وارد کردن فهرست", "Import a playlist"), scroll = false) {
    val close = LocalClose.current
    val scope = rememberCoroutineScope()
    val files by produceState<List<com.sm.ganjeh.core.Found>?>(null) {
        value = runCatching { Finder.files("m3u") { it.endsWith(".m3u", true) || it.endsWith(".m3u8", true) }.filter { !it.isDir } }.onFailure { warn("find playlists", it) }.getOrDefault(emptyList())
    }
    val l = files
    if (l == null) Loading() else if (l.isEmpty()) Empty(Ic.queue, tr("فایل فهرست پخش در گوشی نیست", "No playlist files on this phone")) else LazyColumn(Modifier.weight(1f, false)) {
        items(l, { it.path }) { f ->
            Line(fileText(f.name), Modifier.animateItem(), Ic.queue, parts(placeName(f.path.substringBeforeLast('/')), Fmt.date(f.modified))) {
                scope.launch {
                    val r = withContext(Io.disk) { runCatching { M3u.read(File(f.path).readBytes(), f.path, Index.songs.value ?: emptyList()) }.onFailure { warn("import", it) }.getOrNull() }
                    when {
                        r == null -> Toaster.show(tr("فایل سالم خوانده نشد", "The file could not be read"), danger = true)
                        r.songs.isEmpty() -> Toaster.show(tr("آهنگ‌های آن در گوشی نیست", "Its songs are not on this phone"), danger = true)
                        else -> {
                            val have = Store.playlists.value.mapTo(HashSet()) { it.name }
                            var name = r.name
                            var n = 2
                            while (name in have) name = "${r.name} ${Fmt.num(n++)}"
                            val made = runCatching { Store.newList(name, r.songs.map { it.path }) }.onFailure { warn("import", it) }.isSuccess
                            if (!made) Toaster.show(tr("انجام نشد", "It did not work"), danger = true) else Toaster.show(
                                if (r.missing == 0) tr("«${name(name)}» با ${songsText(r.songs.size)} آمد", "“$name” with ${songsText(r.songs.size)}")
                                else tr("${songsText(r.songs.size)} آمد، ${Fmt.num(r.missing)} پیدا نشد", "${songsText(r.songs.size)}, ${r.missing} not found"),
                            )
                        }
                    }
                    close()
                }
            }
        }
    }
}
