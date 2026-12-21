package com.sm.ganjeh.core.text

import java.nio.charset.Charset

/** Finds the encoding of text bytes: BOM, UTF-16 without BOM, UTF-8, then Windows-1256 against 1252 (and 1251). */
object Encoding {
    val CP1256: Charset = Charset.forName("windows-1256")
    val CP1252: Charset = Charset.forName("windows-1252")
    private val CP1251: Charset = Charset.forName("windows-1251")

    fun detect(bytes: ByteArray): Charset {
        val n = bytes.size
        if (n >= 3 && at(bytes, 0) == 0xEF && at(bytes, 1) == 0xBB && at(bytes, 2) == 0xBF) return Charsets.UTF_8
        if (n >= 2 && at(bytes, 0) == 0xFF && at(bytes, 1) == 0xFE) return Charsets.UTF_16LE
        if (n >= 2 && at(bytes, 0) == 0xFE && at(bytes, 1) == 0xFF) return Charsets.UTF_16BE
        utf16(bytes)?.let { return it }
        val u = Utf8Count(bytes)
        if (u.isUtf8) return Charsets.UTF_8
        val w = WordCount(bytes)
        return when {
            w.isCyrillic -> CP1251
            w.isArabic -> CP1256
            else -> CP1252
        }
    }

    /** Decodes without the BOM. Persian text from 1256 gets the Persian ی and ک. */
    fun decode(bytes: ByteArray): String = decode(bytes, detect(bytes))

    fun decode(bytes: ByteArray, charset: Charset): String {
        val from = bomLength(bytes, charset)
        val s = String(bytes, from, bytes.size - from, charset)
        return if (charset == CP1256) Persian.letters(s, whenUnsure = false) else s
    }

    fun bomLength(bytes: ByteArray, charset: Charset): Int = when (charset) {
        Charsets.UTF_8 -> if (bytes.size >= 3 && at(bytes, 0) == 0xEF && at(bytes, 1) == 0xBB && at(bytes, 2) == 0xBF) 3 else 0
        Charsets.UTF_16LE -> if (bytes.size >= 2 && at(bytes, 0) == 0xFF && at(bytes, 1) == 0xFE) 2 else 0
        Charsets.UTF_16BE -> if (bytes.size >= 2 && at(bytes, 0) == 0xFE && at(bytes, 1) == 0xFF) 2 else 0
        else -> 0
    }

    /** True for bytes that are not text at all (NUL bytes that are not UTF-16). */
    fun looksBinary(bytes: ByteArray): Boolean {
        val zero = bytes.indexOf(0)
        if (zero < 0) return false
        val c = detect(bytes)
        return c != Charsets.UTF_16LE && c != Charsets.UTF_16BE
    }

    /** UTF-16 without BOM: the high byte of nearly every pair is one of a few values. */
    internal fun utf16(b: ByteArray): Charset? {
        val pairs = minOf(b.size / 2, 4096)
        if (pairs == 0) return null
        var okLe = 0; var okBe = 0; var hiLe = 0; var hiBe = 0
        for (i in 0 until pairs) {
            val x = at(b, 2 * i); val y = at(b, 2 * i + 1)
            if (pairOk(y, x)) { okLe++; if (y <= 6) hiLe++ }
            if (pairOk(x, y)) { okBe++; if (x <= 6) hiBe++ }
        }
        val need = pairs - pairs / 20
        val le = okLe >= need && hiLe * 4 >= pairs
        val be = okBe >= need && hiBe * 4 >= pairs
        return if (le && (!be || hiLe >= hiBe)) Charsets.UTF_16LE else if (be) Charsets.UTF_16BE else null
    }

    private fun pairOk(hi: Int, lo: Int) = when (hi) {
        0 -> lo >= 0x20 || lo == 9 || lo == 10 || lo == 13
        in 1..6 -> true
        0x20 -> lo < 0x70
        in 0xFB..0xFE -> true
        else -> false
    }

    internal fun at(b: ByteArray, i: Int) = b[i].toInt() and 255
}

/** Counts the multi-byte characters of [b] read as UTF-8. */
internal class Utf8Count(b: ByteArray) {
    var good = 0; private set
    var bad = 0; private set
    /** Right by the rules, but letters that real text hardly ever has. */
    var odd = 0; private set
    /** The last character is cut off (the text was longer). */
    var cutAt = -1; private set

    init {
        var i = 0
        var afterLetter = false
        val n = b.size
        while (i < n) {
            val c = b[i].toInt() and 255
            if (c < 0x80) { afterLetter = (c or 32) in 97..122; i++; continue }
            val more = when (c) { in 0xC2..0xDF -> 1; in 0xE0..0xEF -> 2; in 0xF0..0xF4 -> 3; else -> 0 }
            var cp = c and (0x3F shr more)
            var k = 1
            while (more > 0 && k <= more && i + k < n) {
                val d = b[i + k].toInt() and 255
                if (d and 0xC0 != 0x80) break
                cp = cp shl 6 or (d and 0x3F); k++
            }
            if (more > 0 && k <= more && i + k >= n) { cutAt = i; break }
            val wrong = more == 0 || k <= more ||
                more == 2 && (cp < 0x800 || cp in 0xD800..0xDFFF) || more == 3 && (cp < 0x10000 || cp > 0x10FFFF)
            if (wrong) { bad++; afterLetter = false; i++; continue }
            good++
            if (isOdd(cp, afterLetter)) odd++
            afterLetter = cp !in 0x80..0xBF
            i += more + 1
        }
    }

    val isUtf8: Boolean get() = when {
        good == 0 && bad == 0 -> cutAt < 0
        bad > 0 -> good >= bad * 4
        else -> odd * 2 <= good
    }

    /** Surely UTF-8, also when only one or two characters say so. Text that was damaged twice is full of odd ones. */
    val isSure: Boolean get() = good > 0 && bad == 0 && (odd == 0 || good >= 4)

    private fun isOdd(cp: Int, afterLetter: Boolean) = when (cp) {
        in 0x80..0x9F, in 0x180..0x2FF, in 0x3CF..0x3FF, 0x450, in 0x460..0x48F, in 0x492..0x5CF, in 0x700..0x8FF -> true
        in 0x300..0x36F -> !afterLetter
        else -> false
    }
}

/** Letter statistics that tell Windows-1256 from 1252: Persian words are made of high bytes only. */
internal class WordCount(b: ByteArray) {
    private var arabic = 0   // Arabic letters in words of high bytes only
    private var latin = 0    // high letters inside words with ASCII letters
    private var french = 0   // é è ç …: they are letters in 1256 too, but no Persian or Arabic word has them
    private var marks = 0    // Arabic vowel marks (ó, ö, ú … in 1252)
    private var oddStart = 0 // words that start with a letter no word starts with
    private var pure = 0     // all high letters in words of high bytes only
    private var pureFrench = 0
    private var ascii = 0

    init {
        var a = 0; var asc = 0; var f = 0; var m = 0; var first = 0; var run = 0; var longest = 0
        var i = 0
        while (i <= b.size) {
            val c = if (i < b.size) b[i].toInt() and 255 else 0
            val k = when {
                c >= 0x80 -> KIND[c - 0x80]
                (c or 32) in 97..122 -> 'L'
                else -> '.'
            }
            if (k == '.') {
                val high = a + f + m
                if (high > 0) {
                    if (asc == 0) {
                        french += f; marks += m
                        if (high > 1) { pure += high; pureFrench += f }
                        if (a >= 2) { if (first == 0xC1 || first == 0xC4 || first == 0xC6 || first == 0xC9 || first == 0xDC) oddStart += a else arabic += a }
                    } else if (longest >= 3 && a > asc) arabic += a else latin += high
                }
                ascii += asc
                a = 0; asc = 0; f = 0; m = 0; first = 0; run = 0; longest = 0
                // The \N, \n and \h of subtitles stick to the next word.
                if (c == 92 && i + 1 < b.size && (b[i + 1].toInt() or 32).let { it == 110 || it == 104 }) i++
            } else {
                if (first == 0) first = c
                when (k) { 'A' -> a++; 'F' -> f++; 'M' -> m++; 'L' -> asc++ }
                run = if (k == 'L') 0 else run + 1
                if (run > longest) longest = run
            }
            i++
        }
    }

    val isCyrillic get() = pure >= 12 && pureFrench * 5 > pure && pure > latin * 2
    val isArabic get() = if (arabic + oddStart + latin == 0) ascii == 0 && french == 0 else arabic >= latin + french * 2 + oddStart

    /** For text that is also good Latin text: needs clear evidence. */
    val isSurelyArabic get() = arabic >= 2 && arabic > latin * 2 && french * 4 <= arabic && marks * 3 <= arabic && arabic > oddStart * 3

    private companion object {
        /** What each byte 80..FF is in Windows-1256: Arabic letter, French letter, vowel Mark, Joiner, other. */
        const val KIND =
            ".A........A.FAAA" + "A.......A.A.FJJA" + "..........A....." + "................" +
            "AAAAAAAAAAAAAAAA" + "AAAAAAA.AAAAAAAA" + "FAFAAAAFFFFFAAFF" + "MMMMFMM.MFMFF..A"
    }
}

/** Persian against Arabic, and the letters that differ. */
internal object Persian {
    private val PERSIAN = setOf(
        "که", "به", "از", "در", "را", "با", "این", "آن", "است", "بود", "تو", "شما", "می", "نمی", "برای", "یک", "چه", "نه", "هر",
        "تا", "رو", "باید", "کن", "کرد", "شد", "شده", "هست", "نیست", "دارم", "داره", "دارد", "خوب", "خوبی", "اگر", "اگه", "ولی", "چی",
        "کی", "بله", "آره", "ها", "های", "عشق", "دل", "دلم", "بی", "روز", "شب", "آهنگ", "ترانه", "خیلی", "کنم", "کنی", "میکنم", "بیا",
        "برو", "دیگه", "همه", "اینجا", "کجا", "کجاست", "ای", "یار", "باش", "باشه", "خدا", "ممنون", "کجایی", "نکن", "منو", "فیلم",
    )
    private val ARABIC = setOf(
        "في", "هذا", "هذه", "كيف", "ماذا", "لماذا", "انت", "انا", "نحن", "ليس", "لقد", "كان", "كانت", "التي", "الذي", "مرحبا", "حبيبي",
        "شيء", "هل", "لم", "لن", "ليه", "يلا", "عليك", "عليكم", "حالك", "شكرا", "ذلك", "هناك", "لكن",
    )

    /** Above zero: Persian. Below: Arabic. */
    fun score(s: String): Int {
        var score = 0
        val n = minOf(s.length, 20_000)
        var i = 0
        while (i < n) {
            if (!isLetter(s[i])) { i++; continue }
            val from = i
            while (i < n && isLetter(s[i])) {
                when (s[i]) { 'پ', 'چ', 'ژ', 'گ', 'ک', 'ی' -> score += 3; 'ة', 'أ', 'إ' -> score -= 2 }
                i++
            }
            val word = s.substring(from, i)
            if (word in ARABIC) score -= 3
            else if (swap(word) in PERSIAN) score += 2
            else if (i - from >= 4 && (word.startsWith("ال") || word.startsWith("وال"))) score--
        }
        return score
    }

    /** Arabic ي ى ك become Persian ی ک, unless the text is Arabic. */
    fun letters(s: String, whenUnsure: Boolean): String {
        if (s.none { it == 'ي' || it == 'ك' || it == 'ى' }) return s
        val score = score(s)
        return if (score > 0 || score == 0 && whenUnsure) swap(s) else s
    }

    private fun swap(s: String): String {
        var out: CharArray? = null
        for (i in s.indices) {
            val c = when (s[i]) { 'ي', 'ى' -> 'ی'; 'ك' -> 'ک'; else -> continue }
            if (out == null) out = s.toCharArray()
            out[i] = c
        }
        return if (out == null) s else String(out)
    }

    fun isLetter(c: Char) = c in '\u0620'..'\u065F' || c in '\u066E'..'\u06D3' || c in '\uFB50'..'\uFDFF' || c in '\uFE70'..'\uFEFC'
}
