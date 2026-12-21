package com.sm.ganjeh.music

import com.sm.ganjeh.core.Song
import com.sm.ganjeh.core.text.Encoding
import com.sm.ganjeh.core.text.SearchText
import java.net.URLDecoder

/** Playlists of other players: m3u and m3u8, with whole, relative or Windows paths, in any encoding. */
object M3u {
    class Read(val name: String, val songs: List<Song>, /** lines that match no song of the phone */ val missing: Int)

    /** The song lines and the name a file gives itself. Links are left out. */
    fun lines(text: String): Pair<String?, List<String>> {
        var name: String? = null
        val out = ArrayList<String>()
        for (raw in text.lineSequence()) {
            val l = raw.trim(' ', '\t', '\r', '\uFEFF')
            when {
                l.isEmpty() -> Unit
                l.startsWith("#PLAYLIST:", true) -> name = l.substring(10).trim().ifEmpty { null }
                l.startsWith("#") -> Unit
                l.startsWith("file://", true) -> out.add(runCatching { URLDecoder.decode(l.substring(7).replace("+", "%2B"), "UTF-8") }.getOrDefault(l.substring(7)))
                "://" in l -> Unit
                else -> out.add(l.replace('\\', '/'))
            }
        }
        return name to out
    }

    /** [file] = path of the list; [known] = every song of the phone. */
    fun read(bytes: ByteArray, file: String, known: Collection<Song>): Read {
        val (own, lines) = lines(Encoding.decode(bytes))
        val dir = file.substringBeforeLast('/')
        val byPath = HashMap<String, Song>(known.size * 2)
        val byName = HashMap<String, ArrayList<Song>>(known.size * 2)
        for (s in known) { byPath[s.path] = s; byName.getOrPut(SearchText.norm(s.name)) { ArrayList(1) }.add(s) }
        val found = LinkedHashSet<Song>()
        var missing = 0
        for (l in lines) {
            val s = byPath[plain(if (l.startsWith("/")) l else "$dir/$l")] ?: near(l, byName[SearchText.norm(l.substringAfterLast('/'))])
            if (s != null) found.add(s) else missing++
        }
        return Read(own ?: file.substringAfterLast('/').substringBeforeLast('.'), found.toList(), missing)
    }

    /** Another phone or a computer wrote the list: the file of the same name whose folders agree best. */
    private fun near(line: String, l: List<Song>?): Song? {
        if (l == null || l.size == 1) return l?.get(0)
        val want = line.split('/').map(SearchText::norm).asReversed()
        return l.maxBy { s -> s.path.split('/').asReversed().zip(want).takeWhile { (a, b) -> SearchText.norm(a) == b }.size }
    }

    /** Takes "." and ".." out of a path. */
    fun plain(path: String): String {
        val out = ArrayList<String>()
        for (p in path.split('/')) when (p) { "", "." -> Unit; ".." -> out.removeLastOrNull(); else -> out.add(p) }
        return out.joinToString("/", "/")
    }

    /** [path] as seen from the folder [dir]. */
    fun relative(dir: String, path: String): String {
        val a = dir.trim('/').split('/')
        val b = path.trim('/').split('/')
        var same = 0
        while (same < a.size && same < b.size - 1 && a[same] == b[same]) same++
        // other storage: only the whole path leads there
        if (same < 2) return path
        return "../".repeat(a.size - same) + b.drop(same).joinToString("/")
    }

    /** The text of a list that will lie in [dir]. */
    fun write(name: String, songs: List<Song>, dir: String): String = buildString {
        append("#EXTM3U\n#PLAYLIST:").append(name).append('\n')
        for (s in songs) {
            append("#EXTINF:").append(s.dur / 1000).append(',')
            if (s.artist.isNotEmpty()) append(s.artist).append(" - ")
            append(s.title).append('\n').append(relative(dir, s.path)).append('\n')
        }
    }
}
