package com.sm.ganjeh.music

import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Pref
import com.sm.ganjeh.core.Song
import com.sm.ganjeh.core.ops.NameOrder
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.SearchText
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/** Songs of an album, by disc and track. */
class Album(val key: String, val title: String, val artist: String, val year: Int, val songs: List<Song>) {
    val added = songs.maxOf { it.added }
}

/** [key] "" = songs without an artist. [albums] = how many albums hold their songs. */
class Artist(val key: String, val name: String, val songs: List<Song>, val albums: Int)

class SongFolder(val dir: String, val songs: List<Song>) {
    val name get() = dir.substringAfterLast('/')
    val added = songs.maxOf { it.added }
}

/** The library as the pane shows it. [songs] newest first; [hidden] = short sounds that are kept out. */
class Lib(val songs: List<Song>, val albums: List<Album>, val artists: List<Artist>, val folders: List<SongFolder>, val hidden: Int, all: List<Song> = songs) {
    /** the short sounds too: a playlist can hold them */
    val byPath: Map<String, Song> by lazy { HashMap<String, Song>(all.size * 2).also { m -> for (s in all) m[s.path] = s } }
    val byAlbum: Map<String, Album> by lazy { albums.associateBy { it.key } }
    val byArtist: Map<String, Artist> by lazy { artists.associateBy { it.key } }
}

enum class By { NAME, ARTIST, ADDED, LENGTH, YEAR, COUNT }

/** A sort order that is remembered: kind * 2 + (1 when turned round). */
class SortPref(name: String, val choices: List<By>) {
    val pref = Pref("music.sort.$name", choices[0].ordinal * 2)
    fun by(v: Int) = By.entries.getOrNull(v / 2)?.takeIf { it in choices } ?: choices[0]
    fun turned(v: Int) = v and 1 != 0

    /** The same choice again turns the order round. */
    fun pick(b: By) { pref.value = if (by(pref.value) == b) pref.value xor 1 else b.ordinal * 2 }
}

object Library {
    /** Show ringtones, voice notes and other short sounds too. */
    val short = Pref("music.short", false)
    val songSort = SortPref("songs", listOf(By.NAME, By.ARTIST, By.ADDED, By.LENGTH))
    val albumSort = SortPref("albums", listOf(By.NAME, By.ARTIST, By.YEAR, By.ADDED))
    val artistSort = SortPref("artists", listOf(By.NAME, By.COUNT))
    val folderSort = SortPref("folders", listOf(By.NAME, By.COUNT, By.ADDED))

    private fun <T> Flow<T>.keep(): StateFlow<T?> = flowOn(Dispatchers.Default).stateIn(Core.scope, SharingStarted.Lazily, null)

    /** null = not read yet */
    val lib: StateFlow<Lib?> = combine(Index.songs.filterNotNull(), short.flow, ::build).keep()
    val songs = combine(lib.filterNotNull(), songSort.pref.flow) { l, v -> sortSongs(l.songs, songSort.by(v), songSort.turned(v)) }.keep()
    val albums = combine(lib.filterNotNull(), albumSort.pref.flow) { l, v -> sortAlbums(l.albums, albumSort.by(v), albumSort.turned(v)) }.keep()
    val artists = combine(lib.filterNotNull(), artistSort.pref.flow) { l, v -> sortArtists(l.artists, artistSort.by(v), artistSort.turned(v)) }.keep()
    val folders = combine(lib.filterNotNull(), folderSort.pref.flow) { l, v -> sortFolders(l.folders, folderSort.by(v), folderSort.turned(v)) }.keep()
}

private val VOICE = Regex("/(whatsapp voice notes|voice ?notes?|voice ?recorder|recordings?|call ?recordings?|sound_?recorder|ringtones|notifications|alarms)(/|$)", RegexOption.IGNORE_CASE)

/** Music, not a ringtone, a voice note or a sound of an app. */
fun isMusic(s: Song) = !s.other && (s.dur == 0 || s.dur >= 30_000) && !VOICE.containsMatchIn(s.dir)

private val FEAT = Regex("\\s*(?:;|،|\\s(?:feat|ft|featuring)\\.?\\s)\\s*", RegexOption.IGNORE_CASE)

/** "A feat. B; C" → A, B, C */
fun artistsOf(s: String): List<String> = if (s.isEmpty()) emptyList() else s.split(FEAT).map { it.trim(' ', '(', ')', '[', ']') }.filter { it.isNotEmpty() }.distinct()

val byDisc: Comparator<Song> = Comparator { a, b ->
    val t = (if (a.track > 0) a.track else Int.MAX_VALUE).compareTo(if (b.track > 0) b.track else Int.MAX_VALUE)
    if (t != 0) t else NameOrder.compare(a.name, b.name)
}

fun build(all: List<Song>, short: Boolean): Lib {
    val songs = if (short) all else all.filter(::isMusic)
    val norms = HashMap<String, String>()
    fun norm(s: String) = norms.getOrPut(s) { SearchText.norm(s) }

    val albums = LinkedHashMap<String, ArrayList<Song>>()
    val albumKey = HashMap<Song, String>()
    for (s in songs) {
        // a song without an album gets the name of its folder from the system: that is no album
        if (s.album.isEmpty() || s.track == 0 && s.albumArtist.isEmpty() && s.album == s.dir.substringAfterLast('/')) continue
        val k = norm(s.album) + "|" + if (s.albumArtist.isNotEmpty()) norm(s.albumArtist) else s.dir
        albumKey[s] = k
        albums.getOrPut(k) { ArrayList() }.add(s)
    }
    val artists = LinkedHashMap<String, ArrayList<Song>>()
    val names = HashMap<String, String>()
    for (s in songs) {
        // two spellings of one name in the same tag are one artist: a song stands only once in its list
        val ks = artistsOf(s.artist).mapNotNull { a -> norm(a).ifEmpty { null }?.let { it to a } }.distinctBy { it.first }
        if (ks.isEmpty()) artists.getOrPut("") { ArrayList() }.add(s)
        for ((k, a) in ks) { names.putIfAbsent(k, a); artists.getOrPut(k) { ArrayList() }.add(s) }
    }
    return Lib(
        songs,
        albums.map { (k, l) ->
            l.sortWith(byDisc)
            val f = l[0]
            Album(k, f.album, f.albumArtist.ifEmpty { if (l.all { it.artist == f.artist }) f.artist else "" }, l.maxOf { it.year }, l)
        },
        artists.map { (k, l) ->
            l.sortWith { a, b -> NameOrder.compare(a.title, b.title) }
            Artist(k, names[k] ?: "", l, l.mapNotNullTo(HashSet()) { albumKey[it] }.size)
        },
        songs.groupBy { it.dir }.map { (d, l) -> SongFolder(d, l.sortedWith { a, b -> NameOrder.compare(a.name, b.name) }) },
        if (short) 0 else all.size - songs.size,
        all,
    )
}

private fun <T> List<T>.ordered(turned: Boolean, c: Comparator<T>): List<T> = sortedWith(if (turned) c.reversed() else c)

/** Names first compare as people read them; things without a name go last, whatever the direction. */
private inline fun <T> byName(crossinline f: (T) -> String): Comparator<T> = Comparator { a, b -> NameOrder.compare(f(a), f(b)) }

fun sortSongs(l: List<Song>, by: By, turned: Boolean): List<Song> {
    val name = byName<Song> { it.title }
    return when (by) {
        By.ARTIST -> { val (with, without) = l.partition { it.artist.isNotEmpty() }; with.ordered(turned, byName<Song> { it.artist }.then(name)) + without.sortedWith(name) }
        By.ADDED -> l.ordered(turned, compareByDescending { it.added })
        By.LENGTH -> l.ordered(turned, compareByDescending { it.dur })
        else -> l.ordered(turned, name)
    }
}

fun sortAlbums(l: List<Album>, by: By, turned: Boolean): List<Album> {
    val name = byName<Album> { it.title }
    return when (by) {
        By.ARTIST -> { val (with, without) = l.partition { it.artist.isNotEmpty() }; with.ordered(turned, byName<Album> { it.artist }.then(compareBy { it.year }).then(name)) + without.sortedWith(name) }
        By.YEAR -> { val (with, without) = l.partition { it.year > 0 }; with.ordered(turned, compareByDescending<Album> { it.year }.then(name)) + without.sortedWith(name) }
        By.ADDED -> l.ordered(turned, compareByDescending { it.added })
        else -> l.ordered(turned, name)
    }
}

fun sortArtists(l: List<Artist>, by: By, turned: Boolean): List<Artist> {
    val (with, without) = l.partition { it.key.isNotEmpty() }
    val name = byName<Artist> { it.name }
    return with.ordered(turned, if (by == By.COUNT) compareByDescending<Artist> { it.songs.size }.then(name) else name) + without
}

fun sortFolders(l: List<SongFolder>, by: By, turned: Boolean): List<SongFolder> {
    val name = byName<SongFolder> { it.name }
    return when (by) {
        By.COUNT -> l.ordered(turned, compareByDescending<SongFolder> { it.songs.size }.then(name))
        By.ADDED -> l.ordered(turned, compareByDescending { it.added })
        else -> l.ordered(turned, name)
    }
}

/** The letter a name stands under in the scrubber: Persian and Latin letters, "#" for digits, "•" for the rest. */
fun letterOf(s: String): String {
    for (c in s) {
        if (c.isDigit()) return "#"
        if (!c.isLetter() || c == '\u0640') continue
        return when (c) {
            'آ' -> "آ"
            'أ', 'إ', 'ٱ', 'ء' -> "ا"
            else -> { val n = SearchText.norm(c.toString()); if (n.isEmpty()) continue else n.uppercase() }
        }
    }
    return "•"
}

/** What the bubble of the scrubber says at a song. */
fun songLabel(s: Song, by: By, now: Long): String = when (by) {
    By.ARTIST -> letterOf(s.artist)
    By.ADDED -> Fmt.monthTitle(s.added, now)
    By.LENGTH -> Fmt.time(s.dur.toLong())
    else -> letterOf(s.title)
}

// ---- words ----

/** A name inside of a sentence keeps its own direction. */
fun name(s: String) = "\u2068$s\u2069"

fun songsText(n: Int) = tr("${Fmt.num(n)} آهنگ", if (n == 1) "1 song" else "${Fmt.num(n)} songs")
fun albumsText(n: Int) = tr("${Fmt.num(n)} آلبوم", if (n == 1) "1 album" else "${Fmt.num(n)} albums")

/** ۱۲ آهنگ، ۴۸ دقیقه */
fun sumText(l: List<Song>): String {
    val min = (l.sumOf { it.dur.toLong() } / 60_000).toInt()
    val h = min / 60
    val m = min % 60
    val t = when {
        min == 0 -> return songsText(l.size)
        h == 0 -> tr("${Fmt.num(m)} دقیقه", "${Fmt.num(m)} min")
        m == 0 || h > 9 -> tr("${Fmt.num(h)} ساعت", "${Fmt.num(h)} h")
        else -> tr("${Fmt.num(h)} ساعت و ${Fmt.num(m)} دقیقه", "${Fmt.num(h)} h ${Fmt.num(m)} min")
    }
    return songsText(l.size) + tr("، ", ", ") + t
}

fun artistText(s: Song) = s.artist.ifEmpty { tr("هنرمند ناشناس", "Unknown artist") }
fun sortText(b: By) = when (b) {
    By.NAME -> tr("نام", "Name")
    By.ARTIST -> tr("هنرمند", "Artist")
    By.ADDED -> tr("تاریخ", "Date")
    By.LENGTH -> tr("مدت", "Length")
    By.YEAR -> tr("سال", "Year")
    By.COUNT -> tr("تعداد آهنگ", "Songs")
}
