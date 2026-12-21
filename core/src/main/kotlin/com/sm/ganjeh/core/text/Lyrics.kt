package com.sm.ganjeh.core.text

import java.io.File

/**
 * Lyrics of one song. Synced: [times] holds the start of each line in ms, sorted. Plain: [times] is empty.
 * A line may hold a line break (two texts with the same time, such as a translation). An empty line is a pause.
 */
class Lyrics internal constructor(
    val times: IntArray,
    val lines: Array<String>,
    private val wordTimes: Array<IntArray?>?,
    private val wordStarts: Array<IntArray?>?,
) {
    val synced get() = times.isNotEmpty()
    val isEmpty get() = lines.isEmpty()

    /** The line that is sung at [ms], or -1 before the first one (and always for plain lyrics). */
    fun lineAt(ms: Long): Int = lastAtOrBefore(times, ms)

    /** How many characters of [line] are sung at [ms] (enhanced LRC), or -1 when the line has no word stamps. */
    fun sungUntil(line: Int, ms: Long): Int {
        val t = wordTimes?.getOrNull(line) ?: return -1
        val i = lastAtOrBefore(t, ms) + 1
        return if (i == 0) 0 else if (i < t.size) wordStarts!![line]!![i] else lines[line].length
    }

    override fun toString() = lines.joinToString("\n")

    companion object {
        val EMPTY = Lyrics(IntArray(0), emptyArray(), null, null)
        private val HEADER = Regex("^\\[(?:(?:ar|ti|al|au|by|re|ve|la|id|length|tool|lang|encoding) *:|#).*", RegexOption.IGNORE_CASE)

        fun parse(text: String): Lyrics {
            val p = Stamps(text)
            val found = ArrayList<Line>()
            val plain = ArrayList<String>()
            var offset = 0
            var from = 0
            while (from <= text.length) {
                var to = from
                while (to < text.length && text[to] != '\n' && text[to] != '\r') to++
                var i = skipBlank(text, from, to)
                val first = p.read(i, to, '[', ']')
                if (first >= 0) {
                    val at = found.size
                    var t = first
                    while (t >= 0) {
                        found.add(Line(t, found.size))
                        i = skipBlank(text, p.next, to)
                        t = p.read(i, to, '[', ']')
                    }
                    words(p, text, i, to, found[at])
                    for (k in at + 1 until found.size) found[k].copyOf(found[at])
                } else if (i < to) {
                    val s = text.substring(i, to).trimEnd()
                    if (s.startsWith("[offset", ignoreCase = true)) offset = offsetOf(s)
                    else if (s[0] == '[' && HEADER.matches(s)) Unit
                    else if (found.isNotEmpty()) found.last().run { this.text = if (this.text.isEmpty()) s else this.text + "\n" + s }
                    else plain.add(s)
                } else if (plain.isNotEmpty() && plain.last().isNotEmpty()) plain.add("")
                from = if (to + 1 < text.length && text[to] == '\r' && text[to + 1] == '\n') to + 2 else to + 1
            }
            if (found.isEmpty()) {
                while (plain.isNotEmpty() && plain.last().isEmpty()) plain.removeAt(plain.size - 1)
                return if (plain.isEmpty()) EMPTY else Lyrics(IntArray(0), plain.toTypedArray(), null, null)
            }
            return build(found, offset)
        }

        fun parse(bytes: ByteArray): Lyrics = parse(Encoding.decode(bytes))

        /** Lines with their times, for lyrics stored in tags. */
        internal fun of(times: List<Int>, texts: List<String>): Lyrics =
            if (times.isEmpty()) EMPTY else build(ArrayList(times.indices.map { Line(times[it], it).apply { text = texts[it] } }), 0)

        /** The .lrc file of a song: same name, any case, beside it or in a folder "Lyrics". */
        fun find(songPath: String): File? {
            val song = File(songPath)
            val dir = song.parentFile ?: return null
            val base = song.name.substringBeforeLast('.')
            File(dir, "$base.lrc").let { if (it.isFile) return it }
            File(dir, "Lyrics/$base.lrc").let { if (it.isFile) return it }
            val name = dir.list()?.firstOrNull {
                it.length > 4 && it.endsWith(".lrc", true) && (it.length == base.length + 4 && it.startsWith(base, true) || it.length == song.name.length + 4 && it.startsWith(song.name, true))
            } ?: return null
            return File(dir, name)
        }

        private class Line(var time: Int, val order: Int) {
            var text = ""
            var wordTimes: IntArray? = null
            var wordStarts: IntArray? = null
            fun copyOf(o: Line) {
                text = o.text; wordStarts = o.wordStarts
                wordTimes = o.wordTimes?.let { w -> IntArray(w.size) { w[it] - o.time + time } }
            }
        }

        private fun build(found: ArrayList<Line>, offset: Int): Lyrics {
            found.sortWith { a, b -> if (a.time != b.time) a.time.compareTo(b.time) else a.order - b.order }
            val out = ArrayList<Line>(found.size)
            for (l in found) {
                val last = out.lastOrNull()
                if (last != null && last.time == l.time) {
                    if (last.text.isEmpty()) out[out.size - 1] = l
                    else if (l.text.isNotEmpty() && l.text != last.text) last.text += "\n" + l.text
                } else out.add(l)
            }
            val hasWords = out.any { it.wordTimes != null }
            return Lyrics(
                IntArray(out.size) { maxOf(0, out[it].time - offset) }, Array(out.size) { out[it].text },
                if (hasWords) Array(out.size) { i -> out[i].wordTimes?.let { w -> IntArray(w.size) { maxOf(0, w[it] - offset) } } } else null,
                if (hasWords) Array(out.size) { out[it].wordStarts } else null)
        }

        /** The text of a line; `<mm:ss.xx>` or a second `[mm:ss.xx]` inside it are word stamps. */
        private fun words(p: Stamps, s: String, from: Int, to: Int, line: Line) {
            var has = false
            for (k in from until to) if (s[k] == '<' || s[k] == '[') { has = true; break }
            if (!has) { line.text = s.substring(from, to).trim(); return }
            val b = StringBuilder()
            val times = ArrayList<Int>(); val starts = ArrayList<Int>()
            var i = from
            while (i < to) {
                val c = s[i]
                val t = if (c == '<') p.read(i, to, '<', '>') else if (c == '[') p.read(i, to, '[', ']') else -1
                if (t >= 0) {
                    times.add(t); starts.add(b.length)
                    i = p.next
                } else {
                    // One space at most where a stamp stood between two spaces.
                    if (!(c == ' ' && (b.isEmpty() || b[b.length - 1] == ' '))) b.append(c)
                    i++
                }
            }
            line.text = b.trimEnd().toString()
            if (times.isNotEmpty()) {
                line.wordTimes = times.toIntArray()
                line.wordStarts = IntArray(starts.size) { minOf(starts[it], line.text.length) }
            }
        }

        private fun offsetOf(s: String): Int =
            s.substringAfter(':', "").trim(' ', ']', '+').toIntOrNull()?.takeIf { it in -600_000..600_000 } ?: 0

        private fun skipBlank(s: String, from: Int, to: Int): Int {
            var i = from
            while (i < to && (s[i] <= ' ' || s[i] == '\uFEFF' || s[i] in '\u200E'..'\u200F' || s[i] in '\u202A'..'\u202E')) i++
            return i
        }

        internal fun lastAtOrBefore(a: IntArray, ms: Long): Int {
            var lo = 0; var hi = a.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (a[mid] <= ms) lo = mid + 1 else hi = mid - 1
            }
            return hi
        }
    }
}

/** Reads `[mm:ss.xx]` stamps. [next] is the place after the last one that was read. */
private class Stamps(private val s: String) {
    var next = 0

    fun read(at: Int, end: Int, open: Char, close: Char): Int {
        if (at >= end || s[at] != open) return -1
        var i = at + 1
        val min = number(i, end); if (digits !in 1..4) return -1
        i += digits
        if (i >= end || s[i] != ':') return -1
        i++
        val sec = number(i, end); if (digits !in 1..2) return -1
        i += digits
        var ms = 0
        if (i < end && (s[i] == '.' || s[i] == ':' || s[i] == ',')) {
            i++
            val f = number(i, end)
            ms = when (digits) { 0 -> 0; 1 -> f * 100; 2 -> f * 10; 3 -> f; else -> return -1 }
            i += digits
        }
        while (i < end && s[i] == ' ') i++
        if (i >= end || s[i] != close) return -1
        next = i + 1
        return (min * 60 + sec) * 1000 + ms
    }

    private var digits = 0
    private fun number(from: Int, end: Int): Int {
        var v = 0; var i = from
        while (i < end && i - from < 6) { val d = Character.digit(s[i], 10); if (d < 0) break; v = v * 10 + d; i++ }
        digits = i - from
        return v
    }
}
