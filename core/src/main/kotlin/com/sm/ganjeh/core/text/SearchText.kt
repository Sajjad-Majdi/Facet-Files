package com.sm.ganjeh.core.text

import java.text.Normalizer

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
            val b = StringBuilder(text.length)
            val at = IntArray(text.length)
            for (i in text.indices) {
                val f = fold(text[i])
                if (f == DROP || f == ' ' && b.isNotEmpty() && b[b.length - 1] == ' ') continue
                at[b.length] = i
                b.append(f)
            }
            val whole = b.indexOf(phrase)
            if (whole >= 0) return intArrayOf(at[whole], end(text, at[whole + phrase.length - 1]))
            val out = ArrayList<IntArray>(words.size)
            for (w in words) {
                val p = b.indexOf(w)
                if (p < 0) return null
                out.add(intArrayOf(at[p], end(text, at[p + w.length - 1])))
            }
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
