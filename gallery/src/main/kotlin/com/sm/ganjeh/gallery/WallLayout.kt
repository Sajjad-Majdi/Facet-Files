package com.sm.ganjeh.gallery

import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * How one level looks, in pixels. [cols] 0 = justified rows of whole pictures, about [target] high. [share] above 0 = groups with less
 * than a row of pictures stand side by side, each at least this many cells wide (room for its date).
 */
internal class LevelSpec(val cols: Int, val gap: Int, val margin: Int, val head: Int, val target: Float = 0f, val share: Int = 0)

/**
 * Where every cell of one level lies: plain arrays, made once off the main thread, only read while drawing.
 * y = 0 is the top of the first group; all values are whole pixels, so cells never leave seams.
 */
internal class WallLayout private constructor(
    val count: Int,
    val spec: LevelSpec,
    /** first item of every group, and [count] at the end */
    val groups: IntArray,
    /** first item of every row, and [count] at the end */
    val rows: IntArray,
    val top: IntArray,
    val high: IntArray,
    private val left: ShortArray,
    private val wide: ShortArray,
    /** first row of every group, and the number of rows at the end; groups that share a line have the same one */
    val groupRow: IntArray,
    val height: Int,
    private val width: Int,
    /** some groups stand side by side */
    val shares: Boolean,
    /** the first cell of a row lies at the right */
    private val rtl: Boolean,
) {
    val rowCount get() = rows.size - 1
    val groupCount get() = groups.size - 1
    fun x(i: Int): Int = left[i].toInt()
    fun w(i: Int): Int = wide[i].toInt()

    /** y of the date line of a group */
    fun headTop(g: Int): Int = if (g >= groupCount) height else top[groupRow[g]] - spec.head

    /** y of the next date line below that of [g] */
    fun nextHead(g: Int): Int {
        var k = g + 1
        while (k < groupCount && groupRow[k] == groupRow[g]) k++
        return headTop(k)
    }

    /** Does [g] stand in one line with other groups? */
    fun shared(g: Int): Boolean = g > 0 && groupRow[g - 1] == groupRow[g] || g + 1 < groupCount && groupRow[g + 1] == groupRow[g]

    /** Where the date line of [g] begins, at the side the reading starts. */
    fun lineStart(g: Int): Int = if (!shared(g)) (if (rtl) width - spec.margin else spec.margin) else groups[g].let { if (rtl) x(it) + w(it) else x(it) }

    /** Where it ends: at the next group of the same line, or at the edge. */
    fun lineEnd(g: Int): Int = if (g + 1 < groupCount && groupRow[g + 1] == groupRow[g]) lineStart(g + 1) + (if (rtl) spec.gap else -spec.gap)
    else if (rtl) spec.margin else width - spec.margin

    fun rowOf(i: Int): Int = last(rows, rowCount, i)
    fun groupOf(i: Int): Int = last(groups, groupCount, i)

    /** The last row that starts at or above [y]; 0 above the first. */
    fun rowAt(y: Int): Int = last(top, rowCount, y)

    /** The group whose date line or cells hold [y]; the first one of a shared line. */
    fun groupAt(y: Int): Int {
        var lo = 0
        var hi = groupCount - 1
        while (lo < hi) {
            val m = (lo + hi + 1) ushr 1
            if (headTop(m) <= y) lo = m else hi = m - 1
        }
        while (lo > 0 && groupRow[lo - 1] == groupRow[lo]) lo--
        return lo
    }

    /** The group of the line of [first] whose part holds [px]. */
    fun partAt(first: Int, px: Float): Int {
        var k = first
        while (k + 1 < groupCount && groupRow[k + 1] == groupRow[k] && if (rtl) px <= lineStart(k + 1) else px >= lineStart(k + 1)) k++
        return k
    }

    /** The cell under a point, -1 when there is none (gap, date line, empty end of a row). */
    fun hit(px: Float, y: Int): Int {
        if (count == 0 || y < 0) return -1
        val r = rowAt(y)
        if (y < top[r] || y >= top[r] + high[r] + spec.gap) return -1
        for (i in rows[r] until rows[r + 1]) if (px >= x(i) - spec.gap / 2f && px < x(i) + w(i) + spec.gap / 2f + .5f) return i
        return -1
    }

    /** The nearest cell to a point; for dragging over gaps and date lines. */
    fun near(px: Float, y: Int): Int {
        if (count == 0) return -1
        var r = rowAt(y.coerceAtLeast(0))
        if (y > top[r] + high[r] && r + 1 < rowCount && top[r + 1] - y < y - top[r] - high[r]) r++
        for (i in rows[r] until rows[r + 1]) if (if (rtl) px >= x(i) else px < x(i) + w(i)) return i
        return rows[r + 1] - 1
    }

    /** Scroll at which the point [part] (0..1) of cell [i] stands at [screenY]. */
    fun scrollFor(i: Int, part: Float, screenY: Float): Double {
        val r = rowOf(i)
        return top[r] + part.toDouble() * high[r] - screenY
    }

    companion object {
        /** The last index of the first [n] entries whose value is <= [v] (entries grow). */
        private fun last(a: IntArray, n: Int, v: Int): Int {
            var lo = 0
            var hi = n - 1
            while (lo < hi) {
                val m = (lo + hi + 1) ushr 1
                if (a[m] <= v) lo = m else hi = m - 1
            }
            return max(lo, 0)
        }

        /** Rows are stretched to the full width up to this many times [LevelSpec.target]; a poorer last row stays as it is. */
        private const val STRETCH = 1.45f

        fun build(aspect: FloatArray, groups: IntArray, width: Int, s: LevelSpec, rtl: Boolean = false): WallLayout {
            val n = aspect.size
            val left = ShortArray(n)
            val wide = ShortArray(n)
            val g = groups.size - 1
            val groupRow = IntArray(g + 1)
            var rows = IntArray(if (s.cols > 0) n / s.cols + g + 2 else n / 2 + g + 16)
            var top = IntArray(rows.size)
            var high = IntArray(rows.size)
            var r = 0
            var y = 0
            val inner = width - 2 * s.margin
            fun row(from: Int, h: Int) {
                if (r + 1 >= rows.size) { rows = rows.copyOf(rows.size * 2); top = top.copyOf(rows.size); high = high.copyOf(rows.size) }
                rows[r] = from
                top[r] = y
                high[r] = h
                r++
                y += h + s.gap
            }
            var shares = false
            if (s.cols > 0) {
                val cell = (inner - (s.cols - 1) * s.gap).toFloat() / s.cols
                val cx = ShortArray(s.cols) { (s.margin + it * (cell + s.gap)).roundToInt().toShort() }
                val cw = ShortArray(s.cols) { ((s.margin + it * (cell + s.gap) + cell).roundToInt() - cx[it]).toShort() }
                val h = max(1, cell.roundToInt())
                // cells a group takes in a shared line; a full row of pictures stands alone
                fun room(k: Int): Int { val c = groups[k + 1] - groups[k]; return if (s.share == 0 || c >= s.cols) s.cols + 1 else max(c, s.share) }
                var k = 0
                while (k < g) {
                    y += s.head
                    var end = k + 1
                    var used = room(k)
                    while (end < g && used + room(end) <= s.cols) used += room(end++)
                    if (end - k > 1) {
                        shares = true
                        row(groups[k], h)
                        var col = 0
                        while (k < end) {
                            groupRow[k] = r - 1
                            for (c in groups[k] until groups[k + 1]) { val at = col + c - groups[k]; left[c] = cx[at]; wide[c] = cw[at] }
                            col += room(k++)
                        }
                    } else {
                        groupRow[k] = r
                        var i = groups[k]
                        while (i < groups[k + 1]) {
                            row(i, h)
                            val e = min(i + s.cols, groups[k + 1])
                            for (c in i until e) { left[c] = cx[c - i]; wide[c] = cw[c - i] }
                            i = e
                        }
                        k++
                    }
                }
            } else for (k in 0 until g) {
                groupRow[k] = r
                y += s.head
                var i = groups[k]
                val end = groups[k + 1]
                while (i < end) {
                    var sum = 0f
                    var j = i
                    var h = Float.MAX_VALUE
                    while (j < end) {
                        sum += aspect[j++]
                        h = (inner - s.gap * (j - i - 1)) / sum
                        if (h <= s.target) break
                    }
                    // one picture less when that comes closer to the wished height
                    if (h <= s.target && j - i > 1) {
                        val less = (inner - s.gap * (j - i - 2)) / (sum - aspect[j - 1])
                        if (less - s.target < s.target - h && less <= s.target * STRETCH) { j--; h = less }
                    }
                    val full = h <= s.target * STRETCH
                    if (!full) h = s.target * 1.1f
                    row(i, max(1, h.roundToInt()))
                    var x = s.margin.toFloat()
                    for (c in i until j) {
                        val a = x.roundToInt()
                        x += aspect[c] * h
                        left[c] = a.toShort()
                        wide[c] = ((if (full && c == j - 1) width - s.margin else x.roundToInt()) - a).coerceAtLeast(1).toShort()
                        x += s.gap
                    }
                    i = j
                }
            }
            groupRow[g] = r
            if (rtl) for (i in 0 until n) left[i] = (width - left[i] - wide[i]).toShort()
            rows = rows.copyOf(r + 1)
            rows[r] = n
            return WallLayout(n, s, groups, rows, top.copyOf(r), high.copyOf(r), left, wide, groupRow, y, width, shares, rtl)
        }
    }
}

/**
 * The pinch as one number line. The place of a level on it is the logarithm of how small its cells are, so a cell always has the size
 * the fingers ask for. [cells] = width of a cell in each level, falling.
 *
 * The fingers walk on a slightly longer line: at every level it stands still for [CATCH], so that a slow pinch stops there.
 */
internal class Zoom(cells: FloatArray) {
    val at = FloatArray(cells.size).also { for (i in 1 until cells.size) it[i] = it[i - 1] + ln(cells[i - 1] / cells[i]) }
    val last = cells.size - 1

    /** The last level at or before [line]. */
    fun before(line: Float): Int { var i = last; while (i > 0 && at[i] > line) i--; return i }

    /** Between two levels as a fraction. */
    fun level(line: Float): Float { val i = before(line); return if (i == last) i.toFloat() else i + ((line - at[i]) / (at[i + 1] - at[i])).coerceIn(0f, 1f) }

    /** Where the fingers stand for a place on the line. */
    fun fingers(line: Float): Float { val i = before(line); return line + i * CATCH + if (line > at[i]) CATCH / 2 else 0f }

    /** What the fingers ask for. */
    fun line(fingers: Float): Float {
        for (i in 0..last) {
            val q = at[i] + i * CATCH
            if (fingers <= q + CATCH / 2) return if (fingers >= q - CATCH / 2) at[i] else (fingers + CATCH / 2 - i * CATCH).coerceAtLeast(0f)
        }
        return at[last]
    }

    /** How far the fingers are beyond the first (below zero) or the last level. */
    fun beyond(fingers: Float): Float { val end = at[last] + last * CATCH; return if (fingers < 0) fingers else if (fingers > end) fingers - end else 0f }

    /**
     * The level to rest in when the fingers leave. [from] = where they began, [ahead] = where they would go on to. A clear move reaches the
     * next level also when it did not go half way; no move goes back to [level].
     */
    fun goal(from: Float, ahead: Float, level: Int): Int = when {
        ahead - from > .22f -> max((from + .01f).toInt() + 1, ahead.roundToInt())
        ahead - from < -.22f -> min(ceil(from - .01f).toInt() - 1, ahead.roundToInt())
        else -> level
    }.coerceIn(0, last)

    companion object { const val CATCH = .06f }
}
