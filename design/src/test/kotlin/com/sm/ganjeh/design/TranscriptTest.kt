package com.sm.ganjeh.design

import org.junit.Assert.assertEquals
import org.junit.Test

class TranscriptTest {
    private fun all(vararg l: String) = Transcript().run { l.forEach { hear(it, false) }; text }

    @Test fun grows() = assertEquals("عکس گربه سیاه", all("عکس", "عکس گربه", "عکس گربه سیاه"))

    @Test fun correctsAWord() {
        assertEquals("عکس گربه", all("عکس گرب", "عکس گربه"))
        assertEquals("عکس", all("اک", "عکس"))
        assertEquals("نمی‌خواهم برم", all("نمی خواهم برم", "نمی‌خواهم برم"))
    }

    @Test fun keepsWhatIsDropped() {
        assertEquals("خب عکس گربه", all("خب عکس گربه", "عکس گربه"))
        assertEquals("عکس گربه خیلی سیاه", all("عکس گربه خیلی سیاه", "عکس گربه سیاه"))
        assertEquals("عکس گربه سیاه", all("عکس گربه سیاه", "عکس"))
        assertEquals("عکس گربه", all("عکس گربه", " "))
    }

    @Test fun beginsAnew() {
        assertEquals("عکس گربه سیاه در حیاط", all("عکس گربه", "سیاه", "سیاه در", "سیاه در حیاط"))
        val t = Transcript()
        t.hear("عکس گربه", false)
        t.hear("عکس سگ", true)
        assertEquals("عکس گربه عکس سگ سفید", t.hear("عکس سگ سفید", false))
        // the last answer tells all of it once more
        assertEquals("عکس گربه عکس سگ سفید", t.hear("عکس گربه عکس سگ سفید", false))
    }

    @Test fun goesOnAfterAPause() {
        val t = Transcript()
        t.hear("عکس گربه", false)
        assertEquals("عکس گربه سیاه", t.hear("عکس گربه سیاه", true))
    }

    @Test fun english() = assertEquals("فایل Report نهایی", all("فایل report", "فایل Report نهایی"))
}
