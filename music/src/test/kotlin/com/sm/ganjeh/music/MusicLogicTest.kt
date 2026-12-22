package com.sm.ganjeh.music

import com.sm.ganjeh.core.Order
import com.sm.ganjeh.core.Song
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset
import kotlin.random.Random

private var next = 1L
private fun song(
    title: String, artist: String = "", album: String = "", dir: String = "/storage/emulated/0/Music", name: String = "$title.mp3", dur: Int = 200_000, track: Int = 0, year: Int = 0,
    albumArtist: String = "", other: Boolean = false, added: Long = 0,
) = Song(next++, dir, name, title, artist, album, albumArtist, "", 0, dur, track, year, added, 0, 1000, other)

class LibraryTest {
    private fun titles(l: List<Song>) = l.map { it.title }

    @Test fun letters() {
        assertEquals("آ", letterOf("آرام"))
        assertEquals("ا", letterOf("«ای ایران»"))
        assertEquals("ی", letterOf("يار"))
        assertEquals("ک", letterOf("كوچه"))
        assertEquals("E", letterOf("Élan"))
        assertEquals("#", letterOf("۱۲ بهمن"))
        assertEquals("#", letterOf("99 Luftballons"))
        assertEquals("•", letterOf("...!"))
        assertEquals("A", letterOf("(a) song"))
    }

    @Test fun persianSort() {
        val l = listOf("یار", "آهو", "بهار", "Zoo", "پرنده", "abc", "گل", "2", "10").map { song(it) }
        val s = titles(sortSongs(l, By.NAME, false))
        assertEquals(listOf("2", "10"), s.filter { it[0].isDigit() })
        assertEquals(listOf("آهو", "بهار", "پرنده", "گل", "یار"), s.filter { it[0] > '\u0600' })
        assertEquals(s.reversed(), titles(sortSongs(l, By.NAME, true)))
    }

    @Test fun unknownArtistsStayLast() {
        val l = listOf(song("1"), song("2", "ب"), song("3", "الف"))
        assertEquals(listOf("3", "2", "1"), titles(sortSongs(l, By.ARTIST, false)))
        assertEquals(listOf("2", "3", "1"), titles(sortSongs(l, By.ARTIST, true)))
    }

    @Test fun artistNames() {
        assertEquals(listOf("شجریان", "بنان"), artistsOf("شجریان feat. بنان"))
        assertEquals(listOf("A", "B", "C"), artistsOf("A; B ft C"))
        assertEquals(listOf("AC/DC"), artistsOf("AC/DC"))
        assertEquals(listOf("Simon & Garfunkel"), artistsOf("Simon & Garfunkel"))
        assertEquals(listOf("Daft Punk"), artistsOf("Daft Punk"))
        assertTrue(artistsOf("").isEmpty())
    }

    @Test fun oneArtistInTwoSpellings() {
        val lib = build(listOf(song("x", "علی; علي"), song("y", "Artist feat. artist"), song("z", "\u200c")), true)
        // the list of a page must not hold a song twice: its rows are known by the song
        for (a in lib.artists) assertEquals(a.songs.size, a.songs.distinctBy { it.id }.size)
        assertEquals(3, lib.artists.size)
        assertEquals("علی", lib.artists.first { x -> x.songs.any { it.title == "x" } }.name)
    }

    @Test fun whatIsMusic() {
        assertTrue(isMusic(song("a")))
        assertTrue(isMusic(song("a", dur = 0)))
        assertFalse(isMusic(song("a", dur = 12_000)))
        assertFalse(isMusic(song("a", other = true)))
        assertFalse(isMusic(song("a", dir = "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes/202612")))
        assertTrue(isMusic(song("a", dir = "/storage/emulated/0/Music/My recording artists")))
    }

    @Test fun albums() {
        val all = listOf(
            song("two", "X", "Best", track = 1002, year = 2001), song("one", "X", "Best", track = 1001), song("other disc", "Y", "Best", track = 2001),
            song("no album", "X", "Music"), // the system gives the folder name
            song("same name, other place", "Z", "Best", dir = "/storage/emulated/0/Download"),
            song("short", dur = 5000),
        )
        val l = build(all, false)
        assertEquals(5, l.songs.size)
        assertEquals(1, l.hidden)
        assertEquals(2, l.albums.size)
        val a = l.albums.first { it.songs.size == 3 }
        assertEquals(listOf("one", "two", "other disc"), titles(a.songs))
        assertEquals("", a.artist)
        assertEquals(2001, a.year)
        assertEquals(1, l.byArtist["x"]!!.albums)
        assertEquals(3, l.byArtist["x"]!!.songs.size)
        assertEquals(6, build(all, true).songs.size)
    }

    @Test fun tenThousandAreFast() {
        val r = Random(1)
        val words = listOf("گل", "باران", "شب", "Love", "Night", "یار", "دریا", "Road", "ماه", "کوچه")
        val all = List(10_000) { song("${words.random(r)} ${words.random(r)} $it", words.random(r) + it % 400, "Album ${it % 900}", track = it % 14 + 1) }
        val t = System.nanoTime()
        val l = build(all, false)
        sortSongs(l.songs, By.NAME, false)
        val ms = (System.nanoTime() - t) / 1_000_000
        println("10,000 songs: $ms ms, ${l.albums.size} albums, ${l.artists.size} artists")
        assertTrue("$ms ms", ms < 3000)
    }
}

class M3uTest {
    private val music = "/storage/emulated/0/Music"
    private val a = song("a", dir = "$music/Pop", name = "ساری گلین.mp3")
    private val b = song("b", dir = "$music/سنتی", name = "02 Track.mp3")
    private val c = song("c", dir = "$music/Rock", name = "02 Track.mp3")
    private val all = listOf(a, b, c)

    @Test fun relativePaths() {
        assertEquals("../Pop/x.mp3", M3u.relative("$music/Playlists", "$music/Pop/x.mp3"))
        assertEquals("x.mp3", M3u.relative(music, "$music/x.mp3"))
        assertEquals("../Download/x.mp3", M3u.relative(music, "/storage/emulated/0/Download/x.mp3"))
        assertEquals("/storage/ABCD-1234/x.mp3", M3u.relative(music, "/storage/ABCD-1234/x.mp3"))
        assertEquals("/a/c", M3u.plain("/a/./b/../c"))
    }

    @Test fun roundTrip() {
        val text = M3u.write("فهرست من", all, "$music/Playlists")
        val r = M3u.read(text.toByteArray(), "$music/Playlists/x.m3u8", all)
        assertEquals("فهرست من", r.name)
        assertEquals(all, r.songs)
        assertEquals(0, r.missing)
    }

    @Test fun windowsListIn1256() {
        val text = "#EXTM3U\r\n#EXTINF:200,گلین\r\nD:\\Music\\Pop\\ساری گلین.mp3\r\nD:\\Music\\Rock\\02 Track.mp3\r\nD:\\Music\\gone.mp3\r\nhttp://radio.example/live\r\n"
        // this code page has no Persian yeh: Windows writes the Arabic one
        val r = M3u.read(text.replace('\u06CC', '\u064A').toByteArray(Charset.forName("windows-1256")), "/storage/emulated/0/Download/کوچه.m3u", all)
        assertEquals(listOf(a, c), r.songs)
        assertEquals(1, r.missing)
        assertEquals("کوچه", r.name)
    }

    @Test fun fileLinks() {
        val r = M3u.read("file:///storage/emulated/0/Music/Rock/02%20Track.mp3\n\n".toByteArray(), "$music/x.m3u", all)
        assertEquals(listOf(c), r.songs)
    }
}

class SumsTest {
    @Test fun seekRate() { assertEquals(listOf(1f, 1f, .5f, .25f, .1f), listOf(-20f, 10f, 60f, 150f, 400f).map(Sums::rate)) }

    @Test fun bars() {
        assertArrayEquals(FloatArray(4), Sums.bars(FloatArray(0), 4), 0f)
        val b = Sums.bars(FloatArray(200) { if (it < 100) .2f else 1f }, 70)
        assertEquals(70, b.size)
        assertTrue(b[0] < .1f && b[69] > .99f)
        assertEquals(400, Sums.bars(FloatArray(200) { .5f }, 400).size)
        assertEquals(b[10], Sums.at(b, 10.5f / 70), .0001f)
        assertEquals(0f, Sums.at(b, 1.2f), 0f)
    }

    @Test fun whereARowGoes() {
        val tops = intArrayOf(0, 60, 120, 180)
        val h = intArrayOf(60, 60, 60, 60)
        assertEquals(1, Sums.target(90f, tops, h, 1))
        assertEquals(1, Sums.target(140f, tops, h, 1))
        assertEquals(2, Sums.target(151f, tops, h, 1))
        assertEquals(3, Sums.target(500f, tops, h, 1))
        assertEquals(0, Sums.target(20f, tops, h, 2))
        assertEquals(1, Sums.target(80f, tops, h, 2))
    }

    @Test fun curveHasNoOvershoot() {
        val m = Sums.slopes(floatArrayOf(0f, 5f, 0f, 0f, 3f))
        assertEquals(0f, m[1], 0f)
        assertEquals(0f, m[2], 0f)
    }

    @Test fun keysOfTwins() { assertEquals(listOf("5#0", "7#0", "5#1"), Sums.keys(listOf(5, 7, 5))) }
}

class OrderTest {
    private fun check(o: Order) { assertEquals((0 until o.size).toList(), o.at.sorted()) }

    @Test fun againstAPlainList() {
        // the player's item list and our order together must always play what a plain list says
        val r = Random(7)
        var o = Order.straight(6)
        val items = ('a'..'f').map { it.toString() }.toMutableList()
        val plain = items.toMutableList()
        var n = 0
        repeat(3000) {
            when (r.nextInt(4)) {
                0 -> { val p = r.nextInt(plain.size + 1); val new = List(r.nextInt(1, 4)) { "n${n++}" }; o = o.insert(p, new.size); items.addAll(new); plain.addAll(p, new) }
                1 -> if (plain.size > 2) { val p = r.nextInt(plain.size); items.removeAt(o.at[p]); o = o.remove(p); plain.removeAt(p) }
                else -> { val a = r.nextInt(plain.size); val b = r.nextInt(plain.size); o = o.move(a, b, true); plain.add(b, plain.removeAt(a)) }
            }
            assertEquals(plain, o.at.map { items[it] })
            // nothing was shuffled: the order to come back to is the same
            assertEquals(plain, o.sorted().at.map { items[it] })
        }
        check(o)
    }

    @Test fun unshuffleComesBack() {
        val items = List(30) { "s$it" }
        val mixed = Order.straight(30).mixed(12, Random(3))
        assertEquals(items, mixed.sorted().at.map { items[it] })
        // "play next" while shuffled: later it stands behind the song it was put behind
        val place = 5
        val behind = items[mixed.at[place - 1]]
        val o = mixed.insert(place, 1)
        assertEquals(items.toMutableList().apply { add(indexOf(behind) + 1, "new") }, o.sorted().at.map { (items + "new")[it] })
    }

    @Test fun newNumbersSameOrder() {
        val items = List(25) { "s$it" }
        val o = Order.straight(25).mixed(4, Random(9))
        val plays = o.at.map { items[it] }
        val f = o.from(7)
        check(f)
        // item k of the new numbering is the k-th song from place 7 on
        val renamed = List(25) { plays[(7 + it) % 25] }
        assertEquals(0, f.at[7])
        assertEquals(1, f.at[8])
        assertEquals(plays, f.at.map { renamed[it] })
        assertEquals(items, f.sorted().at.map { renamed[it] })
    }

    @Test fun shuffleStartsWithTheSong() {
        for (first in 0 until 20) { val o = Order.straight(20).mixed(first, Random(first)); check(o); assertEquals(first, o.at[0]) }
    }
}
