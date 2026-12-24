package com.sm.ganjeh.files

import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.ops.Reason
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.sm.ganjeh.core.ops.Entry as Disk

class LogicTest {
    private fun f(name: String, size: Long = 1, at: Long = 0) = Disk("/x/$name", name, false, size, at)
    private fun d(name: String, at: Long = 0) = Disk("/x/$name", name, true, 0, at)
    private fun sort(w: Way, vararg e: Disk) = e.toList().shuffled(java.util.Random(3)).sortedWith(order(w)).map { it.name }

    @Test fun foldersComeFirstInEveryOrder() {
        val all = arrayOf(f("b.txt", 5, 3), d("z", 1), f("a10.txt", 7, 1), f("a2.txt", 7, 2), d("a", 9))
        assertEquals(listOf("a", "z", "a2.txt", "a10.txt", "b.txt"), sort(Way(By.NAME), *all))
        assertEquals(listOf("z", "a", "b.txt", "a10.txt", "a2.txt"), sort(Way(By.NAME, true), *all))
        assertEquals(listOf("a", "z", "b.txt", "a2.txt", "a10.txt"), sort(Way(By.DATE, true), *all))
        assertEquals(listOf("a", "z", "a2.txt", "a10.txt", "b.txt"), sort(Way(By.SIZE, true), *all))
    }

    @Test fun typeOrderKeepsKindsAndEndingsTogether() {
        val l = sort(Way(By.TYPE), f("b.pdf"), f("c.png"), f("a.jpg"), f("z.jpg"), f("d.mp3"), d("k"))
        assertEquals(listOf("k", "a.jpg", "z.jpg", "c.png", "d.mp3", "b.pdf"), l)
    }

    @Test fun wayIsSavedAndBadOnesAreRefused() {
        val w = Way(By.SIZE, true, 2)
        assertEquals(w, Way.load(w.save()))
        assertNull(Way.load(null)); assertNull(Way.load("")); assertNull(Way.load("9 0 0")); assertNull(Way.load("1 0 7")); assertNull(Way.load("x"))
    }

    @Test fun crumbsAreTheFoldersAbove() {
        val c = crumbs("/storage/emulated/0/DCIM/Camera/Old", "/storage/emulated/0", "Phone")
        assertEquals(listOf("Phone", "DCIM", "Camera"), c.map { it.name })
        assertEquals(listOf("/storage/emulated/0", "/storage/emulated/0/DCIM", "/storage/emulated/0/DCIM/Camera"), c.map { it.path })
        assertTrue(crumbs("/storage/emulated/0", "/storage/emulated/0", "Phone").isEmpty())
        assertEquals(listOf("Phone"), crumbs("/storage/emulated/0/DCIM", "/storage/emulated/0", "Phone").map { it.name })
        assertTrue(crumbs("/storage/emulated/01/x", "/storage/emulated/0", "Phone").isEmpty())
    }

    @Test fun patternNumbersKeepTheirWidthAndDigits() {
        val l = List(3) { f("old$it.jpg") }
        assertEquals(listOf("Trip 009.jpg", "Trip 010.jpg", "Trip 011.jpg"), Batch.byPattern("Trip {009}", l) { "" })
        assertEquals(listOf("\u06F1\u06F0.jpg", "\u06F1\u06F1.jpg", "\u06F1\u06F2.jpg"), Batch.byPattern("{\u06F1\u06F0}", l) { "" })
    }

    @Test fun patternTokensInBothLanguages() {
        val l = listOf(f("a.b.tar", at = 5), d("dir.x", at = 6))
        assertEquals(listOf("a.b-5.tar", "dir.x-6"), Batch.byPattern("{name}-{date}", l) { "$it" })
        assertEquals(listOf("a.b 1.tar", "dir.x 2"), Batch.byPattern("{\u0646\u0627\u0645} {1}", l) { "" })
        assertEquals(listOf("\$1 {q}{}.tar", "\$1 {q}{}"), Batch.byPattern("\$1 {q}{}", l) { "" })
        assertEquals(listOf("", ""), Batch.byPattern("  ", l) { "" })
    }

    @Test fun replaceTouchesOnlyTheName() {
        assertEquals(listOf("my_photo.JPG", "x.jpg"), Batch.byReplace("jpg", "photo", listOf(f("my_JPG.JPG"), f("x.jpg"))))
        assertEquals(listOf("a.txt"), Batch.byReplace("", "zzz", listOf(f("a.txt"))))
    }

    @Test fun replaceNeverLeavesOnlyTheEnding() {
        val names = Batch.byReplace("copy", "", listOf(f("Copy.jpg"), f("Copy copy.png"), f("my copy.txt"), d("Copy")))
        assertEquals(listOf("", "", "my.txt", ""), names)
        assertEquals(Reason.BadName, Batch.problems(names, emptySet(), false)[0])
    }

    @Test fun spareCopiesStandInTheOrderOfTheRows() {
        fun copy(path: String, at: Long) = Disk(path, path.substringAfterLast('/'), false, 5, at)
        val groups = List(40) { listOf(copy("/x/b/$it", 2), copy("/x/a/$it", 1), copy("/x/c/$it", 3)) }
        // the oldest stays; the rows show it first and the others as they come
        assertEquals("/x/a/0", keeper(groups[0]).path)
        assertEquals(groups.flatMap { listOf(it[0].path, it[2].path) }, copiesInOrder(groups))
    }

    @Test fun mapLabelsAreReadableOrNothing() {
        fun label(name: String, room: Int, isDir: Boolean = false) = mapLabel(name, isDir, { it.length <= room })
        assertEquals("streets.ts", label("streets.ts", 10))
        assertEquals("streets", label("streets.ts", 8))
        assertEquals("stre\u2026", label("streets.ts", 5))
        assertNull(label("streets.ts", 3))
        assertEquals("thumbnails", label(".thumbnails", 10, true))
        assertEquals("Trip\u2026", label("Trip to the sea", 6, true))
        assertNull(label("ab cdef", 3, true))
        for (room in 1..14) assertFalse(".." in label("str.of.it.tar.gz", room).orEmpty())
    }

    @Test fun batchFindsTakenAndBadNames() {
        assertEquals(
            listOf(null, Reason.NameTaken, Reason.NameTaken, Reason.BadName),
            Batch.problems(listOf("a.txt", "A.TXT", "there.txt", "a/b"), setOf("there.txt"), false),
        )
        assertEquals(listOf(Reason.BadName), Batch.problems(listOf("a:b"), emptySet(), true))
        assertEquals(listOf(null), Batch.problems(listOf("a:b"), emptySet(), false))
    }

    @Test fun treemapFillsTheAreaWithoutOverlap() {
        val s = longArrayOf(600, 600, 400, 300, 200, 200, 100)
        val r = squarify(s, 10f, 20f, 600f, 400f)
        val k = 600.0 * 400 / s.sum()
        for (i in s.indices) {
            val w = r[i * 4 + 2] - r[i * 4]
            val h = r[i * 4 + 3] - r[i * 4 + 1]
            assertEquals(s[i] * k, (w * h).toDouble(), 2.0)
            assertTrue(r[i * 4] >= 9.99f && r[i * 4 + 1] >= 19.99f && r[i * 4 + 2] <= 610.01f && r[i * 4 + 3] <= 420.01f)
            assertTrue("block $i is a stripe: $w x $h", maxOf(w / h, h / w) < 4)
            for (j in 0 until i) {
                val ow = minOf(r[i * 4 + 2], r[j * 4 + 2]) - maxOf(r[i * 4], r[j * 4])
                val oh = minOf(r[i * 4 + 3], r[j * 4 + 3]) - maxOf(r[i * 4 + 1], r[j * 4 + 1])
                assertTrue("$i and $j overlap", ow < .01f || oh < .01f)
            }
        }
    }

    @Test fun treemapTakesStrangeInput() {
        assertEquals(0, squarify(LongArray(0), 0f, 0f, 10f, 10f).size)
        assertTrue(squarify(longArrayOf(0, 0), 0f, 0f, 10f, 10f).all { it == 0f })
        assertTrue(squarify(longArrayOf(5, 0, 0), 0f, 0f, 10f, 10f).none { it.isNaN() || it < 0 || it > 10.01f })
        assertTrue(squarify(longArrayOf(Long.MAX_VALUE / 4, 1), 0f, 0f, 10f, 10f).none { it.isNaN() || it < 0 || it > 10.01f })
        assertTrue(squarify(longArrayOf(5, 2), 0f, 0f, 0f, 10f).none { it.isNaN() })
    }

    @Test fun piecesCoverTheTextAndEndAtLines() {
        val t = (1..500).joinToString("\n") { "line $it with some words" }
        val p = pieces(t)
        assertEquals(0, p[0]); assertEquals(t.length, p.last())
        for (i in 1 until p.size - 1) { assertTrue(p[i] > p[i - 1]); assertEquals('\n', t[p[i] - 1]) }
        assertArrayEquals(intArrayOf(0, 0), pieces(""))
        assertArrayEquals(intArrayOf(0, 1), pieces("\n"))
    }

    @Test fun piecesCutEndlessLines() {
        val p = pieces("word ".repeat(2000))
        assertTrue(p.size > 5)
        for (i in 1 until p.size) assertTrue(p[i] - p[i - 1] <= 2000)
        val solid = pieces("x".repeat(10_000))
        assertEquals(10_000, solid.last())
        for (i in 1 until solid.size) assertTrue(solid[i] - solid[i - 1] in 1..2000)
        val faces = "\uD83D\uDE00".repeat(3000)
        for (i in pieces(faces)) assertTrue(i == faces.length || !faces[i].isLowSurrogate())
    }

    @Test fun findsPersianWordsHoweverTheyAreWritten() {
        val t = "\u0643\u062A\u0627\u0628\u200C\u0647\u0627\u064A \u0645\u0646\n  \u06A9\u062A\u0627\u0628 Book book"
        val f = Finding(t)
        val k = f.all("\u06A9\u062A\u0627\u0628")
        assertEquals(4, k.size)
        assertEquals("\u0643\u062A\u0627\u0628", t.substring(k[0], k[1]))
        assertEquals("\u06A9\u062A\u0627\u0628", t.substring(k[2], k[3]))
        assertEquals(4, f.all("BOOK").size)
        assertEquals(0, f.all("  ").size)
        assertEquals(2, f.all("\u0645\u0646 \u06A9\u062A\u0627\u0628").size)
    }

    @Test fun pieceOfAnOffset() {
        val s = intArrayOf(0, 10, 20, 30)
        assertEquals(0, pieceOf(s, 0)); assertEquals(0, pieceOf(s, 9)); assertEquals(1, pieceOf(s, 10)); assertEquals(2, pieceOf(s, 30))
    }

    @Test fun closedFolders() {
        val r = "/storage/emulated/0"
        assertTrue(isClosed("$r/Android/data", r)); assertTrue(isClosed("$r/Android/obb/com.x", r)); assertTrue(isClosed("$r/android/DATA", r))
        assertFalse(isClosed("$r/Android", r)); assertFalse(isClosed("$r/Android/media", r)); assertFalse(isClosed("$r/Android/database", r))
    }

    @Test fun filtersOfTheTrash() {
        val two = Bin.PHOTOS.bit or Bin.SONGS.bit
        assertTrue(Kind.entries.all { Bin.shows(0, it) })
        assertEquals(listOf(Kind.IMAGE, Kind.AUDIO), Kind.entries.filter { Bin.shows(two, it) })
        assertEquals(Kind.entries - listOf(Kind.IMAGE, Kind.VIDEO, Kind.AUDIO), Kind.entries.filter { Bin.shows(Bin.FILES.bit, it) })
    }

    @Test fun systemFoldersAndStoragesAreKept() {
        val r = "/storage/emulated/0"
        assertTrue(isKept(r, r)); assertTrue(isKept("$r/DCIM", r)); assertTrue(isKept("$r/Android/media", r)); assertTrue(isKept("$r/.ganjeh-trash", r))
        assertFalse(isKept("$r/Backups", r)); assertFalse(isKept("$r/Download/DCIM", r)); assertFalse(isKept("$r/DCIM/Camera", r))
    }

    @Test fun firstPageOrder() {
        val (main, quiet) = homeOrder(listOf("Alarms", "Backups", "DCIM", "Download", "Recordings", "Ringtones", "Zed"), { it }, { it != "Recordings" })
        assertEquals(listOf("Download", "DCIM", "Recordings", "Backups", "Zed"), main)
        assertEquals(listOf("Alarms", "Ringtones"), quiet)
    }

    @Test fun helpersJunkAndLowSpace() {
        assertTrue(isHelper("a.lrc")); assertTrue(isHelper(".nomedia")); assertTrue(isHelper("film.fa.SRT")); assertFalse(isHelper("a.mp3"))
        val r = "/s"
        assertTrue(isJunk("/s/DCIM/.thumbnails/1.jpg", r)); assertTrue(isJunk("/s/Android/media/x/cache/1", r)); assertTrue(isJunk("/s/Android/data", r))
        assertFalse(isJunk("/s/DCIM/1.jpg", r)); assertFalse(isJunk("/s/Android/media/x/sent/1", r))
        assertTrue(lowSpace(44_000_000, 8_000_000_000)); assertFalse(lowSpace(20_000_000_000, 128_000_000_000))
    }

    @Test fun thinPartsOfTheBandAreSeen() {
        val w = widen(floatArrayOf(.001f, 0f, .5f, .499f), .02f)
        assertEquals(.02f, w[0], 1e-6f); assertEquals(0f, w[1], 0f); assertEquals(1f, w.sum(), 1e-5f)
    }

    @Test fun wayOfAFolderReadsFromTheStorage() {
        assertEquals("\u200E\u2068Phone\u2069 \u200E> \u2068DCIM\u2069 \u200E> \u2068Camera\u2069", wayText("/s/DCIM/Camera", "/s", "Phone", false))
    }
}
