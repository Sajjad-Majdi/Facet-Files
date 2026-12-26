package com.sm.ganjeh.gallery

import androidx.compose.runtime.snapshotFlow
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.Pref
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.Jalali
import com.sm.ganjeh.design.Lang
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.util.TimeZone

/** Settings of the gallery. Lists of folders are kept as lines. */
internal object Marks {
    private val four = Pref("gallery.level", Level.DAY)
    private val seven = Pref("gallery.wall", -1)

    /** The level the wall was left in. A version with four levels may have written it. */
    var level: Int
        get() = seven.value.let { if (it < 0) Level.ofOld(four.value) else it.coerceAtMost(Level.LAST) }
        set(v) { seven.value = v }
    val hidden = Pref("gallery.hidden", "")
    val pinned = Pref("gallery.pinned", "")

    /** albums made here that hold nothing yet */
    val made = Pref("gallery.made", "")

    /** how many pictures lay in the trash when it was last counted */
    val binned = Pref("gallery.binned", 0)

    fun list(p: Pref<String>) = p.value.split('\n').filter { it.isNotEmpty() }
    fun has(p: Pref<String>, dir: String) = dir in list(p)
    fun set(p: Pref<String>, dir: String, on: Boolean) {
        val l = list(p) - dir
        p.value = (if (on) l + dir else l).joinToString("\n")
    }
}

/** [key]: a folder path, or one of the names in [Albums]. */
internal class Album(val key: String, val name: String, val pics: List<Pic>, val hidden: Boolean = false, val pinned: Boolean = false) {
    val isDir get() = key.startsWith("/")

    /** The newest ones that have a picture (a film without a length is a broken one). */
    val covers: List<Pic> = pics.asSequence().filter { it.dur != 0 && it.size > 0 }.take(5).toList().ifEmpty { pics.take(1) }
    override fun equals(other: Any?) = other is Album && other.key == key && other.name == name && other.pics == pics && other.hidden == hidden && other.pinned == pinned
    override fun hashCode() = key.hashCode()
}

/** The pictures of this day, some years ago. */
internal class Memory(val years: Int, val pics: List<Pic>)

/** Everything the pane shows, made off the main thread. */
internal class Library(
    /** all pictures but those of hidden albums */
    val all: List<Pic>,
    /** the camera and the pinned ones */
    val big: List<Album>,
    val rest: List<Album>,
    val hidden: List<Album>,
    /** the screenshot folders: one card stands for all of them, but each can be opened and filled */
    val screens: List<Album>,
    val favourites: Album,
    val videos: Album,
    val shots: Album,
    val memories: List<Memory>,
    /** photos with a face, and photos of documents: found by [Finds] */
    val faces: Album = Album(Albums.FACES, "", emptyList()),
    val docs: Album = Album(Albums.DOCS, "", emptyList()),
) {
    fun album(key: String): Album? = when (key) {
        Albums.FAV -> favourites
        Albums.VIDEOS -> videos
        Albums.SHOTS -> shots
        Albums.FACES -> faces
        Albums.DOCS -> docs
        else -> places.find { it.key == key }
    }

    /** All folders a picture can be put into, the camera first. */
    val places by lazy { big + rest + screens + hidden }
}

internal object Albums {
    const val FAV = "*fav"
    const val VIDEOS = "*videos"
    const val SHOTS = "*shots"
    const val FACES = "*faces"
    const val DOCS = "*docs"
    /** the photos and videos in the trash */
    const val BIN = "*bin"

    /** Paths that are on their way to the trash or to another folder: left out at once, before the phone's database knows. */
    val leaving = MutableStateFlow<Set<String>>(emptySet())

    /** null = not read yet */
    val library: StateFlow<Library?> by lazy {
        val found = Finds.found.distinctUntilChanged { a, b -> a.faces == b.faces && a.docs == b.docs }
        combine(Index.pics.filterNotNull(), combine(Marks.hidden.flow, Marks.pinned.flow, Marks.made.flow) { _, _, _ -> }, snapshotFlow { Lang.fa }, leaving, found) { pics, _, _, gone, f -> make(pics, gone, f) }
            .flowOn(Dispatchers.Default).stateIn(Core.scope, SharingStarted.WhileSubscribed(5000), null)
    }

    private fun isCamera(dir: String) = dir.endsWith("/DCIM/Camera")
    internal fun isShots(dir: String) = dir.substringAfterLast('/').let { it.equals("Screenshots", true) || it.equals("Screenshot", true) }

    fun name(dir: String): String = when {
        // a restored page asks before the library is read
        dir == FAV -> tr("پسندیده‌ها", "Favourites")
        dir == VIDEOS -> tr("ویدیوها", "Videos")
        dir == SHOTS -> tr("اسکرین‌شات‌ها", "Screenshots")
        dir == FACES -> tr("افراد", "People")
        dir == DOCS -> tr("مدارک", "Documents")
        isCamera(dir) -> tr("دوربین", "Camera")
        isShots(dir) -> tr("اسکرین‌شات‌ها", "Screenshots")
        dir.endsWith("/Download") -> tr("دانلودها", "Downloads")
        dir == ROOT -> tr("حافظه گوشی", "Phone storage")
        else -> dir.substringAfterLast('/')
    }

    private const val ROOT = "/storage/emulated/0"

    private fun make(pics: List<Pic>, gone: Set<String>, found: Kept): Library {
        val seen = if (gone.isEmpty()) pics else pics.filter { it.path !in gone }
        val hid = Marks.list(Marks.hidden).toHashSet()
        val pins = Marks.list(Marks.pinned)
        val dirs = if (gone.isEmpty()) Index.byDir() else seen.groupBy { it.dir }
        val made = Marks.list(Marks.made).filter { it !in dirs }
        val all = if (hid.isEmpty()) seen else seen.filter { it.dir !in hid }
        val albums = (dirs.map { (d, l) -> Album(d, name(d), l, d in hid, d in pins) } + made.map { Album(it, name(it), emptyList(), it in hid, it in pins) })
            .sortedByDescending { it.pics.firstOrNull()?.time ?: Long.MAX_VALUE }
        val (off, on) = albums.partition { it.hidden }
        val big = on.filter { isCamera(it.key) } + pins.mapNotNull { p -> on.find { it.key == p && !isCamera(p) } }
        val shots = seen.filter { isShots(it.dir) && it.dir !in hid }
        val (screens, rest) = on.filter { it !in big }.partition { isShots(it.key) }
        return Library(
            all, big, rest, off, screens,
            Album(FAV, tr("پسندیده‌ها", "Favourites"), seen.filter { it.fav }), Album(VIDEOS, tr("ویدیوها", "Videos"), all.filter { it.isVideo }),
            Album(SHOTS, tr("اسکرین‌شات‌ها", "Screenshots"), shots),
            memories(all),
            Album(FACES, tr("افراد", "People"), all.filter { it.id in found.faces }), Album(DOCS, tr("مدارک", "Documents"), all.filter { it.id in found.docs }),
        )
    }

    /** Same day and month in earlier years, by the calendar of the app. */
    private fun memories(all: List<Pic>): List<Memory> {
        val zone = TimeZone.getDefault()
        val today = Fmt.dateOf(Fmt.epochDay(System.currentTimeMillis(), zone))
        val out = LinkedHashMap<Int, ArrayList<Pic>>()
        var last = Int.MIN_VALUE
        var years = 0
        for (p in all) {
            val day = Fmt.epochDay(p.time, zone)
            if (day != last) {
                last = day
                val d = Fmt.dateOf(day)
                years = if (Jalali.month(d) == Jalali.month(today) && Jalali.day(d) == Jalali.day(today)) Jalali.year(today) - Jalali.year(d) else 0
            }
            if (years > 0) out.getOrPut(years) { ArrayList() }.add(p)
        }
        return out.map { Memory(it.key, it.value) }
    }
}
