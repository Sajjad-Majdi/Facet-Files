package com.sm.ganjeh.gallery

import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.text.Fmt
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicReferenceArray
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** The levels of the wall: whole pictures, then 3, 4, 5 across by day, 6 and 8 by month, 11 by year. */
internal object Level {
    const val WHOLE = 0
    const val DAY = 1
    const val MONTH = 4
    const val YEAR = 6
    const val LAST = 6

    /** Cells side by side on a phone that is held upright. */
    val across = intArrayOf(0, 3, 4, 5, 6, 8, 11)

    /** What the menu calls a level: [WHOLE], [DAY], [MONTH] or [YEAR]. */
    fun kind(l: Int) = when { l >= YEAR -> YEAR; l >= MONTH -> MONTH; l >= DAY -> DAY; else -> WHOLE }

    /** Until 1.0.1 there were four: whole, days, months, years. */
    fun ofOld(l: Int) = when (l) { 0 -> WHOLE; 2 -> MONTH; 3 -> YEAR; else -> DAY }
}

/**
 * A list of pictures and its groups. Made off the main thread by [make]; the levels are laid out when they are asked for and let go by
 * [keep]. [was] = index of each item in the list before (-1 = new), [now] = index in this list of each item of the list before (-1 = gone).
 */
internal class Plan private constructor(
    val items: List<Pic>, val dated: Boolean, val width: Int, val dp: Float, val fa: Boolean, private val day: IntArray, private val today: Int,
    private val aspect: FloatArray, private val days: IntArray, val months: IntArray, val years: IntArray, private val specs: Array<LevelSpec>,
    val zoom: Zoom, val was: IntArray?, val now: IntArray?, private val byId: HashMap<Long, Int>,
) {
    private val made = AtomicReferenceArray<WallLayout>(specs.size)

    fun has(level: Int) = made[level] != null

    /** Lays the level out when that has not been done: some milliseconds, so ask for it off the main thread first. */
    fun level(level: Int): WallLayout = made[level] ?: WallLayout.build(aspect, when (Level.kind(level)) { Level.MONTH -> months; Level.YEAR -> years; else -> days }, width, specs[level], fa).also { made[level] = it }

    /** Lets go of all levels but [a]..[b]. */
    fun keep(a: Int, b: Int) { for (i in specs.indices) if (i < a || i > b) made[i] = null }

    private val dayTitles = arrayOfNulls<String>(days.size)
    private val shortTitles = arrayOfNulls<String>(days.size)
    private val monthTitles = arrayOfNulls<String>(months.size)
    private val yearTitles = arrayOfNulls<String>(years.size)

    /** امروز, آذر, ۱۴۰۴ … */
    fun title(level: Int, g: Int): String = when (Level.kind(level)) {
        Level.MONTH -> monthTitles[g] ?: Fmt.monthTitle(items[months[g]].time, System.currentTimeMillis()).also { monthTitles[g] = it }
        Level.YEAR -> yearTitles[g] ?: Fmt.yearTitle(items[years[g]].time).also { yearTitles[g] = it }
        // a day of this week says its date beside its name; asked "a week later", the day answers with its date
        else -> dayTitles[g] ?: shortTitle(g).let { if (today - day[days[g]] in 2..6) it + " " + Fmt.dayTitleOf(day[days[g]], day[days[g]] + 7) else it }.also { dayTitles[g] = it }
    }

    /** The title of a day where there is little room: without the date beside the week day. */
    fun shortTitle(g: Int): String = shortTitles[g] ?: Fmt.dayTitleOf(day[days[g]], today).also { shortTitles[g] = it }

    /** The month an item belongs to. */
    fun monthOf(i: Int): Int { val k = months.binarySearch(i); return (if (k >= 0) k else -k - 2).coerceIn(0, max(0, months.size - 2)) }

    fun fits(items: List<Pic>, dated: Boolean, width: Int, dp: Float, fa: Boolean) =
        this.items === items && this.dated == dated && this.width == width && this.dp == dp && this.fa == fa

    fun indexOf(id: Long): Int = byId[id] ?: -1

    companion object {
        fun make(items: List<Pic>, dated: Boolean, width: Int, dp: Float, before: Plan?, level: Int = Level.DAY): Plan {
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
            // a turned phone or a tablet shows more of them, not larger ones
            val more = (width / dp / 440).coerceAtLeast(1f)
            val specs = Array(Level.across.size) { l ->
                val kind = Level.kind(l)
                val head = px(if (!dated) 0f else if (kind == Level.YEAR) 54f else if (kind == Level.MONTH) 48f else 42f)
                if (l == Level.WHOLE) LevelSpec(0, px(3f), px(4f), head, 150 * dp)
                else {
                    val cols = (Level.across[l] * more).roundToInt()
                    val gap = px(if (kind == Level.YEAR) 1f else if (kind == Level.MONTH) 2f else 3f)
                    val margin = px(4f)
                    // by day, days with few pictures share a line; each needs the room of a short date
                    val share = if (!dated || kind != Level.DAY) 0 else ceil((84 * dp + gap) / ((width - 2f * margin - (cols - 1) * gap) / cols + gap)).toInt().coerceAtLeast(1)
                    LevelSpec(cols, gap, margin, head, share = share)
                }
            }
            val cells = FloatArray(specs.size) { val s = specs[max(it, 1)]; (width - 2f * s.margin - (s.cols - 1) * s.gap) / s.cols }
            // rows of whole pictures have no cell of their own: about as much larger than three across
            cells[0] = cells[1] * 1.4f
            val months = coarser(5)
            val years = coarser(9)
            val byId = HashMap<Long, Int>(n * 2)
            for (i in 0 until n) byId[items[i].id] = i
            var was: IntArray? = null
            var now: IntArray? = null
            if (before != null && before.items !== items) {
                val m = before.byId
                now = IntArray(before.items.size) { -1 }
                was = IntArray(n) { i -> (m[items[i].id] ?: -1).also { o -> if (o >= 0) now[o] = i } }
            }
            return Plan(items, dated, width, dp, fa, day, if (dated) Fmt.epochDay(System.currentTimeMillis(), zone) else 0, aspect, days, months, years, specs, Zoom(cells), was, now, byId).apply { level(level) }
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
