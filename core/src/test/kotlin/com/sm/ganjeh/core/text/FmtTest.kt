package com.sm.ganjeh.core.text

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

class FmtTest {
    private val tehran = TimeZone.getTimeZone("Asia/Tehran")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(ZoneId.of("Asia/Tehran")).toInstant().toEpochMilli()
    private val now = at("2025-12-08T10:00:00") // Monday, 17 Azar 1404

    /** Without the invisible isolates. */
    private fun String.bare() = replace("\u2067", "").replace("\u2069", "")

    @Before @After fun persian() { Fmt.fa = true }

    // ---- Jalali ----

    /** Borkowski's method with its table of breaks: another way to the same calendar. Returns March day of 1 Farvardin and leap. */
    private fun reference(jy: Int): Pair<LocalDate, Boolean> {
        val breaks = intArrayOf(-61, 9, 38, 199, 426, 686, 756, 818, 1111, 1181, 1210, 1635, 2060, 2097, 2192, 2262, 2324, 2394, 2456, 3178)
        val gy = jy + 621
        var leapJ = -14; var jp = breaks[0]; var jump = 0
        for (i in 1 until breaks.size) {
            jump = breaks[i] - jp
            if (jy < breaks[i]) break
            leapJ += jump / 33 * 8 + jump % 33 / 4
            jp = breaks[i]
        }
        var n = jy - jp
        leapJ += n / 33 * 8 + (n % 33 + 3) / 4
        if (jump % 33 == 4 && jump - n == 4) leapJ++
        val leapG = gy / 4 - (gy / 100 + 1) * 3 / 4 - 150
        val march = 20 + leapJ - leapG
        if (jump - n < 6) n = n - jump + (jump + 4) / 33 * 33
        var leap = ((n + 1) % 33 - 1) % 4
        if (leap == -1) leap = 4
        return LocalDate.of(gy, 3, 1).plusDays(march - 1L) to (leap == 0)
    }

    @Test fun jalaliAgainstReference() {
        for (y in 1300..1500) {
            val (first, leap) = reference(y)
            assertEquals("$y", first.toEpochDay().toInt(), Jalali.toEpochDay(y, 1, 1))
            assertEquals("$y", leap, Jalali.isLeap(y))
            var day = first.toEpochDay().toInt()
            for (m in 1..12) for (d in 1..Jalali.monthLength(y, m)) {
                assertEquals(Jalali.pack(y, m, d), Jalali.fromEpochDay(day))
                assertEquals(day, Jalali.toEpochDay(y, m, d))
                day++
            }
            assertEquals(day, Jalali.toEpochDay(y + 1, 1, 1))
        }
    }

    @Test fun knownDates() {
        for ((j, g) in listOf("1300-1-1" to "1921-03-21", "1348-10-11" to "1970-01-01", "1357-11-22" to "1979-02-11", "1375-12-30" to "1997-03-20", "1399-12-30" to "2021-03-20",
            "1400-1-1" to "2021-03-21", "1403-12-30" to "2025-03-20", "1404-1-1" to "2025-03-21", "1404-9-12" to "2025-12-03", "1405-10-1" to "2026-12-22", "1408-12-30" to "2030-03-20")) {
            val (y, m, d) = j.split('-').map { it.toInt() }
            assertEquals(j, LocalDate.parse(g).toEpochDay().toInt(), Jalali.toEpochDay(y, m, d))
            assertEquals(j, Jalali.pack(y, m, d), Jalali.fromEpochDay(LocalDate.parse(g).toEpochDay().toInt()))
        }
    }

    @Test fun gregorian() {
        for (day in -40_000..60_000) {
            val d = LocalDate.ofEpochDay(day.toLong())
            assertEquals(Jalali.pack(d.year, d.monthValue, d.dayOfMonth), Gregorian.fromEpochDay(day))
        }
    }

    // ---- Fmt ----

    @Test fun numbers() {
        assertEquals("۰", Fmt.num(0))
        assertEquals("۹۹۹", Fmt.num(999))
        assertEquals("۱٬۲۳۴٬۵۶۷", Fmt.num(1234567))
        assertEquals("-۱٬۰۰۰", Fmt.num(-1000))
        assertEquals("-۱۰۰", Fmt.num(-100))
        assertEquals("نسخه ۲", Fmt.digits("نسخه 2"))
        assertEquals("۴۵٪", Fmt.percent(45))
        assertEquals("۱۲ آهنگ", Fmt.count(12, "آهنگ", "song", "songs").bare())
        Fmt.fa = false
        assertEquals("1,234,567", Fmt.num(1234567))
        assertEquals("1 song", Fmt.count(1, "آهنگ", "song", "songs"))
        assertEquals("0 songs", Fmt.count(0, "آهنگ", "song", "songs"))
    }

    @Test fun sizes() {
        assertEquals("\u2067۱٫۲ گیگابایت\u2069", Fmt.size(1_200_000_000))
        assertEquals("۹٫۱" to "GB", Fmt.sizeParts(9_120_000_000)); assertEquals("۵۱۲" to "MB", Fmt.sizeParts(512_000_000)); assertEquals("۱٫۱" to "TB", Fmt.sizeParts(1_100_000_000_000))
        assertEquals("۰ بایت", Fmt.size(0).bare())
        assertEquals("۳ مگابایت بر ثانیه", Fmt.speed(3_000_000).bare())
        Fmt.fa = false
        for ((n, s) in listOf(999L to "999 B", 1000L to "1 KB", 1234L to "1.2 KB", 9_949L to "9.9 KB", 9_960L to "10 KB", 34_567L to "35 KB", 999_499L to "999 KB", 999_500L to "1 MB", 1_234_567L to "1.2 MB",
            12_345_678L to "12 MB", 1_200_000_000L to "1.2 GB", 12_345_000_000L to "12.3 GB", 128_000_000_000L to "128 GB", 1_500_000_000_000L to "1.5 TB", -5L to "0 B"))
            assertEquals(s, Fmt.size(n))
        Fmt.size(Long.MAX_VALUE)
    }

    @Test fun times() {
        assertEquals("۳:۰۷", Fmt.time(187_000))
        assertEquals("۰۹:۰۵", Fmt.clock(at("2025-12-08T09:05:59"), tehran))
        Fmt.fa = false
        assertEquals("0:00", Fmt.time(999))
        assertEquals("1:02:09", Fmt.time(3_729_999))
        assertEquals("-0:05", Fmt.time(-5000))
        assertEquals("100:00:00", Fmt.time(360_000_000))
        assertEquals("23:59", Fmt.clock(at("2025-12-08T23:59:00"), tehran))
    }

    @Test fun titles() {
        fun t(s: String) = Fmt.dayTitle(at(s), now, tehran).bare()
        assertEquals("امروز", t("2025-12-08T00:00:00"))
        assertEquals("امروز", t("2025-12-08T23:59:59"))
        assertEquals("دیروز", t("2025-12-07T23:59:59"))
        assertEquals("شنبه", t("2025-12-06T12:00:00"))
        assertEquals("سه‌شنبه", t("2025-12-02T12:00:00"))
        assertEquals("۱۰ آذر", t("2025-12-01T12:00:00"))
        assertEquals("۱ فروردین", t("2025-03-21T12:00:00"))
        assertEquals("۳۰ اسفند ۱۴۰۳", t("2025-03-20T12:00:00"))
        assertEquals("۱۸ آذر", t("2025-12-09T12:00:00"))
        assertEquals("۱۲ آذر ۱۴۰۴", Fmt.date(at("2025-12-03T12:00:00"), tehran).bare())
        assertEquals("۱۲ آذر ۱۴۰۴، ۱۲:۰۰", Fmt.dateTime(at("2025-12-03T12:00:00"), tehran).bare())
        assertEquals("آذر", Fmt.monthTitle(at("2025-12-03T12:00:00"), now, tehran))
        assertEquals("آذر ۱۴۰۳", Fmt.monthTitle(at("2024-12-03T12:00:00"), now, tehran).bare())
        assertEquals("۱۴۰۴", Fmt.yearTitle(now, tehran))
        Fmt.fa = false
        assertEquals("Today", t("2025-12-08T00:00:00"))
        assertEquals("Yesterday", t("2025-12-07T12:00:00"))
        assertEquals("Sat", t("2025-12-06T12:00:00"))
        assertEquals("1 Dec", t("2025-12-01T12:00:00"))
        assertEquals("3 Dec 2024", t("2024-12-03T12:00:00"))
        assertEquals("December 2024", Fmt.monthTitle(at("2024-12-03T12:00:00"), now, tehran))
        assertEquals("December", Fmt.monthTitle(at("2025-12-03T12:00:00"), now, tehran))
        assertEquals("2025", Fmt.yearTitle(now, tehran))
        Fmt.fa = true
        for (ms in listOf(Long.MIN_VALUE, -1_000_000_000_000_000L, 0L, 1_000_000_000_000_000L, Long.MAX_VALUE)) {
            assertTrue(Fmt.dayTitle(ms, now, tehran).isNotEmpty())
            assertTrue(Fmt.monthTitle(ms, now, tehran).isNotEmpty())
            assertTrue(Fmt.date(ms, tehran).isNotEmpty())
        }
    }

    @Test fun speed() {
        var sum = 0
        fun run(): Long { val s = System.nanoTime(); for (i in 0 until 20_000) sum += Fmt.dayTitle(now - i * 20_000_000L, now, tehran).length; return (System.nanoTime() - s) / 1000 }
        val cold = run(); var best = cold
        repeat(5) { best = minOf(best, run()) }
        val s = System.nanoTime()
        for (i in 0 until 20_000) sum += Jalali.fromEpochDay(Fmt.epochDay(now - i * 20_000_000L, tehran))
        println("SPEED 20,000 dayTitle: first $cold us, best $best us; 20,000 epochDay + Jalali: ${(System.nanoTime() - s) / 1000} us ($sum)")
        assertTrue("$cold us", cold < 500_000)
    }
}
