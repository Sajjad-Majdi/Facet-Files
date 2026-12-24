package com.sm.ganjeh.music

import com.sm.ganjeh.design.nameAlign
import com.sm.ganjeh.design.pathText
import androidx.compose.ui.text.style.TextAlign
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaScannerConnection
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Music
import com.sm.ganjeh.core.Playlist
import com.sm.ganjeh.core.Song
import com.sm.ganjeh.core.Store
import com.sm.ganjeh.core.ops.Names
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.SearchText
import com.sm.ganjeh.core.text.SongTags
import com.sm.ganjeh.core.text.Tags
import com.sm.ganjeh.core.text.TextFiles
import com.sm.ganjeh.core.thumb
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.Buttons
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.Field
import com.sm.ganjeh.design.Go
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Menu
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Selection
import com.sm.ganjeh.design.Sheet
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Thumb
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A song that is a file of the phone (not a link another app gave us). */
val Song.isFile get() = "://" !in dir

/** What can be done with songs, the same in every list and in the big player. [leave] closes what lies over the pane before a page opens. */
@Stable
class Acts(val go: Go, private val ctx: Context, private val scope: CoroutineScope, private val leave: (() -> Unit) -> Unit) {
    internal var menu by mutableStateOf<Pair<Rect, () -> List<Entry>>?>(null)
    internal var adding by mutableStateOf<List<Song>?>(null)
    internal var info by mutableStateOf<Song?>(null)
    internal var naming by mutableStateOf<Naming?>(null)

    /** Asks for the name of a list: a new one with [songs], or [list] itself. */
    internal class Naming(val list: Playlist?, val songs: List<Song> = emptyList(), val then: (Long) -> Unit = {})

    fun menu(at: Rect, entries: () -> List<Entry>) { menu = at to entries }
    fun details(s: Song) { info = s }
    fun toPlaylist(l: List<Song>) { if (l.isNotEmpty()) adding = l }
    fun newList(songs: List<Song> = emptyList(), then: (Long) -> Unit = {}) { naming = Naming(null, songs, then) }
    fun rename(l: Playlist) { naming = Naming(l) }

    fun playNext(l: List<Song>) { Music.playNext(l); Toaster.show(tr("${songsText(l.size)} بعد از این پخش می‌شود", if (l.size == 1) "Plays next" else "${songsText(l.size)} play next")) }
    fun enqueue(l: List<Song>) { Music.enqueue(l); Toaster.show(tr("${songsText(l.size)} به صف اضافه شد", "${songsText(l.size)} added to the queue")) }

    /** Opens a page of the Music pane from anywhere. */
    fun open(p: Place, dir: String) = leave { MusicDoor.page = p; go.songs(dir) }
    fun files(s: Song) = leave { go.folder(s.dir, s.path) }

    fun heart(l: List<Song>) {
        val have = Store.hearts.value
        val on = l.any { it.path !in have }
        Store.setHearts(l.map { it.path }.filter { (it in have) != on }, on)
    }

    fun song(s: Song, extra: List<Entry> = emptyList(), player: Boolean = false): List<Entry> = buildList {
        val one = listOf(s)
        if (!player) {
            add(Entry(tr("پخش بعد از این", "Play next"), Ic.playNext) { playNext(one) })
            add(Entry(tr("افزودن به صف", "Add to queue"), Ic.enqueue) { enqueue(one) })
        }
        if (s.isFile) add(Entry(tr("افزودن به فهرست پخش", "Add to playlist"), Ic.listPlus) { toPlaylist(one) })
        addAll(extra)
        // in the lists the pages of albums and artists are one tab away
        if (player) {
            val lib = Library.lib.value
            lib?.albums?.find { a -> a.songs.any { it.id == s.id } }?.let { a -> add(Entry(tr("آلبوم", "Album"), Ic.album) { open(Place.OfAlbum(a.key), s.dir) }) }
            artistsOf(s.artist).firstOrNull()?.let { lib?.byArtist?.get(SearchText.norm(it)) }?.let { a -> add(Entry(tr("هنرمند", "Artist"), Ic.person) { open(Place.OfArtist(a.key), s.dir) }) }
        }
        if (s.isFile) {
            add(Entry(tr("نمایش در فایل‌ها", "Show in files"), Ic.folder) { files(s) })
            // the system takes only sounds of its own library
            if (s.id > 0) add(Entry(tr("زنگ گوشی", "Set as ringtone"), Ic.bell) { ringtone(s) })
            add(Entry(tr("فرستادن", "Share"), Ic.share) { go.share(listOf(s.path)) })
        }
        add(Entry(tr("جزئیات", "Details"), Ic.info) { details(s) })
        if (s.isFile) add(Entry(tr("حذف فایل", "Delete file"), Ic.trash, danger = true) { go.trash(listOf(s.path)) })
    }

    /** The same for an album, an artist, a folder or a list. */
    fun group(l: List<Song>, more: List<Entry> = emptyList()): List<Entry> = if (l.isEmpty()) more else listOf(
        Entry(tr("پخش", "Play"), Ic.play) { Music.play(l, 0, shuffle = false) },
        Entry(tr("پخش درهم", "Shuffle"), Ic.shuffle) { Music.shuffleAll(l) },
        Entry(tr("پخش بعد از این", "Play next"), Ic.playNext) { playNext(l) },
        Entry(tr("افزودن به صف", "Add to queue"), Ic.enqueue) { enqueue(l) },
        Entry(tr("افزودن به فهرست پخش", "Add to playlist"), Ic.listPlus) { toPlaylist(l) },
        Entry(tr("به سینی", "To the tray"), Ic.tray) { go.carry(l.map { it.path }) },
    ) + more

    private fun ringtone(s: Song) {
        if (Settings.System.canWrite(ctx)) { ring(s); return }
        val i = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}"))
        runCatching { ctx.startActivity(i) }.onFailure { warn("write settings page", it); Toaster.show(tr("اندروید اجازه نمی‌دهد", "Android does not allow it"), danger = true); return }
        // goes on by itself when the switch is on
        scope.launch { repeat(300) { delay(400); if (Settings.System.canWrite(ctx)) { ring(s); return@launch } } }
    }

    private fun ring(s: Song) {
        val old = runCatching { RingtoneManager.getActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_RINGTONE) }.getOrNull()
        runCatching { RingtoneManager.setActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_RINGTONE, s.uri) }
            .onSuccess { Toaster.undo(tr("زنگ گوشی عوض شد", "The ringtone has changed")) { runCatching { RingtoneManager.setActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_RINGTONE, old) } } }
            .onFailure { warn("ringtone", it); Toaster.show(tr("انجام نشد", "It did not work"), danger = true) }
    }

    /** Writes the list as m3u8 into Music/Playlists. */
    fun export(name: String, songs: List<Song>) {
        scope.launch {
            val file = withContext(Io.disk) {
                runCatching {
                    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Playlists").apply { mkdirs() }
                    val want = Names.cut(name.replace(Regex("[/\\\\:*?\"<>|]"), "_"), 180) + ".m3u8"
                    val f = File(dir, if (File(dir, want).exists()) Names.free(want, false) { File(dir, it).exists() } else want)
                    TextFiles.save(f.path, M3u.write(name, songs, dir.path), Charsets.UTF_8)
                    MediaScannerConnection.scanFile(Core.app, arrayOf(f.path), null, null)
                    f
                }.onFailure { warn("playlist export", it) }.getOrNull()
            }
            if (file == null) Toaster.show(tr("انجام نشد", "It did not work"), danger = true)
            else Toaster.show(tr("فهرست پخش ذخیره شد", "Playlist saved"), tr("نمایش", "Show")) { leave { go.folder(file.parent!!, file.path) } }
        }
    }
}

@Composable
fun rememberActs(leave: (() -> Unit) -> Unit = { it() }): Acts {
    val go = LocalGo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(go) { Acts(go, ctx, scope, leave) }
}

/** The menus and sheets of [a]. */
@Composable
fun ActsHost(a: Acts) {
    a.menu?.let { m -> androidx.compose.runtime.key(m) { Menu(m.first, { if (a.menu === m) a.menu = null }, m.second) } }
    a.adding?.let { l -> AddSheet(a, l) { a.adding = null } }
    a.info?.let { s -> InfoSheet(a, s) { a.info = null } }
    a.naming?.let { n -> NameSheet(n) { a.naming = null } }
}

@Composable
private fun AddSheet(a: Acts, songs: List<Song>, onClose: () -> Unit) = Sheet(onClose, tr("افزودن به فهرست پخش", "Add to playlist"), scroll = false) {
    val lists by Store.playlists.collectAsStateWithLifecycle()
    val lib by Library.lib.collectAsStateWithLifecycle()
    val close = LocalClose.current
    val paths = remember(songs) { songs.map { it.path } }
    LazyColumn(Modifier.weight(1f, false)) {
        item("new") { Line(tr("فهرست پخش تازه", "New playlist"), Modifier.animateItem(), Ic.plus) { close(); a.newList(songs) } }
        items(lists, { it.id }) { l ->
            Row(
                Modifier.animateItem().fillMaxWidth().tap(S.small, .012f) {
                    val have = l.paths.toHashSet()
                    val new = paths.count { it !in have }
                    if (new == 0) Toaster.show(tr("از پیش در «${l.name}» است", "Already in “${l.name}”")) else {
                        Store.addToList(l.id, paths)
                        Toaster.undo(tr("${songsText(new)} به «${l.name}» رفت", "${songsText(new)} added to “${l.name}”")) { Store.setList(l.id, l.paths) }
                    }
                    close()
                }.padding(horizontal = 20.dp, vertical = 6.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
            ) {
                Mosaic(remember(l, lib) { l.paths.asSequence().mapNotNull { lib?.byPath?.get(it) }.take(4).toList() }, 44.dp)
                Column(Modifier.weight(1f)) { Txt(l.name); Txt(songsText(l.paths.size), style = T.small, color = C.dim) }
            }
        }
    }
}

@Composable
private fun NameSheet(n: Acts.Naming, onClose: () -> Unit) = Sheet(onClose, if (n.list == null) tr("فهرست پخش تازه", "New playlist") else tr("تغییر نام", "Rename")) {
    val close = LocalClose.current
    val text = rememberTextFieldState(n.list?.name ?: "")
    val lists by Store.playlists.collectAsStateWithLifecycle()
    var bad by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(text.text) { bad = null }
    fun done() {
        val name = text.text.toString().trim()
        when {
            name.isEmpty() -> bad = tr("نام خالی است", "The name is empty")
            lists.any { it.name == name && it.id != n.list?.id } -> bad = tr("این نام تکراری است", "This name is taken")
            else -> {
                if (n.list != null) Store.renameList(n.list.id, name)
                else Core.scope.launch {
                    val id = runCatching { Store.newList(name, n.songs.map { it.path }.distinct()) }.onFailure { warn("new list", it) }.getOrNull()
                    withContext(Dispatchers.Main) {
                        if (id == null) Toaster.show(tr("انجام نشد", "It did not work"), danger = true) else {
                            if (n.songs.isNotEmpty()) Toaster.show(tr("${songsText(n.songs.size)} به «$name» رفت", "${songsText(n.songs.size)} added to “$name”"))
                            n.then(id)
                        }
                    }
                }
                close()
            }
        }
    }
    Field(text, tr("نام فهرست پخش", "Playlist name"), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), Ic.queue, error = bad, max = 120, action = ::done, focus = true)
    Buttons {
        Btn(tr("انصراف", "Cancel"), close, Modifier.weight(1f), kind = BtnKind.SOFT)
        Btn(if (n.list == null) tr("ساختن", "Create") else tr("ذخیره", "Save"), ::done, Modifier.weight(1f))
    }
}

/** What is known about a song file. */
private class Facts(val tags: SongTags?, val format: String, val rate: Int, val hertz: Int, val lyrics: Boolean)

private fun facts(s: Song): Facts {
    val ex = MediaExtractor()
    var rate = 0
    var hertz = 0
    try {
        ex.setDataSource(Core.app, s.uri, null)
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") != true) continue
            if (f.containsKey(MediaFormat.KEY_BIT_RATE)) rate = f.getInteger(MediaFormat.KEY_BIT_RATE)
            if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) hertz = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            break
        }
    } catch (e: Exception) {
        warn("song details", e)
    } finally {
        ex.release()
    }
    if (rate <= 0 && s.dur > 0) rate = (s.size * 8000 / s.dur).toInt()
    return Facts(if (s.isFile) Tags.read(File(s.path)) else null, s.name.substringAfterLast('.', "").uppercase(), rate, hertz, !readLyrics(s).isEmpty)
}

@Composable
private fun InfoSheet(a: Acts, s: Song, onClose: () -> Unit) = Sheet(onClose) {
    val close = LocalClose.current
    val f by produceState<Facts?>(null, s) { value = withContext(Io.disk) { facts(s) } }
    val plays by Store.plays.collectAsStateWithLifecycle()
    Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Thumb(s.thumb(), Modifier.size(84.dp), 84.dp, S.shapeCard, Kind.AUDIO)
        Column(Modifier.weight(1f)) {
            Txt(s.title, style = T.head, lines = 2, align = nameAlign)
            Txt(artistText(s), color = C.dim, lines = 2, align = nameAlign)
        }
    }
    val comma = tr("، ", ", ")
    Fact(tr("آلبوم", "Album"), s.album)
    Fact(tr("هنرمند آلبوم", "Album artist"), s.albumArtist.takeIf { it != s.artist } ?: "")
    Fact(tr("سال", "Year"), if (s.year > 0) Fmt.digits(s.year.toString()) else "")
    Fact(tr("سبک", "Genre"), s.genre)
    Fact(tr("شماره در آلبوم", "Track"), if (s.track % 1000 > 0) Fmt.num(s.track % 1000) else "")
    Fact(tr("مدت", "Length"), if (s.dur > 0) Fmt.time(s.dur.toLong()) else "")
    Fact(
        tr("کیفیت", "Quality"),
        f?.let { x ->
            listOfNotNull(
                x.format.ifEmpty { null }, if (x.rate > 0) tr("${Fmt.num(x.rate / 1000)} کیلوبیت", "${x.rate / 1000} kbps") else null,
                if (x.hertz > 0) tr("${Fmt.digits(khz(x.hertz))} کیلوهرتز", "${khz(x.hertz)} kHz") else null,
            ).joinToString(comma).let { t -> if (Fmt.fa) "\u2067$t\u2069" else t }
        } ?: "",
    )
    Fact(tr("متن آهنگ", "Lyrics"), if (f?.lyrics == true) tr("دارد", "Yes") else "")
    Fact(tr("بار پخش", "Plays"), plays[s.path]?.let { Fmt.num(it.count) } ?: "")
    Fact(tr("اندازه", "Size"), if (s.size > 0) Fmt.size(s.size) else "")
    Fact(tr("افزوده شده", "Added"), if (s.added > 0) Fmt.dateTime(s.added) else "")
    if (s.isFile) {
        Fact(tr("نشانی", "Path"), s.path, true)
        Buttons { Btn(tr("نمایش در فایل‌ها", "Show in files"), { close(); a.files(s) }, Modifier.weight(1f), Ic.folder, BtnKind.SOFT) }
    }
}

private fun khz(hz: Int) = (hz / 100).let { if (it % 10 == 0) "${it / 10}" else "${it / 10}" + (if (Fmt.fa) "٫" else ".") + "${it % 10}" }

/** One line of the details; a tap copies it. Lines without a value are left out. */
@Composable
private fun Fact(name: String, value: String, path: Boolean = false) {
    val ctx = LocalContext.current
    AnimatedVisibility(value.isNotEmpty(), enter = M.growIn, exit = M.growOut) {
        Row(
            Modifier.fillMaxWidth().tap(S.small, .012f) {
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(name, value.trim('\u2067', '\u2069')))
                if (Build.VERSION.SDK_INT < 33) Toaster.show(tr("کپی شد", "Copied"))
            }.heightIn(min = 38.dp).padding(horizontal = 20.dp, vertical = 5.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            Txt(name, Modifier.weight(.36f), T.body, C.dim)
            Txt(if (path) pathText(value) else value, Modifier.weight(.64f), T.body, lines = 4, align = nameAlign, ltr = path)
        }
    }
}

/** Picks songs for a list: search on top, tap to mark, one button. */
@Composable
fun PickSheet(list: Playlist, onClose: () -> Unit) = Sheet(onClose, tr("افزودن آهنگ", "Add songs"), scroll = false) {
    val all by Library.songs.collectAsStateWithLifecycle()
    val close = LocalClose.current
    val query = rememberTextFieldState()
    val picked = remember { Selection<String>() }
    val have = remember { list.paths.toHashSet() }
    val normed by produceState<List<Pair<Song, String>>?>(null, all) {
        value = withContext(Dispatchers.Default) { all.orEmpty().filter { it.path !in have }.map { it to SearchText.norm(it.title + " " + it.artist + " " + it.album) } }
    }
    val hits by remember { derivedStateOf { val q = SearchText.Query(query.text.toString()); normed.orEmpty().filter { q.isEmpty || q.matches(it.second) }.map { it.first } } }
    Field(query, tr("جستجو", "Search"), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), Ic.search)
    LazyColumn(Modifier.weight(1f)) {
        items(hits, { it.id }, { 0 }) { s -> SongRow(s, Modifier.animateItem(), selecting = true, selected = s.path in picked) { picked.toggle(s.path) } }
        if (all != null && normed?.isEmpty() == true) item("no") { Empty(Ic.music, tr("آهنگ دیگری نیست", "No more songs")) }
        else if (hits.isEmpty() && !normed.isNullOrEmpty()) item("none") { Empty(Ic.search, tr("آهنگی پیدا نشد", "No songs found")) }
    }
    Buttons {
        Btn(tr("انصراف", "Cancel"), close, Modifier.weight(1f), kind = BtnKind.SOFT)
        Btn(if (picked.count == 0) tr("افزودن", "Add") else tr("افزودن ${songsText(picked.count)}", "Add ${songsText(picked.count)}"), {
            val set = picked.toSet()
            Store.addToList(list.id, all.orEmpty().map { it.path }.filter { it in set })
            close()
        }, Modifier.weight(1f), enabled = picked.count > 0)
    }
}
