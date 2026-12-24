package com.sm.ganjeh.core.text

import java.util.TimeZone
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SearchTextTest {
    private fun near(q: String, name: String) = SearchText.Near(q).ranges(name)

    @Test fun soundAlikeLettersAreNear() {
        assertNull(SearchText.match("گذارش", "گزارش.pdf"))
        assertNotNull(near("گذارش", "گزارش.pdf"))
        assertNotNull(near("طهران", "تهران.jpg"))
    }

    @Test fun oneLetterMayBeOff() {
        assertArrayEquals(intArrayOf(0, 7), near("invoce", "Invoice 12.pdf"))
        assertNotNull(near("invoicce", "invoice.pdf"))
        assertNotNull(near("invoise", "invoice.pdf"))
        assertNull(near("invce", "invoice.pdf"))
    }

    @Test fun shortWordsAndNumbersStayExact() {
        assertNull(near("cat", "car.jpg"))
        assertNull(near("2024", "IMG_2025.jpg"))
    }

    @Test fun monthsOfBothCalendars() {
        val utc = TimeZone.getTimeZone("UTC")
        val day = 86_400_000L
        // 1 Azar 1404 = 22 November 2025
        val azar = Spans.of(Spans.PICKED, 140409, 0, true, utc)
        assertEquals(Jalali.toEpochDay(1404, 9, 1) * day, azar[0])
        assertEquals(30 * day, azar[1] - azar[0])
        assertEquals(140409, Spans.monthOf(azar[0], true, utc))
        val dec = Spans.of(Spans.PICKED, 202512, 0, false, utc)
        assertEquals(31 * day, dec[1] - dec[0])
    }
}
