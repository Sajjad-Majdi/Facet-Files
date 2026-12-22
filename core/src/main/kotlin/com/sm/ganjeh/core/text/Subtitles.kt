package com.sm.ganjeh.core.text

import java.io.File

/** Bold, italic or coloured part of a cue. [color] is ARGB, 0 for the normal colour. */
class SubSpan(val from: Int, val to: Int, val bold: Boolean, val italic: Boolean, val color: Int)

/** All cues of a subtitle, sorted by start. Times are ms. A cue shows from start until just before end. */
class SubTrack internal constructor(
    val start: IntArray,
    val end: IntArray,
    val text: Array<String>,
    private val styles: Array<Array<SubSpan>?>,
    private val tops: BooleanArray,
) {
    val size get() = start.size
    val isEmpty get() = start.isEmpty()

    /** The latest end of cues 0..i: lets the search stop early. */
    private val reach = IntArray(end.size).also { r -> var m = 0; for (i in end.indices) { m = maxOf(m, end[i]); r[i] = m } }
    private val folded by lazy(LazyThreadSafetyMode.PUBLICATION) { Array(text.size) { SearchText.norm(text[it]) } }

    fun spans(i: Int): Array<SubSpan> = styles[i] ?: NO_SPANS
    /** The cue belongs to the top of the picture. */
    fun isTop(i: Int) = tops[i]

    /** The cues to show at [ms], in order. O(log n). */
    fun cuesAt(ms: Long): IntArray {
        val last = Lyrics.lastAtOrBefore(start, ms)
        var n = 0
        var i = last
        while (i >= 0 && reach[i] > ms) { if (end[i] > ms) n++; i-- }
        if (n == 0) return NONE
        val out = IntArray(n)
        i = last
        while (n > 0) { if (end[i] > ms) out[--n] = i; i-- }
        return out
    }

    /** When the picture changes next after [ms], or -1. Nothing has to be checked before that. */
    fun nextChange(ms: Long): Long {
        val last = Lyrics.lastAtOrBefore(start, ms)
        var next = if (last + 1 < size) start[last + 1].toLong() else Long.MAX_VALUE
        var i = last
        while (i >= 0 && reach[i] > ms) { if (end[i] > ms) next = minOf(next, end[i].toLong()); i-- }
        return if (next == Long.MAX_VALUE) -1 else next
    }

    /** The cues that hold [query] (letter variants, case and half-spaces do not matter). */
    fun search(query: String): IntArray {
        val q = SearchText.Query(query)
        if (q.isEmpty) return NONE
        val f = folded
        return f.indices.filter { q.matches(f[it]) }.toIntArray()
    }

    /** All cues later (or earlier, when negative) by [ms]. */
    fun shift(ms: Long) = moved { it + ms }

    /** For a film with another frame rate: all times multiplied. */
    fun scale(factor: Double) = moved { Math.round(it * factor) }

    /** Shifted so that cue [cueIndex] starts at [ms]. */
    fun syncTo(cueIndex: Int, ms: Long) = shift(ms - start[cueIndex])

    /** The same lines at other times (ms); those without a length are left out. */
    fun retimed(from: IntArray, to: IntArray): SubTrack {
        val o = text.indices.filter { to[it] > from[it] }.sortedBy { from[it] }
        return SubTrack(IntArray(o.size) { from[o[it]] }, IntArray(o.size) { to[o[it]] }, Array(o.size) { text[o[it]] }, Array(o.size) { styles[o[it]] }, BooleanArray(o.size) { tops[o[it]] })
    }

    private inline fun moved(f: (Long) -> Long): SubTrack {
        val s = IntArray(size) { f(start[it].toLong()).coerceIn(MIN, MAX).toInt() }
        val e = IntArray(size) { f(end[it].toLong()).coerceIn(MIN, MAX).toInt() }
        return SubTrack(s, e, text, styles, tops)
    }

    companion object {
        val EMPTY = SubTrack(IntArray(0), IntArray(0), emptyArray(), emptyArray(), BooleanArray(0))
        private val NONE = IntArray(0)
        private val NO_SPANS = emptyArray<SubSpan>()
        // Cues shifted before 0 keep their time, so that shifting back loses nothing.
        private const val MIN = -1_000_000_000L
        private const val MAX = 2_000_000_000L
    }
}

/** A subtitle file that may belong to a film. [lang] is "fa", "en", "ar" or null. Higher [score] fits better. */
class SubFile(val file: File, val lang: String?, val score: Int)

object Subtitles {
    /** Reads SRT, VTT, ASS/SSA or MicroDVD. The content decides, not the name. [fps] is for .sub files that do not say it. */
    fun parse(name: String, bytes: ByteArray, fps: Double = 0.0): SubTrack {
        if (bytes.isEmpty() || bytes.size > 3 && bytes[0] == 0.toByte() && bytes[1] == 0.toByte() && bytes[2] == 1.toByte()) return SubTrack.EMPTY // VobSub
        return parse(name, Encoding.decode(bytes), fps)
    }

    fun parse(name: String, text: String, fps: Double = 0.0): SubTrack {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val first = lines.firstOrNull { it.isNotBlank() }?.trim() ?: return SubTrack.EMPTY
        val cues = when {
            first.startsWith("WEBVTT") -> timed(lines, true)
            MICRO.find(first) != null -> micro(lines, fps)
            first.startsWith("[Script Info]", true) || lines.any { it.startsWith("Dialogue:") } -> ass(lines)
            else -> timed(lines, name.endsWith(".vtt", true))
        }
        return build(cues)
    }

    private class Cue(var start: Int, var end: Int, val text: String, val spans: List<SubSpan>, val top: Boolean)

    // ---- SRT, VTT ----

    private fun timed(lines: List<String>, vtt: Boolean): List<Cue> {
        val at = ArrayList<Int>(); val times = ArrayList<Clock>()
        for (i in lines.indices) if (lines[i].indexOf('>') > 0) Clock.line(lines[i])?.let { at.add(i); times.add(it) }
        var numbered = 0
        for (i in at) if (i > 0 && isNumber(lines[i - 1])) numbered++
        val hasNumbers = numbered * 2 >= at.size
        val cues = ArrayList<Cue>(at.size)
        val b = StringBuilder()
        for (c in at.indices) {
            val from = at[c] + 1
            var to = if (c + 1 < at.size) at[c + 1] else lines.size
            if (c + 1 < at.size && hasNumbers && to > from && isNumber(lines[to - 1])) to--
            b.setLength(0)
            for (i in from until to) {
                if (lines[i].isBlank()) { if (vtt && b.isNotEmpty()) break else continue }
                if (b.isNotEmpty()) b.append('\n')
                b.append(lines[i])
            }
            val m = Markup(false).run { read(b.toString()); this }
            val t = times[c]
            cues.add(Cue(t.start, t.end, m.out.toString(), m.done(), m.top || t.top))
        }
        return cues
    }

    private fun isNumber(s: String): Boolean {
        var n = 0
        for (c in s) if (c.isDigit()) n++ else if (c > ' ' && c != '\uFEFF' && c !in '\u200E'..'\u200F' && c !in '\u202A'..'\u202E') return false
        return n in 1..6
    }

    /** One line with two times. */
    private class Clock(val start: Int, val end: Int, val top: Boolean) {
        companion object {
            private val TOP = Regex("line:(-?[0-9]+)(?:\\.[0-9]+)?(%?)")

            fun line(s: String): Clock? {
                val arrow = s.indexOf('>')
                var l = arrow
                while (l > 0 && (s[l - 1] == '-' || s[l - 1] == '–' || s[l - 1] == '—' || s[l - 1] == ' ')) l--
                if (l == arrow) return null
                val from = time(s, 0, l)
                if (from < 0) return null
                val to = time(s, arrow + 1, s.length)
                if (to < 0) return null
                val m = if (s.indexOf("line:", arrow) > 0) TOP.find(s, arrow) else null
                val v = m?.groupValues?.get(1)?.toIntOrNull()
                return Clock(from, to, v != null && (if (m.groupValues[2] == "%") v < 40 else v in 0..5))
            }

            /** h:mm:ss,mmm with every usual mistake: spaces, a dot for the comma, a colon before the ms, no hours, few digits. */
            fun time(s: String, from: Int, to: Int): Int {
                val v = IntArray(4); var n = 0; var ms = 0
                var i = from
                while (i < to && !s[i].isDigit()) { if (s[i].isLetter()) return -1; i++ }
                var fraction = false
                while (i < to) {
                    var x = 0; val a = i
                    while (i < to && s[i].isDigit()) { if (i - a < 7) x = x * 10 + Character.digit(s[i], 10); i++ }
                    val digits = i - a
                    if (digits == 0) break
                    if (fraction || n == 3) { ms = when (digits) { 1 -> x * 100; 2 -> x * 10; 3 -> x; else -> { repeat(minOf(digits, 7) - 3) { x /= 10 }; x } }; break }
                    v[n++] = x
                    var j = i
                    while (j < to && s[j] == ' ') j++
                    if (j >= to || s[j] != ':' && s[j] != ',' && s[j] != '.') break
                    fraction = s[j] != ':'
                    j++
                    while (j < to && s[j] == ' ') j++
                    i = j
                }
                if (n < 2) return -1
                val h = if (n == 3) v[0] else 0
                val sec = h * 3600L + v[n - 2] * 60L + v[n - 1]
                return if (sec > 360_000) -1 else (sec * 1000).toInt() + ms
            }
        }
    }

    // ---- ASS, SSA ----

    private class Style(val bold: Boolean, val italic: Boolean, val color: Int, val top: Boolean)

    private fun ass(lines: List<String>): List<Cue> {
        val styles = HashMap<String, Style>()
        val cues = ArrayList<Cue>()
        val last = HashMap<String, Cue>()
        var styleFormat = "Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment".fields()
        var format = "Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text".fields()
        var old = false
        var inEvents = false
        for (l in lines) {
            when {
                l.startsWith("[") -> { inEvents = l.startsWith("[Events", true); if (l.startsWith("[V4 Styles", true)) old = true }
                l.startsWith("Format:", true) -> if (inEvents) format = l.substring(7).fields() else styleFormat = l.substring(7).fields()
                l.startsWith("Style:", true) -> {
                    val v = l.substring(6).split(',').map { it.trim() }
                    fun get(name: String) = v.getOrNull(styleFormat.indexOf(name)) ?: ""
                    val align = get("alignment").toIntOrNull() ?: 2
                    styles[get("name").trimStart('*').lowercase()] = Style(
                        get("bold").let { it == "-1" || it == "1" }, get("italic").let { it == "-1" || it == "1" },
                        assColor(get("primarycolour")), if (old) align in 5..7 else align in 7..9)
                }
                l.startsWith("Dialogue:", true) -> {
                    val v = l.substring(9).split(",", limit = format.size)
                    if (v.size < format.size) continue
                    fun get(name: String) = v.getOrNull(format.indexOf(name))?.trim() ?: ""
                    val from = Clock.time(get("start"), 0, get("start").length); val to = Clock.time(get("end"), 0, get("end").length)
                    if (from < 0 || to <= from) continue
                    val style = styles[get("style").trimStart('*').lowercase()] ?: styles["default"]
                    val m = Markup(true, style)
                    m.read(v.last())
                    val text = m.out.toString()
                    if (text.isBlank()) continue
                    // Effects write one line as many short cues, or on several layers: they are one cue here.
                    val before = last[text]
                    if (before != null && before.top == m.top && from <= before.end + 20 && to >= before.start - 20) {
                        before.start = minOf(before.start, from); before.end = maxOf(before.end, to)
                    } else Cue(from, to, text, m.done(), m.top).let { cues.add(it); last[text] = it }
                }
            }
        }
        return cues
    }

    private fun String.fields() = split(',').map { it.trim().lowercase() }

    /** &HAABBGGRR, &HBBGGRR& or a decimal number (SSA). White is the normal colour. */
    internal fun assColor(s: String): Int {
        val v = s.trim(' ', '&', 'H', 'h')
        val n = (if (s.indexOf('H') >= 0 || s.indexOf('h') >= 0) v.toLongOrNull(16) else v.toLongOrNull()) ?: return 0
        val c = n.toInt() and 0xFFFFFF
        return color(c and 255 shl 16 or (c and 0xFF00) or (c shr 16))
    }

    internal fun color(rgb: Int) = if (rgb and 0xFFFFFF == 0xFFFFFF) 0 else rgb or 0xFF000000.toInt()

    // ---- MicroDVD ----

    private val MICRO = Regex("^\\{([0-9]+)\\}\\{([0-9]*)\\}(.*)$")
    private val MICRO_TAG = Regex("\\{([a-zA-Z]):([^\\}]*)\\}")

    private fun micro(lines: List<String>, fps: Double): List<Cue> {
        var rate = if (fps in 5.0..130.0) fps else 23.976
        val cues = ArrayList<Cue>()
        for (l in lines) {
            val m = MICRO.find(l.trim()) ?: continue
            val a = m.groupValues[1].toIntOrNull() ?: continue
            val e = m.groupValues[2].toIntOrNull() ?: 0
            val body = m.groupValues[3]
            if (cues.isEmpty() && a <= 1 && e <= 1) { body.trim().replace(',', '.').toDoubleOrNull()?.let { if (it in 5.0..130.0) { rate = it; continue } } }
            var bold = false; var italic = false; var color = 0
            val text = MICRO_TAG.replace(body) {
                val v = it.groupValues[2]
                when (it.groupValues[1].lowercase()) {
                    "y" -> { if (v.contains('b', true)) bold = true; if (v.contains('i', true)) italic = true }
                    "c" -> color = assColor("&H" + v.trim('$'))
                }
                ""
            }.split('|').joinToString("\n") { if (it.startsWith("/")) { italic = true; it.substring(1) } else it }
            val k = Markup(false, Style(bold, italic, color, false))
            k.read(text)
            cues.add(Cue((a * 1000L / rate).coerceAtMost(3.6e8).toInt(), (e * 1000L / rate).coerceAtMost(3.6e8).toInt(), k.out.toString(), k.done(), k.top))
        }
        return cues
    }

    // ---- Text of one cue ----

    /** Takes the tags out of a text and remembers what they said. */
    private class Markup(private val ass: Boolean, private val base: Style? = null) {
        val out = StringBuilder()
        var top = base?.top ?: false
        private val spans = ArrayList<SubSpan>(0)
        private var bold = base?.bold ?: false
        private var italic = base?.italic ?: false
        private var color = base?.color ?: 0
        private var drawing = false
        private var from = 0
        private val colors = ArrayList<Int>(0)

        fun done(): List<SubSpan> { flush(); return spans }

        private fun flush() {
            if (out.length > from && (bold || italic || color != 0)) spans.add(SubSpan(from, out.length, bold, italic, color))
            from = out.length
        }

        private fun put(c: Char) {
            when {
                drawing -> Unit
                c == '\u200E' || c == '\u200F' || c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069' || c == '\uFEFF' -> Unit
                c == '\t' || c == '\u00A0' -> out.append(' ')
                else -> out.append(c)
            }
        }

        fun read(s: String) {
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '{') {
                    val e = s.indexOf('}', i)
                    if (e > i && (ass || e > i + 1 && s[i + 1] == '\\')) { override(s, i + 1, e); i = e + 1; continue }
                } else if (c == '<' && !ass) {
                    val e = s.indexOf('>', i)
                    if (e > i && tag(s, i + 1, e)) { i = e + 1; continue }
                } else if (c == '\\' && i + 1 < s.length) {
                    val d = s[i + 1]
                    if (d == 'N' || d == 'n') { put('\n'); i += 2; continue }
                    if (d == 'h') { put(' '); i += 2; continue }
                } else if (c == '&' && !ass) {
                    val e = s.indexOf(';', i)
                    if (e in i + 2..i + 8) entity(s.substring(i + 1, e))?.let { if (it.code != 0) put(it); i = e + 1 }
                    if (i > e && e > 0) continue
                }
                put(c); i++
            }
        }

        private fun entity(n: String): Char? = when (n) {
            "amp" -> '&'; "lt" -> '<'; "gt" -> '>'; "quot" -> '"'; "apos" -> '\''; "nbsp" -> ' '; "zwnj" -> '\u200C'
            "lrm", "rlm" -> '\u0000'
            "laquo" -> '«'; "raquo" -> '»'; "hellip" -> '…'; "ndash" -> '–'; "mdash" -> '—'
            else -> if (n[0] != '#' || n.length < 2) null else (if (n[1] == 'x' || n[1] == 'X') n.substring(2).toIntOrNull(16) else n.substring(1).toIntOrNull())
                ?.takeIf { it in 32..0xFFFF && it !in 0xD800..0xDFFF }?.toChar()
        }

        /** `<i>`, `</font>`, `<c.yellow>` … False when it is not a tag but text, such as "<3". */
        private fun tag(s: String, a: Int, e: Int): Boolean {
            var i = a
            while (i < e && s[i] == ' ') i++
            val close = i < e && s[i] == '/'
            if (close) i++
            while (i < e && s[i] == ' ') i++
            val n = i
            while (i < e && s[i].isLetterOrDigit() && s[i].code < 128) i++
            when (s.substring(n, i).lowercase()) {
                "i", "em" -> if (s[e - 1] != '/') { flush(); italic = !close || base?.italic == true }
                "b", "strong" -> if (s[e - 1] != '/') { flush(); bold = !close || base?.bold == true }
                "font" -> {
                    flush()
                    if (close) color = if (colors.isEmpty()) base?.color ?: 0 else colors.removeAt(colors.size - 1)
                    else { colors.add(color); htmlColor(s.substring(i, e))?.let { color = it } }
                }
                "c" -> {
                    flush()
                    if (close) color = if (colors.isEmpty()) 0 else colors.removeAt(colors.size - 1)
                    else { colors.add(color); s.substring(i, e).split('.').firstNotNullOfOrNull { NAMES[it.trim().lowercase()] }?.let { color = color(it) } }
                }
                "br" -> put('\n')
                "u", "s", "v", "lang", "ruby", "rt", "span", "p", "div" -> Unit
                "" -> return false
                else -> return s[n].isDigit() && s.indexOf(':', n) in n until e // <00:00:01.000>
            }
            return true
        }

        private fun htmlColor(s: String): Int? {
            var i = s.indexOf("color", ignoreCase = true)
            if (i < 0) return null
            i = s.indexOf('=', i)
            if (i < 0) return null
            val v = s.substring(i + 1).trim().trimStart('"', '\'', '#', ' ').takeWhile { it.isLetterOrDigit() }.lowercase()
            val named = NAMES[v]
            return if (named != null) color(named) else if (v.length in 6..8) v.take(6).toIntOrNull(16)?.let { color(it) } else null
        }

        /** ASS override block. Only italic, bold, colour, place and drawing count; the rest is dropped. */
        private fun override(s: String, a: Int, e: Int) {
            var i = a
            while (i < e) {
                if (s[i] != '\\') { i++; continue }
                val n = ++i
                var depth = 0
                while (i < e && (s[i] != '\\' || depth > 0)) { if (s[i] == '(') depth++ else if (s[i] == ')') depth--; i++ }
                val t = s.substring(n, i).trim()
                val v = t.drop(1)
                when {
                    t.startsWith("an") -> t.drop(2).toIntOrNull()?.let { top = it in 7..9 }
                    t.startsWith("a") && v.toIntOrNull() != null -> top = v.toInt() in 5..7
                    t.startsWith("i") && v.length <= 1 -> { flush(); italic = if (v.isEmpty()) base?.italic == true else v == "1" }
                    t.startsWith("b") && (v.isEmpty() || v.toIntOrNull() != null) -> { flush(); bold = if (v.isEmpty()) base?.bold == true else v == "1" || v.toInt() >= 600 }
                    t.startsWith("c") && !t.startsWith("clip") || t.startsWith("1c") -> { flush(); color = t.substringAfter('c').let { if (it.isEmpty()) base?.color ?: 0 else assColor("&H$it") } }
                    t.startsWith("p") && v.toIntOrNull() != null -> drawing = v.toInt() > 0
                    t.startsWith("r") -> { flush(); bold = base?.bold == true; italic = base?.italic == true; color = base?.color ?: 0 }
                }
            }
        }
    }

    private val NAMES = hashMapOf(
        "white" to 0xFFFFFF, "yellow" to 0xFFFF00, "red" to 0xFF0000, "green" to 0x00C000, "lime" to 0x00FF00, "blue" to 0x4060FF, "cyan" to 0x00FFFF,
        "aqua" to 0x00FFFF, "magenta" to 0xFF00FF, "fuchsia" to 0xFF00FF, "orange" to 0xFFA500, "pink" to 0xFFC0CB, "purple" to 0xA040C0, "gray" to 0x808080,
        "grey" to 0x808080, "silver" to 0xC0C0C0, "gold" to 0xFFD700, "black" to 0x000000)

    // ---- All formats ----

    private fun build(all: List<Cue>): SubTrack {
        val cues = all.filter { it.text.isNotBlank() }.sortedBy { it.start }
        if (cues.isEmpty()) return SubTrack.EMPTY
        val rtl = cues.any { SubText.hasRtl(it.text) }
        val order = if (rtl) SubText.judge(cues.asSequence().flatMap { it.text.splitToSequence('\n') }.asIterable()) else SubText.Order.UNKNOWN
        val n = cues.size
        val styles = arrayOfNulls<Array<SubSpan>>(n)
        val texts = Array(n) { i ->
            val spans = ArrayList<SubSpan>(0)
            tidy(cues[i], rtl, order, spans).also { if (spans.isNotEmpty()) styles[i] = spans.toTypedArray() }
        }
        val start = IntArray(n) { cues[it].start }
        val end = IntArray(n) {
            val c = cues[it]
            if (c.end > c.start) c.end else {
                // No usable end: long enough to read, but not into the next cue.
                val read = c.start + (1000 + 60 * c.text.length).coerceAtMost(6000)
                var k = it + 1
                while (k < n && cues[k].start <= c.start) k++
                if (k < n) minOf(read, cues[k].start) else read
            }
        }
        return SubTrack(start, end, texts, styles, BooleanArray(n) { cues[it].top })
    }

    /** Trims each line, drops empty ones, puts Persian marks in place; the styles follow their letters. */
    private fun tidy(c: Cue, rtl: Boolean, order: SubText.Order, spans: ArrayList<SubSpan>): String {
        val s = c.text
        val out = StringBuilder(s.length + 2)
        var from = 0
        while (from <= s.length) {
            var to = s.indexOf('\n', from)
            if (to < 0) to = s.length
            var a = from; var b = to
            while (a < b && s[a] <= ' ') a++
            while (b > a && s[b - 1] <= ' ') b--
            if (a < b) {
                if (out.isNotEmpty()) out.append('\n')
                val line = s.substring(a, b)
                val f = if (rtl && SubText.hasRtl(line)) SubText.fix(line, order) else null
                val at = out.length
                out.append(f?.of(line) ?: line)
                for (p in c.spans) {
                    // The part that did not move, in the old line; a style on all of it covers the whole new line.
                    val x = a + (f?.from ?: 0); val y = a + (f?.to ?: line.length)
                    val l = maxOf(p.from, x); val r = minOf(p.to, y)
                    if (l >= r) continue
                    val d = at + (f?.head?.length ?: 0) - x
                    spans.add(if (l == x && r == y) SubSpan(at, out.length, p.bold, p.italic, p.color) else SubSpan(l + d, r + d, p.bold, p.italic, p.color))
                }
            }
            from = to + 1
        }
        return out.toString()
    }

    // ---- Files beside a film ----

    private val EXT = setOf("srt", "ass", "ssa", "vtt", "sub")
    private val VIDEO = setOf("mkv", "mp4", "avi", "mov", "wmv", "flv", "webm", "m4v", "ts", "m2ts", "mpg", "mpeg", "3gp", "vob", "ogv", "divx", "rmvb")
    private val FOLDERS = setOf("sub", "subs", "subtitle", "subtitles", "زیرنویس", "زیر نویس")
    private val FA = setOf("fa", "per", "fas", "farsi", "persian", "fa-ir", "فارسی", "زیرنویس")
    private val EN = setOf("en", "eng", "english", "en-us", "انگلیسی")
    private val AR = setOf("ar", "ara", "arabic", "عربی")

    /** The subtitle files that fit a film, best first. */
    fun findFor(videoPath: String): List<SubFile> {
        val video = File(videoPath)
        val dir = video.parentFile ?: return emptyList()
        val names = dir.list() ?: return emptyList()
        val base = video.name.substringBeforeLast('.')
        val me = VideoNames.clean(video.name, dir.path)
        val others = names.filter { it != video.name && it.substringAfterLast('.', "").lowercase() in VIDEO }.map { it.substringBeforeLast('.') }
        val found = ArrayList<SubFile>()
        fun look(folder: File, list: Array<String>, inside: Int) {
            for (n in list) {
                val ext = n.substringAfterLast('.', "").lowercase()
                if (ext !in EXT) continue
                val b = n.substringBeforeLast('.')
                if (ext == "sub" && list.any { it.equals("$b.idx", true) }) continue // pictures, not text
                val lang = language(b)
                val fit = fit(base, b, me, others, inside)
                if (fit > 0) found.add(SubFile(File(folder, n), lang, fit * 4 + when (lang) { "fa" -> 3; null -> 2; "en" -> 1; else -> 0 }))
            }
        }
        look(dir, names, 0)
        for (n in names) if (n.lowercase() in FOLDERS) {
            val sub = File(dir, n)
            val list = sub.list() ?: continue
            look(sub, list, 1)
            // Scene layout: Subs/<film name>/2_English.srt
            list.firstOrNull { it.equals(base, true) }?.let { own -> File(sub, own).let { f -> f.list()?.let { l -> look(f, l, 2) } } }
        }
        found.sortWith(compareByDescending<SubFile> { it.score }.thenBy { it.file.name })
        return found
    }

    private fun fit(base: String, sub: String, me: CleanName, others: List<String>, inside: Int): Int {
        if (sub.equals(base, true)) return 100
        fun isOf(video: String) = sub.equals(video, true) || startsWithName(sub, video)
        if (others.any { it.length > base.length && isOf(it) }) return 0
        if (inside == 2) return 90
        if (startsWithName(sub, base)) return 90
        // It belongs to another film of this folder.
        if (others.any { isOf(it) }) return 0
        val s = VideoNames.clean("$sub.srt")
        if (me.isEpisode) {
            if (s.episode != me.episode) return if (s.episode < 0 && others.isEmpty()) 30 else 0
            if (s.season > 0 && me.season > 0 && s.season != me.season) return 0
            return if (s.groupKey == me.groupKey) 80 else if (s.title == sub || inside == 1) 70 else if (alike(s.groupKey, me.groupKey)) 60 else 0
        }
        if (s.isEpisode) return 0
        if (s.groupKey == me.groupKey && s.groupKey.isNotEmpty()) return if (s.year == me.year) 80 else if (s.year == 0 || me.year == 0) 70 else 0
        if (others.isEmpty()) return if (inside == 1) 50 else if (alike(s.groupKey, me.groupKey)) 40 else 30
        return 0
    }

    private fun alike(a: String, b: String) = a.isNotEmpty() && b.isNotEmpty() && (a.startsWith(b) || b.startsWith(a))

    private fun startsWithName(s: String, name: String) =
        s.length > name.length && s.startsWith(name, true) && !s[name.length].isLetterOrDigit()

    private fun language(base: String): String? {
        for (t in base.lowercase().split('.', '_', ' ', '[', ']', '(', ')').asReversed().take(4)) {
            if (t in FA) return "fa"
            if (t in EN) return "en"
            if (t in AR) return "ar"
        }
        return null
    }
}
