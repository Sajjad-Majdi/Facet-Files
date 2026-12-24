package com.sm.ganjeh.files

import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.ops.NameOrder
import com.sm.ganjeh.core.ops.Names
import com.sm.ganjeh.core.ops.Reason
import com.sm.ganjeh.core.text.SearchText
import com.sm.ganjeh.core.ops.Entry as Disk

// Everything here is plain logic without Android or Compose, so that it can be tested on the JVM.

enum class By { NAME, DATE, SIZE, TYPE }

/** How a folder is shown. [level]: 0 = list, 1 = big tiles, 2 = small tiles. */
data class Way(val by: By = By.NAME, val down: Boolean = false, val level: Int = 0) {
    fun save() = "${by.ordinal} ${if (down) 1 else 0} $level"

    companion object {
        fun load(s: String?): Way? {
            val p = s?.split(' ')?.map { it.toIntOrNull() ?: return null } ?: return null
            return if (p.size == 3 && p[0] in By.entries.indices && p[2] in 0..2) Way(By.entries[p[0]], p[1] == 1, p[2]) else null
        }
    }
}

/** Folders first and always by name when there is nothing else to tell them apart; equal files by name. */
fun order(w: Way): Comparator<Disk> {
    val by: Comparator<Disk> = when (w.by) {
        By.NAME -> Comparator { a, b -> NameOrder.compare(a.name, b.name) }
        By.DATE -> Comparator { a, b -> a.modified.compareTo(b.modified) }
        By.SIZE -> Comparator { a, b -> a.size.compareTo(b.size) }
        By.TYPE -> Comparator { a, b ->
            val k = Kinds.of(a.name).compareTo(Kinds.of(b.name))
            if (k != 0 || a.isDir) k else a.ext.compareTo(b.ext)
        }
    }
    return Comparator { a, b ->
        if (a.isDir != b.isDir) if (a.isDir) -1 else 1
        else {
            val r = if (a.isDir && (w.by == By.TYPE || w.by == By.SIZE)) 0 else by.compare(a, b)
            if (r != 0) if (w.down) -r else r else NameOrder.compare(a.name, b.name)
        }
    }
}

class Crumb(val name: String, val path: String)

/** The folders above [path], from the volume down. Empty for the volume itself. */
fun crumbs(path: String, root: String, rootName: String): List<Crumb> {
    if (path.length <= root.length || !path.startsWith("$root/")) return emptyList()
    val out = arrayListOf(Crumb(rootName, root))
    var i = path.indexOf('/', root.length + 1)
    while (i > 0) {
        out += Crumb(path.substring(path.lastIndexOf('/', i - 1) + 1, i), path.substring(0, i))
        i = path.indexOf('/', i + 1)
    }
    return out
}

/** New names for many files at once. The part after the last dot always stays. */
object Batch {
    private val TOKEN = Regex("\\{([^{}]*)\\}")
    private val NAME = setOf("name", "\u0646\u0627\u0645")
    private val DATE = setOf("date", "\u062A\u0627\u0631\u06CC\u062E")

    /**
     * [pattern] is free text with tokens: `{name}` the old name, `{date}` the date of the file, `{001}` a number that starts there, with as
     * many digits. Persian words and digits work too, and the numbers come out in the digits of the token.
     */
    fun byPattern(pattern: String, items: List<Disk>, date: (Long) -> String): List<String> = items.mapIndexed { i, e ->
        val end = Names.stemEnd(e.name, e.isDir)
        TOKEN.replace(pattern) { m ->
            val t = m.groupValues[1].trim()
            when {
                t.lowercase() in NAME -> e.name.substring(0, end)
                t.lowercase() in DATE -> date(e.modified)
                else -> number(t, i) ?: m.value
            }
        }.trim().let { if (it.isEmpty()) "" else it + e.name.substring(end) }
    }

    fun byReplace(find: String, with: String, items: List<Disk>): List<String> = items.map { e ->
        val end = Names.stemEnd(e.name, e.isDir)
        // a name with nothing left stays empty (and is refused): the ending alone would make a hidden file
        if (find.isEmpty()) e.name else e.name.substring(0, end).replace(find, with, ignoreCase = true).trim().let { if (it.isEmpty()) "" else it + e.name.substring(end) }
    }

    private fun number(t: String, i: Int): String? {
        if (t.isEmpty() || t.length > 9) return null
        val zero = when (t[0]) { in '0'..'9' -> '0'; in '\u06F0'..'\u06F9' -> '\u06F0'; in '\u0660'..'\u0669' -> '\u0660'; else -> return null }
        var n = 0L
        for (c in t) { val d = c - zero; if (d !in 0..9) return null; n = n * 10 + d }
        val s = (n + i).toString().padStart(t.length, '0')
        return if (zero == '0') s else String(CharArray(s.length) { zero + (s[it] - '0') })
    }

    /** What is wrong with each new name, null = fine. [others] = names in the folder that stay, in small letters. */
    fun problems(names: List<String>, others: Set<String>, fat: Boolean): List<Reason?> {
        val seen = HashSet<String>()
        return names.map { n -> Names.problem(n, fat) ?: if (!seen.add(n.lowercase()) || n.lowercase() in others) Reason.NameTaken else null }
    }
}

/** The copy of a group of equal files that stays: the oldest with the shortest path. */
fun keeper(g: List<Disk>): Disk = g.minWith(compareBy({ it.modified }, { it.path.length }, { it.path }))

/** Every copy but the one that stays, in the order of the rows: a drag selects a stretch of this list. */
fun copiesInOrder(groups: List<List<Disk>>): List<String> = groups.flatMap { g -> val k = keeper(g); g.sortedByDescending { it === k }.filter { it !== k }.map { it.path } }

/**
 * A name on a block of the storage map: whole, without its ending, or its start and "…". Null when not even [least] letters fit.
 * The middle is never cut out: "str....ts" says nothing.
 */
fun mapLabel(name: String, isDir: Boolean, fits: (String) -> Boolean, least: Int = 3): String? {
    if (fits(name)) return name
    val stem = name.substring(0, Names.stemEnd(name, isDir)).trimStart('.')
    if (stem.length >= least && fits(stem)) return stem
    for (n in minOf(stem.length - 1, 60) downTo least) {
        if (stem[n - 1].isHighSurrogate()) continue
        val s = stem.substring(0, n).trimEnd(' ', '.', '_', '-', '(', '\u200C')
        if (s.length >= least && fits("$s\u2026")) return "$s\u2026"
    }
    return null
}

/**
 * Squarified treemap: fills the area with one rectangle per size, all as near to a square as possible. [sizes] go from big to small.
 * Gives left, top, right, bottom for each.
 */
fun squarify(sizes: LongArray, x: Float, y: Float, w: Float, h: Float): FloatArray {
    val out = FloatArray(sizes.size * 4)
    var l = x.toDouble()
    var t = y.toDouble()
    var ww = w.toDouble()
    var hh = h.toDouble()
    var left = 0.0
    for (s in sizes) left += s
    var i = 0
    while (i < sizes.size) {
        val short = minOf(ww, hh)
        if (left <= 0.0 || short <= 0.0) { while (i < sizes.size) { put(out, i++, l, t, l, t) }; break }
        val k = ww * hh / left
        // a row takes more blocks as long as its worst block gets better
        var sum = 0.0
        var worst = Double.MAX_VALUE
        var j = i
        while (j < sizes.size) {
            val s = sum + sizes[j] * k
            if (s <= 0.0) { j++; continue }
            val big = sizes[i] * k
            val small = (sizes[j] * k).coerceAtLeast(1e-9)
            val now = maxOf(short * short * big / (s * s), s * s / (short * short * small))
            if (now > worst) break
            worst = now
            sum = s
            j++
        }
        val thick = if (short > 0) sum / short else 0.0
        var p = 0.0
        for (n in i until j) {
            val len = if (thick > 0) sizes[n] * k / thick else 0.0
            if (ww >= hh) put(out, n, l, t + p, l + thick, t + p + len) else put(out, n, l + p, t, l + p + len, t + thick)
            p += len
            left -= sizes[n]
        }
        if (ww >= hh) { l += thick; ww -= thick } else { t += thick; hh -= thick }
        i = j
    }
    return out
}

private fun put(o: FloatArray, i: Int, l: Double, t: Double, r: Double, b: Double) {
    o[i * 4] = l.toFloat(); o[i * 4 + 1] = t.toFloat(); o[i * 4 + 2] = r.toFloat(); o[i * 4 + 3] = b.toFloat()
}

/**
 * Cuts a text into pieces of whole lines, each small enough to be laid out while scrolling. Gives the start of every piece and, last, the
 * length of the text. A line longer than [hard] is cut at a space.
 */
fun pieces(text: String, soft: Int = 600, hard: Int = 2000): IntArray {
    var out = IntArray(64)
    var n = 0
    fun add(i: Int) { if (n == out.size) out = out.copyOf(n * 2); out[n++] = i }
    var start = 0
    add(0)
    var lines = 0
    var i = 0
    while (i < text.length) {
        if (text[i] == '\n') lines++
        val len = i + 1 - start
        if (text[i] == '\n' && (len >= soft || lines >= 12)) { start = i + 1; lines = 0; if (start < text.length) add(start) } else if (len >= hard) {
            var c = i
            while (c > start + hard / 2 && !text[c].isWhitespace()) c--
            if (c <= start + hard / 2) c = i
            if (text[c].isHighSurrogate()) c--
            start = c + 1
            lines = 0
            i = c
            if (start < text.length) add(start)
        }
        i++
    }
    add(text.length)
    return out.copyOf(n)
}

/** Finds a word everywhere in a long text, with the same letter rules as every search of the app. */
class Finding(private val text: String) {
    private val folded: String
    private val at: IntArray

    init {
        val table = CharArray(0x10000)
        val known = BooleanArray(0x10000)
        val b = StringBuilder(text.length)
        val a = IntArray(text.length)
        for (i in text.indices) {
            val c = text[i]
            if (!known[c.code]) {
                known[c.code] = true
                table[c.code] = if (c.isWhitespace()) ' ' else SearchText.norm(c.toString()).firstOrNull() ?: DROP
            }
            val f = table[c.code]
            if (f == DROP || f == ' ' && b.isNotEmpty() && b[b.length - 1] == ' ') continue
            a[b.length] = i
            b.append(f)
        }
        folded = b.toString()
        at = a
    }

    /** Start and end of every hit, one after the other. */
    fun all(query: String): IntArray {
        val q = SearchText.norm(query)
        if (q.isEmpty()) return IntArray(0)
        var out = IntArray(32)
        var n = 0
        var i = folded.indexOf(q)
        while (i >= 0) {
            if (n == out.size) out = out.copyOf(n * 2)
            out[n++] = at[i]
            out[n++] = at[i + q.length - 1] + 1
            i = folded.indexOf(q, i + q.length)
        }
        return out.copyOf(n)
    }

    private companion object { const val DROP = '\u0000' }
}

/** The last index whose value in [starts] is not above [at]. */
fun pieceOf(starts: IntArray, at: Int): Int {
    val i = java.util.Arrays.binarySearch(starts, 0, starts.size - 1, at)
    return (if (i >= 0) i else -i - 2).coerceAtLeast(0)
}

/** Android keeps these to the apps themselves; nobody else may look. */
fun isClosed(path: String, root: String): Boolean {
    if (!path.startsWith(root, true)) return false
    val rel = path.substring(root.length).lowercase()
    return CLOSED.any { rel == it || rel.startsWith("$it/") }
}

private val CLOSED = arrayOf("/android/data", "/android/obb")

/** The folders Android makes itself, right under a storage. */
private val STANDARD = setOf("alarms", "android", "audiobooks", "dcim", "documents", "download", "movies", "music", "notifications", "pictures", "podcasts", "recordings", "ringtones")

/** A storage, a folder of Android itself or the trash: it is never deleted, renamed or moved. */
fun isKept(path: String, root: String): Boolean {
    if (path == root) return true
    if (!path.startsWith("$root/")) return false
    val rel = path.substring(root.length + 1).lowercase()
    return rel in STANDARD || rel == ".ganjeh-trash" || rel == "android/data" || rel == "android/obb" || rel == "android/media"
}

private val LEAD = listOf("download", "documents", "dcim", "pictures", "movies", "music", "recordings")
private val QUIET = setOf("alarms", "android", "audiobooks", "notifications", "podcasts", "recordings", "ringtones")

/**
 * The folders of the first page. First: the main ones of the phone in a fixed order, then every other one as given.
 * Second: the empty ones that only Android uses, by name. They wait behind one row. [empty] is asked for those only.
 */
fun <T> homeOrder(folders: List<T>, name: (T) -> String, empty: (T) -> Boolean): Pair<List<T>, List<T>> {
    val quiet = folders.filter { name(it).lowercase() in QUIET && empty(it) }.sortedBy { name(it).lowercase() }
    val left = folders.filter { it !in quiet }
    val lead = LEAD.mapNotNull { n -> left.find { name(it).lowercase() == n } }
    return lead + left.filter { it !in lead } to quiet
}

/** Little space is left: under 1 GB, or under a twentieth of a small storage. */
fun lowSpace(free: Long, total: Long): Boolean = total > 0 && (free < 1_000_000_000L || free < minOf(total / 20, 5_000_000_000L))

private val HELPERS = setOf("lrc", "srt", "ass", "ssa", "vtt", "sub", "idx", "sup", "smi", "cue", "nfo", "nomedia", "tmp", "part", "crdownload", "ini")

/** A file that only serves another one: lyrics, subtitles, marks of the system. */
fun isHelper(name: String): Boolean = name.startsWith('.') || name.substringAfterLast('.', "").lowercase() in HELPERS || name.equals("Thumbs.db", true)

/** It lies in a hidden or cache folder below [root] (or is hidden itself): no business of the clean-up. */
fun isJunk(path: String, root: String): Boolean {
    if (path.length <= root.length) return false
    val inside = path.substring(root.length + 1)
    if (inside.startsWith('.') || "/." in inside) return true
    val all = "${path.lowercase()}/"
    return "/android/data/" in all || "/android/obb/" in all || "/android/media/" in all && "/cache/" in all.substringAfter("/android/media/")
}

/** The parts of a band (they add up to 1): one that is there but too thin to be seen gets [min], the large ones give the room. */
fun widen(parts: FloatArray, min: Float): FloatArray {
    var small = 0
    var big = 0f
    for (p in parts) if (p > 0f) if (p < min) small++ else big += p
    if (small == 0 || big <= 0f) return parts
    val k = (1f - small * min) / big
    return FloatArray(parts.size) { val p = parts[it]; if (p <= 0f) 0f else if (p < min) min else p * k }
}

/** A folder as people say it: the storage first, then each folder under it, in the order of the reading. */
fun wayText(dir: String, root: String, rootName: String, rtl: Boolean): String {
    val mark = if (rtl) "\u200F" else "\u200E"
    val names = listOf(rootName) + dir.removePrefix(root).split('/').filter { it.isNotEmpty() }
    // ">" turns by itself where the text runs from the right
    return names.joinToString(" $mark> ", mark) { "\u2068$it\u2069" }
}
