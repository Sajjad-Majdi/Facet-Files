package com.sm.ganjeh.video

import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.fromRight
import com.sm.ganjeh.design.fileText
import com.sm.ganjeh.design.parts
import com.sm.ganjeh.design.pathText
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Finder
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Pref
import com.sm.ganjeh.core.Sieve
import com.sm.ganjeh.core.ops.NameOrder
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.Release
import com.sm.ganjeh.core.text.SearchText
import com.sm.ganjeh.core.text.SubTrack
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Chip
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Field
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.Head
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Icon
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.Loading
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Slide
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.Switch
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Tabs
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** The sheet that is open now. A page that leads to another one hands over without going back to the film. */
@Composable
fun Leaves(act: PlayerActivity, cin: Cinema, desk: Desk) {
    val leaf = desk.leaf ?: return
    androidx.compose.runtime.key(leaf) {
        val close = { if (desk.leaf == leaf) desk.leaf = null }
        val side = act.landscape
        when (leaf) {
            Leaf.SUBS -> Page(side, close, tr("زیرنویس", "Subtitles")) { SubsPage(cin, desk) }
            Leaf.SOUND -> Page(side, close, tr("صدا", "Sound")) { SoundPage(cin) }
            Leaf.SPEED -> Page(side, close, tr("سرعت", "Speed")) { SpeedPage(cin) }
            Leaf.MORE -> Page(side, close, tr("بیشتر", "More")) { MorePage(act, cin, desk) }
            Leaf.SETTINGS -> PlayerSettings(side, close)
            Leaf.SLEEP -> Page(side, close, tr("زمان خواب", "Sleep timer")) { SleepPage(cin) }
            Leaf.LINES -> Page(side, close, tr("متن زیرنویس", "Subtitle text"), scroll = false) { LinesPage(cin) }
            Leaf.FILES -> Page(side, close, tr("فایل زیرنویس", "Subtitle file"), scroll = false) { FilesPage(cin) }
            Leaf.ONLINE -> Page(side, close, tr("زیرنویس از اینترنت", "Subtitles online"), scroll = false) { OnlinePage(cin) }
            Leaf.ABOUT -> Page(side, close, tr("جزئیات", "Details")) { AboutPage(cin) }
        }
    }
}

/** A tick that grows in at the end of the chosen row. */
@Composable
private fun Tick(on: Boolean) = AnimatedVisibility(on, enter = M.popIn, exit = M.popOut) { Glyph(Ic.check, size = 20.dp, color = C.accent) }

// ---- subtitles ----

@Composable
private fun ColumnScope.SubsPage(cin: Cinema, desk: Desk) {
    var tab by remember { mutableIntStateOf(0) }
    Tabs(listOf(tr("انتخاب", "Choose"), tr("ظاهر", "Look"), tr("زمان", "Timing")), tab) { tab = it }
    AnimatedContent(tab, transitionSpec = { fadeIn(M.slowFade).togetherWith(fadeOut(M.fade)).using(SizeTransform(false) { _, _ -> M.size }) }, label = "") { t ->
        Column { when (t) { 0 -> SubChoice(cin, desk); 1 -> SubLook(cin); else -> SubTime(cin, desk) } }
    }
}

private class Choice(val id: String, val name: String, val sub: String?)

@Composable
private fun SubChoice(cin: Cinema, desk: Desk) {
    // a file picked by hand from another place stands in the list too
    val extra = cin.setup.sub.takeIf { it.startsWith("f:") && cin.files.none { f -> "f:" + f.file.path == it } }
    val list = remember(cin.files, cin.texts, extra) {
        buildList {
            for (f in cin.files) add(Choice("f:" + f.file.path, f.lang?.let(::langName)?.ifEmpty { null } ?: tr("کنار فیلم", "Beside the film"), fileText(f.file.name)))
            if (extra != null) add(Choice(extra, extra.substringAfterLast('/').substringBeforeLast('.'), extra.substringBeforeLast('/').substringAfterLast('/')))
            for (t in cin.texts) if (t.ok) add(Choice(t.id, t.name, parts(tr("درون فیلم", "Inside the film"), t.detail)))
        }
    }
    Line(tr("بدون زیرنویس", "No subtitles"), icon = Ic.captionsOff, tail = { Tick(cin.subNow.isEmpty()) }) { cin.sub("off") }
    for (c in list) {
        val one = cin.subNow == c.id
        val two = cin.sub2Now == c.id
        // the inside tracks come one at a time
        val able = !one && cin.subNow.isNotEmpty() && !(c.id.startsWith("t:") && cin.subNow.startsWith("t:"))
        Line(c.name, icon = Ic.captions, sub = c.sub, tail = { Tick(one) }, end = if (!able && !two) null else ({ Chip(tr("زیرنویس دوم", "Second line"), on = two) { cin.sub2(if (two) "" else c.id) } })) { cin.sub(c.id) }
    }
    if (cin.path != null) Line(tr("جستجو در اینترنت", "Search online"), icon = Ic.globe) { desk.leaf = Leaf.ONLINE }
    Line(tr("فایل دیگر", "Another file"), icon = Ic.folder) { desk.leaf = Leaf.FILES }
}

@Composable
private fun SubLook(cin: Cinema) {
    val p = C
    val size by VideoPrefs.subSize.flow.collectAsStateWithLifecycle()
    val colour by VideoPrefs.subColour.flow.collectAsStateWithLifecycle()
    val back by VideoPrefs.subBack.flow.collectAsStateWithLifecycle()
    // the sheet may cover the film: the look shows here on a piece of a film-like ground
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).height(76.dp).clip(S.shapeCard)
            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(p.tone(205f), p.soft, p.tone(50f)))),
        Alignment.Center,
    ) { SubText(remember(Fmt.fa) { Said(tr("سلام، حالت چطوره؟", "Hello, how are you?"), emptyList(), false) }, size, colour, back, Rect(0f, 0f, 1500f, 900f)) }
    Hands { Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Glyph(Ic.textSize, size = 20.dp)
        Slide(size, { VideoPrefs.subSize.value = (it * 20).roundToInt() / 20f }, Modifier.weight(1f), .5f..2f, label = tr("اندازه", "Size"))
        Rolling(Fmt.percent((size * 100).roundToInt()), Modifier.widthIn(min = 44.dp), T.small, p.dim)
    } }
    Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        val all = subColours(p)
        val names = listOf(tr("سفید", "White"), tr("زرد", "Yellow"), tr("فیروزه‌ای", "Cyan"), tr("سبز", "Green"), tr("نارنجی", "Orange"))
        for (i in all.indices) Dot(all[i], names[i], i == colour) { VideoPrefs.subColour.value = i }
    }
    Tabs(listOf(tr("دورخط", "Outline"), tr("سایه", "Shadow"), tr("زمینه", "Box")), back) { VideoPrefs.subBack.value = it }
}

@Composable
private fun Dot(c: Color, label: String, on: Boolean, onClick: () -> Unit) {
    val p = C
    val t by animateFloatAsState(if (on) 1f else 0f, M.move(), label = "")
    Spacer(
        Modifier.tap(S.pill, .1f, label = label, onClick = onClick).size(46.dp).drawBehind {
            drawCircle(c, size.minDimension * (.3f - .05f * t))
            if (t > 0f) drawCircle(p.accent, size.minDimension * .38f * t, style = Stroke(2.dp.toPx()), alpha = t.coerceIn(0f, 1f))
        },
    )
}

/** +1.5 s in the language of the app. */
private fun delayText(ms: Int): String {
    val a = abs(ms)
    val s = "${a / 1000}.${a / 100 % 10}"
    return (if (ms > 0) "+" else if (ms < 0) "-" else "") + Fmt.digits(if (Fmt.fa) s.replace('.', '٫') else s)
}

/** A delay with steps; the number itself puts it back to zero. */
@Composable
private fun Delay(ms: Int, onChange: (Int) -> Unit) = Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    // earlier at the left, later at the right
    Hands { Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Chip(delayText(-500)) { onChange(ms - 500) }
        Chip(delayText(-100)) { onChange(ms - 100) }
        Box(Modifier.width(92.dp).tap(S.small, .05f, label = tr("صفر کردن", "Reset")) { onChange(0) }, Alignment.Center) { Rolling(delayText(ms), style = T.big) }
        Chip(delayText(100)) { onChange(ms + 100) }
        Chip(delayText(500)) { onChange(ms + 500) }
    } }
    SwapText(if (ms > 0) tr("ثانیه دیرتر", "seconds later") else if (ms < 0) tr("ثانیه زودتر", "seconds earlier") else tr("بدون تأخیر", "No delay"), style = T.small, color = C.dim)
}

@Composable
private fun SubTime(cin: Cinema, desk: Desk) {
    val close = LocalClose.current
    AnimatedVisibility(cin.path != null && cin.cues != null && cin.audios.isNotEmpty(), enter = M.growIn, exit = M.growOut) {
        Column {
            Line(tr("هم‌زمانی خودکار با صدا", "Sync to the sound by itself"), icon = Ic.sparkles, tail = { Tick(cin.synced) }) { cin.hunt.sync(); close() }
            AnimatedVisibility(cin.synced, enter = M.growIn, exit = M.growOut) { Line(tr("زمان‌بندی خود فایل", "The times of the file"), icon = Ic.undo) { cin.hunt.unsync() } }
        }
    }
    Delay(cin.setup.subDelay, cin::subDelay)
    AnimatedVisibility(cin.cues != null || cin.path != null && cin.subNow.startsWith("t:"), enter = M.growIn, exit = M.growOut) {
        Line(tr("جستجو و هم‌زمانی با متن", "Search and sync by text"), icon = Ic.search) { desk.leaf = Leaf.LINES }
    }
}

/** All lines of the subtitle: find one and go there, or say "this is what I hear now". */
@Composable
private fun ColumnScope.LinesPage(cin: Cinema) {
    LaunchedEffect(cin.subNow) { if (cin.cues == null) cin.readInside() }
    Turning(cin.cues ?: cin.inside) { t ->
        if (t == null) Loading() else if (t.isEmpty) Empty(Ic.captions, tr("این زیرنویس متن خواندنی ندارد", "This subtitle has no text to read")) else Lines(cin, t)
    }
}

/** What was being read gives way to what was found. */
@Composable
private fun <X> ColumnScope.Turning(x: X, content: @Composable ColumnScope.(X) -> Unit) = AnimatedContent(
    x, Modifier.weight(1f, false), { fadeIn(M.slowFade).togetherWith(fadeOut(M.fade)).using(SizeTransform(false) { _, _ -> M.size }) }, label = "",
) { Column { content(it) } }

@Composable
private fun ColumnScope.Lines(cin: Cinema, t: SubTrack) {
    val p = C
    val close = LocalClose.current
    var sync by remember { mutableStateOf(false) }
    val query = rememberTextFieldState()
    var hits by remember(t) { mutableStateOf(all(t)) }
    var words by remember { mutableStateOf<SearchText.Query?>(null) }
    LaunchedEffect(t) {
        snapshotFlow { query.text.toString() }.collectLatest { q ->
            if (q.isBlank()) { words = null; hits = all(t); return@collectLatest }
            delay(90)
            val (w, h) = withContext(kotlinx.coroutines.Dispatchers.Default) { SearchText.Query(q) to t.search(q) }
            words = w
            hits = h
        }
    }
    var now by remember { mutableIntStateOf(-1) }
    LaunchedEffect(t, cin.playing, cin.jumps) { while (true) { now = lineAt(t, cin.subPos); if (!cin.playing) break; delay(300) } }
    val state = rememberLazyListState((lineAt(t, cin.subPos) - 1).coerceAtLeast(0))
    Tabs(listOf(tr("پرش به خط", "Jump to a line"), tr("هم‌زمان با این خط", "Sync to this line")), if (sync) 1 else 0) { sync = it == 1 }
    Box(Modifier.weight(1f, false).heightIn(min = 120.dp)) {
        LazyColumn(Modifier.fillMaxWidth(), state) {
            items(hits.asList(), { it }) { i ->
                val on = i == now
                val glow by animateFloatAsState(if (on) 1f else 0f, M.slowFade, label = "")
                Row(
                    Modifier.animateItem().fillMaxWidth().tap(0.dp, .012f) {
                        if (sync) {
                            val old = cin.setup.subDelay
                            cin.subDelay((cin.pos + cin.setup.audioDelay - t.start[i]).toInt())
                            val d = delayText(cin.setup.subDelay)
                            Toaster.undo(tr("زیرنویس هم‌زمان شد: $d ثانیه", "Subtitles in sync: $d s")) { cin.subDelay(old) }
                        } else cin.seek(t.start[i] + cin.setup.subDelay.toLong() - cin.setup.audioDelay)
                        close()
                    }.drawBehind { if (glow > 0f) drawRect(p.soft, alpha = glow) }.padding(horizontal = 20.dp, vertical = 9.dp),
                    Arrangement.spacedBy(12.dp),
                ) {
                    Txt(Fmt.time((t.start[i] + cin.setup.subDelay).toLong().coerceAtLeast(0)), Modifier.widthIn(min = 48.dp).padding(top = 2.dp), T.small, if (on) p.accent else p.faint)
                    BasicText(marks(t.text[i], words, p.accent), Modifier.weight(1f), T.body.merge(color = if (on) p.onSoft else p.text, textAlign = if (fromRight) TextAlign.Right else TextAlign.Start), maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        androidx.compose.animation.AnimatedVisibility(hits.isEmpty(), Modifier.align(Alignment.Center), M.popIn, M.popOut) { Empty(Ic.search, tr("پیدا نشد", "Nothing found")) }
    }
    Field(query, tr("جستجو در زیرنویس", "Search the subtitles"), Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), Ic.search, imeAction = ImeAction.Search)
}

private fun all(t: SubTrack) = IntArray(t.size) { it }

/** The last line that has begun. */
private fun lineAt(t: SubTrack, ms: Long): Int { val i = java.util.Arrays.binarySearch(t.start, ms.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()); return if (i >= 0) i else -i - 2 }

private fun marks(s: String, q: SearchText.Query?, c: Color) = buildAnnotatedString {
    append(s)
    val r = q?.ranges(s) ?: return@buildAnnotatedString
    for (i in r.indices step 2) addStyle(SpanStyle(color = c, fontWeight = T.head.fontWeight), r[i], r[i + 1])
}

/** Subtitle files: those near the film, then the newest of the phone. */
@Composable
private fun ColumnScope.FilesPage(cin: Cinema) {
    val close = LocalClose.current
    val dir = cin.path?.substringBeforeLast('/')
    val found by produceState<Pair<List<File>, List<File>>?>(null, dir) {
        value = withContext(Io.disk) {
            fun subs(d: File) = d.listFiles { f -> f.isFile && Kinds.of(f.name) == Kind.SUBTITLE }?.toList() ?: emptyList()
            val here = if (dir == null) emptyList() else File(dir).let { d ->
                subs(d) + (d.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }?.take(60)?.flatMap(::subs) ?: emptyList())
            }.sortedWith(compareBy(NameOrder) { it.name })
            val have = here.mapTo(HashSet()) { it.path }
            here to runCatching { Finder.files("", Sieve(setOf(Kind.SUBTITLE)), 200) { true } }.getOrDefault(emptyList()).map { File(it.path) }.filter { it.path !in have && it.exists() }
        }
    }
    Turning(found) { l ->
        if (l == null) Loading()
        else if (l.first.isEmpty() && l.second.isEmpty()) Empty(Ic.captions, tr("فایل زیرنویسی در گوشی نیست", "There is no subtitle file on this phone"))
        else LazyColumn(Modifier.weight(1f, false)) {
            fun part(name: String, list: List<File>) {
                if (list.isEmpty()) return
                item(name) { Head(name, Modifier.animateItem()) }
                items(list, { it.path }) { f ->
                    Line(fileText(f.name), Modifier.animateItem(), Ic.captions, f.parent?.substringAfterLast('/'), tail = { Tick(cin.subNow == "f:" + f.path) }) { cin.sub("f:" + f.path); close() }
                }
            }
            part(tr("کنار فیلم", "Near the film"), l.first)
            part(tr("جاهای دیگر", "Other places"), l.second)
        }
    }
}

/** Subtitles from the internet: the search begins by itself with the name of the film, the words can be changed. */
@Composable
private fun ColumnScope.OnlinePage(cin: Cinema) {
    val hunt = cin.hunt
    val query = rememberTextFieldState(hunt.asked ?: hunt.words())
    LaunchedEffect(Unit) { if (hunt.asked == null) hunt.search(query.text.toString()) }
    val go = { hunt.search(query.text.toString()) }
    val list = rememberLazyListState()
    // better ones that come later stand above: who has not scrolled yet sees them
    remember(hunt.hits) { if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) list.requestScrollToItem(0) }
    val what = if (hunt.hits.isNotEmpty()) 0 else if (hunt.busy) 1 else if (hunt.failed) 2 else 3
    Turning(what) { w ->
        when (w) {
            0 -> LazyColumn(Modifier.weight(1f, false), list) {
                for ((lang, part) in hunt.hits.groupBy { it.lang }.toList().sortedBy { (l, _) -> if (l == if (Fmt.fa) "fa" else "en") 0 else 1 }) {
                    item(lang) { Head(langName(lang), Modifier.animateItem()) }
                    items(part, { it.key }) { h ->
                        Line(
                            fileText(h.name), Modifier.animateItem(), Ic.captions, lines = 2,
                            sub = parts(
                                when (h.kind) { Release.EXACT -> tr("برای همین نسخه", "For this version"); Release.NEAR -> tr("برای نسخه‌ای نزدیک", "For a close version"); else -> tr("برای نسخه‌ای دیگر", "For another version") },
                                if (h.auto) tr("ترجمه ماشینی", "Machine translation") else null, if (h.hi) tr("برای ناشنوایان", "For the deaf") else null,
                            ),
                            tail = {
                                Tick(h.key in hunt.got)
                                AnimatedVisibility(hunt.getting == h.key, enter = M.popIn, exit = M.popOut) { com.sm.ganjeh.design.Ring(size = 20.dp) }
                            },
                        ) { hunt.get(h) }
                    }
                }
                if (hunt.busy) item("more") { Box(Modifier.animateItem().fillMaxWidth().padding(12.dp), Alignment.Center) { com.sm.ganjeh.design.Ring(size = 22.dp) } }
            }
            1 -> Loading()
            2 -> Empty(Ic.globe, tr("به سرویس زیرنویس وصل نشد", "The subtitle service did not answer"), action = tr("دوباره", "Try again"), onAction = go)
            else -> if (hunt.asked.isNullOrBlank()) Empty(Ic.search, tr("نام فیلم را بنویس", "Type the name of the film")) else Empty(Ic.captions, tr("زیرنویسی با این نام پیدا نشد", "No subtitle was found for this name"))
        }
    }
    Field(query, tr("نام فیلم یا سریال", "Name of the film or show"), Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), Ic.search, imeAction = ImeAction.Search, action = go)
}

// ---- sound, speed, sleep ----

@Composable
private fun SoundPage(cin: Cinema) {
    val p = C
    for (t in cin.audios) Line(
        t.name, icon = Ic.audioTrack, sub = if (t.ok) t.detail.ifEmpty { null } else tr("روی این گوشی پخش نمی‌شود", "Cannot be played on this phone"), enabled = t.ok, tail = { Tick(t.on) },
    ) { cin.audio(t.id) }
    if (cin.audios.isEmpty()) Line(tr("این فیلم صدا ندارد", "This film has no sound"), icon = Ic.mute)
    Hands { Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Glyph(if (cin.loud <= 0f) Ic.mute else Ic.volume, size = 20.dp)
        Slide(cin.loud, cin::loud, Modifier.weight(1f), 0f..2f, label = tr("بلندی صدا", "Volume"))
        Rolling(Fmt.percent((cin.loud * 100).roundToInt()), Modifier.widthIn(min = 44.dp), T.small, p.dim)
    } }
    if (cin.audios.isNotEmpty()) {
        Head(tr("تأخیر صدا", "Sound delay"), Modifier.padding(top = 4.dp))
        Delay(cin.setup.audioDelay, cin::audioDelay)
    }
}

@Composable
private fun SpeedPage(cin: Cinema) {
    val v = cin.setup.speed
    Box(Modifier.fillMaxWidth(), Alignment.Center) { Rolling(times(v), style = T.big) }
    // slow and fast take the same room: the slider runs over the steps of doubling
    val lg = { x: Float -> kotlin.math.ln(x) / kotlin.math.ln(2f) }
    Slide(lg(v), { cin.speed(Frame.speedStep(Math.pow(2.0, it.toDouble()).toFloat()).coerceIn(.25f, 3f)) }, Modifier.padding(horizontal = 14.dp), lg(.25f)..lg(3f), 0f, tr("سرعت", "Speed"))
    Hands { Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        for (s in floatArrayOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)) Chip(times(s), on = abs(v - s) < .01f) { cin.speed(s) }
    } }
}

@Composable
private fun SleepPage(cin: Cinema) {
    val close = LocalClose.current
    val at = cin.sleepAt
    var left by remember { mutableLongStateOf(if (at != null && at > 0) (at - System.currentTimeMillis()).coerceAtLeast(0) else 0L) }
    // the line keeps its last words while it leaves
    var end by remember { mutableStateOf(at) }
    if (at != null) end = at
    LaunchedEffect(at) { while (at != null && at > 0) { left = (at - System.currentTimeMillis()).coerceAtLeast(0); delay(1000) } }
    AnimatedVisibility(at != null, enter = M.growIn, exit = M.growOut) {
        Line(
            if (end == 0L) tr("در پایان این فیلم", "At the end of this film") else tr("خاموشی تا ", "Stops in ") + Fmt.time(left), icon = Ic.moon,
            end = { Btn(tr("لغو", "Turn off"), { cin.sleep(null); close() }, kind = BtnKind.SOFT) },
        )
    }
    for (m in intArrayOf(15, 30, 45, 60, 90)) Line(Fmt.count(m, "دقیقه", "minute", "minutes"), icon = Ic.timer) { cin.sleep(m); close() }
    Line(tr("در پایان این فیلم", "At the end of this film"), icon = Ic.video, tail = { Tick(at == 0L) }) { cin.sleep(0); close() }
}

// ---- everything else ----

private class Tile(val icon: Icon, val text: String, val on: Boolean = false, val onClick: () -> Unit)

/** The rest of the player, one tap away. A row for how it plays, one for where it goes. */
@Composable
private fun MorePage(act: PlayerActivity, cin: Cinema, desk: Desk) {
    val close = LocalClose.current
    val loop = when { cin.a < 0 -> tr("تکرار یک بخش", "Loop a part"); cin.b < 0 -> tr("پایان بخش", "End of the part"); else -> tr("پایان تکرار", "Stop the loop") }
    val rows = listOf(
        listOf(
            Tile(Ic.gauge, if (cin.setup.speed == 1f) tr("سرعت", "Speed") else times(cin.setup.speed), cin.setup.speed != 1f) { desk.leaf = Leaf.SPEED },
            Tile(Ic.repeatOne, tr("تکرار فیلم", "Repeat"), cin.repeat) { cin.repeatOne() },
            Tile(Ic.spline, loop, cin.a >= 0) { cin.ab(); close() },
            Tile(Ic.timer, tr("زمان خواب", "Sleep timer"), cin.sleepAt != null) { desk.leaf = Leaf.SLEEP },
        ),
        listOf(
            Tile(Ic.camera, tr("ذخیره قاب", "Save frame")) { close(); act.shot() },
            Tile(Ic.openWith, tr("برنامه دیگر", "Other app")) { close(); act.elsewhere() },
        ) + if (cin.path != null) listOf(Tile(Ic.share, tr("فرستادن", "Share")) { close(); act.share() }) else emptyList(),
    )
    // buttons: the same places in every language
    for (row in rows) Hands { Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
        for (t in row) Cell(t, Modifier.weight(1f))
        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
    } }
    Line(tr("جزئیات", "Details"), icon = Ic.info, onward = true) { desk.leaf = Leaf.ABOUT }
    Line(playerSettingsTitle(), icon = Ic.settings, onward = true) { desk.leaf = Leaf.SETTINGS }
}

internal fun playerSettingsTitle() = tr("تنظیمات پخش‌کننده", "Player settings")

/** The same settings in the library and over a film. Keep the tab when a turn swaps the sheet and the drawer. */
@Composable
internal fun PlayerSettings(side: Boolean, onClose: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Page(side, onClose, playerSettingsTitle(), scroll = false) {
        Tabs(listOf(tr("پخش", "Playback"), tr("نمایش", "Display"), tr("حرکت‌های لمسی", "Gestures")), tab) { tab = it }
        Turning(tab) { page ->
            Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 4.dp)) {
                when (page) {
                    0 -> PlaybackSettings()
                    1 -> DisplaySettings()
                    else -> GestureSettings()
                }
            }
        }
    }
}

@Composable
private fun Toggle(pref: Pref<Boolean>, title: String, icon: Icon, sub: String? = null, changed: (Boolean) -> Unit = {}) {
    val on by pref.flow.collectAsStateWithLifecycle()
    Line(title, icon = icon, sub = sub, lines = 2, end = { Switch(on, onChange = null) }) {
        val next = !pref.value
        pref.value = next
        changed(next)
    }
}

@Composable
private fun <V : Any> Options(pref: Pref<V>, title: String, choices: List<V>, label: (V) -> String) {
    val value by pref.flow.collectAsStateWithLifecycle()
    Head(title)
    Tabs(choices.map(label), choices.indexOf(value).coerceAtLeast(0)) { pref.value = choices[it] }
}

@Composable
private fun PlaybackSettings() {
    Toggle(VideoPrefs.resume, tr("ادامه پخش از آخرین موقعیت", "Resume from last position"), Ic.bookmark)
    Toggle(VideoPrefs.autoNext, tr("پخش خودکار ویدیوی بعد", "Autoplay next video"), Ic.next)
    val limit = Fmt.count(Frame.CLIP_MINUTES, "دقیقه", "minute", "minutes")
    Toggle(VideoPrefs.backgroundAudio, tr("پخش صدا با صفحه خاموش", "Audio with screen off"), Ic.headphones, tr("برای ویدیوهای کوتاه‌تر از $limit", "For videos under $limit"))
    Toggle(VideoPrefs.subOffer, tr("پیشنهاد زیرنویس از اینترنت", "Suggest online subtitles"), Ic.captions)
}

@Composable
private fun DisplaySettings() {
    Options(VideoPrefs.fit, tr("اندازه پیش‌فرض تصویر", "Default picture size"), listOf(Frame.FIT, Frame.FILL, Frame.STRETCH)) {
        when (it) {
            Frame.FILL -> tr("پر کردن صفحه", "Fill")
            Frame.STRETCH -> tr("کشیده", "Stretch")
            else -> tr("کل تصویر", "Whole")
        }
    }
    Options(VideoPrefs.orientation, tr("جهت صفحه", "Screen orientation"), listOf(VideoPrefs.BY_VIDEO, VideoPrefs.PHONE, VideoPrefs.LANDSCAPE)) {
        when (it) {
            VideoPrefs.PHONE -> tr("مثل گوشی", "Follow phone")
            VideoPrefs.LANDSCAPE -> tr("افقی", "Landscape")
            else -> tr("مثل ویدیو", "Match video")
        }
    }
    Options(VideoPrefs.hideSeconds, tr("پنهان شدن دکمه‌ها پس از", "Hide controls after"), listOf(3, 5, 8)) { Fmt.count(it, "ثانیه", "second", "seconds") }
    Toggle(VideoPrefs.rememberBrightness, tr("حفظ روشنایی پخش‌کننده", "Remember player brightness"), Ic.sun) {
        if (!it) VideoPrefs.brightness.value = -1f
    }
}

@Composable
private fun GestureSettings() {
    Options(VideoPrefs.seekSeconds, tr("پرش با دو ضربه", "Double-tap seek"), listOf(5, 10, 15, 30)) { Fmt.count(it, "ثانیه", "s", "s") }
    Options(VideoPrefs.holdSpeed, tr("سرعت با نگه داشتن انگشت", "Long-press speed"), listOf(1.5f, 2f, 2.5f, 3f), ::times)
    Toggle(VideoPrefs.swipeLevels, tr("تنظیم نور و صدا با کشیدن عمودی", "Swipe up or down on the sides"), Ic.moveVertical, tr("چپ: روشنایی، راست: صدا", "Left: brightness, right: volume"))
    Toggle(VideoPrefs.swipeSeek, tr("عقب و جلو بردن با کشیدن افقی", "Swipe horizontally to seek"), Ic.moveHorizontal)
    Toggle(VideoPrefs.pinchZoom, tr("بزرگ‌نمایی با دو انگشت", "Pinch to zoom"), Ic.zoomIn)
}

/** Whole, filling, stretched, real size, and again; the window says which one it is now. */
internal fun resize(cin: Cinema, desk: Desk) {
    val w = desk.win
    val real = cin.real(w.width, w.height)
    val m = Frame.nextSize(cin.mode) { if (it == Frame.REAL && real == null) null else Frame.scale(it, 1f, w.width, w.height, cin.aspect, real ?: 1f) }
    cin.picture(m, 1f, 0f, 0f)
    desk.sized++
}

/** The name of a picture size. */
internal fun sizeName(mode: Int) = when (mode) {
    Frame.FILL -> tr("پر کردن صفحه", "Fill the screen")
    Frame.STRETCH -> tr("کشیده تا لبه‌ها", "Stretched")
    Frame.REAL -> tr("اندازه واقعی", "Real size")
    else -> tr("کل تصویر", "Whole picture")
}

/** What this film is: its file, place, size, length and picture. */
@Composable
private fun AboutPage(cin: Cinema) {
    val path = cin.path
    val bytes by produceState(0L, path) { if (path != null) value = withContext(Io.disk) { File(path).length() } }
    val name = path?.substringAfterLast('/') ?: cin.key
    Line(fileText(name), icon = Ic.video, sub = tr("نام فایل", "File name"), lines = 3)
    if (path != null) Line(pathText(path.substringBeforeLast('/')), icon = Ic.folder, sub = tr("جای فایل", "Folder"), lines = 2, ltr = true)
    if (bytes > 0) Line(Fmt.size(bytes), icon = Ic.storage, sub = tr("حجم", "Size"))
    if (cin.dur > 0) Line(Fmt.time(cin.dur), icon = Ic.clock, sub = tr("مدت", "Length"))
    val v = cin.size
    if (v.width > 0) Line(Fmt.digits("${v.width} × ${v.height}"), icon = Ic.maximize, sub = tr("ابعاد تصویر", "Picture"), ltr = true)
}

@Composable
private fun Cell(t: Tile, modifier: Modifier) {
    val p = C
    val on by animateFloatAsState(if (t.on) 1f else 0f, M.slowFade, label = "")
    Column(modifier.tap(S.card, .05f, onClick = t.onClick).padding(vertical = 8.dp, horizontal = 2.dp), Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
        Box(Modifier.size(50.dp).drawBehind { drawCircle(p.soft); if (on > 0f) drawCircle(p.accent, size.minDimension / 2 * on) }, Alignment.Center) { Glyph(t.icon, color = if (t.on) p.onAccent else p.text) }
        AnimatedContent(t.text, transitionSpec = { fadeIn(M.slowFade).togetherWith(fadeOut(M.fade)).using(SizeTransform(false)) }, label = "") {
            Txt(it, Modifier.heightIn(min = 32.dp), T.tiny, p.dim, 2, TextAlign.Center)
        }
    }
}
