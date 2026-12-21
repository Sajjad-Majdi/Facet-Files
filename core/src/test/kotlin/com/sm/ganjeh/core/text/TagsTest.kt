package com.sm.ganjeh.core.text

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.Random
import java.util.zip.Deflater

class TagsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val jpeg = ByteArray(5000) { (it * 7).toByte() }.also { it[0] = -1; it[1] = 0xD8.toByte(); it[2] = -1; it[3] = 0xE0.toByte(); it[100] = -1; it[101] = 0; it[102] = -1; it[103] = 0 }
    private val audio = ByteArray(3000) { if (it % 400 == 0) -1 else 0x55 }

    private fun read(b: ByteArray): SongTags = Tags.read(file(b))
    private fun file(b: ByteArray) = File(tmp.root, "x").apply { writeBytes(b) }

    private fun be(n: Int, k: Int = 4) = ByteArray(k) { (n ushr (8 * (k - 1 - it))).toByte() }
    private fun le(n: Int) = be(n).reversedArray()
    private fun safe(n: Int) = byteArrayOf((n shr 21 and 127).toByte(), (n shr 14 and 127).toByte(), (n shr 7 and 127).toByte(), (n and 127).toByte())
    private fun a(s: String) = s.toByteArray(Charsets.ISO_8859_1)
    private fun cat(vararg x: ByteArray) = ByteArrayOutputStream().apply { x.forEach { write(it) } }.toByteArray()
    private fun utf16(s: String) = byteArrayOf(-1, -2) + s.toByteArray(Charsets.UTF_16LE)

    private fun f3(id: String, d: ByteArray, flags: Int = 0) = cat(a(id), be(d.size), be(flags, 2), d)
    private fun f4(id: String, d: ByteArray, flags: Int = 0) = cat(a(id), safe(d.size), be(flags, 2), d)
    private fun f2(id: String, d: ByteArray) = cat(a(id), be(d.size, 3), d)
    private fun id3(ver: Int, flags: Int, vararg frames: ByteArray) = cat(*frames).let { cat(a("ID3"), byteArrayOf(ver.toByte(), 0, flags.toByte()), safe(it.size + 50), it, ByteArray(50)) }
    private fun apic(type: Int = 3) = cat(byteArrayOf(0), a("image/jpeg"), byteArrayOf(0, type.toByte()), a("cover"), byteArrayOf(0), jpeg)
    private fun unsync(b: ByteArray) = ByteArrayOutputStream().apply {
        for (i in b.indices) { write(b[i].toInt()); if (b[i] == (-1).toByte() && (i + 1 == b.size || b[i + 1] == 0.toByte() || b[i + 1].toInt() and 0xE0 == 0xE0)) write(0) }
    }.toByteArray()

    private fun assertCover(t: SongTags, f: ByteArray, plain: Boolean) {
        val c = t.cover!!
        assertEquals("image/jpeg", c.mime)
        assertEquals(plain, c.isPlain)
        assertArrayEquals(jpeg, c.read(file(f)))
        if (plain) { assertEquals(jpeg.size, c.length); assertArrayEquals(jpeg, f.copyOfRange(c.offset.toInt(), c.offset.toInt() + c.length)) }
    }

    @Test fun id3v23() {
        val b = id3(3, 0,
            f3("TIT2", byteArrayOf(0) + old("گریه کن")), f3("TPE1", byteArrayOf(1) + utf16("شادمهر عقیلی") + byteArrayOf(0, 0)),
            f3("TALB", byteArrayOf(1) + utf16(String(old("تقدیر"), Charsets.ISO_8859_1))), f3("TPE2", byteArrayOf(0) + "Beyoncé".toByteArray(W1252)),
            f3("TYER", byteArrayOf(0) + a("2009")), f3("TRCK", byteArrayOf(0) + a("3/12")), f3("TPOS", byteArrayOf(0) + a("1/2")), f3("TCON", byteArrayOf(0) + a("(13)")),
            f3("TXXX", byteArrayOf(0) + a("replaygain_track_gain\u0000-7.25 dB")), f3("APIC", apic()),
            f3("USLT", cat(byteArrayOf(0), a("per"), byteArrayOf(0), old("سطر یک\nسطر دو برای تو"))),
            f3("SYLT", cat(byteArrayOf(1), a("per"), byteArrayOf(2, 1), utf16(""), byteArrayOf(0, 0), utf16("سلام"), byteArrayOf(0, 0), be(1000), utf16("خوبی"), byteArrayOf(0, 0), be(2500)))) + audio
        val t = read(b)
        assertEquals("گریه کن", t.title)
        assertEquals("شادمهر عقیلی", t.artist)
        assertEquals("تقدیر", t.album)
        assertEquals("Beyoncé", t.albumArtist)
        assertEquals(2009, t.year); assertEquals(3, t.track); assertEquals(1, t.disc)
        assertEquals("Pop", t.genre)
        assertEquals(-7.25f, t.gain, 0f)
        assertEquals("سطر یک\nسطر دو برای تو", t.lyrics)
        assertEquals("سلام", t.syncedLyrics!!.lines[t.syncedLyrics!!.lineAt(1200)])
        assertEquals("خوبی", t.syncedLyrics!!.lines[1])
        assertCover(t, b, true)
    }

    @Test fun id3v23WholeUnsync() {
        val frames = cat(f3("APIC", apic()), f3("TIT2", byteArrayOf(1) + utf16("بعد از عکس")))
        val u = unsync(frames)
        val b = cat(a("ID3"), byteArrayOf(3, 0, 0x80.toByte()), safe(u.size), u, audio)
        val t = read(b)
        assertEquals("بعد از عکس", t.title)
        assertCover(t, b, false)
    }

    @Test fun id3v24() {
        val packed = Deflater().run { val raw = byteArrayOf(3) + "Zipped".toByteArray(); setInput(raw); finish(); val o = ByteArray(100); o.copyOf(deflate(o)) }
        val ext = cat(safe(6), byteArrayOf(1, 0))
        val pic = unsync(apic(3))
        val b = id3(4, 0x40, ext,
            f4("TIT2", byteArrayOf(3) + "عنوان".toByteArray()), f4("TPE1", byteArrayOf(3) + "Ali\u0000Reza".toByteArray()), f4("TALB", byteArrayOf(2) + "آلبوم".toByteArray(Charsets.UTF_16BE)),
            f4("TPE2", cat(be(7), packed), 0x09), f4("TDRC", byteArrayOf(0) + a("2021-05-04")), f4("TCON", byteArrayOf(0) + a("17")),
            f4("APIC", cat(be(9999), apic(4)), 0x01), f4("APIC", pic, 0x02))
        val t = read(b)
        assertEquals("عنوان", t.title); assertEquals("Ali, Reza", t.artist); assertEquals("آلبوم", t.album); assertEquals("Zipped", t.albumArtist)
        assertEquals(2021, t.year); assertEquals("Rock", t.genre)
        assertCover(t, b, false)
    }

    @Test fun itunesWritesPlainSizesIntoV24() {
        val long = "x".repeat(300)
        val b = id3(4, 0, f3("TPE1", byteArrayOf(3) + a(long)), f3("TIT2", byteArrayOf(3) + a("After")))
        assertEquals("After", read(b).title)
        assertEquals(long, read(b).artist)
        assertEquals("After", read(id3(4, 0, f4("TPE1", byteArrayOf(3) + a(long)), f4("TIT2", byteArrayOf(3) + a("After")))).title)
    }

    @Test fun id3v22() {
        val b = id3(2, 0, f2("TT2", byteArrayOf(0) + old("پرنده")), f2("TP1", byteArrayOf(0) + a("Googoosh")), f2("TYE", byteArrayOf(0) + a("1975")),
            f2("PIC", cat(byteArrayOf(0), a("JPG"), byteArrayOf(3, 0), jpeg)))
        val t = read(b)
        assertEquals("پرنده", t.title); assertEquals("Googoosh", t.artist); assertEquals(1975, t.year)
        assertCover(t, b, true)
    }

    @Test fun lyricsWithTimesInUslt() {
        val t = read(id3(3, 0, f3("USLT", cat(byteArrayOf(0), a("eng"), byteArrayOf(0), a("[00:01.00]One\n[00:02.00]Two")))))
        assertTrue(t.syncedLyrics!!.synced)
        assertEquals("One\nTwo", t.lyrics)
        assertEquals("One", read(id3(3, 0, f3("TXXX", byteArrayOf(0) + a("USLT\u0000One")))).lyrics)
    }

    @Test fun syltByWord() {
        val b = id3(3, 0, f3("SYLT", cat(byteArrayOf(0), a("eng"), byteArrayOf(2, 1, 0), a("Hel\u0000"), be(100), a("lo\u0000"), be(200), a("\nyou\u0000"), be(900))))
        val l = read(b).syncedLyrics!!
        assertArrayEquals(arrayOf("Hello", "you"), l.lines)
        assertArrayEquals(intArrayOf(100, 900), l.times)
    }

    @Test fun pictureWithWrongDescription() {
        val b = id3(3, 0, f3("APIC", cat(byteArrayOf(1), a("image/jpg"), byteArrayOf(0, 3), a("ab"), byteArrayOf(0), jpeg)))
        assertCover(read(b), b, true)
    }

    @Test fun id3v1() {
        fun pad(b: ByteArray, n: Int) = b.copyOf(n)
        val b = cat(audio, a("TAG"), pad(old("حمید هیراد"), 30), pad(old("خوشم میاد"), 30), pad(a("Album"), 30), a("2017"), pad(a("c"), 28), byteArrayOf(0, 5, 13))
        val t = read(b)
        assertEquals("حمید هیراد", t.title); assertEquals("خوشم میاد", t.artist); assertEquals("Album", t.album)
        assertEquals(2017, t.year); assertEquals(5, t.track); assertEquals("Pop", t.genre)
    }

    private fun atom(type: String, vararg d: ByteArray) = cat(*d).let { cat(be(it.size + 8), a(type), it) }
    private fun data(kind: Int, d: ByteArray) = atom("data", be(kind), be(0), d)

    private fun m4a() = cat(
        atom("ftyp", a("M4A "), be(0)), atom("mdat", audio),
        atom("moov", atom("mvhd", ByteArray(100)), atom("udta", atom("meta", be(0), atom("hdlr", ByteArray(25)), atom("ilst",
            atom("\u00A9nam", data(1, "ستاره".toByteArray())), atom("\u00A9ART", data(1, "Sigur Rós".toByteArray())), atom("aART", data(1, a("Various"))),
            atom("\u00A9alb", data(1, String(old("آهنگ های قدیمی"), Charsets.ISO_8859_1).toByteArray())), atom("\u00A9day", data(1, a("2015-01-02T00:00:00Z"))),
            atom("trkn", data(0, byteArrayOf(0, 0, 0, 7, 0, 12, 0, 0))), atom("disk", data(0, byteArrayOf(0, 0, 0, 2, 0, 2))), atom("gnre", data(0, byteArrayOf(0, 14))),
            atom("\u00A9lyr", data(1, "یک\nدو".toByteArray())), atom("covr", data(13, jpeg)),
            atom("----", atom("mean", be(0), a("com.apple.iTunes")), atom("name", be(0), a("replaygain_track_gain")), data(1, a("+1.50 dB"))))))))

    @Test fun mp4() {
        val b = m4a()
        val t = read(b)
        assertEquals("ستاره", t.title); assertEquals("Sigur Rós", t.artist); assertEquals("Various", t.albumArtist); assertEquals("آهنگ های قدیمی", t.album)
        assertEquals(2015, t.year); assertEquals(7, t.track); assertEquals(2, t.disc); assertEquals("Pop", t.genre)
        assertEquals("یک\nدو", t.lyrics); assertEquals(1.5f, t.gain, 0f)
        assertCover(t, b, true)
    }

    private fun flacPicture() = cat(be(3), be(10), a("image/jpeg"), be(4), a("desc"), be(500), be(500), be(24), be(0), be(jpeg.size), jpeg)
    private fun comments(vararg s: String) = cat(le(6), a("vendor"), le(s.size), *s.map { it.toByteArray().let { b -> cat(le(b.size), b) } }.toTypedArray())
    private fun block(type: Int, d: ByteArray, last: Boolean = false) = cat(byteArrayOf((if (last) type or 128 else type).toByte()), be(d.size, 3), d)

    @Test fun flac() {
        val b = cat(a("fLaC"), block(0, ByteArray(34)), block(4, comments("title=ساز", "ARTIST=A", "ARTIST=B", "DATE=1399", "TRACKNUMBER=04", "LYRICS=[00:01.50]سلام\n[00:03]خداحافظ", "REPLAYGAIN_TRACK_PEAK=0.98")),
            block(6, flacPicture()), block(1, ByteArray(10), true), audio)
        val t = read(b)
        assertEquals("ساز", t.title); assertEquals("A, B", t.artist); assertEquals(1399, t.year); assertEquals(4, t.track)
        assertEquals(0.98f, t.peak, 0f); assertArrayEquals(intArrayOf(1500, 3000), t.syncedLyrics!!.times)
        assertCover(t, b, true)
        assertEquals("ساز", read(id3(3, 0, f3("TPE1", byteArrayOf(0) + a("Z"))) + b).title)
    }

    /** Puts packets on Ogg pages of at most 20 segments. */
    private fun ogg(vararg packets: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (p in packets) {
            var at = 0
            val lacing = List(p.size / 255) { 255 } + (p.size % 255)
            for (seg in lacing.chunked(20)) {
                val n = seg.sum()
                out.write(cat(a("OggS"), byteArrayOf(0, 0), ByteArray(8), le(77), le(0), le(0), byteArrayOf(seg.size.toByte()), ByteArray(seg.size) { seg[it].toByte() }, p.copyOfRange(at, at + n)))
                at += n
            }
        }
        return out.toByteArray()
    }

    @Test fun oggAndOpus() {
        val pic = "METADATA_BLOCK_PICTURE=" + Base64.getEncoder().encodeToString(flacPicture())
        val v = ogg(byteArrayOf(1) + a("vorbis") + ByteArray(23), byteArrayOf(3) + a("vorbis") + comments("TITLE=نوا", pic, "ARTIST=کیهان"), ByteArray(600), audio)
        val t = read(v)
        assertEquals("نوا", t.title); assertEquals("کیهان", t.artist)
        assertCover(t, v, false)
        assertEquals(jpeg.size, t.cover!!.length)
        val o = read(ogg(a("OpusHead") + ByteArray(11), a("OpusTags") + comments("TITLE=Opus", "R128_TRACK_GAIN=-512"), audio))
        assertEquals("Opus", o.title); assertEquals(3f, o.gain, 0f)
    }

    @Test fun hostileSizes() {
        // Frame and tag far larger than the file.
        val t = read(cat(a("ID3"), byteArrayOf(3, 0, 0), safe(0xFFFFFFF), a("TIT2"), be(0x7FFFFFFF), be(0, 2), byteArrayOf(0), a("Cut here")))
        assertEquals("Cut here", t.title)
        read(cat(a("ID3"), byteArrayOf(4, 0, 0x40), safe(100), safe(0xFFFFFFF), a("TIT2")))
        read(cat(be(16), a("ftypM4A "), be(0), be(1), a("moov"), be(-1), be(-1), a("xx")))
        read(cat(be(16), a("ftypM4A "), be(0), be(8), a("moov"), be(0), a("free")))
        read(cat(a("fLaC"), byteArrayOf(4, -1, -1, -1), le(-1), le(-1)))
        read(cat(a("fLaC"), byteArrayOf(4, 0, 0, 100), le(0), le(-1), le(-1), a("TITLE=x")))
        read(cat(a("fLaC"), byteArrayOf(6, 0, 0, 100), be(3), be(-1), a("image/jpeg")))
        assertNull(read(ByteArray(0)).title)
        assertNull(read(a("ID3")).title)
        assertNull(Tags.read(File(tmp.root, "missing")).title)
    }

    @Test fun truncatedAndDamagedFiles() {
        val pic = "METADATA_BLOCK_PICTURE=" + Base64.getEncoder().encodeToString(flacPicture())
        val good = listOf(
            id3(3, 0, f3("TIT2", byteArrayOf(1) + utf16("سلام")), f3("APIC", apic()), f3("USLT", cat(byteArrayOf(0), a("per"), byteArrayOf(0), old("سطر")))),
            id3(4, 0x80, f4("TIT2", byteArrayOf(3) + a("x")), f4("APIC", unsync(apic()))), m4a(),
            cat(a("fLaC"), block(4, comments("TITLE=a", pic)), block(6, flacPicture(), true)),
            ogg(byteArrayOf(1) + a("vorbis") + ByteArray(23), byteArrayOf(3) + a("vorbis") + comments("TITLE=a", pic), audio))
        val r = Random(7)
        val start = System.nanoTime()
        for (g in good) {
            assertNotNull(read(g).title)
            for (cut in 0 until 300) read(g.copyOf(minOf(cut, g.size)))
            repeat(400) {
                val b = g.copyOf()
                repeat(1 + r.nextInt(8)) { b[r.nextInt(minOf(b.size, 600))] = r.nextInt(256).toByte() }
                val t = read(b)
                t.cover?.let { c -> assertTrue(c.length <= b.size); c.read(File(tmp.root, "x")) }
            }
        }
        println("SPEED ${good.size * 700} broken files: ${(System.nanoTime() - start) / 1_000_000} ms")
    }

    // ---- Lyrics ----

    @Test fun lrc() {
        val l = Lyrics.parse("\uFEFF[ti:Title]\r\n[ar:Artist]\r\n[offset:+500]\r\n[00:10.50][01:00.5]تکرار\r\n[00:12.345]دو\r\n[00:12.345]two\r\n[00:20]\r\n[00:01.00] یک\r\n[by:me]")
        assertArrayEquals(intArrayOf(500, 10_000, 11_845, 19_500, 60_000), l.times)
        assertArrayEquals(arrayOf("یک", "تکرار", "دو\ntwo", "", "تکرار"), l.lines)
        assertEquals(-1, l.lineAt(0)); assertEquals(0, l.lineAt(500)); assertEquals(1, l.lineAt(11_844)); assertEquals(4, l.lineAt(9_999_999))
    }

    @Test fun enhancedLrc() {
        val l = Lyrics.parse("[00:12.00] <00:12.00> When <00:12.50> the <00:13.00> truth\n[00:20.00]plain\n[00:30.00]one [00:31.00]two")
        assertArrayEquals(arrayOf("When the truth", "plain", "one two"), l.lines)
        assertEquals(0, l.sungUntil(0, 11_999)); assertEquals(5, l.sungUntil(0, 12_100)); assertEquals(9, l.sungUntil(0, 12_600)); assertEquals(14, l.sungUntil(0, 13_000))
        assertEquals(-1, l.sungUntil(1, 20_000))
    }

    @Test fun plainLyrics() {
        val l = Lyrics.parse("[Verse 1: Someone]\nLine\n\n\n\n[are you there]\nEnd\n\n")
        assertFalse(l.synced)
        assertArrayEquals(arrayOf("[Verse 1: Someone]", "Line", "", "[are you there]", "End"), l.lines)
        assertTrue(Lyrics.parse(" \n ").isEmpty)
    }

    @Test fun findLrc() {
        val song = File(tmp.root, "My Song.mp3").apply { writeText("") }
        assertNull(Lyrics.find(song.path))
        File(tmp.root, "my song 2.lrc").writeText("")
        assertNull(Lyrics.find(song.path))
        File(tmp.root, "MY SONG.LRC").writeText("")
        assertEquals("my song.lrc", Lyrics.find(song.path)!!.name.lowercase())
    }
}
