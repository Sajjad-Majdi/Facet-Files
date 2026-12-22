package com.sm.ganjeh.core.text

import java.util.TimeZone

/**
 * All numbers, sizes, times and dates of the app. Persian texts that mix digits and words are wrapped in an invisible
 * right-to-left isolate, so they keep their order next to a Latin file name.
 */
object Fmt {
    /** Persian (true) or English. The app sets it. */
    @Volatile var fa = true

    private const val RLI = '\u2067'
    private const val PDI = '\u2069'
    private const val DAY = 86_400_000L

    /** Digits in the language of the app; all else stays. */
    fun digits(s: String): String {
        if (!fa) return s
        var a: CharArray? = null
        for (i in s.indices) if (s[i] in '0'..'9') { if (a == null) a = s.toCharArray(); a[i] = s[i] + 0x6C0 }
        return if (a == null) s else String(a)
    }

    /** 1234567 → ۱٬۲۳۴٬۵۶۷ */
    fun num(n: Long): String {
        val s = n.toString()
        val sign = if (n < 0) 1 else 0
        val len = s.length - sign
        if (len <= 3) return digits(s)
        val b = StringBuilder(s.length + len / 3)
        for (i in s.indices) {
            if (i > sign && (s.length - i) % 3 == 0) b.append(if (fa) '\u066C' else ',')
            b.append(s[i])
        }
        return digits(b.toString())
    }

    fun num(n: Int): String = num(n.toLong())

    /** 1000 based, as Android shows sizes: 1.2 GB, 34 MB, 512 KB, 80 B. */
    fun size(bytes: Long): String = sized(bytes, if (fa) FA_UNITS else EN_UNITS)

    /** The number and its unit apart, the unit always in Latin letters: ۹٫۱ and GB. */
    fun sizeParts(bytes: Long): Pair<String, String> = sized(bytes, EN_UNITS).filter { it != RLI && it != PDI }.let { it.substringBefore(' ') to it.substringAfter(' ') }

    /** Bytes per second. */
    fun speed(bytes: Long): String = sized(bytes, if (fa) FA_SPEED else EN_SPEED)

    private fun sized(bytes: Long, units: Array<String>): String {
        val v = bytes.coerceIn(0, 1_000_000_000_000_000_000L)
        var u = 0
        var unit = 1L
        // 999.5 of a unit already rounds to one of the next.
        while (u < units.size - 1 && v >= unit * 1000 - unit / 2) { unit *= 1000; u++ }
        var whole = (v + unit / 2) / unit
        var part = 0
        if (u > 0) {
            val tenths = (v + unit / 20) / (unit / 10)
            if (tenths < if (u >= 3) 1000 else 100) { whole = tenths / 10; part = (tenths % 10).toInt() }
        }
        val b = StringBuilder(24)
        if (fa) b.append(RLI)
        b.append(whole)
        if (part != 0) b.append(if (fa) '\u066B' else '.').append(part)
        b.append(' ').append(units[u])
        if (fa) b.append(PDI)
        return digits(b.toString())
    }

    /** 45 → ۴۵٪ / 45% */
    fun percent(p: Int): String = if (fa) digits(p.toString()) + "\u066A" else "$p%"

    /** Length or place in a song or film: 3:07, 1:02:09. */
    fun time(ms: Long): String {
        val s = Math.abs(ms) / 1000
        val b = StringBuilder(10)
        if (ms <= -1000) b.append('-')
        val h = s / 3600; val m = s / 60 % 60
        if (h > 0) { b.append(h).append(':'); two(b, m.toInt()) } else b.append(m)
        two(b.append(':'), (s % 60).toInt())
        return digits(b.toString())
    }

    /** Time of day, 24 hours: 09:05. */
    fun clock(ms: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val min = (Math.floorMod(ms + zone.getOffset(ms), DAY) / 60_000).toInt()
        val b = StringBuilder(5)
        two(b, min / 60)
        two(b.append(':'), min % 60)
        return digits(b.toString())
    }

    /** The local day of a moment, in days from 1970. Group by this, then ask for one title per day. */
    fun epochDay(ms: Long, zone: TimeZone): Int = Math.floorDiv(ms + zone.getOffset(ms), DAY).toInt()

    /** The local date of a day in the calendar of the app; take it apart with [Jalali.year], [Jalali.month], [Jalali.day]. */
    fun dateOf(epochDay: Int): Int = if (fa) Jalali.fromEpochDay(epochDay) else Gregorian.fromEpochDay(epochDay)

    /** ۱۲ آذر ۱۴۰۴ / 3 Dec 2025 */
    fun date(ms: Long, zone: TimeZone = TimeZone.getDefault()): String = wrap(dayMonth(dateOf(epochDay(ms, zone)), true))

    /** ۱۲ آذر ۱۴۰۴، ۱۴:۰۵ / 3 Dec 2025, 14:05 */
    fun dateTime(ms: Long, zone: TimeZone = TimeZone.getDefault()): String =
        wrap(dayMonth(dateOf(epochDay(ms, zone)), true) + (if (fa) "، " else ", ") + clock(ms, zone))

    /** امروز، دیروز، شنبه، ۱۲ آذر، ۱۲ آذر ۱۴۰۳ / Today, Yesterday, Sat, 3 Dec, 3 Dec 2024 */
    fun dayTitle(ms: Long, now: Long, zone: TimeZone = TimeZone.getDefault()): String = dayTitleOf(epochDay(ms, zone), epochDay(now, zone))

    fun dayTitleOf(day: Int, today: Int): String = when (today - day) {
        0 -> if (fa) "امروز" else "Today"
        1 -> if (fa) "دیروز" else "Yesterday"
        in 2..6 -> (if (fa) FA_DAYS else EN_DAYS)[Math.floorMod(day + 5, 7)]
        else -> { val d = dateOf(day); wrap(dayMonth(d, Jalali.year(d) != Jalali.year(dateOf(today)))) }
    }

    /** آذر، آذر ۱۴۰۳ / December, December 2024 */
    fun monthTitle(ms: Long, now: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val d = dateOf(epochDay(ms, zone))
        val name = (if (fa) FA_MONTHS else EN_LONG_MONTHS)[Jalali.month(d) - 1]
        return if (Jalali.year(d) == Jalali.year(dateOf(epochDay(now, zone)))) name else wrap(name + " " + digits(Jalali.year(d).toString()))
    }

    fun yearTitle(ms: Long, zone: TimeZone = TimeZone.getDefault()): String = digits(Jalali.year(dateOf(epochDay(ms, zone))).toString())

    /** ۱۲ آهنگ / 1 song, 12 songs */
    fun count(n: Long, faUnit: String, enOne: String, enMany: String): String =
        if (fa) wrap(num(n) + " " + faUnit) else num(n) + " " + if (n == 1L) enOne else enMany

    fun count(n: Int, faUnit: String, enOne: String, enMany: String): String = count(n.toLong(), faUnit, enOne, enMany)

    private fun dayMonth(d: Int, withYear: Boolean): String {
        val b = StringBuilder(20).append(Jalali.day(d)).append(' ').append((if (fa) FA_MONTHS else EN_MONTHS)[Jalali.month(d) - 1])
        if (withYear) b.append(' ').append(Jalali.year(d))
        return digits(b.toString())
    }

    private fun wrap(s: String) = if (fa) "$RLI$s$PDI" else s

    private fun two(b: StringBuilder, n: Int) { if (n < 10) b.append('0'); b.append(n) }

    private val FA_UNITS = arrayOf("بایت", "کیلوبایت", "مگابایت", "گیگابایت", "ترابایت")
    private val EN_UNITS = arrayOf("B", "KB", "MB", "GB", "TB")
    private val FA_SPEED = Array(5) { FA_UNITS[it] + " بر ثانیه" }
    private val EN_SPEED = Array(5) { EN_UNITS[it] + "/s" }
    private val FA_DAYS = arrayOf("شنبه", "یکشنبه", "دوشنبه", "سه\u200Cشنبه", "چهارشنبه", "پنجشنبه", "جمعه")
    private val EN_DAYS = arrayOf("Sat", "Sun", "Mon", "Tue", "Wed", "Thu", "Fri")
    private val FA_MONTHS = arrayOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")
    private val EN_MONTHS = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val EN_LONG_MONTHS = arrayOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
}
