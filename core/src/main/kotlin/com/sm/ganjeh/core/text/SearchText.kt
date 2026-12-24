package com.sm.ganjeh.core.text

import java.text.Normalizer
import java.time.LocalDate
import java.util.TimeZone

/** The time filters of the search, in the calendar of the app (Jalali when [fa]). */
object Spans {
    const val ANY = 0
    const val TODAY = 1
    const val WEEK = 2
    const val MONTH = 3
    const val YEAR = 4
    const val LAST_YEAR = 5

    /** One month chosen by name. */
    const val PICKED = 6

    /** From and until (not included) in ms, 0 = open. [month] = [monthOf] of the chosen one. */
    fun of(pick: Int, month: Int, now: Long, fa: Boolean, zone: TimeZone = TimeZone.getDefault()): LongArray {
        val today = Fmt.epochDay(now, zone)
        fun at(day: Int) = LocalDate.ofEpochDay(day.toLong()).atStartOfDay(zone.toZoneId()).toInstant().toEpochMilli()
        val (y, m) = date(today, fa).let { it / 100 to it % 100 }
        return when (pick) {
            TODAY -> longArrayOf(at(today), 0)
            WEEK -> longArrayOf(at(today - 6), 0)
            MONTH -> longArrayOf(at(first(y, m, fa)), 0)
            YEAR -> longArrayOf(at(first(y, 1, fa)), 0)
            LAST_YEAR -> longArrayOf(at(first(y - 1, 1, fa)), at(first(y, 1, fa)))
            PICKED -> {
                val cy = month / 100
                val cm = month % 100
                longArrayOf(at(first(cy, cm, fa)), at(if (cm == 12) first(cy + 1, 1, fa) else first(cy, cm + 1, fa)))
            }
            else -> longArrayOf(0, 0)
        }
    }

    /** The month of a moment as year * 100 + month. */
    fun monthOf(ms: Long, fa: Boolean, zone: TimeZone = TimeZone.getDefault()) = date(Fmt.epochDay(ms, zone), fa)

    private fun date(day: Int, fa: Boolean): Int = if (fa) Jalali.fromEpochDay(day).let { Jalali.year(it) * 100 + Jalali.month(it) }
    else LocalDate.ofEpochDay(day.toLong()).let { it.year * 100 + it.monthValue }

    private fun first(y: Int, m: Int, fa: Boolean): Int = if (fa) Jalali.toEpochDay(y, m, 1) else LocalDate.of(y, m, 1).toEpochDay().toInt()
}

/** Folds text for searching: case, accents, Persian and Arabic letter variants, half-spaces, vowel marks, digits. */
object SearchText {
    fun norm(s: String): String {
        val b = StringBuilder(s.length)
        for (c in s) {
            val f = fold(c)
            if (f == DROP || f == ' ' && (b.isEmpty() || b[b.length - 1] == ' ')) continue
            b.append(f)
        }
        if (b.isNotEmpty() && b[b.length - 1] == ' ') b.setLength(b.length - 1)
        return b.toString()
    }

    /**
     * Where [query] stands in [text], for highlighting: [from, to, from, to …] in order, or null when it does not match.
     * The whole query counts first, else each of its words must be there. An empty query matches with no ranges.
     */
    fun match(query: String, text: String): IntArray? = Query(query).ranges(text)

    /** A query that runs over many texts. */
    class Query(query: String) {
        private val phrase = norm(query)
        private val words = phrase.split(' ').filter { it.isNotEmpty() }
        val isEmpty get() = phrase.isEmpty()

        /** [normed] is a text that already went through [norm]. */
        fun matches(normed: String): Boolean {
            for (w in words) if (normed.indexOf(w) < 0) return false
            return true
        }

        fun ranges(text: String): IntArray? {
            if (isEmpty) return IntArray(0)
            val at = IntArray(text.length)
            val b = folded(text, at)
            val whole = b.indexOf(phrase)
            if (whole >= 0) return intArrayOf(at[whole], end(text, at[whole + phrase.length - 1]))
            val out = ArrayList<IntArray>(words.size)
            for (w in words) {
                val p = b.indexOf(w)
                if (p < 0) return null
                out.add(intArrayOf(at[p], end(text, at[p + w.length - 1])))
            }
            return joined(out)
        }
    }

    /**
     * The forgiving search, for near hits: letters that sound the same are equal, and a word of four letters or more may have one
     * letter wrong, missing or too many.
     */
    class Near(query: String) {
        private val words = sound(norm(query)).split(' ').filter { it.isNotEmpty() }

        /** False when it could find nothing that the exact search does not find. */
        val useful = words.any { slack(it) || it.any { c -> c in ALIKE } }

        /** As [Query.ranges]. */
        fun ranges(text: String): IntArray? {
            if (words.isEmpty()) return null
            val at = IntArray(text.length)
            val b = folded(text, at)
            for (i in b.indices) b.setCharAt(i, sound(b[i]))
            val out = ArrayList<IntArray>(words.size)
            for (w in words) {
                var from = b.indexOf(w)
                var to = from + w.length
                if (from < 0) {
                    to = if (slack(w)) nearEnd(w, b) else -1
                    if (to < 0) return null
                    // the found piece may be one letter shorter or longer than the word
                    from = (to - w.length).coerceAtLeast(0)
                    if (b[from] != w[0]) {
                        if (from > 0 && b[from - 1] == w[0]) from-- else if (from + 1 < to && b[from + 1] == w[0]) from++
                    }
                }
                out.add(intArrayOf(at[from], end(text, at[to - 1])))
            }
            return joined(out)
        }

        private fun slack(w: String) = w.length in 4..63 && w.any { it !in '0'..'9' }

        /** Where the first piece of [text] ends that differs from [w] by one letter at most, or -1 (Wu and Manber, on bits). */
        private fun nearEnd(w: String, text: CharSequence): Int {
            var same = 0L
            var one = 0L
            val last = 1L shl (w.length - 1)
            for (i in text.indices) {
                var m = 0L
                for (j in w.indices) if (w[j] == text[i]) m = m or (1L shl j)
                val before = same
                same = ((same shl 1) or 1L) and m
                one = (((one shl 1) or 1L) and m) or before or ((before shl 1) or 1L) or ((same shl 1) or 1L)
                if (one and last != 0L) return if (i + 1 < text.length && text[i + 1] == w.last() && text[i] != w.last()) i + 2 else i + 1
            }
            return -1
        }
    }

    /** The letters the sound-alike groups stand as. */
    private const val ALIKE = "زستهقا"

    /** Letters that sound the same stand as one. */
    private fun sound(c: Char) = when (c) {
        'ذ', 'ض', 'ظ' -> 'ز'
        'ص', 'ث' -> 'س'
        'ط' -> 'ت'
        'ح' -> 'ه'
        'غ' -> 'ق'
        'ع' -> 'ا'
        else -> c
    }

    private fun sound(s: String) = String(CharArray(s.length) { sound(s[it]) })

    /** [text] folded as [norm] does, with the place of every letter in [at]. */
    private fun folded(text: String, at: IntArray): StringBuilder {
        val b = StringBuilder(text.length)
        for (i in text.indices) {
            val f = fold(text[i])
            if (f == DROP || f == ' ' && b.isNotEmpty() && b[b.length - 1] == ' ') continue
            at[b.length] = i
            b.append(f)
        }
        return b
    }

    /** Pieces in order, those that touch made one. */
    private fun joined(out: ArrayList<IntArray>): IntArray {
        out.sortBy { it[0] }
        var n = 0
        val r = IntArray(out.size * 2)
        for (x in out) {
            if (n > 0 && x[0] <= r[n - 1]) r[n - 1] = maxOf(r[n - 1], x[1])
            else { r[n++] = x[0]; r[n++] = x[1] }
        }
        return r.copyOf(n)
    }

    /** Vowel marks after the last letter belong to it. */
    private fun end(text: String, last: Int): Int {
        var e = last + 1
        while (e < text.length && (text[e] in '\u064B'..'\u065F' || text[e] == '\u0670' || text[e] in '\u0300'..'\u036F')) e++
        return e
    }

    private const val DROP = '\u0000'

    /** À to ɏ without their accents. */
    private val LATIN: CharArray by lazy(LazyThreadSafetyMode.PUBLICATION) {
        CharArray(0x250 - 0xC0) {
            val c = (0xC0 + it).toChar()
            when (c) {
                'ß' -> 's'; 'æ', 'Æ' -> 'a'; 'ø', 'Ø' -> 'o'; 'đ', 'Đ', 'ð', 'Ð' -> 'd'; 'ł', 'Ł' -> 'l'; 'þ', 'Þ' -> 't'; 'œ', 'Œ' -> 'o'; 'ı' -> 'i'
                else -> Character.toLowerCase(Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0])
            }
        }
    }

    private fun fold(c: Char): Char {
        if (c < '\u0080') return if (c in 'A'..'Z') c + 32 else if (c <= ' ') ' ' else c
        if (c in '\u00C0'..'\u024F') return LATIN[c - '\u00C0']
        return when (c) {
            'ي', 'ى', 'ئ', 'ې', 'ے' -> 'ی'
            'ك', 'ڪ' -> 'ک'
            'أ', 'إ', 'آ', 'ٱ' -> 'ا'
            'ؤ' -> 'و'
            'ة', 'ۀ', 'ہ', 'ۂ', 'ھ', 'ە' -> 'ه'
            in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
            in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
            '\u00A0', '\u202F', '\u3000', in '\u2000'..'\u200A' -> ' '
            'ء', '\u0640', '\u0670', '\u00AD', '\uFEFF', in '\u064B'..'\u065F', in '\u0300'..'\u036F',
            in '\u200B'..'\u200F', in '\u202A'..'\u202E', in '\u2066'..'\u2069' -> DROP
            else -> Character.toLowerCase(c)
        }
    }
}
