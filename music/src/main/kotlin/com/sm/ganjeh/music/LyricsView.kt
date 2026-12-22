package com.sm.ganjeh.music

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.Music
import com.sm.ganjeh.core.Now
import com.sm.ganjeh.core.Song
import com.sm.ganjeh.core.text.Lyrics
import com.sm.ganjeh.core.text.Tags
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.LocalOnScreen
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.io.File

/** The words of a song: the .lrc beside it first, then what the file holds. Empty when there are none. Off the main thread. */
fun readLyrics(s: Song): Lyrics = if (!s.isFile) Lyrics.EMPTY else try {
    val own = Lyrics.find(s.path)?.takeIf { it.length() < 1 shl 20 }?.let { Lyrics.parse(it.readBytes()) }?.takeIf { !it.isEmpty }
    own ?: Tags.read(File(s.path)).let { t -> t.syncedLyrics ?: t.lyrics?.let { Lyrics.parse(it) } } ?: Lyrics.EMPTY
} catch (e: java.io.IOException) {
    warn("lyrics", e)
    Lyrics.EMPTY
}

/**
 * The words. Synced: the sung line glows, stands in the middle and the list glides with it; a tap on a line jumps there. After the user has
 * scrolled it waits a little before it follows again. Plain: just scrolls. [lyrics] null = still being read.
 */
@Composable
fun LyricsView(lyrics: Lyrics?, now: Now, modifier: Modifier = Modifier) {
    val l = lyrics ?: return
    if (l.isEmpty) { Box(modifier, Alignment.Center) { Empty(Ic.letterText, tr("بدون متن", "No lyrics")) }; return }
    val p = C
    val view = LocalView.current
    // reading needs a screen that stays on
    if (now.playing) DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    val ls = rememberLazyListState()
    var line by remember(l) { mutableIntStateOf(if (l.synced) l.lineAt(Music.position()) else -1) }
    var ms by remember(l) { mutableLongStateOf(0L) }
    var touched by remember { mutableLongStateOf(0L) }
    val seen = LocalOnScreen.current
    if (l.synced) {
        val life = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(l, now.playing, now.speed, seen, life) {
            life.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (seen) {
                    val t = Music.position()
                    line = l.lineAt(t)
                    ms = t
                    // sleeps until the next line; lines with timed words want a look more often
                    val next = l.times.getOrNull(line + 1)?.let { ((it - t) / now.speed).toLong() } ?: 400L
                    delay(if (l.sungUntil(line.coerceAtLeast(0), t) >= 0) 70 else next.coerceIn(30, 250))
                }
            }
        }
        LaunchedEffect(ls) { ls.interactionSource.interactions.collect { if (it is DragInteraction.Start || it is DragInteraction.Stop) touched = System.currentTimeMillis() } }
    }
    BoxWithConstraints(
        modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            val e = (36.dp.toPx() / size.height).coerceAtMost(.3f)
            drawRect(Brush.verticalGradient(0f to Color.Transparent, e to Color.Black, 1f - e to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
        },
    ) {
        val mid = if (l.synced) maxHeight * .38f else 30.dp
        if (l.synced) LaunchedEffect(line, l) {
            val i = line.coerceAtLeast(0)
            val wait = touched + 3500 - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            val info = ls.layoutInfo
            val at = info.visibleItemsInfo.find { it.index == i }
            if (at != null) ls.animateScrollBy(at.offset.toFloat(), spring(1f, 90f)) else if (ls.firstVisibleItemIndex == 0 && ls.firstVisibleItemScrollOffset == 0) ls.scrollToItem(i) else ls.animateScrollToItem(i)
        }
        LazyColumn(Modifier.fillMaxSize(), ls, PaddingValues(top = mid, bottom = maxHeight * .5f)) {
            itemsIndexed(l.lines, { i, _ -> i }) { i, text ->
                if (!l.synced) Txt(text, Modifier.animateItem().fillMaxWidth().padding(vertical = 2.dp), T.read, p.text, 40)
                else if (text.isBlank()) Txt("♪", Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp), T.head, if (i == line) p.accent else p.faint)
                else Sung(text, i == line, i < line, if (i == line) l.sungUntil(i, ms) else -1) { touched = 0; line = i; Music.seek(l.times[i].toLong()) }
            }
        }
    }
}

/** One synced line. [until] = letters that are sung already, -1 = the whole line counts. */
@Composable
private fun Sung(text: String, on: Boolean, past: Boolean, until: Int, onClick: () -> Unit) {
    val p = C
    val t by animateFloatAsState(if (on) 1f else 0f, M.settle(), label = "")
    val dim by animateFloatAsState(if (on) 1f else if (past) .42f else .56f, M.slowFade, label = "")
    val rtl = remember(text) { text.firstOrNull { it.isLetter() }?.let { Character.getDirectionality(it) == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC || Character.getDirectionality(it) == Character.DIRECTIONALITY_RIGHT_TO_LEFT } == true }
    val shown = remember(text, until, p) { if (until <= 0 || until >= text.length) null else buildAnnotatedString { withStyle(SpanStyle(p.accent)) { append(text.substring(0, until)) }; append(text.substring(until)) } }
    val style = T.head.merge(color = if (on && until != 0 && shown == null) androidx.compose.ui.graphics.lerp(p.text, p.accent, t) else p.text, shadow = if (t > .02f) Shadow(p.accent.copy(alpha = .55f * t.coerceIn(0f, 1f)), blurRadius = 26f * t) else null)
    val m = Modifier.fillMaxWidth().tap(S.small, .02f, onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp)
        .graphicsLayer { alpha = dim; scaleX = .94f + .06f * t; scaleY = scaleX; transformOrigin = TransformOrigin(if (rtl) 1f else 0f, .5f) }
    if (shown != null) BasicText(shown, m, style) else BasicText(text, m, style)
}
