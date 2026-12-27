package com.sm.ganjeh

import androidx.compose.foundation.layout.absolutePadding
import com.sm.ganjeh.design.RAIL
import com.sm.ganjeh.design.Rail
import com.sm.ganjeh.design.lying
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Music
import com.sm.ganjeh.core.Out
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.Prefs
import com.sm.ganjeh.core.Song
import com.sm.ganjeh.core.Store
import com.sm.ganjeh.core.looseSong
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Dock
import com.sm.ganjeh.design.Go
import com.sm.ganjeh.design.LocalBackdrop
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.design.LocalOnScreen
import com.sm.ganjeh.design.LocalPalette
import com.sm.ganjeh.design.Clashes
import com.sm.ganjeh.design.Deleting
import com.sm.ganjeh.design.Palette
import com.sm.ganjeh.design.flowing
import com.sm.ganjeh.design.LocalShell
import com.sm.ganjeh.design.Over
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Pane
import com.sm.ganjeh.design.Shell
import com.sm.ganjeh.design.Tint
import com.sm.ganjeh.design.ToastStrip
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.backdrop
import com.sm.ganjeh.design.panePalette
import com.sm.ganjeh.design.rememberBackdrop
import com.sm.ganjeh.design.tell
import com.sm.ganjeh.design.tr
import com.sm.ganjeh.files.FilesDoor
import com.sm.ganjeh.files.FilesPane
import com.sm.ganjeh.gallery.GalleryDoor
import com.sm.ganjeh.gallery.GalleryPane
import com.sm.ganjeh.gallery.PhotoViewer
import com.sm.ganjeh.music.MusicDoor
import com.sm.ganjeh.music.MusicPane
import com.sm.ganjeh.music.NowPlaying
import com.sm.ganjeh.music.WarmCover
import com.sm.ganjeh.video.VideoDoor
import com.sm.ganjeh.video.VideoPane
import com.sm.ganjeh.video.playerIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What lies over the panes. [over] = it was opened from the search, which waits under it. */
private class Viewing(val list: List<Pic>, val index: Int, val from: Rect?, val over: Boolean)

/** The frame of the app: four panes kept alive, the floating bars, and the pages over them. */
@Composable
fun Main(activity: MainActivity, first: Int) {
    var pane by rememberSaveable { mutableIntStateOf(first) }
    val alive = remember { mutableStateListOf(pane) }
    var viewing by remember { mutableStateOf<Viewing?>(null) }
    var playing by remember { mutableStateOf<Rect?>(null) }
    var search by rememberSaveable { mutableStateOf<String?>(null) }
    var seek by remember { mutableStateOf(Seek()) }
    var settings by rememberSaveable { mutableStateOf(false) }
    val shell = remember { Shell() }
    val back = rememberBackdrop()

    fun show(i: Int) {
        if (i !in alive) alive.add(i)
        if (i != pane) { shell.slim = 0f; shell.selection = null; shell.folder = null }
        pane = i
        Prefs.lastPane.value = i
    }

    val go = remember {
        object : Go {
            private fun away() { viewing = null; playing = null; search = null; settings = false }
            override fun open(path: String, among: List<String>, from: Rect?) {
                val name = path.substringAfterLast('/')
                // a folder can be called "photos.zip"
                if (File(path).isDirectory) { folder(path); return }
                when (Kinds.of(name)) {
                    Kind.IMAGE -> if (name.endsWith(".svg", true)) openWith(path) else Core.scope.launch {
                        val dir = path.substringBeforeLast('/')
                        val known = Index.byDir()[dir]?.associateBy { it.path } ?: emptyMap()
                        val want = among.filter { Kinds.of(it.substringAfterLast('/')) == Kind.IMAGE && !it.endsWith(".svg", true) }.ifEmpty { listOf(path) }
                        val list = want.map { known[it] ?: loosePic(it) }
                        val i = list.indexOfFirst { it.path == path }
                        withContext(Dispatchers.Main) { if (i < 0) photos(listOf(loosePic(path)), 0, from) else photos(list, i, from) }
                    }

                    Kind.AUDIO -> Core.scope.launch {
                        val list = songsOf(among.filter { Kinds.of(it.substringAfterLast('/')) == Kind.AUDIO }.ifEmpty { listOf(path) }, path.substringBeforeLast('/'))
                        withContext(Dispatchers.Main) { play(list, list.indexOfFirst { it.path == path }.coerceAtLeast(0)) }
                    }

                    Kind.VIDEO -> film(path, among.filter { Kinds.of(it.substringAfterLast('/')) == Kind.VIDEO }.dropWhile { it != path }.drop(1), from)
                    Kind.TEXT, Kind.SUBTITLE -> ask(path, FilesDoor.Ask.Kind.TEXT)
                    Kind.ZIP -> if (name.endsWith(".zip", true) || name.endsWith(".jar", true) || name.endsWith(".cbz", true)) ask(path, FilesDoor.Ask.Kind.ZIP) else openWith(path)
                    Kind.APK -> if (name.endsWith(".apk", true)) ask(path, FilesDoor.Ask.Kind.APK) else openWith(path)
                    Kind.PDF -> ask(path, FilesDoor.Ask.Kind.PDF)
                    Kind.FOLDER, Kind.DOC, Kind.OTHER -> openWith(path)
                }
            }

            private fun ask(path: String, k: FilesDoor.Ask.Kind) {
                val a = FilesDoor.Ask(path, null, k)
                if (search == null || k != FilesDoor.Ask.Kind.TEXT && k != FilesDoor.Ask.Kind.PDF) { files(a); return }
                // the reader of the Files pane lies over the search itself
                if (Pane.FILES !in alive) alive.add(Pane.FILES)
                viewing = null; playing = null; readerUp = true
                FilesDoor.ask = a
            }

            /** The Files pane for [a]. A search steps aside: Back on the first page of its result brings it back. */
            private fun files(a: FilesDoor.Ask) {
                val s = search
                if (s == null) { seek.parked = null; FilesDoor.ask = a } else seek.park(s, pane, a)
                readerUp = false
                away()
                show(Pane.FILES)
            }

            override fun folder(path: String, mark: String?) = files(FilesDoor.Ask(path, mark))
            override fun album(dir: String) { away(); GalleryDoor.album = dir; show(Pane.GALLERY) }
            override fun songs(dir: String) { away(); MusicDoor.folder = dir; show(Pane.MUSIC) }
            override fun films(dir: String) { away(); VideoDoor.folder = dir; show(Pane.VIDEO) }
            override fun photos(list: List<Pic>, index: Int, from: Rect?) { if (list.isNotEmpty()) { settings = false; viewing = Viewing(list, index, from, search != null) } }
            override fun play(songs: List<Song>, index: Int) = Music.play(songs, index)
            override fun nowPlaying(from: Rect?) { if (Music.now.value != null) playing = from ?: Rect.Zero }
            override fun film(uri: String, next: List<String>, from: Rect?, at: Long) {
                // the player grows out of the tile
                val grow = if (from == null || from.isEmpty) null
                else android.app.ActivityOptions.makeScaleUpAnimation(activity.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0), from.left.toInt(), from.top.toInt(), from.width.toInt(), from.height.toInt()).toBundle()
                activity.startActivity(playerIntent(activity, uri, next, at), grow)
            }
            override fun share(paths: List<String>) {
                Core.scope.launch {
                    // folders go out as the files in them
                    val files = paths.flatMap { p -> val f = File(p); if (f.isDirectory) f.walkTopDown().filter { it.isFile }.take(500).map { it.path }.toList() else listOf(p) }
                    withContext(Dispatchers.Main) { if (!Out.share(activity, files)) Toaster.show(tr("چیزی برای فرستادن نیست", "Nothing to share"), danger = true) }
                }
            }

            override fun openWith(path: String) { if (!Out.openWith(activity, path)) Toaster.show(tr("برنامه‌ای برای باز کردن آن نیست", "No app can open it"), danger = true) }
            override fun carry(paths: List<String>, move: Boolean?) = pickUp(paths, move)
            override fun trash(paths: List<String>, done: () -> Unit) = Deleting.files(paths, done)
            override fun search(inside: String?) { seek = Seek(); search = inside ?: "" }
            override fun settings() { settings = true }
        }
    }

    if (UPDATES) LaunchedEffect(Unit) { kotlinx.coroutines.delay(3000); lookForUpdate(activity) }

    LaunchedEffect(activity.asked) {
        val i = activity.asked ?: return@LaunchedEffect
        activity.asked = null
        answer(i, go, ::show)
    }

    // the smart search reads new photos whenever the app is open
    val sense by com.sm.ganjeh.gallery.Sense.on.flow.collectAsStateWithLifecycle()
    val photos by Index.pics.collectAsStateWithLifecycle()
    LaunchedEffect(sense, photos) { if (sense) photos?.let { com.sm.ganjeh.gallery.Sense.wake(activity, it) } }

    val now by Music.now.collectAsStateWithLifecycle()
    WarmCover(now?.song)
    val bad by Music.error.collectAsStateWithLifecycle()
    LaunchedEffect(bad) { bad?.let { Toaster.show(tr("«${it.title}» پخش نشد", "“${it.title}” could not be played"), danger = true); Music.errorSeen() } }

    CompositionLocalProvider(LocalShell provides shell, LocalBackdrop provides back, LocalGo provides go) {
        val covered = viewing != null || playing != null && now != null || search != null || settings
        val started = LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsStateWithLifecycle().value.isAtLeast(Lifecycle.State.STARTED)
        val turn = rememberTurn(pane)
        val glass = List(4) { flowing(panePalette(it)) }
        ParkedSearch(seek, pane, search, settings) { inside, from -> show(from); search = inside }
        Box(Modifier.fillMaxSize().goesOn { seek }) {
            val side = lying
            // the bar at the side is not part of the pages
            Box(Modifier.fillMaxSize().drawBehind { drawRect(lerp(glass[turn.from].bg, glass[turn.to].bg, turn.part.coerceIn(0f, 1f))) }.absolutePadding(right = if (side) RAIL else 0.dp)) { Panes(turn, glass, pane, alive, back, covered, started) }
            // the dock takes its colours from the same motion as the pages
            CompositionLocalProvider(LocalPalette provides Palette.mix(glass[turn.from], glass[turn.to], turn.part), LocalOnScreen provides (started && !covered)) {
                Dock(shell, pane, ::show, now, { go.nowPlaying(it.rect) }, { go.search(null) }, Modifier.align(Alignment.BottomCenter).absolutePadding(right = if (side) RAIL else 0.dp)) {
                    ToastStrip()
                    UpdateStrip()
                    OpStrip()
                    TrayStrip(pane)
                }
                if (side) Rail(shell, pane, ::show, now, { go.nowPlaying(it.rect) }, { go.search(null) }, Modifier.align(androidx.compose.ui.AbsoluteAlignment.CenterRight))
            }
        }
        search?.let { s -> Tint(panePalette(pane)) { SearchPage(s, seek) { search = null; readerUp = false; seek = Seek() } } }
        if (settings) Tint(panePalette(pane)) { SettingsPage(::show) { settings = false } }
        viewing?.let { v ->
            Tint(panePalette(Pane.GALLERY)) {
                val viewer = @Composable { PhotoViewer(v.list, v.index, v.from) { if (viewing === v) viewing = null } }
                if (v.over) Over(viewer) else viewer()
            }
        }
        playing?.let { r -> Tint(panePalette(Pane.MUSIC)) { NowPlaying(r.takeIf { it != Rect.Zero }) { playing = null } } }
        Tint(panePalette(if (viewing != null) Pane.GALLERY else pane)) { Clashes() }
    }
}

/** The change from one pane to another: pages, page colour and dock all read [part], so they move as one. */
@Stable
private class Turn(first: Int) {
    var from by mutableIntStateOf(first)
    var to by mutableIntStateOf(first)

    /** The change is decided but its motion has not begun: nothing may be drawn with the end of the last one. */
    var fresh by mutableStateOf(false)
    val t = Animatable(1f)
    val part get() = if (fresh) 0f else t.value

    /** The last change has as good as arrived. */
    val still by derivedStateOf { !fresh && (from == to || t.value > .985f) }
}

/** A change that comes while one is running waits for its end (a finger along the dock): pages never jump, and those in between are left out. */
@Composable
private fun rememberTurn(pane: Int): Turn {
    val s = remember { Turn(pane) }
    if (s.to != pane && s.still) { s.from = s.to; s.to = pane; s.fresh = true }
    LaunchedEffect(s.to) { if (s.from != s.to) { s.t.snapTo(0f); s.fresh = false; s.t.animateTo(1f, M.settle()); s.from = s.to } }
    return s
}

/** The panes stay alive once seen, so that switching is instant and nothing loses its place. Only the visible one is laid out on screen. */
@Composable
private fun Panes(turn: Turn, glass: List<Palette>, pane: Int, alive: List<Int>, back: com.sm.ganjeh.design.Backdrop, covered: Boolean, started: Boolean) {
    val from = turn.from
    val to = turn.to
    val one = glass[from]
    val two = glass[to]
    fun ground() = lerp(one.bg, two.bg, turn.part.coerceIn(0f, 1f))
    com.sm.ganjeh.design.Sides(two.bg)
    Box(Modifier.fillMaxSize().backdrop(back, ::ground).drawBehind { drawRect(ground()) }) {
        for (i in alive) key(i) {
            val on = i == to || i == from
            Box(
                Modifier.fillMaxSize().layout { m, c ->
                    val p = m.measure(c)
                    layout(p.width, p.height) {
                        if (on) p.placeWithLayer(0, 0, if (i == to) 1f else 0f) {
                            if (from != to) {
                                val v = turn.part
                                val dir = if (to > from) 1 else -1
                                val w = 56.dp.toPx() * dir
                                if (i == to) { alpha = (v * 1.4f - .2f).coerceIn(0f, 1f); translationX = w * (1f - v) } else { alpha = (1f - v * 1.8f).coerceIn(0f, 1f); translationX = -w * v }
                            }
                        }
                    }
                },
            ) {
                val active = i == pane && !covered
                // glass inside of the panes must not look at the layer it is part of (it would draw itself for ever)
                CompositionLocalProvider(LocalOnScreen provides (started && (on && !covered || readerUp && i == Pane.FILES)), LocalBackdrop provides null, LocalPalette provides glass[i]) {
                        when (i) {
                            Pane.FILES -> FilesPane(active)
                            Pane.GALLERY -> GalleryPane(active)
                            Pane.MUSIC -> MusicPane(active)
                            else -> VideoPane(active)
                        }
                }
            }
        }
    }
}

/** A photo that is not in the library (hidden folder, just made). */
fun loosePic(path: String): Pic {
    val f = File(path)
    return Pic(0, path.substringBeforeLast('/'), f.name, f.lastModified(), f.lastModified(), f.length(), 0, 0, if (Kinds.of(f.name) == Kind.VIDEO) 0 else -1, false)
}

/** The songs of these files; what the library does not know is played all the same. */
private fun songsOf(paths: List<String>, dir: String): List<Song> {
    val known = Index.songs.value?.filter { it.dir == dir }?.associateBy { it.path } ?: emptyMap()
    return paths.map { known[it] ?: looseSong(it, it.substringAfterLast('/').substringBeforeLast('.')) }
}

/** What the launcher, a notification or another app wants. */
private fun answer(i: Intent, go: Go, show: (Int) -> Unit) {
    when (i.action) {
        "com.sm.ganjeh.PANE" -> show(i.getIntExtra("pane", 0).coerceIn(0, 3))
        "com.sm.ganjeh.NOW" -> { show(Pane.MUSIC); go.nowPlaying(null) }
        Intent.ACTION_MAIN -> when {
            i.hasCategory(Intent.CATEGORY_APP_MUSIC) -> show(Pane.MUSIC)
            i.hasCategory(Intent.CATEGORY_APP_GALLERY) -> show(Pane.GALLERY)
            i.hasCategory(Intent.CATEGORY_APP_FILES) -> show(Pane.FILES)
        }

        Intent.ACTION_VIEW -> {
            val u = i.data ?: return
            Core.scope.launch {
                val path = realPath(u)
                val mime = i.type ?: Core.app.contentResolver.getType(u) ?: ""
                val sound = mime.startsWith("audio/") || mime == "application/ogg"
                // the song is known before the player is asked for: it opens only for a song that is there
                val song = if (!sound) emptyList() else if (path != null) songsOf(listOf(path), path.substringBeforeLast('/')) else listOf(looseSong(u.toString(), nameOf(u).substringBeforeLast('.')))
                withContext(Dispatchers.Main) {
                    when {
                        sound -> { go.play(song); show(Pane.MUSIC); go.nowPlaying(null) }
                        path != null -> go.open(path)
                        else -> keep(u)?.let { go.open(it) } ?: Toaster.show(tr("باز نشد", "It could not be opened"), danger = true)
                    }
                }
            }
        }
    }
}

private fun nameOf(u: Uri): String = runCatching {
    Core.app.contentResolver.query(u, arrayOf("_display_name"), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull() ?: u.lastPathSegment?.substringAfterLast('/') ?: "file"

/** The file behind a link from another app, when it is one we can reach. */
private fun realPath(u: Uri): String? {
    if (u.scheme == "file") return u.path
    val p = runCatching { Core.app.contentResolver.query(u, arrayOf("_data"), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
    if (p != null && File(p).canRead()) return p
    // the pointer to the open file tells the place even when the provider does not
    val q = runCatching { Core.app.contentResolver.openFileDescriptor(u, "r")?.use { android.system.Os.readlink("/proc/self/fd/${it.fd}") } }.getOrNull()
    return q?.takeIf { it.startsWith("/storage/") && File(it).canRead() }
}

/** A small thing from another app is copied to our cache so that it can be shown. */
private suspend fun keep(u: Uri): String? = withContext(Dispatchers.IO) {
    runCatching {
        val dir = File(Core.app.cacheDir, "opened").apply { deleteRecursively(); mkdirs() }
        val f = File(dir, nameOf(u).replace('/', '_'))
        Core.app.contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
        f.path
    }.onFailure { warn("open $u", it) }.getOrNull()
}
