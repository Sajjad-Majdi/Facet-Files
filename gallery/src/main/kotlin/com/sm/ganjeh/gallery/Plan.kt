package com.sm.ganjeh.gallery

import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.text.Fmt
import java.util.TimeZone
import kotlin.math.roundToInt

/** The levels of the wall. */
internal object Level {
    const val WHOLE = 0
    const val DAY = 1
    const val MONTH = 2
    const val YEAR = 3
}

/**
 * A list of pictures, laid out in all four levels. Made off the main thread by [make]; never changes afterwards.
 * [was] = index of each item in the list before (-1 = new), [now] = index in this list of each item of the list before (-1 = gone).
 */
internal class Plan private constructor(
    val items: List<Pic>, val dated: Boolean, val width: Int, val dp: Float, val fa: Boolean, private val day: IntArray, private val today: Int, val levels: Array<WallLayout>,
    val was: IntArray?, val now: IntArray?,
) {
    private val titles = Array(levels.size) { arrayOfNulls<String>(levels[it].groupCount) }

    /** امروز, آذر, ۱۴۰۴ … */
    fun title(level: Int, g: Int): String = titles[level][g] ?: run {
        val i = levels[level].groups[g]
        when (level) {
            Level.MONTH -> Fmt.monthTitle(items[i].time, System.currentTimeMillis())
            Level.YEAR -> Fmt.yearTitle(items[i].time)
            else -> Fmt.dayTitleOf(day[i], today)
        }.also { titles[level][g] = it }
    }

    fun fits(items: List<Pic>, dated: Boolean, width: Int, dp: Float, fa: Boolean) =
        this.items === items && this.dated == dated && this.width == width && this.dp == dp && this.fa == fa

    fun indexOf(id: Long): Int = items.indexOfFirst { it.id == id }

    companion object {
        fun make(items: List<Pic>, dated: Boolean, width: Int, dp: Float, before: Plan?): Plan {
            val n = items.size
            val fa = Fmt.fa
            val zone = TimeZone.getDefault()
            val day = IntArray(n)
            val aspect = FloatArray(n)
            for (i in 0 until n) {
                val p = items[i]
                if (dated) day[i] = Fmt.epochDay(p.time, zone)
                aspect[i] = p.aspect.coerceIn(.42f, 3.4f)
            }
            val days = starts(n, dated) { day[it] }
            // months and years are asked once per day, not once per picture
            val date = IntArray(days.size - 1) { if (dated) Fmt.dateOf(day[days[it]]) else 0 }
            fun coarser(shift: Int): IntArray {
                val o = IntArray(days.size)
                var k = 0
                for (d in date.indices) if (d == 0 || date[d] shr shift != date[d - 1] shr shift) o[k++] = days[d]
                o[k++] = n
                return if (n == 0) intArrayOf(0) else o.copyOf(k)
            }
            fun px(v: Float) = (v * dp).roundToInt()
            val wide = width / dp
            val head = if (dated) 42f else 0f
            val specs = arrayOf(
                LevelSpec(0, px(3f), px(4f), px(head), 150 * dp),
                LevelSpec((wide / 130).roundToInt().coerceAtLeast(3), px(3f), px(4f), px(head)),
                LevelSpec((wide / 78).roundToInt().coerceAtLeast(5), px(2f), px(4f), px(if (dated) 48f else 0f)),
                LevelSpec((wide / 35.6f).roundToInt().coerceAtLeast(11), px(1f), px(4f), px(if (dated) 54f else 0f)),
            )
            val months = coarser(5)
            val years = coarser(9)
            val levels = Array(4) { WallLayout.build(aspect, when (it) { Level.MONTH -> months; Level.YEAR -> years; else -> days }, width, specs[it], fa) }
            var was: IntArray? = null
            var now: IntArray? = null
            if (before != null && before.items !== items) {
                val m = HashMap<Long, Int>(before.items.size * 2)
                before.items.forEachIndexed { i, p -> m[p.id] = i }
                now = IntArray(before.items.size) { -1 }
                was = IntArray(n) { i -> (m[items[i].id] ?: -1).also { o -> if (o >= 0) now[o] = i } }
            }
            return Plan(items, dated, width, dp, fa, day, if (dated) Fmt.epochDay(System.currentTimeMillis(), zone) else 0, levels, was, now)
        }

        private inline fun starts(n: Int, dated: Boolean, key: (Int) -> Int): IntArray {
            if (n == 0) return intArrayOf(0)
            if (!dated) return intArrayOf(0, n)
            var o = IntArray(256)
            var k = 1
            for (i in 1 until n) if (key(i) != key(i - 1)) { if (k + 1 >= o.size) o = o.copyOf(o.size * 2); o[k++] = i }
            o[k++] = n
            return o.copyOf(k)
        }
    }
}
