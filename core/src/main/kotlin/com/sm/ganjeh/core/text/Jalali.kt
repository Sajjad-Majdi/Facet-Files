package com.sm.ganjeh.core.text

/**
 * Persian calendar on whole days since 1970-01-01. The 33-year rule gives the official leap years from 1178 to 1501
 * (the tests check 1300 to 1500). A date is one Int: year, month and day are taken out with [year], [month], [day].
 */
object Jalali {
    /** Day 0 of the calendar arithmetic: 1 Farvardin of year 1, in days from 1970. */
    private const val EPOCH = 1948320 - 2440588

    fun fromEpochDay(epochDay: Int): Int {
        val d = epochDay.coerceIn(-492_000, 1_000_000) - EPOCH
        val y = 1 + Math.floorDiv(33L * d + 3, 12053L).toInt()
        val n = (d - firstDay(y)).coerceIn(0, 365)
        val m = (if (n < 216) n / 31 else (n - 6) / 30).coerceIn(0, 11)
        return pack(y, m + 1, (n - (if (m <= 6) m * 31 else m * 30 + 6) + 1).coerceIn(1, 31))
    }

    fun toEpochDay(year: Int, month: Int, day: Int): Int =
        EPOCH + firstDay(year) + (if (month <= 7) (month - 1) * 31 else (month - 1) * 30 + 6) + day - 1

    fun isLeap(year: Int) = Math.floorMod(25 * year + 11, 33) < 8

    fun monthLength(year: Int, month: Int) = if (month <= 6) 31 else if (month < 12 || isLeap(year)) 30 else 29

    fun pack(year: Int, month: Int, day: Int) = year shl 9 or (month shl 5) or day
    fun year(date: Int) = date shr 9
    fun month(date: Int) = date shr 5 and 15
    fun day(date: Int) = date and 31

    private fun firstDay(y: Int) = 365 * (y - 1) + Math.floorDiv(8 * y + 21, 33)
}

/** The same for the Gregorian calendar, packed the same way. */
internal object Gregorian {
    fun fromEpochDay(epochDay: Int): Int {
        val z = epochDay + 719468
        val era = Math.floorDiv(z, 146097)
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val m = if (mp < 10) mp + 3 else mp - 9
        return Jalali.pack(yoe + era * 400 + (if (m <= 2) 1 else 0), m, doy - (153 * mp + 2) / 5 + 1)
    }
}
