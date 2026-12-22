package com.sm.ganjeh.core

import com.sm.ganjeh.core.CoverNeed.Said
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        /** what the system says, film by film; and who was asked */
        val says = HashMap<Long, Said>(); val asked = ArrayList<Long>()
        override fun ask(path: String, id: Long, stamp: Long): Said { asked += id; return says[id] ?: Said.FAILED }
        override fun stat(path: String) = if (gone) null else at to size
        override fun deep(path: String): Boolean { heads++; return deep }
        override fun has(path: String, id: Long) = id in there
        override fun drop(path: String, id: Long) { there.remove(id); dropped++ }
        override fun make(path: String, id: Long, stamp: Long): Boolean { made++; if (grows) size++; if (works) there.add(id); return works }
    }

    private fun need(print: String = "build 1") = CoverNeed(File(tmp.root, "need.txt"), print)
    /** A phone that is known to need us. */
    private fun book() = CoverBook(File(tmp.root, "covers.txt"), need().apply { while (!needed) hear(1, Said.FAILED) })

    /** One run of the job over these films, 30 s after the last. Returns whether another one is wanted soon. */
    private fun job(d: Fake, vararg ids: Long, print: String = "build 1", alive: () -> Boolean = { true }): Boolean {
        clock += 30_000
        val b = CoverBook(File(tmp.root, "covers.txt"), need(print))
        val more = ids.count { b.visit(it, "/s/$it.mkv", 1000, 500, 1, clock, d) } > 0
        return (b.ask(d, alive) || more).also { b.save() }
    }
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

    @Test fun a_healthy_system_is_asked_once_and_left_alone() {
        val d = Fake().apply { says[7] = Said.PICTURE }
        assertTrue(job(d, 7, 8)); assertTrue("not before the film is quiet", d.asked.isEmpty())
        assertFalse("nothing more to do", job(d, 7, 8))
        assertTrue(need().healthy); assertEquals(1, d.asked.size); assertEquals(0, d.made)
        job(d, 7, 8, 9); job(d, 7, 8, 9)
        assertEquals(1, d.asked.size); assertEquals(0, d.made)
    }

    @Test fun a_system_that_fails_on_two_films_needs_us() {
        val d = Fake()
        job(d, 7, 8); assertTrue(job(d, 7, 8))
        assertTrue(need().needed); assertEquals(setOf(7L, 8L), d.asked.toSet()); assertEquals("not before it is known", 0, d.made)
        job(d, 7, 8); assertEquals(setOf(7L, 8L), d.there); assertEquals(2, d.asked.size)
    }

    @Test fun a_single_film_is_asked_twice() {
        val d = Fake()
        job(d, 7); assertTrue(job(d, 7)); assertTrue(need().open)
        assertTrue(job(d, 7)); assertTrue(need().needed); assertEquals(2, d.asked.size)
        assertFalse(job(d, 7)); assertEquals(setOf(7L), d.there)
    }

    @Test fun one_broken_film_does_not_make_a_system_sick() {
        val d = Fake().apply { says[8] = Said.PICTURE }
        job(d, 7); job(d, 7); assertTrue(need().open)
        job(d, 7, 8); job(d, 7, 8); assertTrue("the second film was asked before the first one again", need().healthy)
        assertEquals(0, d.made)
    }

    @Test fun no_answer_decides_nothing() {
        val d = Fake().apply { says[7] = Said.NOTHING }
        repeat(9) { job(d, 7) }
        assertTrue(need().open); assertEquals(0, d.made); assertFalse("it does not run for ever", job(d, 7))
        // stopped in the middle, or the file went: a failure then is no answer either
        val e = Fake()
        job(e, 9); var n = 0
        assertTrue(job(e, 9) { n++ == 0 }); assertEquals(1, e.asked.size); assertFalse(need().needed)
        job(e, 9); assertTrue("only one failure counts so far", need().open)
        // a film with its own cover inside is never asked again
        val f = Fake().apply { says[5] = Said.USELESS }
        repeat(4) { job(f, 5) }
        assertEquals(1, f.asked.size)
    }

    @Test fun without_deep_films_nobody_is_asked() {
        val d = Fake().apply { deep = false }
        repeat(3) { job(d, 7, 8) }
        assertTrue(need().open); assertTrue(d.asked.isEmpty()); assertFalse(File(tmp.root, "need.txt").exists())
    }

    @Test fun another_build_of_the_system_is_asked_again() {
        val d = Fake().apply { says[7] = Said.PICTURE }
        job(d, 7); job(d, 7); assertTrue(need().healthy); assertTrue(need("build 2").open)
        d.says.clear()
        repeat(4) { job(d, 7, print = "build 2") }
        assertTrue(need("build 2").needed); assertEquals(setOf(7L), d.there)
        // and back: ours stay
        assertTrue(need("build 3").open); job(d, 7, print = "build 3")
        assertEquals(setOf(7L), d.there); assertEquals(0, d.dropped)
    }

    @Test fun a_broken_line_harms_only_itself() {
        val d = Fake()
        book().run { see(d); save() }
        File(tmp.root, "covers.txt").appendText("junk\n8 1 2 p 0 /s/قهوه تلخ.mp4\n")
        book().run { assertEquals(CoverBook.OURS, get(7)!!.state); assertNull(get(8)) }
    }
}
