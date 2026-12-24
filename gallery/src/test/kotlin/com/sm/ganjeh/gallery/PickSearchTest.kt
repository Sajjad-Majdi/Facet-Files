package com.sm.ganjeh.gallery

import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.text.Jalali
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class PickSearchTest {
    private val utc = TimeZone.getTimeZone("UTC")

    private fun pic(id: Long, dir: String, name: String, y: Int, m: Int, d: Int) =
        Pic(id, dir, name, Jalali.toEpochDay(y, m, d) * 86_400_000L + 3_600_000, 0, 1, 1, 1, -1, false)

    // 1 and 2 Azar 1404 = 22 and 23 November 2025
    private val pics = listOf(
        pic(1, "/a/DCIM/Camera", "IMG_1.jpg", 1404, 9, 2),
        pic(2, "/a/Download", "cat.png", 1404, 9, 1),
        pic(3, "/a/DCIM/Camera", "IMG_3.jpg", 1403, 1, 10),
    )
    private val search = PickSearch(pics, { if (it.endsWith("Camera")) "دوربین" else "دانلودها" }, pics[0].time, utc)

    private fun ids(q: String) = search.filter(pics, q).map { it.id }

    @Test fun nameAndAlbum() {
        assertEquals(listOf(2L), ids("cat"))
        assertEquals(listOf(1L, 3L), ids("دوربین"))
        assertEquals(listOf(1L, 3L), ids("camera"))
        assertEquals(listOf(2L), ids("دانلود"))
        assertEquals(listOf(1L, 2L, 3L), ids("  "))
    }

    @Test fun dates() {
        assertEquals(listOf(1L), ids("امروز"))
        assertEquals(listOf(2L), ids("دیروز"))
        assertEquals(listOf(1L, 2L), ids("آذر"))
        assertEquals(listOf(1L, 2L), ids("آذر ۱۴۰۴"))
        assertEquals(listOf(3L), ids("۱۴۰۳"))
        assertEquals(listOf(1L, 2L), ids("November"))
        assertEquals(listOf(1L, 2L), ids("2025"))
        assertEquals(listOf(2L), ids("۱ آذر"))
    }

    @Test fun wordsNarrow() {
        assertEquals(listOf(1L), ids("دوربین آذر"))
        assertEquals(emptyList<Long>(), ids("cat دوربین"))
    }
}
