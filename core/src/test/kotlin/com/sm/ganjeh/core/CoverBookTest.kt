package com.sm.ganjeh.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CoverBookTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = 10_000_000L

    private class Fake : CoverBook.Disk {
        var at = 1000L; var size = 500L; var gone = false; var deep = true; var works = true
        val there = HashSet<Long>(); var heads = 0; var made = 0; var dropped = 0
        /** the file grows while its picture is made */
        var grows = false
        override fun stat(path: String) = if (gone) null else at to size
        override fun deep(path: String): Boolean { heads++; return deep }
        override fun has(path: String, id: Long) = id in there
        override fun drop(path: String, id: Long) { there.remove(id); dropped++ }
        override fun make(path: String, id: Long, stamp: Long): Boolean { made++; if (grows) size++; if (works) there.add(id); return works }
    }

    private fun book() = CoverBook(File(tmp.root, "covers.txt"))
    /** Looks as often as asked for, as the job does, half a minute apart. Returns how often. */
    private fun CoverBook.see(d: Fake, id: Long = 7, gen: Long = 1): Int {
        var n = 0
        while (n < 9) { n++; clock += 30_000; if (!visit(id, "/s/A film.mkv", 1000, 500, gen, clock, d)) break }
        return n
    }
    private var clock = now

    @Test fun a_plain_video_is_read_once_and_never_touched() {
        val d = Fake().apply { deep = false }
        book().run { assertEquals(1, see(d)); assertEquals(1, see(d)); save() }
        book().run { assertEquals(1, see(d)) }
        assertEquals(1, d.heads); assertEquals(0, d.made)
    }

    @Test fun a_deep_film_gets_one_cover_when_it_has_been_quiet() {
        val d = Fake()
        book().run {
            assertTrue(visit(7, "/s/A film.mkv", 1000, 500, 1, now, d))
            assertTrue("too soon: the system would throw it away", visit(7, "/s/A film.mkv", 1000, 500, 1, now + 5000, d))
            assertEquals(0, d.made); save()
        }
        clock = now + 5000
        book().run { assertEquals(1, see(d)); assertEquals(1, see(d)); assertEquals(CoverBook.OURS, get(7)!!.state); assertEquals("/s/A film.mkv", get(7)!!.path) }
        assertEquals(1 to 1, d.heads to d.made)
    }

    @Test fun a_change_in_the_database_brings_ours_back() {
        val d = Fake()
        val b = book()
        b.see(d); b.see(d, gen = 2)
        assertEquals("the system may have thrown it away", 2, d.made); assertEquals(1, d.heads); assertTrue(7L in d.there)
    }

    @Test fun a_picture_that_is_there_stays() {
        val d = Fake().apply { there.add(7) }
        book().run { see(d); assertEquals(CoverBook.THERE, get(7)!!.state); d.at = 2000; see(d, gen = 3); keep(emptySet(), d) }
        assertEquals(0, d.made); assertEquals("only our own are deleted", 0, d.dropped)
    }

    @Test fun a_file_that_is_still_written_waits() {
        val d = Fake().apply { at = now - 2000 }
        val b = book()
        assertTrue(b.visit(7, "/s/A film.mkv", 1000, 500, 1, now, d)); assertEquals(0, d.heads)
        d.grows = true
        assertEquals("it grew under our hands every time", 9, b.see(d)); assertTrue("nothing half stays", d.there.isEmpty())
        d.grows = false
        b.see(d); assertTrue(7L in d.there)
    }

    @Test fun two_failures_are_enough_until_the_file_changes() {
        val d = Fake().apply { works = false }
        book().run { see(d); assertEquals(CoverBook.FAILED, get(7)!!.state); save() }
        book().run { assertEquals(1, see(d)) }
        assertEquals(2, d.made)
        d.works = true; d.at = 5000
        book().run { see(d); assertEquals(CoverBook.OURS, get(7)!!.state) }
    }

    @Test fun a_changed_or_lost_film() {
        val d = Fake()
        val b = book()
        b.see(d); d.at = 5000
        b.see(d); assertEquals("the old one goes, a new one comes", 1 to 2, d.dropped to d.made)
        b.see(d, 8); assertTrue("a new number needs its own", 8L in d.there)
        b.keep(setOf(8L), d); assertNull(b[7]); assertEquals(setOf(8L), d.there)
        d.there.clear(); b.see(d, 8); assertTrue("the system had thrown it away", 8L in d.there)
        d.gone = true; assertEquals(1, b.see(d, 8))
    }

    @Test fun a_broken_line_harms_only_itself() {
        val d = Fake()
        book().run { see(d); save() }
        File(tmp.root, "covers.txt").appendText("junk\n8 1 2 p 0 /s/قهوه تلخ.mp4\n")
        book().run { assertEquals(CoverBook.OURS, get(7)!!.state); assertNull(get(8)) }
    }
}
