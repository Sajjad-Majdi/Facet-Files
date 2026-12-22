package com.sm.ganjeh.video

import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.Watch
import com.sm.ganjeh.core.ops.NameOrder
import com.sm.ganjeh.core.text.CleanName
import com.sm.ganjeh.core.text.VideoNames

/** A film or an episode. */
class Film(@JvmField val pic: Pic, @JvmField val name: CleanName) {
    @JvmField val path: String = pic.path
    val title get() = name.title
}

/** All episodes of one name, in the order they are watched. */
class Show(@JvmField val key: String, @JvmField val title: String, @JvmField val parts: List<Film>) {
    val seasons: List<Int> = parts.map { it.name.season }.distinct()
    val newest = parts.maxOf { it.pic.time }
    val size get() = parts.sumOf { it.pic.size }
    val length get() = parts.sumOf { it.pic.dur.toLong() }
}

/** Short videos that are not films, kept apart so that they never bury the films. */
class Clips(@JvmField val kind: Int, @JvmField val list: List<Pic>)

class Folder(@JvmField val dir: String, @JvmField val list: List<Pic>) {
    val name get() = dir.substringAfterLast('/')
}

class Shelf(@JvmField val shows: List<Show>, @JvmField val films: List<Film>, @JvmField val clips: List<Clips>, @JvmField val folders: List<Folder>) {
    val isEmpty get() = shows.isEmpty() && films.isEmpty() && clips.isEmpty()
}

/** One card of "continue watching": a film with a place in it, or the episode that comes next. */
class Resume(@JvmField val film: Film, @JvmField val show: Show?, @JvmField val at: Long)

object Shelves {
    const val FILM = 0
    const val CAMERA = 1
    const val CHAT = 2
    const val SHORT = 3

    const val NEWEST = 0
    const val NAME = 1
    const val LENGTH = 2
    const val SIZE = 3
    // + 4 = turned round

    private const val LONG = 15 * 60_000
    private const val PART = 5 * 60_000
    private const val BIG = 150_000_000L

    private val chats = arrayOf(
        "/telegram", "/whatsapp", "/instagram", "/eitaa", "/rubika", "/bale", "/soroush", "/snapchat", "/twitter", "/tiktok", "/signal", "/messenger", "/viber", "/line/", "/discord",
    )

    /**
     * Where a video belongs. Length and folder decide first; the name (slow) is asked only when they do not. A short one is a film only when
     * its name says so without doubt: an episode with its season, or a year and a quality. A quality alone is on every clip that was downloaded.
     */
    fun place(p: Pic, name: () -> CleanName): Int {
        val d = p.dir.lowercase() + "/"
        if ("/dcim/" in d || "screen" in d && ("record" in d || "capture" in d)) return CAMERA
        if (p.dur >= LONG || p.dur == 0 && p.size > BIG) return FILM
        val n = name()
        if (n.episode >= 0 && (n.season > 0 || p.dur >= PART)) return FILM
        // the length is not known: the name is all there is
        if (p.dur == 0 && n.quality.isNotEmpty() && !isNumber(n.title)) return FILM
        if (chats.any { it in d }) return CHAT
        return if (n.quality.isNotEmpty() && n.year > 0 && p.dur >= PART) FILM else SHORT
    }

    private fun loose(p: Pic): Int { val d = p.dir.lowercase() + "/"; return if (chats.any { it in d }) CHAT else SHORT }

    /** Names already read; a change of the library reads only the new ones. */
    private val known = HashMap<String, CleanName>()

    @Synchronized
    fun name(p: Pic): CleanName = known.getOrPut(p.path) { VideoNames.clean(p.name, p.dir) }

    /** The number of a camera or messenger instead of a name: a date says more. */
    fun isNumber(title: String) = title.count { it.isDigit() } >= 6

    fun nameOf(path: String): CleanName = VideoNames.clean(path.substringAfterLast('/'), path.substringBeforeLast('/'))

    /** Builds the whole shelf. [all] = every photo and video, newest first. Slow for many files: call off the main thread. */
    fun build(all: List<Pic>, sort: Int = NEWEST): Shelf {
        val films = ArrayList<Film>()
        val clips = Array(4) { ArrayList<Pic>() }
        val dirs = LinkedHashMap<String, ArrayList<Pic>>()
        for (p in all) {
            if (!p.isVideo) continue
            dirs.getOrPut(p.dir) { ArrayList() }.add(p)
            val k = place(p) { name(p) }
            if (k == FILM) films.add(Film(p, name(p))) else clips[k].add(p)
        }
        val shows = ArrayList<Show>()
        val single = ArrayList<Film>()
        val groups = LinkedHashMap<String, ArrayList<Film>>()
        for (f in films) if (f.name.isEpisode) groups.getOrPut(f.name.groupKey) { ArrayList() }.add(f) else single.add(f)
        for ((k, l) in groups) if (l.size > 1 || l[0].name.season > 0) shows.add(Show(k, l.maxBy { it.pic.time }.title, l.sortedWith(order))) else for (f in l) {
            // one short video with some number at the end of its name is no episode of anything
            if (f.pic.dur in 1 until LONG && (f.name.year == 0 || f.name.quality.isEmpty())) clips[loose(f.pic)].add(f.pic) else single.add(f)
        }
        // they came in behind the others
        for (c in clips) c.sortByDescending { it.time }
        return Shelf(
            sortShows(shows, sort), sortFilms(single, sort), (CAMERA..SHORT).filter { clips[it].isNotEmpty() }.map { Clips(it, clips[it]) },
            sortFolders(dirs.map { Folder(it.key, it.value) }, sort),
        )
    }

    /** Season, then episode; specials without a season come first. */
    private val order = compareBy<Film>({ it.name.season }, { it.name.episode }, { it.pic.name })

    private fun <T> List<T>.turn(sort: Int) = if (sort and 4 != 0) asReversed() else this

    fun sortFilms(l: List<Film>, sort: Int) = when (sort and 3) {
        NAME -> l.sortedWith(compareBy(NameOrder) { it.title })
        LENGTH -> l.sortedByDescending { it.pic.dur }
        SIZE -> l.sortedByDescending { it.pic.size }
        else -> l.sortedByDescending { it.pic.time }
    }.turn(sort)

    private fun sortShows(l: List<Show>, sort: Int) = when (sort and 3) {
        NAME -> l.sortedWith(compareBy(NameOrder) { it.title })
        LENGTH -> l.sortedByDescending { it.length }
        SIZE -> l.sortedByDescending { it.size }
        else -> l.sortedByDescending { it.newest }
    }.turn(sort)

    /** [l] comes in the order of its newest video. */
    private fun sortFolders(l: List<Folder>, sort: Int) = when (sort and 3) {
        NAME -> l.sortedWith(compareBy(NameOrder) { it.name })
        LENGTH -> l.sortedByDescending { f -> f.list.sumOf { it.dur.toLong() } }
        SIZE -> l.sortedByDescending { f -> f.list.sumOf { it.size } }
        else -> l
    }.turn(sort)

    // ---- watching ----

    /** The place in a film is worth keeping. */
    fun begun(w: Watch?) = w != null && !w.finished && (w.pos >= 10_000 || w.part > .03f)

    /** The episode to watch now: the one that was left, else the one after the last finished. Null = all seen. */
    fun nextUp(parts: List<Film>, watched: Map<String, Watch>): Film? {
        var last = -1
        var at = 0L
        for (i in parts.indices) { val w = watched[parts[i].path] ?: continue; if (w.at > at && (w.finished || begun(w))) { at = w.at; last = i } }
        if (last < 0) return parts.firstOrNull()
        if (watched[parts[last].path]?.finished != true) return parts[last]
        for (i in last + 1 until parts.size) if (watched[parts[i].path]?.finished != true) return parts[i]
        return null
    }

    /** What stands in "continue watching", the last one first. */
    fun resume(shelf: Shelf, watched: Map<String, Watch>, limit: Int = 12): List<Resume> {
        if (watched.isEmpty()) return emptyList()
        val out = ArrayList<Resume>()
        for (s in shelf.shows) {
            val at = s.parts.maxOf { f -> watched[f.path]?.takeIf { it.finished || begun(it) }?.at ?: 0L }
            if (at > 0) nextUp(s.parts, watched)?.let { out.add(Resume(it, s, at)) }
        }
        for (f in shelf.films) { val w = watched[f.path]; if (begun(w)) out.add(Resume(f, null, w!!.at)) }
        out.sortByDescending { it.at }
        return if (out.size > limit) out.subList(0, limit) else out
    }

    /** The other episodes of the same show in one folder, in order; a single film stands alone. Names only. */
    fun siblings(path: String, names: List<String>): List<String> {
        val dir = path.substringBeforeLast('/')
        val me = VideoNames.clean(path.substringAfterLast('/'), dir)
        if (!me.isEpisode) return listOf(path)
        return names.map { it to VideoNames.clean(it, dir) }.filter { it.second.isEpisode && it.second.groupKey == me.groupKey }
            .sortedWith(compareBy({ it.second.season }, { it.second.episode }, { it.first })).map { "$dir/${it.first}" }.ifEmpty { listOf(path) }
    }
}
