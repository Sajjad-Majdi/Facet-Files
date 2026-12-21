package com.sm.ganjeh.core.text

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.charset.Charset

internal val W1256: Charset = Charset.forName("windows-1256")
internal val W1252: Charset = Charset.forName("windows-1252")

/** Persian text as an old Windows program saves it. */
internal fun old(s: String): ByteArray = s.replace('ی', 'ي').replace('ک', 'ك').toByteArray(W1256)

class EncodingTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun shortPersianIn1256() {
        for (s in listOf("سلام", "من", "دل", "عشق", "تو", "پدر", "گل", "سگ", "اگه", "مرگ", "چی؟", "و", "پژمان", "شب بخیر", "بله.", "نه!", "رگ", "دیگه نمی‌خوام", "- باشه\n- برو"))
            assertEquals(s, W1256, Encoding.detect(old(s)))
    }

    @Test fun shortTextInUtf8() {
        for (s in listOf("سلام", "و", "گل", "é", "Beyoncé", "naïve", "Привет", "日本", "a", "", "ok", "€5", "“hi”", "e\u0301te\u0301", "سگ", "👍"))
            assertEquals(s, Charsets.UTF_8, Encoding.detect(s.toByteArray()))
    }

    @Test fun latin1252() {
        for (s in listOf("Beyoncé", "Sigur Rós", "Mötley Crüe", "déjà vu", "où es-tu, là ?", "Il était une fois à Paris", "«CAFÉ»", "Don’t stop – “now”", "ÆØÅ", "Þú og ég", "señor ¿qué?", "à", "ÄÖÜ"))
            assertEquals(s, W1252, Encoding.detect(s.toByteArray(W1252)))
    }

    @Test fun arabicStaysArabicPersianBecomesPersian() {
        assertEquals("کی بود؟ یکی از دوستای علی", Encoding.decode(old("کی بود؟ یکی از دوستای علی")))
        val ar = "السلام عليكم، كيف حالك يا صديقي؟"
        assertEquals(ar, Encoding.decode(ar.toByteArray(W1256)))
        assertEquals("في هذه الليلة", Encoding.decode("في هذه الليلة".toByteArray(W1256)))
        assertEquals("می‌خوام برم پیش گلی", Encoding.decode(old("می‌خوام برم پیش گلی")))
    }

    @Test fun mixedTexts() {
        val srt = "1\r\n00:00:01,000 --> 00:00:02,000\r\n<i>سلام</i> John\r\n\r\n2\r\n00:00:03,000 --> 00:00:04,000\r\nI'm at the café with باران\r\n"
        assertEquals(W1256, Encoding.detect(old(srt)))
        val ass = "[Script Info]\nTitle: Default Aegisub file\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,خوبی\\Nمن خوبم"
        assertEquals(ass, Encoding.decode(old(ass)))
        assertEquals("Привет, как дела? Всё хорошо", Encoding.decode("Привет, как дела? Всё хорошо".toByteArray(Charset.forName("windows-1251"))))
    }

    @Test fun boms() {
        val s = "سلام، hi"
        for ((cs, bom) in listOf(Charsets.UTF_8 to "EFBBBF", Charsets.UTF_16LE to "FFFE", Charsets.UTF_16BE to "FEFF")) {
            val b = bom.chunked(2).map { it.toInt(16).toByte() }.toByteArray() + s.toByteArray(cs)
            assertEquals(cs, Encoding.detect(b))
            assertEquals(s, Encoding.decode(b))
        }
    }

    @Test fun utf16WithoutBom() {
        for (s in listOf("سلام", "Hello world\r\n", "سلام دنیا 123", "a", "می‌خوام برم؟"))
            for (cs in listOf(Charsets.UTF_16LE, Charsets.UTF_16BE)) assertEquals("$s $cs", cs, Encoding.detect(s.toByteArray(cs)))
        assertEquals(Charsets.UTF_8, Encoding.detect("a a a a a a a a".toByteArray()))
    }

    @Test fun utf8WithSomeBrokenBytes() {
        val b = "این یک متن فارسی نسبتا بلند است".toByteArray()
        b[10] = 0x20
        assertEquals(Charsets.UTF_8, Encoding.detect(b))
    }

    @Test fun binary() {
        assertTrue(Encoding.looksBinary(byteArrayOf(0x7F, 69, 76, 70, 2, 1, 1, 0, 0, 0, 9, 8, 7, 6, 99, 98, 97)))
        assertFalse(Encoding.looksBinary("سلام".toByteArray(Charsets.UTF_16LE)))
        assertFalse(Encoding.looksBinary("text".toByteArray()))
    }

    // ---- Repair ----

    private fun misread(b: ByteArray, cs: Charset = Charsets.ISO_8859_1) = String(b, cs)

    @Test fun repairs1256ReadAsLatin() {
        for (s in listOf("شادمهر عقیلی", "تقدیر", "محسن یگانه - بهت قول میدم", "دل", "عشق من", "چشمای تو", "پل", "01. گریه کن", "سلام (Remix)", "ابی", "آدم فروش"))
            assertEquals(s, Repair.tag(misread(old(s))))
        // The same through 1252, for the letters that it has a place for.
        assertEquals("شادمهر عقیلی", Repair.tag(misread(old("شادمهر عقیلی"), W1252)))
        assertEquals("ژاله", Repair.tag(misread(old("ژاله"), W1252)))
    }

    @Test fun repairsUtf8ReadAsLatinOr1256() {
        for (cs in listOf(Charsets.ISO_8859_1, W1252)) for (s in listOf("Beyoncé", "Sigur Rós", "شادمهر"))
            if (cs == Charsets.ISO_8859_1 || String(s.toByteArray(), cs).none { it == '\uFFFD' }) assertEquals(s, Repair.tag(misread(s.toByteArray(), cs)))
        assertEquals("سلام دنیا", Repair.tag(misread("سلام دنیا".toByteArray(), W1256)))
    }

    @Test fun repairsDoubleDamage() {
        for (s in listOf("تقدیر", "گریه کن", "Beyoncé")) {
            assertEquals(s, Repair.tag(misread(misread(s.toByteArray()).toByteArray())))
            if (s != "Beyoncé") assertEquals(s, Repair.tag(misread(misread(old(s)).toByteArray())))
        }
    }

    @Test fun leavesGoodTextAlone() {
        for (s in listOf("Beyoncé", "Sigur Rós", "Mötley Crüe", "Motörhead", "Ágætis byrjun", "Þú og ég", "ÆØÅ", "Café del Mar", "Björk", "«CAFÉ»", "Ólafur Arnalds",
            "Années folles", "Señorita", "Édith Piaf", "Ça ira", "À la folie", "ÉTÉ", "Ænima", "Tiësto", "AC/DC", "will.i.am", "Mr. Brightside", "شادمهر عقیلی", "فيروز - كيفك انت", "السلام عليكم",
            "Кино", "周杰伦", "(Live @ Paris)", "Don’t", "naïve", "R.E.M.", "S.O.S. (feat. will.i.am)")) {
            assertEquals(s, Repair.tag(s))
            assertFalse(s, Repair.looksBroken(s))
        }
        assertEquals("علی زندوکیلی", Repair.tag("علي زندوكيلي"))
    }

    @Test fun trims() {
        assertEquals("تقدیر", Repair.tag("  تقدیر \u0000\u0000"))
        assertEquals("My Song", Repair.tag("My   Song [ www.example.com ]"))
        assertEquals("My Song", Repair.tag("My Song (Music-Fa.Com)"))
        assertEquals("My Song", Repair.tag("My Song - www.example.ir"))
        assertEquals("My Song", Repair.tag("My Song | RadioExample.com"))
        assertEquals("My Song", Repair.tag("My Song [@some_channel]"))
        assertEquals("www.example.com", Repair.tag("www.example.com"))
        assertEquals("", Repair.tag(" \u0000 "))
    }

    @Test fun looksBroken() {
        assertTrue(Repair.looksBroken(misread(old("شادمهر"))))
        assertTrue(Repair.looksBroken("???? ????"))
        assertTrue(Repair.looksBroken("a\uFFFDb"))
        assertFalse(Repair.looksBroken("What???"))
        assertFalse(Repair.looksBroken("Hello"))
    }

    // ---- Search ----

    @Test fun norm() {
        assertEquals("می خواهم", SearchText.norm("  مي   خواهم "))
        assertEquals(SearchText.norm("میخواهم"), SearchText.norm("می‌خواهَم"))
        assertEquals("کتاب 123", SearchText.norm("كتاب ۱۲٣"))
        assertEquals("beyonce sigur ros", SearchText.norm("Beyoncé SIGUR Rós"))
        assertEquals("ازاده", SearchText.norm("آزاده"))
    }

    @Test fun match() {
        assertArrayEquals(intArrayOf(0, 8), SearchText.match("می خواهم", "می‌خواهم برم").let { r -> intArrayOf(r!!.first(), r.last()) })
        assertArrayEquals(intArrayOf(3, 7), SearchText.match("song", "My-Song.mp3"))
        assertArrayEquals(intArrayOf(0, 3, 9, 12), SearchText.match("two one", "one, and two"))
        assertNull(SearchText.match("three", "one two"))
        assertArrayEquals(IntArray(0), SearchText.match(" ", "one"))
        assertArrayEquals(intArrayOf(3, 5), SearchText.match("12", "عکس۱۲"))
        assertArrayEquals(intArrayOf(0, 6), SearchText.match("کتاب", "كِتاب نو").let { intArrayOf(it!![0], it[1] + 1) })
    }

    // ---- Text files ----

    @Test fun textFileKeepsItsForm() {
        val f = File(tmp.root, "متن.txt")
        val body = "سطر اول\r\nسطر دوم\r\n"
        for ((cs, bom) in listOf(Charsets.UTF_8 to byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()), Charsets.UTF_8 to ByteArray(0),
            Charsets.UTF_16LE to byteArrayOf(0xFF.toByte(), 0xFE.toByte()), W1256 to ByteArray(0))) {
            val bytes = bom + if (cs == W1256) old(body) else body.toByteArray(cs)
            f.writeBytes(bytes)
            val t = TextFiles.load(f.path)
            assertEquals("سطر اول\nسطر دوم\n", t.text)
            assertEquals(cs, t.charset)
            assertEquals("\r\n", t.eol)
            assertEquals(cs, TextFiles.save(f.path, t.text, t))
            assertArrayEquals(bytes, f.readBytes())
        }
        assertEquals(listOf("متن.txt"), tmp.root.list()!!.toList())
    }

    @Test fun textFileFallsBackToUtf8() {
        val f = File(tmp.root, "a.txt")
        f.writeBytes(old("سلام دوست من"))
        val t = TextFiles.load(f.path)
        assertEquals(Charsets.UTF_8, TextFiles.save(f.path, t.text + " ۱۲ 👍", t))
        assertEquals("سلام دوست من ۱۲ 👍", TextFiles.load(f.path).text)
    }

    @Test fun cutTextFile() {
        val f = File(tmp.root, "a.txt")
        f.writeText("سلام سلام")
        val t = TextFiles.load(f.path, 5)
        assertTrue(t.isCut)
        assertEquals("سل", t.text)
        try { TextFiles.save(f.path, "x", t); throw AssertionError() } catch (_: IOException) { }
        assertEquals("سلام سلام", f.readText())
        try { TextFiles.load(File(tmp.root, "none").path); throw AssertionError() } catch (_: IOException) { }
    }
}
