package com.sm.ganjeh.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FilmStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val a = "/s/Download/ADM/Dune.2021.mkv"
    private val b = "/s/Movies/Heat.1995.mkv"

    private fun store() = FilmStore(File(tmp.root, "films")).also { it.open() }

    @Test fun a_cover_lives_through_a_cold_start() {
        store().run { assertNull(knows(a, 5000)); put(a, 5000, byteArrayOf(1, 2, 3)) }
        store().run {
            assertEquals(true, knows(a, 5000))
            assertEquals(listOf<Byte>(1, 2, 3), get(a, 5000)!!.toList())
            assertEquals("the finer clock of the file system", true, knows(a, 5678))
            assertEquals("a caller that does not know the date", true, knows(a, 0))
            assertNull(knows(b, 5000))
        }
    }

    @Test fun a_failure_is_kept_until_the_file_changes() {
        store().put(a, 5000, null)
        store().run {
            assertEquals(false, knows(a, 5000))
            assertNull(get(a, 5000))
            assertNull("the file has changed: one new try", knows(a, 9000))
            put(a, 9000, byteArrayOf(7))
        }
        store().run { assertEquals(true, knows(a, 9000)); assertNull(knows(a, 5000)) }
        assertEquals("nothing of the old one is left", 1, File(tmp.root, "films").list()!!.size)
    }

    @Test fun covers_of_films_that_are_gone_go_too() {
        store().run { put(a, 5000, byteArrayOf(1)); put(b, 5000, null); tidy(listOf(b)); assertNull(knows(a, 5000)); assertEquals(false, knows(b, 5000)) }
        assertEquals(1, File(tmp.root, "films").list()!!.size)
    }

    @Test fun foreign_and_half_files_do_no_harm() {
        val d = File(tmp.root, "films").apply { mkdirs() }
        File(d, "0000000000000001.new").writeText("x"); File(d, "junk").writeText("x"); File(d, "zz-1.webp").writeText("x")
        store()
        assertEquals(0, d.list()!!.size)
    }

    @Test fun only_one_film_at_a_time_and_photos_never_wait() {
        val film = { s: String -> s.startsWith("f") }
        assertEquals("the newest first", 2, Queue.next(listOf("p1", "f1", "f2"), false, film))
        assertEquals("a film is running: the photo goes on", 0, Queue.next(listOf("p1", "f1", "f2"), true, film))
        assertEquals("only films are left: they wait", -1, Queue.next(listOf("f1", "f2"), true, film))
        assertEquals(-1, Queue.next(emptyList<String>(), false, film))
        // four workers that never finish: one of them holds a film, the other three get photos
        val wishes = mutableListOf("p1", "p2", "p3", "f1", "f2", "f3")
        val run = ArrayList<String>()
        repeat(4) { val i = Queue.next(wishes, run.any(film), film); if (i >= 0) run.add(wishes.removeAt(i)) }
        assertEquals(1, run.count(film)); assertEquals(3, run.count { !film(it) })
    }

    @Test fun what_is_listed() {
        val p = "/storage/emulated/0/Download/ADM/x"
        assertTrue(Listed.shows(1, "image/jpeg", p)); assertTrue(Listed.shows(3, "video/mp4", p))
        assertTrue("a film in a hidden folder", Listed.shows(0, "video/x-matroska", p))
        assertFalse("a photo in a hidden folder", Listed.shows(0, "image/jpeg", p))
        assertFalse(Listed.shows(0, null, p)); assertFalse(Listed.shows(2, "audio/mpeg", p))
        for (d in listOf("/storage/emulated/0/Android/data/org.telegram/files/x.mp4", "/storage/emulated/0/DCIM/.thumbnails/x.mp4", "/storage/emulated/0/.ganjeh-trash/1/x.mp4", "/storage/emulated/0/App/cache/x.mp4"))
            assertFalse(d, Listed.shows(0, "video/mp4", d))
    }

    @Test fun ten_bits_are_told_by_the_track() {
        assertTrue(FilmStore.isDeep("video/hevc", 2, 0)); assertTrue(FilmStore.isDeep("video/hevc", 0x1000, 6))
        assertFalse("8 bits", FilmStore.isDeep("video/hevc", 1, 3)); assertFalse(FilmStore.isDeep("video/avc", 8, 3)); assertFalse(FilmStore.isDeep("video/hevc", -1, 0)); assertFalse(FilmStore.isDeep(null, -1, 0))
        assertTrue("HDR says it too", FilmStore.isDeep("video/hevc", -1, 6))
        assertTrue(FilmStore.isDeep("video/av01", 2, 0)); assertFalse(FilmStore.isDeep("video/av01", 1, 0))
        assertTrue(FilmStore.isDeep("video/x-vnd.on2.vp9", 4, 0)); assertFalse(FilmStore.isDeep("video/x-vnd.on2.vp9", 1, 0))
    }

    @Test fun a_folder_can_hide_what_lies_deeper() {
        val f = File(tmp.root, "a/b/c.mkv").apply { parentFile!!.mkdirs(); writeText("") }
        assertFalse(FilmStore.isHidden(f.path))
        File(tmp.root, "a/.nomedia").writeText("")
        assertTrue(FilmStore.isHidden(f.path))
    }
}
