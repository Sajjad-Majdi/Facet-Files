package com.sm.ganjeh.core.ops

import java.text.Normalizer

internal fun extOf(name: String): String {
    val dot = name.lastIndexOf('.')
    return if (dot <= 0) "" else name.substring(dot + 1).lowercase()
}

/** Rules for file names. */
object Names {
    const val MAX_BYTES = 255
    private const val FAT_BAD = "\"*:<>?\\|"
    private val COPY = Regex("(.*) \\((\\d{1,6})\\)")

    /** What is wrong with [name], or null when it is fine. [fat]: SD cards and USB sticks allow fewer characters. */
    fun problem(name: String, fat: Boolean = false): Reason? = when {
        name.isBlank() || name == "." || name == ".." -> Reason.BadName
        name.any { it == '/' || it == '\u0000' } -> Reason.BadName
        fat && (name.any { it < ' ' || it in FAT_BAD } || name.last() == '.' || name.last() == ' ') -> Reason.BadName
        utf8Length(name) > MAX_BYTES -> Reason.NameTooLong
        else -> null
    }

    fun problem(name: String, vol: Vol) = problem(name, vol.fat)

    fun utf8Length(s: String): Int {
        var n = 0
        for (c in s) n += when {
            c.code < 0x80 -> 1
            c.code < 0x800 -> 2
            c.isSurrogate() -> 2 // a pair is 4 bytes
            else -> 3
        }
        return n
    }

    /** The longest start of [s] that fits in [max] bytes and does not cut a letter. */
    fun cut(s: String, max: Int): String {
        var end = 0
        var bytes = 0
        while (end < s.length) {
            val next = s.offsetByCodePoints(end, 1)
            bytes += utf8Length(s.substring(end, next))
            if (bytes > max) break
            end = next
        }
        return s.substring(0, end)
    }

    /** Position of the dot before the extension, or the length when there is none. */
    fun stemEnd(name: String, isDir: Boolean): Int {
        val dot = name.lastIndexOf('.')
        return if (isDir || dot <= 0 || name.length - dot > 12) name.length else dot
    }

    /** "name (2).ext", "name (3).ext" and so on: the first one that is not [taken]. */
    fun free(name: String, isDir: Boolean, taken: (String) -> Boolean): String {
        val end = stemEnd(name, isDir)
        val ext = name.substring(end)
        val old = COPY.matchEntire(name.substring(0, end))
        val stem = old?.groupValues?.get(1) ?: name.substring(0, end)
        var n = old?.groupValues?.get(2)?.toInt()?.plus(1) ?: 2
        while (true) {
            val tail = " ($n)$ext"
            val s = cut(stem, MAX_BYTES - utf8Length(tail)) + tail
            if (!taken(s)) return s
            n++
        }
    }

    /** A name out of an archive, made fit for the volume. */
    internal fun fit(name: String, vol: Vol): String {
        var s = name
        if (vol.fat) s = s.map { if (it < ' ' || it in FAT_BAD) '_' else it }.joinToString("").trimEnd('.', ' ')
        if (utf8Length(s) > MAX_BYTES) {
            val end = stemEnd(s, false)
            val ext = s.substring(end)
            s = cut(s.substring(0, end), MAX_BYTES - utf8Length(ext)) + ext
            // the cut can leave a new end that the volume refuses
            if (vol.fat) s = s.trimEnd('.', ' ')
        }
        return s.ifBlank { "_" }
    }

    /** The hidden name of a file while it is being written. */
    internal fun part(name: String, id: String): String {
        val tail = ".part-$id"
        return "." + cut(name, MAX_BYTES - 1 - tail.length) + tail
    }

    private val PART = Regex("\\..*\\.part-[0-9a-z]+", RegexOption.DOT_MATCHES_ALL)
    internal fun isPart(name: String) = PART.matches(name)
}

/**
 * Natural order for names: 2 before 10, no difference between small and big letters, Persian, Arabic and
 * Latin digits are the same, ي = ی and ك = ک, the Persian alphabet in its own order, half spaces ignored.
 */
object NameOrder : Comparator<String> {
    private const val DIGIT = 500
    private val ranks = IntArray(0x700)

    init {
        for (c in ranks.indices) ranks[c] = when {
            c == '.'.code -> 1 // "a.txt" comes before "a (2).txt"
            c < 0x80 && c.toChar().isLetter() -> 1000 + c.toChar().lowercaseChar().code
            c < 0xC0 -> 2 + c
            c < 0x180 -> {
                val base = Normalizer.normalize(c.toChar().toString(), Normalizer.Form.NFD)[0]
                1000 + base.lowercaseChar().code // é sorts with e
            }
            c < 0x600 -> 2000 + c.toChar().lowercaseChar().code
            c.toChar().isLetter() -> 4500 + (c and 0xFF) // the letters of Persian follow below
            else -> 300 + (c and 0xFF) / 2
        }
        "آابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهی".forEachIndexed { i, c -> ranks[c.code] = 4000 + i }
        for ((from, to) in listOf("أإٱء" to 'ا', "ؤ" to 'و', "ئىي" to 'ی', "ةۀەہھ" to 'ه', "ك" to 'ک'))
            for (c in from) ranks[c.code] = ranks[to.code]
        for (c in '0'..'9') ranks[c.code] = DIGIT
        for (d in 0..9) { ranks[0x660 + d] = DIGIT; ranks[0x6F0 + d] = DIGIT }
    }

    private fun rank(c: Char): Int = if (c.code < 0x700) ranks[c.code] else 5000 + c.lowercaseChar().code

    private fun digit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in '\u06F0'..'\u06F9' -> c - '\u06F0'
        in '\u0660'..'\u0669' -> c - '\u0660'
        else -> -1
    }

    /** Half space, direction marks, kashida and vowel signs. */
    private fun silent(c: Char): Boolean = c.code >= 0x640 && (c == '\u0640' || c in '\u064B'..'\u065F' || c == '\u0670' ||
        c in '\u200B'..'\u200F' || c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069' || c == '\uFEFF')

    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (true) {
            while (i < a.length && silent(a[i])) i++
            while (j < b.length && silent(b[j])) j++
            if (i == a.length || j == b.length) break
            val x = a[i]
            val y = b[j]
            if (digit(x) >= 0 && digit(y) >= 0) {
                while (i < a.length && digit(a[i]) == 0) i++
                while (j < b.length && digit(b[j]) == 0) j++
                var ei = i
                var ej = j
                while (ei < a.length && digit(a[ei]) >= 0) ei++
                while (ej < b.length && digit(b[ej]) >= 0) ej++
                if (ei - i != ej - j) return (ei - i) - (ej - j)
                while (i < ei) {
                    val d = digit(a[i++]) - digit(b[j++])
                    if (d != 0) return d
                }
            } else {
                val r = if (x == y) 0 else rank(x) - rank(y)
                if (r != 0) return r
                i++
                j++
            }
        }
        if (i < a.length) return 1
        if (j < b.length) return -1
        return a.compareTo(b) // same letters, for example "a1" and "A01": keep the order fixed
    }
}
