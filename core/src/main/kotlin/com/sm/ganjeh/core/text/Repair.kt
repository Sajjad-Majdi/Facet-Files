package com.sm.ganjeh.core.text

/** Repairs song tags whose bytes were read with the wrong encoding, and trims the junk around them. */
object Repair {
    /** The tag as it should be shown. Good text, also with accents, comes back unchanged. */
    fun tag(s: String): String = if (isPlain(s)) s else tidy(text(s))

    /** True when the text was damaged: wrong encoding, lost letters. */
    fun looksBroken(s: String): Boolean {
        var marks = 0; var letters = 0; var high = false
        for (c in s) when {
            c == '\uFFFD' -> return true
            c == '?' -> marks++
            c.code >= 0x80 -> { high = true; letters++ }
            c.isLetterOrDigit() -> letters++
        }
        return marks >= 3 && letters == 0 || high && step(s) != null
    }

    /** Only the encoding repair (also for lyrics): no trimming. */
    internal fun text(s: String): String {
        if (s.all { it.code < 0x80 }) return s
        var cur = s
        for (i in 0 until 3) cur = step(cur) ?: break
        for (i in cur.indices) if (cur[i] in '\u0080'..'\u009F') { cur = fromC1(cur); break }
        return Persian.letters(cur, whenUnsure = true)
    }

    /** One layer of damage taken off, or null when there is none. */
    private fun step(s: String): String? {
        var high = false; var arabic = false
        for (c in s) if (c.code >= 0x80) { high = true; if (c in '\u0600'..'\u06FF') { arabic = true; break } }
        if (!high) return null
        if (arabic) {
            // UTF-8 bytes that were read as Windows-1256.
            if (s.none { it == 'ط' || it == 'ظ' || it == 'غ' || it == 'ع' }) return null
            val e = Encoding.CP1256.newEncoder()
            if (!e.canEncode(s)) return null
            val b = s.toByteArray(Encoding.CP1256)
            val u = Utf8Count(b)
            if (!u.isSure || u.good < 2) return null
            return utf8(b, u).takeIf { t -> t.any { Persian.isLetter(it) } }
        }
        val b = latinBytes(s) ?: return null
        val u = Utf8Count(b)
        if (u.isSure) return utf8(b, u)
        return if (WordCount(b).isSurelyArabic) String(b, Encoding.CP1256).replace('\u001A', '\uFFFD') else null
    }

    private fun utf8(b: ByteArray, u: Utf8Count) = String(b, 0, if (u.cutAt >= 0) u.cutAt else b.size, Charsets.UTF_8)

    /** The bytes a Latin-1 or 1252 text was read from. */
    private fun latinBytes(s: String): ByteArray? {
        val b = ByteArray(s.length)
        for (i in s.indices) {
            val c = s[i]
            b[i] = when {
                c.code <= 0xFF -> c.code
                c == '\uFFFD' -> 0x1A
                else -> { val k = C1.indexOf(c); if (k < 0) return null; 0x80 + k }
            }.toByte()
        }
        return b
    }

    /** Windows-1252 text that was read as Latin-1 has control characters where the curly quotes were. */
    private fun fromC1(s: String): String {
        val a = s.toCharArray()
        for (i in a.indices) if (a[i] in '\u0080'..'\u009F') a[i] = C1[a[i].code - 0x80]
        return String(a)
    }

    /** Windows-1252, bytes 80..9F. The five free places stay as they are. */
    private const val C1 = "\u20AC\u0081\u201A\u0192\u201E\u2026\u2020\u2021\u02C6\u2030\u0160\u2039\u0152\u008D\u017D\u008F" +
        "\u0090\u2018\u2019\u201C\u201D\u2022\u2013\u2014\u02DC\u2122\u0161\u203A\u0153\u009D\u017E\u0178"

    private fun isPlain(s: String): Boolean {
        var space = true
        for (c in s) {
            if (c !in ' '..'~' || c == '[' || c == '(' || c == '{' || c == '.' || c == '/') return false
            if (c == ' ' && space) return false
            space = c == ' '
        }
        return !space || s.isEmpty()
    }

    private const val HOSTS = "(?:com|ir|net|org|info|fm|biz)(?![A-Za-z0-9])"
    private val SITE_BOX = Regex(
        "[\\[(\\{][^\\[\\](){}]{0,60}?(?:www\\.|https?:|t\\.me/|[A-Za-z0-9-]\\.$HOSTS)[^\\[\\](){}]{0,60}[\\])\\}]" +
            "|[\\[(\\{] ?@[A-Za-z0-9_]+ ?[\\])\\}]", RegexOption.IGNORE_CASE)
    private val SITE = Regex(
        "(?:https?://|www\\.|t\\.me/)[^ ]+|[-|~] ?[A-Za-z0-9-]{3,40}\\.$HOSTS ?$|^[A-Za-z0-9-]{3,40}\\.$HOSTS ?[-|~]", RegexOption.IGNORE_CASE)

    private fun tidy(s: String): String {
        val t = squeeze(s)
        if (t.indexOf('.') < 0 && t.indexOf('@') < 0 && t.indexOf("http", ignoreCase = true) < 0) return t
        val cut = SITE.replace(SITE_BOX.replace(t, " "), " ")
        if (cut == t) return t
        return squeeze(cut).trim(' ', '-', '|', '~', '_', '•', '–').ifEmpty { t }
    }

    /** Control characters and runs of spaces become one space; none at the ends. */
    private fun squeeze(s: String): String {
        val b = StringBuilder(s.length)
        for (c in s) {
            if (c == '\uFEFF' || c == '\u200E' || c == '\u200F' || c in '\u202A'..'\u202E') continue
            if (c <= ' ' || c == '\u00A0' || c in '\u007F'..'\u009F') { if (b.isNotEmpty() && b[b.length - 1] != ' ') b.append(' ') }
            else b.append(c)
        }
        if (b.isNotEmpty() && b[b.length - 1] == ' ') b.setLength(b.length - 1)
        return b.toString()
    }
}
