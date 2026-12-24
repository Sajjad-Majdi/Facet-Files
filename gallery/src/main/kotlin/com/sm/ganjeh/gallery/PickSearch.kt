package com.sm.ganjeh.gallery

import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.Jalali
import com.sm.ganjeh.core.text.SearchText
import java.time.LocalDate
import java.util.TimeZone

/**
 * The search of the picker: file name, album (folder name and shown name) and date. A date is a word such as today, a week day,
 * a month (Jalali in Persian; Gregorian in both languages) or a year. Every word of the question must fit.
 * Prepared once for a library, off the main thread.
 */
internal class PickSearch(pics: List<Pic>, albumName: (String) -> String, now: Long, private val zone: TimeZone = TimeZone.getDefault()) {
    private class Item(val text: String, val day: Int, val jalali: Int, val greg: Int)

    private val today = Fmt.epochDay(now, zone)
    private val items = HashMap<Long, Item>(pics.size * 2)

    init {
        val albums = HashMap<String, String>()
        var day = Int.MIN_VALUE
        var jalali = 0
        var greg = 0
        for (p in pics) {
            val d = Fmt.epochDay(p.time, zone)
            if (d != day) {
                day = d
                jalali = Jalali.fromEpochDay(d)
                greg = gregorian(d)
            }
            val album = albums.getOrPut(p.dir) { SearchText.norm(albumName(p.dir) + " " + p.dir.substringAfterLast('/')) }
            items[p.id] = Item(SearchText.norm(p.name) + "\n" + album, day, jalali, greg)
        }
    }

    /** Those of [pics] that fit [query], in their order. */
    fun filter(pics: List<Pic>, query: String): List<Pic> {
        val terms = terms(query)
        if (terms.isEmpty()) return pics
        return pics.filter { p -> items[p.id]?.let { i -> terms.all { it(i) } } == true }
    }

    private fun terms(query: String): List<(Item) -> Boolean> {
        var q = SearchText.norm(query)
        for ((two, one) in JOINED) q = q.replace(two, one)
        val words = q.split(' ').filter { it.isNotEmpty() }
        val jalaliMonth = words.fold(0) { m, w -> m or months(w, JALALI) }
        val gregMonth = words.fold(0) { m, w -> m or months(w, GREGORIAN) or months(w, ENGLISH) }
        return words.map { w ->
            val number = w.toIntOrNull()
            // beside a month a small number is its day
            if (number != null && number in 1..31 && w.length <= 2 && (jalaliMonth or gregMonth) != 0) {
                { i: Item -> jalaliMonth has Jalali.month(i.jalali) && Jalali.day(i.jalali) == number || gregMonth has Jalali.month(i.greg) && Jalali.day(i.greg) == number }
            } else term(w, number)
        }
    }

    private fun term(w: String, number: Int?): (Item) -> Boolean {
        val jm = months(w, JALALI)
        val gm = months(w, GREGORIAN) or months(w, ENGLISH)
        val week = months(w, WEEK_FA) or months(w, WEEK_EN)
        val jy = if (number != null && number in 1300..1499) number else 0
        val gy = if (number != null && number in 1900..2099) number else 0
        val days = days(w)
        return { i ->
            i.text.contains(w) || jm has Jalali.month(i.jalali) || gm has Jalali.month(i.greg) ||
                // bit 1 = Saturday, as in the lists of names
                week has Math.floorMod(i.day + 5, 7) + 1 || jy != 0 && Jalali.year(i.jalali) == jy || gy != 0 && Jalali.year(i.greg) == gy ||
                days != null && i.day in days
        }
    }

    /** The days a word such as yesterday stands for. */
    private fun days(w: String): IntRange? {
        fun jalaliYear(y: Int) = Jalali.toEpochDay(y, 1, 1)
        val j = Jalali.fromEpochDay(today)
        return when (w) {
            "امروز", "today" -> today..today
            "دیروز", "yesterday" -> today - 1..today - 1
            "thisweek", "اینهفته" -> today - 6..today
            "thismonth", "اینماه" -> (if (Fmt.fa) today - Jalali.day(j) + 1 else today - Jalali.day(gregorian(today)) + 1)..today
            "امسال" -> jalaliYear(Jalali.year(j))..today
            "پارسال" -> jalaliYear(Jalali.year(j) - 1) until jalaliYear(Jalali.year(j))
            else -> null
        }
    }

    private infix fun Int.has(bit: Int) = this shr bit and 1 != 0

    /** The names [w] stands for, as bits from 1: the whole name, or its first three letters and more. */
    private fun months(w: String, names: List<String>): Int {
        var m = 0
        for (i in names.indices) if (names[i] == w) return 1 shl (i + 1) else if (w.length >= 3 && names[i].startsWith(w)) m = m or (1 shl (i + 1))
        return m
    }

    private fun gregorian(day: Int) = LocalDate.ofEpochDay(day.toLong()).let { Jalali.pack(it.year, it.monthValue, it.dayOfMonth) }

    private companion object {
        fun list(s: String) = s.split(' ').map(SearchText::norm)

        val JALALI = list("فروردین اردیبهشت خرداد تیر مرداد شهریور مهر آبان آذر دی بهمن اسفند")
        val GREGORIAN = list("ژانویه فوریه مارس آوریل مه ژوئن ژوئیه اوت سپتامبر اکتبر نوامبر دسامبر")
        val ENGLISH = list("january february march april may june july august september october november december")
        val WEEK_FA = list("شنبه یکشنبه دوشنبه سه‌شنبه چهارشنبه پنجشنبه جمعه")
        val WEEK_EN = list("saturday sunday monday tuesday wednesday thursday friday")

        /** Names written in two words. */
        val JOINED = listOf("یک شنبه", "دو شنبه", "سه شنبه", "چهار شنبه", "پنج شنبه", "این هفته", "این ماه", "this week", "this month")
            .map { SearchText.norm(it).let { s -> s to s.replace(" ", "") } }
    }
}
