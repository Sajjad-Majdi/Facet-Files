package com.sm.ganjeh.gallery

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How one level looks, in pixels. [cols] 0 = justified rows of whole pictures, about [target] high. */
internal class LevelSpec(val cols: Int, val gap: Int, val margin: Int, val head: Int, val target: Float = 0f)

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
    /** first row of every group, and the number of rows at the end */
    val groupRow: IntArray,
    val height: Int,
    /** the first cell of a row lies at the right */
    private val rtl: Boolean,
) {
    val rowCount get() = rows.size - 1
    val groupCount get() = groups.size - 1
    fun x(i: Int): Int = left[i].toInt()
    fun w(i: Int): Int = wide[i].toInt()

    /** y of the date line of a group */
    fun headTop(g: Int): Int = if (g >= groupCount) height else top[groupRow[g]] - spec.head

    fun rowOf(i: Int): Int = last(rows, rowCount, i)
    fun groupOf(i: Int): Int = last(groups, groupCount, i)

    /** The last row that starts at or above [y]; 0 above the first. */
    fun rowAt(y: Int): Int = last(top, rowCount, y)

    /** The group whose date line or cells hold [y]. */
    fun groupAt(y: Int): Int {
        var lo = 0
        var hi = groupCount - 1
        while (lo < hi) {
            val m = (lo + hi + 1) ushr 1
            if (headTop(m) <= y) lo = m else hi = m - 1
        }
        return lo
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
            if (s.cols > 0) {
                val cell = (inner - (s.cols - 1) * s.gap).toFloat() / s.cols
                val cx = ShortArray(s.cols) { (s.margin + it * (cell + s.gap)).roundToInt().toShort() }
                val cw = ShortArray(s.cols) { ((s.margin + it * (cell + s.gap) + cell).roundToInt() - cx[it]).toShort() }
                val h = max(1, cell.roundToInt())
                for (k in 0 until g) {
                    groupRow[k] = r
                    y += s.head
                    var i = groups[k]
                    while (i < groups[k + 1]) {
                        row(i, h)
                        val e = min(i + s.cols, groups[k + 1])
                        for (c in i until e) { left[c] = cx[c - i]; wide[c] = cw[c - i] }
                        i = e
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
            return WallLayout(n, s, groups, rows, top.copyOf(r), high.copyOf(r), left, wide, groupRow, y, rtl)
        }
    }
}

/**
 * The pinch as one number line. Between two levels the cells grow by a fixed ratio, so the place on this line is the logarithm of the
 * finger distance: a cell always has the size the fingers ask for.
 */
internal object Zoom {
    /** ln of the cell size ratio from each level to the next: rows of whole pictures, 3, 5 and 11 columns */
    private val step = floatArrayOf(.34f, .51f, .79f)
    const val LAST = 3

    fun toLine(z: Float): Float {
        var u = 0f
        for (i in step.indices) { val t = (z - i).coerceIn(0f, 1f); u += t * step[i] }
        return u
    }

    fun toLevel(u: Float): Float {
        var left = u
        for (i in step.indices) { if (left < step[i]) return i + (left / step[i]).coerceAtLeast(0f); left -= step[i] }
        return LAST.toFloat()
    }

    val end = step.sum()

    /** How much larger the cells of level [a] + 1 are drawn when the pinch stands [t] levels away from them. */
    fun grow(a: Int, t: Float): Float = exp(step[a] * t)
}
