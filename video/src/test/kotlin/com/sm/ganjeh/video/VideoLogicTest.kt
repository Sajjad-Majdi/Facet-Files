package com.sm.ganjeh.video

import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.Watch
import com.sm.ganjeh.core.text.SubSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoLogicTest {
    private var id = 0L
    private val min = 60_000
    private fun pic(path: String, dur: Int = 45 * min, size: Long = 400_000_000, time: Long = 1000 - id) =
        Pic(++id, path.substringBeforeLast('/'), path.substringAfterLast('/'), time, time, size, 1920, 1080, dur, false)

    private fun seen(p: String, at: Long, part: Float = 1f) = p to Watch(p, (part * 2_000_000).toLong(), 2_000_000, at)

    // ---- where things belong ----

    @Test fun camera_and_chats_stay_away_from_films() {
        fun k(path: String, dur: Int, size: Long = 9_000_000) = pic(path, dur, size).let { p -> Shelves.place(p) { Shelves.name(p) } }
        assertEquals(Shelves.CAMERA, k("/s/DCIM/Camera/VID_20250101_101010.mp4", 30_000))
        assertEquals("a long wedding is still from the camera", Shelves.CAMERA, k("/s/DCIM/Camera/VID_20250101_101011.mp4", 50 * min))
        assertEquals(Shelves.CAMERA, k("/s/Movies/ScreenRecorder/a.mp4", 30_000))
        assertEquals(Shelves.CHAT, k("/s/Download/Telegram/video_2025.mp4", 40_000))
        assertEquals("a film that came through a messenger", Shelves.FILM, k("/s/Download/Telegram/Dune.2021.1080p.mkv", 150 * min))
        assertEquals("a trailer is not the film", Shelves.SHORT, k("/s/Movies/Dune.2021.1080p.mkv", 20_000))
        assertEquals("a short film", Shelves.FILM, k("/s/Movies/Piper.2016.1080p.mkv", 6 * min))
        assertEquals(Shelves.FILM, k("/s/Movies/Show.S01E02.mkv", 20_000))
        assertEquals(Shelves.SHORT, k("/s/Download/funny cat.mp4", 20_000))
        assertEquals("a quality in the name makes no film", Shelves.SHORT, k("/s/Download/1734567890123_720p.mp4", 93_000, 14_000_000))
        assertEquals(Shelves.CHAT, k("/s/Download/Telegram/1734567890124 720p.mp4", 93_000, 14_000_000))
        assertEquals(Shelves.SHORT, k("/s/Download/how to cook rice 1080p.mp4", 9 * min))
        assertEquals("a short episode", Shelves.FILM, k("/s/Download/Telegram/Bluey.S02E05.720p.mkv", 7 * min))
        assertEquals("length not known, the name says it", Shelves.FILM, k("/s/Movies/Dune.2021.720p.mkv", 0))
        assertEquals("length not known, a clip", Shelves.SHORT, k("/s/Download/1734567890125_720p.mp4", 0))
        assertEquals("length not known, but big", Shelves.FILM, k("/s/Download/x.mkv", 0, 700_000_000))
    }

    @Test fun episodes_make_one_show_in_order() {
        val s = Shelves.build(
            listOf(
                pic("/s/M/Dark.S01E10.1080p.mkv"), pic("/s/M/dark.s01e02.720p.mkv"), pic("/s/M/Dark.S02E01.mkv"), pic("/s/M/Dark S01E01.mkv"), pic("/s/M/Heat.1995.mkv", 170 * min),
                pic("/s/DCIM/Camera/VID_20250101_101010.mp4", 9000),
            ),
        )
        assertEquals(1, s.shows.size)
        assertEquals(listOf(1 to 1, 1 to 2, 1 to 10, 2 to 1), s.shows[0].parts.map { it.name.season to it.name.episode })
        assertEquals(listOf(1, 2), s.shows[0].seasons)
        assertEquals(listOf("Heat"), s.films.map { it.title })
        assertEquals(listOf(Shelves.CAMERA), s.clips.map { it.kind })
        assertEquals(2, s.folders.size)
    }

    @Test fun one_loose_episode_without_season_is_a_film() {
        val s = Shelves.build(listOf(pic("/s/M/یاغی قسمت ۳.mkv")))
        assertTrue(s.shows.isEmpty())
        assertEquals(1, s.films.size)
    }

    @Test fun a_short_clip_with_a_stray_number_is_no_film() {
        val s = Shelves.build(listOf(pic("/s/M/party - 03.mp4", 6 * min, time = 5), pic("/s/M/cat.mp4", 20_000, time = 9), pic("/s/M/dog.mp4", 20_000, time = 1), pic("/s/M/Heat.1995.mkv", 170 * min)))
        assertTrue(s.shows.isEmpty())
        assertEquals(listOf("Heat"), s.films.map { it.title })
        // every video is somewhere, and the clips stay in the order of their time
        assertEquals(listOf("cat.mp4", "party - 03.mp4", "dog.mp4"), s.clips.single { it.kind == Shelves.SHORT }.list.map { it.name })
        val two = Shelves.build(listOf(pic("/s/M/Koala - 01.mkv", 7 * min), pic("/s/M/Koala - 02.mkv", 7 * min)))
        assertEquals("short episodes of one name", 1, two.shows.size)
    }

    @Test fun sort_by_name_counts_numbers() {
        val s = Shelves.build(listOf(pic("/s/M/Rocky 10.mkv"), pic("/s/M/Rocky 2.mkv"), pic("/s/M/Alien.mkv")), Shelves.NAME)
        assertEquals(listOf("Alien", "Rocky 2", "Rocky 10"), s.films.map { it.title })
    }

    @Test fun folders_follow_every_order() {
        // newest first, as the library gives them
        val l = listOf(pic("/s/b/1.mp4", 10 * min, 300), pic("/s/c/2.mp4", 30 * min, 100), pic("/s/a/3.mp4", 20 * min, 200))
        fun order(sort: Int) = Shelves.build(l, sort).folders.joinToString("") { it.name }
        assertEquals("bca", order(Shelves.NEWEST))
        assertEquals("acb", order(Shelves.NEWEST + 4))
        assertEquals("abc", order(Shelves.NAME))
        assertEquals("cab", order(Shelves.LENGTH))
        assertEquals("bac", order(Shelves.SIZE))
        assertEquals("cab", order(Shelves.SIZE + 4))
    }

    @Test fun numbers_are_not_names() {
        assertTrue(Shelves.isNumber("VID_20250101_101010"))
        assertFalse(Shelves.isNumber("Blade Runner 2049"))
        assertFalse(Shelves.isNumber("قهوه تلخ"))
    }

    @Test fun empty_library() = assertTrue(Shelves.build(emptyList()).isEmpty)

    // ---- what to watch next ----

    @Test fun next_episode() {
        val l = (1..4).map { val p = pic("/s/M/Dark.S01E0$it.mkv"); Film(p, Shelves.name(p)) }
        fun up(vararg w: Pair<String, Watch>) = Shelves.nextUp(l, mapOf(*w))?.name?.episode
        assertEquals("nothing seen: the first", 1, up())
        assertEquals("left in the middle", 2, up(seen(l[0].path, 1), seen(l[1].path, 2, .4f)))
        assertEquals("finished: the one after", 3, up(seen(l[0].path, 1), seen(l[1].path, 2)))
        assertEquals("the last touched one counts, not the furthest", 2, up(seen(l[3].path, 1), seen(l[0].path, 5)))
        assertEquals("seen ones are skipped", 4, up(seen(l[2].path, 1), seen(l[1].path, 9)))
        assertNull("all seen", up(*l.mapIndexed { i, f -> seen(f.path, i + 1L) }.toTypedArray()))
        assertEquals("only peeked at", 1, up(seen(l[2].path, 3, .001f)))
    }

    @Test fun continue_watching() {
        val s = Shelves.build(listOf(pic("/s/M/Dark.S01E01.mkv"), pic("/s/M/Dark.S01E02.mkv"), pic("/s/M/Heat.1995.mkv"), pic("/s/M/Alien.1979.mkv")))
        val r = Shelves.resume(s, mapOf(seen("/s/M/Dark.S01E01.mkv", 5), seen("/s/M/Heat.1995.mkv", 9, .3f), seen("/s/M/Alien.1979.mkv", 7)))
        assertEquals("the finished film is gone, the show goes on", listOf("/s/M/Heat.1995.mkv", "/s/M/Dark.S01E02.mkv"), r.map { it.film.path })
        assertTrue(Shelves.resume(s, emptyMap()).isEmpty())
    }

    @Test fun siblings_of_an_episode() {
        val names = listOf("Dark.S01E10.mkv", "Dark.S01E2.mkv", "dark s01e01.mkv", "Heat.1995.mkv", "Lost.S01E01.mkv")
        assertEquals(listOf("/m/dark s01e01.mkv", "/m/Dark.S01E2.mkv", "/m/Dark.S01E10.mkv"), Shelves.siblings("/m/Dark.S01E2.mkv", names))
        assertEquals(listOf("/m/Heat.1995.mkv"), Shelves.siblings("/m/Heat.1995.mkv", names))
    }

    // ---- setup text ----

    @Test fun setup_survives_as_text() {
        val s = Setup("t:fa#0", "f:/sdcard/فیلم ها/a b=c;.srt", "t:en#1", -1500, 200, 1.25f, Frame.FREE, 1.7f, -.1f, .05f)
        assertEquals(s, Setup.parse(s.text()))
        assertEquals("", Setup().text())
        assertEquals(Setup(), Setup.parse(""))
        assertEquals(Setup(), Setup.parse(null))
        assertEquals("broken values fall back", Setup(speed = 3f), Setup.parse("speed 99\nzoom NaN\nsubDelay x\nnew 1\nmode"))
    }

    @Test fun next_episode_keeps_choices_not_repairs() {
        val c = Setup("t:fa#0", "f:/a.srt", "x", 900, 100, 1.5f, Frame.FILL).carried()
        assertEquals(Setup(audio = "t:fa#0", speed = 1.5f, mode = Frame.FILL), c)
        assertEquals("off", Setup(sub = "off").carried().sub)
    }

    @Test fun short_clips_and_their_trace() {
        assertTrue(tooShort(30_000, false, Setup(), false))
        assertFalse(tooShort(45_000, false, Setup(), false))
        assertFalse(tooShort(30_000, true, Setup(), false))
        assertFalse(tooShort(30_000, false, Setup(speed = 2f), false))
        assertFalse("set back to the usual: the old choice must go", tooShort(30_000, false, Setup(), true))
    }

    @Test fun inside_text_is_counted_as_the_file_reader_counts() {
        val cues = "application/x-media3-cues"
        val l = listOf("t:en#0" to "application/cea-608", "t:en#1" to cues, "t:fa#0" to cues)
        assertEquals(0, insideTrack(l, "t:en#1"))
        assertEquals(1, insideTrack(l, "t:fa#0"))
        assertEquals("captions have no text to read", -1, insideTrack(l, "t:en#0"))
    }

    // ---- sums of the window ----

    @Test fun picture_in_the_window() {
        assertEquals(1920f to 1080f, Frame.fit(2400f, 1080f, 16 / 9f))
        val (w, h) = Frame.fit(1080f, 2400f, 16 / 9f)
        assertEquals(1080f, w, .01f); assertEquals(607.5f, h, .01f)
        assertEquals("unknown shape counts as wide", Frame.fit(100f, 50f, 16 / 9f), Frame.fit(100f, 50f, 0f))
        assertEquals(1.25f, Frame.fill(2400f, 1080f, 16 / 9f), .001f)
        val (sx, sy) = Frame.scale(Frame.STRETCH, 1f, 2400f, 1080f, 16 / 9f)
        assertEquals(1.25f, sx, .001f); assertEquals(1f, sy, .001f)
        assertEquals(0f, Frame.room(1920f, 1f, 2400f), 0f)
        assertEquals(.3f, Frame.room(1920f, 2f, 2400f), .001f)
    }

    @Test fun pinch_catches_whole_and_full() {
        assertEquals(Frame.FIT, Frame.rest(.9f, 1.25f))
        assertEquals(Frame.FIT, Frame.rest(1.03f, 1.25f))
        assertEquals(Frame.FILL, Frame.rest(1.22f, 1.25f))
        assertEquals(Frame.FREE, Frame.rest(1.6f, 1.25f))
    }

    @Test fun sideways_drag() {
        val film = 7_200_000L
        assertTrue("a small move is fine", Frame.seekBy(.1f, film) in 7_000..10_000)
        assertEquals(-Frame.seekBy(.4f, film), Frame.seekBy(-.4f, film))
        assertTrue("the whole window goes far", Frame.seekBy(1f, film) > 1_000_000)
        assertTrue("never more than a short clip has", Frame.seekBy(1f, 20_000) <= 20_000)
        assertTrue((1..10).all { Frame.seekBy(it / 10f, film) > Frame.seekBy((it - 1) / 10f, film) })
    }

    @Test fun volume_over_the_top() {
        assertEquals(0 to 0, Frame.volume(0f, 15))
        assertEquals("the lowest level is not silence", 1 to 0, Frame.volume(.01f, 15))
        assertEquals(15 to 0, Frame.volume(1f, 15))
        assertEquals(15 to 1200, Frame.volume(2f, 15))
    }

    @Test fun taps_speed_and_start() {
        assertEquals(listOf(-1, 0, 1), listOf(.1f, .5f, .9f).map(Frame::side))
        assertEquals(2f, Frame.holdSpeed(0f), 0f)
        assertEquals(4f, Frame.holdSpeed(9999f), 0f)
        assertEquals(.5f, Frame.holdSpeed(-9999f), 0f)
        assertEquals(1f, Frame.speedStep(1.03f), 0f)
        assertEquals(1.1f, Frame.speedStep(1.11f), .001f)
        assertEquals(1f, Frame.fineness(10f), 0f)
        assertTrue(Frame.fineness(300f) < .2f)
        assertEquals("a moment earlier", 58_000L, Frame.startAt(60_000, 600_000))
        assertEquals("nearly over: from the top", 0L, Frame.startAt(590_000, 600_000))
        assertEquals(0L, Frame.startAt(3_000, 600_000))
    }

    @Test fun a_kept_place_stays_inside_the_window_of_now() {
        // filled upright and moved far to the side, then turned
        val (w, h) = Frame.fit(2400f, 1080f, 16 / 9f)
        val s = Frame.fill(2400f, 1080f, 16 / 9f)
        assertEquals(0f, Frame.held(1.2f, w, s, 2400f), .001f)
        assertEquals(0f, Frame.held(.01f, h, s, 1080f) - 10.8f, .001f)
        assertEquals(-Frame.room(w, 2f, 2400f) * 2400f, Frame.held(-9f, w, 2f, 2400f), .001f)
    }

    // ---- subtitle text ----

    @Test fun persian_lines_are_marked_and_styles_follow() {
        val s = Said("- John گفت\nHello", listOf(SubSpan(2, 6, true, false, 0), SubSpan(11, 16, false, true, 0)), false)
        val a = marked(s, true)
        assertEquals("\u200F- John گفت\nHello", a.text)
        assertEquals(listOf("John", "Hello"), a.spanStyles.map { a.text.substring(it.start, it.end) })
        assertFalse(marked(Said("Hi", emptyList(), false), true).text.contains('\u200F'))
    }
}
