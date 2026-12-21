package com.sm.ganjeh.core.text

/**
 * Persian subtitles typed for left-to-right players carry their full stop at the start (".سلام") and the dash of a
 * dialogue at the end ("سلام -"). This brings them into logical order, so that a right-to-left paragraph shows them right.
 */
object SubText {
    enum class Order { UNKNOWN, LOGICAL, REVERSED }

    /** What a whole file looks like. Pass it to [fixRtl] for its lines. */
    fun judge(lines: Iterable<String>): Order {
        var reversed = 0; var logical = 0
        for (l in lines) {
            val s = l.trim()
            if (!hasRtl(s)) continue
            val f = fix(s, Order.UNKNOWN)
            if (f != null) reversed++
            else if (s.last() in NEUTRAL_ENDS || isDash(s[0]) && !isDash(s.last())) logical++
        }
        return if (reversed >= 2 && reversed > logical) Order.REVERSED
        else if (logical >= 2 && logical > reversed) Order.LOGICAL
        else Order.UNKNOWN
    }

    /** The line (or lines) in logical order. A line that is right already comes back as it is. */
    fun fixRtl(line: String, file: Order = Order.UNKNOWN): String {
        if (!hasRtl(line)) return line
        if (line.indexOf('\n') >= 0) return line.split('\n').joinToString("\n") { fixRtl(it, file) }
        val s = line.trim()
        return fix(s, file)?.of(s) ?: line
    }

    /** The new line is [head] + old text [from] until [to] + [tail]. */
    internal class Fix(val head: String, val from: Int, val to: Int, val tail: String) {
        fun of(s: String) = head + s.substring(from, to) + tail
    }

    internal fun fix(s: String, file: Order): Fix? {
        val n = s.length
        var a = 0
        while (a < n && (s[a] in EDGE || s[a] == '؟' || s[a] == '؛')) a++
        var b = n
        while (b > a && s[b - 1] in EDGE) b--
        if (a == b) return null
        val rtlFirst = isRtl(s[a])
        if (!rtlFirst && !s[a].isDigit()) return null

        // A dash that already stands at the start stays there.
        var k = 0
        if (a > 0 && isDash(s[0])) { while (k < a && (isDash(s[k]) || s[k] == ' ')) k++ }

        var dots = 0; var strong = false; var onlyQuestion = true
        for (i in k until a) when (s[i]) {
            '.' -> dots++
            '…' -> dots += 3
            '!', '?', '،', ',', ':', ';', '؛' -> { strong = true; onlyQuestion = false }
            '؟' -> strong = true
        }
        if (dots == 1) { strong = true; onlyQuestion = false }
        var tailMark = false
        for (i in b until n) if (s[i] in MARKS) tailMark = true
        if (onlyQuestion && s[b - 1] == '؟') tailMark = true

        // An ellipsis at the start is common in good files, so it needs the word of the whole file.
        val marks = !tailMark && (strong && (rtlFirst || file == Order.REVERSED) || dots > 1 && k == 0 && file == Order.REVERSED)

        var d = n
        while (d > b && isDash(s[d - 1])) d--
        val spaced = d > b && s[d - 1] == ' '
        val dash = d < n && k == 0 && file != Order.LOGICAL && (spaced && n - d == 1 || file == Order.REVERSED && n - d == 1) && (0 until a).none { isDash(s[it]) }
        if (!marks && !dash) return null

        if (dash && tailMark) {
            var e = d
            while (e > b && s[e - 1] == ' ') e--
            return Fix("- ", 0, e, "")
        }
        val head = mirrored(s, b, n)
        return Fix(s.substring(0, k) + (if (dash && !spaced) head.replaceFirst("-", "- ") else head), a, b, mirrored(s, k, a).trimStart())
    }

    /** What stands at one side in a left-to-right line, moved to the other side. */
    private fun mirrored(s: String, from: Int, to: Int): String {
        if (from >= to) return ""
        val out = StringBuilder(to - from)
        for (i in to - 1 downTo from) {
            val p = PAIRS.indexOf(s[i])
            out.append(if (p < 0) s[i] else PAIRS[p xor 1])
        }
        return out.toString()
    }

    internal fun hasRtl(s: CharSequence): Boolean { for (c in s) if (isRtl(c)) return true; return false }

    private fun isRtl(c: Char) = Persian.isLetter(c) || c in '\u05D0'..'\u05EA' || c in '\u0750'..'\u077F'
    private fun isDash(c: Char) = c == '-' || c == '–' || c == '—'

    private const val PAIRS = "()[]{}«»<>"
    /** Characters without a direction that stand at the ends of a line. The Arabic question mark has one, so it is not here. */
    private const val EDGE = " .!?،,:;…-–—\"'“”‘’«»()[]{}<>♪♫*~\u200C"
    private const val MARKS = ".!?،,:;…"
    private const val NEUTRAL_ENDS = ".!،,:…"
}
