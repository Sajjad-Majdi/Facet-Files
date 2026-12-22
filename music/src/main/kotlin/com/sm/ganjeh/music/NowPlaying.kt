package com.sm.ganjeh.music

import com.sm.ganjeh.design.HandRow
import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.Reads
import com.sm.ganjeh.design.Lang
import androidx.compose.ui.layout.layout
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Eq
import com.sm.ganjeh.core.Io
import androidx.compose.animation.AnimatedVisibility
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.core.Music
import com.sm.ganjeh.core.Now
import com.sm.ganjeh.core.Song
import com.sm.ganjeh.core.Store
import com.sm.ganjeh.core.Thumbs
import com.sm.ganjeh.core.text.Lyrics
import com.sm.ganjeh.core.text.SearchText
import com.sm.ganjeh.core.thumb
import com.sm.ganjeh.design.BigBtn
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.LocalBackdrop
import com.sm.ganjeh.design.LocalShell
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Over
import com.sm.ganjeh.design.Palette
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Shell
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Tint
import com.sm.ganjeh.design.ToastStrip
import com.sm.ganjeh.design.backdrop
import com.sm.ganjeh.design.cover
import com.sm.ganjeh.design.isDark
import com.sm.ganjeh.design.rememberBackdrop
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.unit.Dp
import java.nio.ByteBuffer
import kotlin.math.min
import kotlin.math.roundToInt


private enum class Panel { QUEUE, SLEEP, SPEED, EQ }

/** The big player over everything of the window. Grows from [from] (root bounds) and calls [onClose] when it has left. */
@Composable
fun NowPlaying(from: Rect?, onClose: () -> Unit) = Over {
    val live by Music.now.collectAsStateWithLifecycle()
    var last by remember { mutableStateOf(live) }
    if (live != null) last = live
    val now = last
    if (now == null) { LaunchedEffect(Unit) { onClose() }; return@Over }
    val base = C
    val palette = coverPalette(now.song, base)
    // a player looks the same in every language; only its words start where the reading starts
    Tint(palette) { Hands { Player(now, live == null, from, onClose) } }
}

/** The colours of a cover; the one before stays until the new one is known. */
@Composable
private fun coverPalette(s: Song, base: Palette): Palette {
    val dark = isDark()
    // known already in nearly every case (see [WarmCover]): then the player opens in its colours and changes them with the cover
    var p by remember(dark) { mutableStateOf(known(s, dark)) }
    known(s, dark)?.let { p = it }
    LaunchedEffect(s.thumb(), dark) {
        p = coloursOf(s, dark)
        // the neighbours, for the next step
        for (x in listOfNotNull(Music.peekNext(), Music.peekPrev())) coloursOf(x, dark)
    }
    return p ?: base
}

private val covers = android.util.LruCache<Pair<com.sm.ganjeh.core.ThumbKey, Boolean>, Palette>(40)
private fun known(s: Song, dark: Boolean): Palette? = covers.get(s.thumb() to dark)
private suspend fun coloursOf(s: Song, dark: Boolean): Palette = known(s, dark) ?: withContext(Io.disk) {
    (runCatching { Thumbs.load(s.thumb(), Thumbs.L)?.let { Palette.of(it, dark) } }.getOrNull() ?: Palette.of(hueOf(s), dark, .9f)).also { covers.put(s.thumb() to dark, it) }
}

/** Works out the colours of the playing song before its page is opened. Stands in the frame of the app. */
@Composable
fun WarmCover(s: Song?) {
    val dark = isDark()
    LaunchedEffect(s?.thumb(), dark) { if (s != null) coloursOf(s, dark) }
}

@Composable
private fun Player(now: Now, over: Boolean, from: Rect?, onClose: () -> Unit) {
    val open = remember { Animatable(0f) }
    val pull = remember { Animatable(0f) }
    val words = rememberSaveable { mutableStateOf(false) }
    val turn by animateFloatAsState(if (words.value) 1f else 0f, M.settle(), label = "")
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(onClose)
    var leaving by remember { mutableStateOf(false) }
    fun leave(then: () -> Unit = {}) { if (!leaving) { leaving = true; scope.launch { open.animateTo(0f, M.settle()); done(); then() } } }
    // the last song left the queue: the player goes the way it came
    LaunchedEffect(over) { if (over) leave() }
    LaunchedEffect(Unit) { launch { Eq.look() }; open.animateTo(1f, M.settle()) }
    PredictiveBackHandler { flow ->
        try {
            flow.collect { if (!words.value) pull.snapTo(it.progress * .25f) }
            if (words.value) words.value = false else leave()
        } catch (e: CancellationException) { pull.animateTo(0f, M.move()) }
    }
    val acts = rememberActs { then -> leave(then) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    val lyrics by produceState<Lyrics?>(null, now.song.id, now.song.path) { value = null; value = withContext(Io.disk) { readLyrics(now.song) } }

    val density = LocalDensity.current
    val win = LocalWindowInfo.current.containerSize
    // without a disc on screen it grows out of the place where the strip will be
    val start = remember(from, win) { from?.takeIf { it.width > 0f } ?: with(density) { Rect(16.dp.toPx(), win.height - 190.dp.toPx(), win.width - 16.dp.toPx(), win.height - 134.dp.toPx()) } }
    val part = { open.value * (1f - pull.value) }
    val p = C
    com.sm.ganjeh.design.Sides(p.bg)
    val shell = remember { Shell() }
    val back = rememberBackdrop()

    CompositionLocalProvider(LocalShell provides shell, LocalBackdrop provides back) {
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer {
                    val v = part()
                    if (v >= 1f) return@graphicsLayer
                    alpha = smooth(0f, .18f, v)
                    val r = lerp(start, Rect(0f, 0f, size.width, size.height), v)
                    val c = lerp(start.height / 2, S.sheet.toPx(), smooth(0f, .5f, v)) * smooth(0f, .15f, 1f - v)
                    clip = true
                    shape = GenericShape { _, _ -> addRoundRect(RoundRect(r, CornerRadius(c))) }
                }
                .pointerInput(Unit) { detectTapGestures { } }
                .draggable(
                    rememberDraggableState { d ->
                        // the upper edge stays under the finger
                        if (!leaving) scope.launch(start = CoroutineStart.UNDISPATCHED) { pull.snapTo((pull.value + d / start.top.coerceAtLeast(400f)).coerceIn(0f, 1f)) }
                    },
                    Orientation.Vertical,
                    onDragStopped = { v ->
                        // a second fling must not stop the way out
                        if (leaving) return@draggable
                        if (v > 1100 || pull.value > .22f && v > -500) {
                            open.snapTo(part())
                            pull.snapTo(0f)
                            leave()
                        } else pull.animateTo(0f, M.move())
                    },
                )
                .backdrop(back, p.bg)
                .drawBehind {
                    drawRect(p.bg)
                    // the light of the cover fills the upper half and moves with it
                    val c = Offset(size.width / 2, lerp(start.center.y, size.height * .3f, part()))
                    val r = size.width * 1.05f
                    drawCircle(Brush.radialGradient(0f to p.glow, .5f to p.glow.copy(alpha = p.glow.alpha * .4f), 1f to p.glow.copy(alpha = 0f), center = c, radius = r), r, c)
                },
        ) {
            Stage(now, start, part, { turn }, words.value, lyrics, acts, { words.value = it }, { panel = it }, { leave() })
            Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 74.dp)) {
                // it is part of the layer behind the glass, so its own glass must not look at that layer
                CompositionLocalProvider(LocalBackdrop provides null) { Reads { ToastStrip() } }
            }
        }
        when (panel) {
            Panel.QUEUE -> QueueSheet(acts) { panel = null }
            Panel.SLEEP -> SleepSheet { panel = null }
            Panel.SPEED -> SpeedSheet { panel = null }
            Panel.EQ -> EqSheet { panel = null }
            null -> Unit
        }
        ActsHost(acts)
    }
}

/** Everything of the player and where it stands: cover side (t 0) or words side (t 1), upright or wide. */
@Composable
private fun Stage(
    now: Now, start: Rect, part: () -> Float, turn: () -> Float, words: Boolean, lyrics: Lyrics?, acts: Acts, onWords: (Boolean) -> Unit, onPanel: (Panel) -> Unit, onLeave: () -> Unit,
) {
    val top = WindowInsets.statusBars
    val bottom = WindowInsets.navigationBars
    // the room of the cover inside its layer, for the flight from the disc
    val place = remember { mutableStateOf(Rect.Zero) }
    val fade = Modifier.graphicsLayer { alpha = smooth(.35f, .95f, part()); translationY = (1f - part()) * 60.dp.toPx() }
    Layout(
        {
            Reads { Row(fade.statusBarsPadding().fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Ic.chevronDown, tr("بستن", "Close"), size = 26.dp, onClick = onLeave)
                Spacer(Modifier.weight(1f))
                val go = LocalGo.current
                // the sound of a film: back to its picture, from where it is now
                AnimatedVisibility(Kinds.of(now.song.name) == Kind.VIDEO, enter = M.popIn, exit = M.popOut) {
                    IconBtn(Ic.video, tr("دیدن ویدیو", "Watch the video")) { go.film(now.song.path); onLeave() }
                }
                val spot = remember { Spot() }
                IconBtn(Ic.more, tr("بیشتر", "More"), Modifier.spot(spot)) { acts.menu(spot.rect) { acts.song(now.song, player = true) } }
            } }
            Covers(now, part, turn, place, words, onWords)
            Names(now, acts, fade)
            Box(fade.graphicsLayer { alpha = smooth(.3f, 1f, turn()) }) { if (words || turn() > 0f) LyricsView(lyrics, now, Modifier.fillMaxSize()) }
            Column(fade) {
                // a lying phone has little height: the same things stand closer
                val low = LocalWindowInfo.current.containerSize.let { it.width > it.height }
                WaveBar(now, lyrics, Modifier.padding(horizontal = 24.dp), if (low) 44.dp else 64.dp)
                Keys(now, if (low) 0.dp else 8.dp)
                Tools(now, words, onWords, onPanel, if (low) 0.dp else 4.dp)
            }
        },
        Modifier.fillMaxSize(),
    ) { m, c ->
        val w = c.maxWidth
        val h = c.maxHeight
        val t = turn()
        val wide = w > h
        val sys = top.getTop(this)
        val end = h - bottom.getBottom(this) - 6.dp.roundToPx()
        val gap = 14.dp.roundToPx()
        val colX = if (wide) w / 2 else 0
        val colW = w - colX
        val loose = Constraints(minWidth = colW, maxWidth = colW)
        val bar = m[0].measure(Constraints(minWidth = w, maxWidth = w))
        val keys = m[4].measure(loose)
        val keysY = end - keys.height
        val head = if (wide) sys + 8.dp.roundToPx() else bar.height
        // the words side: small cover with the name beside it
        val small = 54.dp.roundToPx()
        val side = 24.dp.roundToPx()
        // in Persian all of this stands from the right: small cover, name, heart
        val fa = Lang.fa
        val shift = if (wide) 0 else ((small + 14.dp.roundToPx()) * t).roundToInt()
        val names = m[2].measure(Constraints(maxWidth = colW - side - 10.dp.roundToPx() - shift, minWidth = colW - side - 10.dp.roundToPx() - shift))
        val roomH = if (wide) end - head - gap else keysY - head - names.height - 3 * gap
        val cover = min((if (wide) w / 2 else w) - 2 * 28.dp.roundToPx(), roomH).coerceAtLeast(small)
        val spare = if (wide) 0 else (roomH - cover).coerceAtLeast(0)
        val coverW = if (wide) w / 2 else w
        val big = Rect(Offset((coverW - cover) / 2f, head + (if (wide) (roomH - cover) / 2 else gap / 2 + spare * 2 / 5).toFloat()), Size(cover.toFloat(), cover.toFloat()))
        val littleX = if (fa) coverW - side - small else side
        val little = Rect(Offset(littleX.toFloat(), (if (wide) head + bar.height - sys else head + 4.dp.roundToPx()).toFloat()), Size(small.toFloat(), small.toFloat()))
        if (place.value != big) place.value = big
        val covers = m[1].measure(Constraints.fixed(coverW, cover))
        val wordsTop = little.bottom.roundToInt() + 10.dp.roundToPx()
        val text = m[3].measure(Constraints.fixed(coverW - 2 * 16.dp.roundToPx(), ((if (wide) end else keysY - 6.dp.roundToPx()) - wordsTop).coerceAtLeast(0)))
        layout(w, h) {
            covers.placeWithLayer(0, big.top.roundToInt()) {
                // the cover flies: from the disc to its place, and to its small place beside the name
                val goal = lerp(big, little, turn())
                val v = part()
                val r = if (v < 1f) lerp(disc(start), goal, v) else goal
                val k = r.width / big.width
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = k; scaleY = k
                translationX = r.left - big.left * k
                translationY = r.top - big.top
            }
            val y0 = if (wide) (keysY - gap - names.height).coerceAtLeast(bar.height) else (big.bottom.roundToInt() + gap + spare / 5)
            val y1 = if (wide) y0 else (little.center.y - names.height / 2f).roundToInt()
            // on its way the name crosses the cover: it steps back for that moment
            names.placeWithLayer(colX + if (fa) 10.dp.roundToPx() else side + shift, lerp(y0, y1, t)) { alpha = 1f - 3.6f * t * (1f - t) }
            if (words || t > 0f) text.place(16.dp.roundToPx(), wordsTop + ((1f - t) * 40.dp.toPx()).roundToInt())
            keys.place(colX, keysY)
            bar.place(0, 0)
        }
    }
}

/** The round cover inside the strip or the disc of the dock. */
private fun disc(r: Rect): Rect {
    val s = r.height * .75f
    // in the strip it stands at the left end
    val x = if (r.width > r.height * 1.5f) r.left + r.height * .125f else r.center.x - s / 2
    return Rect(Offset(x, r.center.y - s / 2), Size(s, s))
}

/** The covers of the queue side by side as turning discs; the finger moves them, the song follows. */
@Composable
private fun Covers(now: Now, part: () -> Float, turn: () -> Float, place: State<Rect>, words: Boolean, onWords: (Boolean) -> Unit) {
    val queue by Music.queue.collectAsStateWithLifecycle()
    val pager = rememberPagerState(now.index.coerceAtLeast(0)) { queue.size.coerceAtLeast(1) }
    var byHand by remember { mutableStateOf(false) }
    val shown = remember { arrayOf(now.song) }
    LaunchedEffect(now.index, now.song, queue) {
        val same = shown[0] == now.song
        shown[0] = now.song
        if (byHand && pager.isScrollInProgress || pager.settledPage == now.index && pager.currentPage == now.index) return@LaunchedEffect
        // the queue was put in another order: the same cover stays where it is
        if (same || kotlin.math.abs(pager.currentPage - now.index) > 1) pager.scrollToPage(now.index) else pager.animateScrollToPage(now.index, animationSpec = M.settle())
    }
    LaunchedEffect(pager) { pager.interactionSource.interactions.collect { if (it is DragInteraction.Start) byHand = true } }
    LaunchedEffect(pager) {
        snapshotFlow { if (pager.isScrollInProgress) -1 else pager.currentPage }.collect { i ->
            if (i >= 0 && byHand) { byHand = false; if (i != Music.now.value?.index) Music.jump(i, play = false) }
        }
    }
    val spin = rememberSpin(now.playing)
    // out of the dock comes the round cover, its petals open behind it; beside the words it is only the cover again
    val full = { maxOf(1f - smooth(.35f, 1f, part()), smooth(0f, .8f, turn())) }
    HorizontalPager(
        pager,
        Modifier.fillMaxSize().graphicsLayer {
            // while it flies only the one cover is seen, round like the disc at first
            val v = min(part(), 1f - turn())
            if (v >= 1f) return@graphicsLayer
            clip = true
            val r = place.value
            val more = smooth(.8f, 1f, v) * r.left
            shape = GenericShape { _, _ -> addRoundRect(RoundRect(Rect(r.left - more, 0f, r.right + more, r.height), CornerRadius(r.width / 2))) }
        },
        contentPadding = with(LocalDensity.current) { PaddingValues(horizontal = place.value.left.toDp().coerceAtLeast(28.dp)) }, pageSpacing = 14.dp, beyondViewportPageCount = 1,
        userScrollEnabled = !words, key = { it },
    ) { i ->
        val s = queue.getOrNull(i) ?: now.song
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val far = kotlin.math.abs(pager.currentPage - i + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
                scaleX = 1f - .08f * far; scaleY = scaleX; alpha = 1f - far * far
            },
            Alignment.Center,
        ) {
            Box(
                Modifier.fillMaxSize().tap(S.pill, .02f, label = if (words) tr("نمایش جلد", "Show the cover") else tr("نمایش متن", "Show the lyrics")) { if (i == pager.currentPage) onWords(!words) },
            ) {
                Record(spin, full) { BigCover(s, 330.dp, Modifier.fillMaxSize(), S.shapePill) { if (i == pager.settledPage) Sharp(s) } }
            }
        }
    }
}

/** The cover in full sharpness, only for the song on screen. Nothing when the small one is all there is. */
@Composable
private fun Sharp(s: Song) {
    val b by produceState<Bitmap?>(null, s.path) {
        if (!s.isFile) return@produceState
        delay(450)
        value = withContext(Io.disk) {
            runCatching { Thumbs.cover(s.path)?.let { Thumbs.image(ImageDecoder.createSource(ByteBuffer.wrap(it)), 1000) }?.takeIf { min(it.width, it.height) > 560 } }.getOrNull()
        }
    }
    val a by animateFloatAsState(if (b != null) 1f else 0f, M.slowFade, label = "")
    val x = b
    if (x != null) Spacer(Modifier.fillMaxSize().drawBehind { cover(x, a) })
}

@Composable
private fun Names(now: Now, acts: Acts, modifier: Modifier) {
    val s = now.song
    val hearts by Store.hearts.collectAsStateWithLifecycle()
    val lib by Library.lib.collectAsStateWithLifecycle()
    val artist = remember(s, lib) { artistsOf(s.artist).firstOrNull()?.let { SearchText.norm(it) }?.takeIf { lib?.byArtist?.containsKey(it) == true } }
    val on = s.path in hearts
    HandRow(
        modifier.fillMaxWidth(), 8.dp,
        hand = {
            if (s.isFile) {
                val beat by animateFloatAsState(if (on) 1f else 0f, M.touch(), label = "")
                IconBtn(Ic.heart, tr("محبوب", "Favourite"), Modifier.graphicsLayer { scaleX = 1f + .12f * beat; scaleY = scaleX }, 25.dp, filled = on, color = if (on) C.accent else C.dim) { Store.setHeart(s.path, !on) }
            }
        },
    ) {
        androidx.compose.animation.AnimatedContent(
            s, Modifier.weight(1f), { androidx.compose.animation.ContentTransform(M.popIn, M.popOut, sizeTransform = androidx.compose.animation.SizeTransform(false)) }, contentAlignment = if (Lang.fa) androidx.compose.ui.AbsoluteAlignment.CenterRight else Alignment.CenterStart, label = "",
        ) { x ->
            Column {
                androidx.compose.foundation.text.BasicText(x.title, Modifier.basicMarquee(iterations = 2, repeatDelayMillis = 2500, initialDelayMillis = 2500), T.head.merge(color = C.text), maxLines = 1)
                com.sm.ganjeh.design.Txt(
                    artistText(x), if (artist != null && x == s) Modifier.tap(S.small, label = tr("هنرمند", "Artist")) { acts.open(Place.OfArtist(artist), s.dir) } else Modifier, T.body, C.dim,
                )
            }
        }
    }
}

/** Shuffle, previous, play, next, repeat. */
@Composable
private fun Keys(now: Now, air: Dp) = Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = air), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    val p = C
    IconBtn(Ic.shuffle, tr("پخش درهم", "Shuffle"), active = now.shuffle) { Music.setShuffle(!now.shuffle) }
    IconBtn(Ic.prev, tr("قبلی", "Previous"), Modifier.graphicsLayer { scaleX = 1.25f; scaleY = 1.25f }, 26.dp, filled = true, color = p.text) { Music.prev() }
    // round at rest, softly square while it plays
    val play by animateFloatAsState(if (now.playing) 1f else 0f, M.move(), label = "")
    Box(contentAlignment = Alignment.Center) {
        Spacer(Modifier.matchParentSize().drawBehind {
            val r = size.minDimension * (.62f + .1f * play)
            drawCircle(Brush.radialGradient(listOf(p.accent.copy(alpha = .34f * play.coerceIn(0f, 1f)), p.accent.copy(alpha = 0f)), radius = r), r)
        })
        BigBtn(if (now.playing) Ic.pause else Ic.play, if (now.playing) tr("توقف", "Pause") else tr("پخش", "Play"), Modifier.padding(6.dp), 72.dp) { Music.toggle() }
    }
    IconBtn(Ic.next, tr("بعدی", "Next"), Modifier.graphicsLayer { scaleX = 1.25f; scaleY = 1.25f }, 26.dp, filled = true, color = p.text) { Music.next() }
    IconBtn(if (now.repeat == 2) Ic.repeatOne else Ic.repeat, when (now.repeat) { 0 -> tr("تکرار خاموش", "Repeat off"); 1 -> tr("تکرار همه", "Repeat all"); else -> tr("تکرار همین آهنگ", "Repeat this song") }, active = now.repeat != 0) { Music.setRepeat((now.repeat + 1) % 3) }
}

@Composable
private fun Tools(now: Now, words: Boolean, onWords: (Boolean) -> Unit, onPanel: (Panel) -> Unit, air: Dp) = Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = air), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    val sleep by Music.sleepAt.collectAsStateWithLifecycle()
    val eq by Eq.state.collectAsStateWithLifecycle()
    IconBtn(Ic.moon, tr("زمان خواب", "Sleep timer"), active = sleep != null) { onPanel(Panel.SLEEP) }
    IconBtn(Ic.gauge, tr("سرعت پخش", "Speed"), active = now.speed != 1f) { onPanel(Panel.SPEED) }
    IconBtn(Ic.eq, tr("اکولایزر", "Equalizer"), active = eq.on) { onPanel(Panel.EQ) }
    IconBtn(Ic.letterText, tr("متن آهنگ", "Lyrics"), active = words) { onWords(!words) }
    IconBtn(Ic.queue, tr("صف پخش", "Queue")) { onPanel(Panel.QUEUE) }
}
