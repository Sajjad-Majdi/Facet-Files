package com.sm.ganjeh.core.text

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SubtitlesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun srt(s: String) = Subtitles.parse("a.srt", s.toByteArray())

    private val persian = "1\r\n00:00:01,000 --> 00:00:02,500\r\n<i>سلام، خوبی؟</i>\r\n\r\n2\r\n00:00:03,000 --> 00:00:04,000\r\n- کی اومد؟\r\n- پدر علی.\r\n\r\n3\r\n00:00:05,000 --> 00:00:06,000\r\nمی‌خوام برم.\r\n"

    @Test fun persianInAllEncodings() {
        for (b in listOf(old(persian), persian.toByteArray(), byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + persian.toByteArray(), byteArrayOf(-1, -2) + persian.toByteArray(Charsets.UTF_16LE))) {
            val t = Subtitles.parse("a.srt", b)
            assertArrayEquals(arrayOf("سلام، خوبی؟", "- کی اومد؟\n- پدر علی.", "می‌خوام برم."), t.text)
            assertArrayEquals(intArrayOf(1000, 3000, 5000), t.start)
            assertArrayEquals(intArrayOf(2500, 4000, 6000), t.end)
            assertTrue(t.spans(0).single().run { italic && from == 0 && to == t.text[0].length })
        }
    }

    @Test fun brokenSrt() {
        val t = srt("""
            |7
            |00:00:01.5 -> 00:00:02,000
            |First
            |line
            |3
            |0:00:03,000-->0:00:04,000 X1:10
            |42
            |
            |00:00:05:250 --> 00:00:06
            |No number
            |
            |with a gap
            |9
            |01 : 00 : 07, 100 --> 01:00:08,000
            |I <3 you &amp; me &#39;x&#39; &rlm;&nbsp;!
            |10
            |00:00:01,000 --> 00:00:01,400
            |Earlier
            |11
            |00:00:09,000 --> 00:00:09,000
            |No end
            |12
            |00:00:20,000 --> 00:00:21,000
            |
        """.trimMargin())
        assertArrayEquals(arrayOf("Earlier", "First\nline", "42", "No number\nwith a gap", "No end", "I <3 you & me 'x'  !"), t.text)
        assertArrayEquals(intArrayOf(1000, 1500, 3000, 5250, 9000, 3_607_100), t.start)
        assertTrue(t.end[4] in 10_000..15_000)
    }

    @Test fun longFractions() {
        val t = srt("1\n00:00:01.0500 --> 00:00:02.123456789\nA\n")
        assertEquals(1050, t.start[0]); assertEquals(2123, t.end[0])
    }

    @Test fun srtWithoutNumbersKeepsNumbersOfTheText() {
        val t = srt("00:00:01,000 --> 00:00:02,000\nHow old?\n12\n00:00:03,000 --> 00:00:04,000\nReally\n\n00:00:05,000 --> 00:00:06,000\nYes\n")
        assertArrayEquals(arrayOf("How old?\n12", "Really", "Yes"), t.text)
    }

    @Test fun styles() {
        val t = srt("1\n00:00:01,000 --> 00:00:02,000\n{\\an8}<font color=\"#FF8000\">orange <b>bold</b></font> plain<br>x\n\n2\n00:00:03,000 --> 00:00:04,000\n<FONT COLOR=yellow>y</FONT> <u>{\\i1}it{\\i0}</u>\n")
        assertEquals("orange bold plain\nx", t.text[0])
        assertTrue(t.isTop(0)); assertFalse(t.isTop(1))
        val s = t.spans(0)
        assertEquals(2, s.size)
        assertEquals(0xFFFF8000.toInt(), s[0].color); assertEquals(7, s[1].from); assertEquals(11, s[1].to); assertTrue(s[1].bold)
        assertEquals(0xFFFFFF00.toInt(), t.spans(1)[0].color)
        assertEquals("y it", t.text[1]); assertTrue(t.spans(1)[1].italic)
    }

    @Test fun vtt() {
        val t = Subtitles.parse("a.vtt", "WEBVTT - x\n\nSTYLE\n::cue { color: red }\n\nNOTE hi\n\nintro\n00:01.000 --> 00:02.000 line:10% align:start\n<v Ali>Hello <00:00:01.500><c.yellow>world</c>\n\nNOTE\nnot shown\n\n00:00:03.000 --> 00:00:04.000 line:90%\n<i>a</i>\n".toByteArray())
        assertArrayEquals(arrayOf("Hello world", "a"), t.text)
        assertTrue(t.isTop(0)); assertFalse(t.isTop(1))
        assertEquals(0xFFFFFF00.toInt(), t.spans(0).single().color)
    }

    @Test fun ass() {
        val t = Subtitles.parse("a.ass", """
            |[Script Info]
            |ScriptType: v4.00+
            |[V4+ Styles]
            |Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
            |Style: Default,B Nazanin,20,&H00FFFFFF,&H000000FF,&H0,&H0,0,0,0,0,100,100,0,0,1,2,2,2,10,10,10,1
            |Style: Sign,B Nazanin,20,&H0000FFFF,&H000000FF,&H0,&H0,-1,0,0,0,100,100,0,0,1,2,2,8,10,10,10,1
            |[Events]
            |Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            |Comment: 0,0:00:00.00,0:00:01.00,Default,,0,0,0,,hidden
            |Dialogue: 0,0:00:01.00,0:00:02.50,Default,,0,0,0,,سلام، {\i1\fad(200,300)}دوست{\i0} من\Nچطوری{comment}؟
            |Dialogue: 0,0:00:03.00,0:00:04.00,Sign,,0,0,0,,{\k20}A{\k30}B, c{\t(0,100,\c&H0000FF&)\pos(1,2)}
            |Dialogue: 0,0:00:05.00,0:00:06.00,Default,,0,0,0,,{\p1}m 0 0 l 100 0 100 100{\p0}
            |Dialogue: 0,0:00:07.00,0:00:07.10,Default,,0,0,0,,{\c&H0000FF&}fx
            |Dialogue: 1,0:00:07.00,0:00:07.10,Default,,0,0,0,,{\blur3}fx
            |Dialogue: 0,0:00:07.10,0:00:07.20,Default,,0,0,0,,fx
        """.trimMargin().toByteArray())
        assertArrayEquals(arrayOf("سلام، دوست من\nچطوری؟", "AB, c", "fx"), t.text)
        assertEquals("دوست", t.spans(0).single().let { t.text[0].substring(it.from, it.to) })
        assertTrue(t.isTop(1)); assertTrue(t.spans(1).single().run { bold && color == 0xFFFFFF00.toInt() })
        assertEquals(7200, t.end[2]); assertEquals(0xFFFF0000.toInt(), t.spans(2).single().color)
    }

    @Test fun microDvd() {
        val t = Subtitles.parse("a.sub", "{1}{1}25.000\n{25}{50}Hello|world\n{75}{}{y:i}{c:\$0000FF}red|/x\n{100}{125}سلام\n".toByteArray())
        assertArrayEquals(arrayOf("Hello\nworld", "red\nx", "سلام"), t.text)
        assertArrayEquals(intArrayOf(1000, 3000, 4000), t.start)
        assertEquals(4000, t.end[1])
        assertTrue(t.spans(1)[0].run { italic && color == 0xFFFF0000.toInt() })
        assertEquals(1000, Subtitles.parse("a.sub", "{30}{60}x".toByteArray(), 30.0).start[0])
    }

    @Test fun queries() {
        val t = srt("1\n00:00:01,000 --> 00:00:10,000\nlong\n\n2\n00:00:02,000 --> 00:00:03,000\nshort\n\n3\n00:00:05,000 --> 00:00:06,000\nكتاب می‌خواهم\n")
        assertArrayEquals(IntArray(0), t.cuesAt(999)); assertArrayEquals(intArrayOf(0), t.cuesAt(1000)); assertArrayEquals(intArrayOf(0, 1), t.cuesAt(2000))
        assertArrayEquals(intArrayOf(0), t.cuesAt(3000)); assertArrayEquals(intArrayOf(0, 2), t.cuesAt(5999)); assertArrayEquals(IntArray(0), t.cuesAt(10_000))
        var at = 0L; val changes = ArrayList<Long>()
        while (at >= 0) { at = t.nextChange(at); changes.add(at) }
        assertEquals(listOf(1000L, 2000L, 3000L, 5000L, 6000L, 10_000L, -1L), changes)
        assertArrayEquals(intArrayOf(2), t.search("کتاب میخواهم")); assertArrayEquals(intArrayOf(1), t.search("SHORT")); assertEquals(0, t.search(" ").size)
        assertArrayEquals(intArrayOf(500, 1500, 4500), t.shift(-500).start)
        assertArrayEquals(t.start, t.shift(-5000).shift(5000).start)
        assertArrayEquals(intArrayOf(2000, 4000, 10_000), t.scale(2.0).start)
        assertEquals(7000, t.syncTo(1, 7000).start[1])
    }

    @Test fun garbage() {
        assertTrue(Subtitles.parse("a.srt", ByteArray(0)).isEmpty)
        assertTrue(srt("hello\nworld").isEmpty)
        srt("1\n00:00:01,000 --> 00:00:02,000\n{\\ <font <i &#; &#x; &; {\\i} {\\} </ > <> \\"); srt("-->"); srt("0:0-->0:0\nx"); srt("99999999999:00:00 --> 1:1\nx")
        Subtitles.parse("a.sub", "{999999999999}{1}x\n{1}{999999999}y".toByteArray())
        Subtitles.parse("a.ass", "[Events]\nFormat:\nDialogue: ,,\nDialogue: 0,0:00:01.00,0:00:02.00,X,,0,0,0,,{\\i\\b\\c\\an\\a\\p\\r\\1c}x{".toByteArray())
        val r = java.util.Random(3)
        repeat(500) { val b = persian.toByteArray(); repeat(20) { b[r.nextInt(b.size)] = r.nextInt(256).toByte() }; Subtitles.parse("a.srt", b) }
    }

    @Test fun speed() {
        val b = StringBuilder()
        for (i in 0 until 2000) b.append(i + 1).append("\n0").append(i / 1000).append(":").append("%02d".format(java.util.Locale.ROOT, i / 20 % 60)).append(":").append("%02d".format(java.util.Locale.ROOT, i % 20 * 3))
            .append(",000 --> 0").append(i / 1000).append(":").append("%02d".format(java.util.Locale.ROOT, i / 20 % 60)).append(":").append("%02d".format(java.util.Locale.ROOT, i % 20 * 3 + 2)).append(",000\nاین یک خط <i>نسبتا بلند</i> از زیرنویس است.\n\n")
        val bytes = old(b.toString())
        val s = System.nanoTime()
        val t = Subtitles.parse("a.srt", bytes)
        println("SPEED SRT with ${t.size} cues, first run: ${(System.nanoTime() - s) / 1_000_000} ms")
        assertEquals(2000, t.size)
    }

    // ---- RTL ----

    @Test fun fixesReversedLines() {
        for ((bad, good) in listOf(".سلام" to "سلام.", "؟چطوری" to "چطوری؟", "سلام -" to "- سلام", "!برو" to "برو!", "\".سلام\"" to "\"سلام.\"", ".«سلام»" to "«سلام».", ".سلام -" to "- سلام.",
            "؟!چی" to "چی!؟", "،علی" to "علی،", ".(موسیقی)" to "(موسیقی).", ". سلام" to "سلام.", "-.سلام" to "-سلام.", ".سال 1990" to "سال 1990.", "!چطوری؟" to "چطوری؟!", "چطوری؟ -" to "- چطوری؟",
            "؟چطوری -\n.خوبم -" to "- چطوری؟\n- خوبم."))
            assertEquals(good, SubText.fixRtl(bad))
    }

    @Test fun leavesRightLinesAlone() {
        for (s in listOf("سلام.", "چطوری؟", "- سلام", "- سلام.", "...که رفتیم", "سلام...", "«سلام»", "(موسیقی)", "\"سلام.\"", "من فقط-", "سلام--", "5 سال", ".Hello", "Hello -", "- نه. - آره.", "علی: برو!", "...", "-", "♪ آواز ♪", "- ...سلام", ".5 درصد", "۲۰ نفر.", ""))
            assertEquals(s, SubText.fixRtl(s))
    }

    @Test fun decidesPerFile() {
        val reversed = srt("1\n00:00:01,000 --> 00:00:02,000\n<i>.سلام</i>\n\n2\n00:00:03,000 --> 00:00:04,000\n...من فکر\n\n3\n00:00:05,000 --> 00:00:06,000\n!نه -\nبله -\n\n4\n00:00:07,000 --> 00:00:08,000\nچطوری؟\n\n5\n00:00:09,000 --> 00:00:10,000\n.من <i>خوبم</i>\n")
        assertArrayEquals(arrayOf("سلام.", "من فکر...", "- نه!\n- بله", "چطوری؟", "من خوبم."), reversed.text)
        assertEquals(5, reversed.spans(0).single().to)
        assertEquals("خوبم", reversed.spans(4).single().let { reversed.text[4].substring(it.from, it.to) })
        val right = arrayOf("سلام.", "...که رفتیم", "صبر کن -", "برو.", "نه!", "- بله، آقا.")
        val t = srt(right.mapIndexed { i, s -> "${i + 1}\n00:00:0$i,000 --> 00:00:0$i,900\n$s\n" }.joinToString("\n"))
        assertArrayEquals(right, t.text)
    }

    // ---- Files beside the film ----

    @Test fun findsFiles() {
        fun f(p: String) = File(tmp.root, p).apply { parentFile!!.mkdirs(); writeText("x") }
        f("Show.S01E02.1080p.mkv"); f("Show.S01E03.1080p.mkv")
        f("Show.S01E02.1080p.srt"); f("Show.S01E02.1080p.en.srt"); f("Show.S01E02.1080p.fa.srt"); f("show_1x02_other.ass"); f("Show.S01E03.1080p.srt"); f("Subs/02.srt"); f("Subs/Show E02.srt")
        f("Subs/Show.S01E02.1080p/2_English.srt"); f("Other.srt"); f("notes.txt")
        val r = Subtitles.findFor(File(tmp.root, "Show.S01E02.1080p.mkv").path)
        val names = r.map { it.file.name }
        assertEquals(listOf("Show.S01E02.1080p.srt", "Show.S01E02.1080p.fa.srt"), names.take(2))
        assertEquals("fa", r[1].lang)
        assertEquals(setOf("Show.S01E02.1080p.en.srt", "2_English.srt"), names.subList(2, 4).toSet())
        assertFalse("02.srt" in names && names.indexOf("02.srt") < 4)
        assertTrue("Show E02.srt" in names)
        assertFalse("Show.S01E03.1080p.srt" in names); assertFalse("Other.srt" in names)
    }

    @Test fun findsForSingleFilm() {
        fun f(p: String) = File(tmp.root, p).apply { parentFile!!.mkdirs(); writeText("x") }
        f("Inception.2010.1080p.BluRay.mkv"); f("inception.2010.720p.WEB-DL.srt"); f("fa.srt"); f("Subs/English.srt")
        val r = Subtitles.findFor(File(tmp.root, "Inception.2010.1080p.BluRay.mkv").path).map { it.file.name }
        assertEquals(listOf("inception.2010.720p.WEB-DL.srt", "English.srt", "fa.srt"), r)
        assertEquals(0, Subtitles.findFor(File(tmp.root, "none/x.mkv").path).size)
    }

    // ---- Video names ----

    private fun check(name: String, title: String, season: Int = -1, episode: Int = -1, year: Int = 0, quality: String = "", ep: String = "", dub: Boolean = false, sub: Boolean = false, parent: String = "") {
        val c = VideoNames.clean(name, parent)
        assertEquals(name, "$title|$season|$episode|$year|$quality|$ep|$dub|$sub", c.run { "${this.title}|${this.season}|${this.episode}|${this.year}|${this.quality}|$episodeTitle|$dubbed|$subbed" })
    }

    @Test fun shows() {
        check("Show.Name.S01E02.1080p.x265-GRP.mkv", "Show Name", 1, 2, quality = "1080p")
        check("Breaking.Bad.S05E14.Ozymandias.720p.BluRay.x264.mkv", "Breaking Bad", 5, 14, quality = "720p", ep = "Ozymandias")
        check("the_office_1x02_diversity_day.avi", "The Office", 1, 2, ep = "diversity day")
        check("Dark.2017.S01E01.Secrets.1080p.NF.WEB-DL.mkv", "Dark", 1, 1, 2017, "1080p", "Secrets")
        check("[AvaMovie] Show.Name.S01E02.Dubbed.mp4", "Show Name", 1, 2, dub = true)
        check("Show.Name.S01E02.SoftSub.Film2Media.mkv", "Show Name", 1, 2, sub = true)
        check("Show Name - 05 [1080p].mkv", "Show Name", -1, 5, quality = "1080p")
        check("[SubsPlease] Sousou no Frieren - 12 (1080p) [ABCD1234].mkv", "Sousou no Frieren", -1, 12, quality = "1080p")
        check("Show.Name.E07.mkv", "Show Name", -1, 7)
        check("Show Name Season 2 Episode 11.mkv", "Show Name", 2, 11)
        check("Show.S01E02-GRP.mkv", "Show", 1, 2)
        check("Show.S01E01E02.mkv", "Show", 1, 1)
        check("Friends.S10E17-18.The.Last.One.mkv", "Friends", 10, 17, ep = "The Last One")
        check("24.S01E01.mkv", "24", 1, 1, parent = "/sdcard/Some Shows")
        check("The.100.S02E03.Reapercussions.mkv", "The 100", 2, 3, ep = "Reapercussions")
        check("Vikings.S06.E11.720p.mkv", "Vikings", 6, 11, quality = "720p")
        check("Game.of.Thrones.S01.1080p", "Game of Thrones", 1, quality = "1080p")
        check("Loki S02 E03 480p DigiMoviez.mkv", "Loki", 2, 3, quality = "480p")
    }

    @Test fun persianShows() {
        check("سریال گاندو فصل ۱ قسمت ۲.mp4", "گاندو", 1, 2)
        check("پایتخت قسمت ۱۲.mkv", "پایتخت", -1, 12)
        check("قسمت ۳ سریال یاغی.mp4", "یاغی", -1, 3)
        check("شهرزاد_فصل_دوم_قسمت_سوم_1080p.mp4", "شهرزاد", 2, 3, quality = "1080p")
        check("دانلود سریال نون خ فصل ۴ قسمت ۵ با دوبله فارسی.mp4", "نون خ", 4, 5, dub = true)
        check("فیلم سینمایی قهرمان ۱۴۰۰ زیرنویس چسبیده.mp4", "قهرمان", year = 1400, sub = true)
        check("یاغی قسمت چهاردهم.mp4", "یاغی", -1, 14)
        check("Zakhm.Kari.Fasl.1.Ghesmat.4.mkv", "Zakhm Kari", 1, 4)
    }

    @Test fun films() {
        check("Inception.2010.1080p.BluRay.x264.YIFY.mp4", "Inception", year = 2010, quality = "1080p")
        check("Blade.Runner.2049.2017.2160p.mkv", "Blade Runner 2049", year = 2017, quality = "2160p")
        check("2012.2009.720p.mkv", "2012", year = 2009, quality = "720p")
        check("1917.mkv", "1917")
        check("The.Persian.Version.2023.mkv", "The Persian Version", year = 2023)
        check("My Film 2020.mp4", "My Film", year = 2020)
        check("Open Season 2.mkv", "Open Season 2")
        check("Formula E 2023.mp4", "Formula E", year = 2023)
        check("Apollo 13.mkv", "Apollo 13")
        check("Serial Mom.mkv", "Serial Mom")
        check("300.2006.mkv", "300", year = 2006)
        check("The Matrix (1999) Dual Audio.mkv", "The Matrix", year = 1999, dub = true)
        check("The.Net.1995.mkv", "The Net", year = 1995)
        check("Spider-Man.No.Way.Home.2021.4K.HDR.mkv", "Spider-Man No Way Home", year = 2021, quality = "4K")
        check("Charlottes.Web.2006.mkv", "Charlottes Web", year = 2006)
        check("Dune Part 2.mp4", "Dune Part 2")
        check("Mr. Nobody.mkv", "Mr. Nobody")
        check("My holiday in Shiraz.mp4", "My holiday in Shiraz")
        check("www.example.com - Heat 1995.mkv", "Heat", year = 1995)
    }

    @Test fun plainNamesStay() {
        for (s in listOf("VID_20241122_193045", "video_2024-11-22_19-30-45", "IMG_1234", "20241122_193045", "WhatsApp Video 2024-11-22 at 19.30.45", "PXL_20241122_193045123", "Screenrecorder-2024-11-22-10-11-12-123", "VID-20241122-WA0003", "InShot_20241122_1930"))
            check("$s.mp4", s)
    }

    @Test fun nameFromFolder() {
        check("02.mkv", "Show Name", 1, 2, parent = "/storage/emulated/0/Movies/Show Name/Season 1")
        check("S01E02.1080p.mkv", "Show Name", 1, 2, quality = "1080p", parent = "/sdcard/Show.Name")
        check("قسمت ۲.mp4", "یاغی", -1, 2, parent = "/sdcard/یاغی")
        check("02.mp4", "02", -1, 2, parent = "/storage/emulated/0/Download")
    }

    @Test fun sameShowSameKey() {
        val k = VideoNames.clean("Show.Name.S01E02.1080p.mkv").groupKey
        for (s in listOf("show name 1x03.avi", "SHOW_NAME_S02E01.mkv", "[Site.com] Show.Name.2019.S01E05.mkv", "Show Name - 07.mkv")) assertEquals(s, k, VideoNames.clean(s).groupKey)
        assertEquals(VideoNames.clean("سريال ياغي قسمت 1.mp4").groupKey, VideoNames.clean("یاغی - قسمت ۲.mkv").groupKey)
    }
}
