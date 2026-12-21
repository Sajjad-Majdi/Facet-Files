package com.sm.ganjeh.music

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Music
import com.sm.ganjeh.core.Song
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.thumb
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Check
import com.sm.ganjeh.design.Dancing
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Icon
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Thumb
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.shimmer
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr

/** The place of a thing on screen, asked only when it is tapped (nothing is stored while the list scrolls but one pointer). */
class Spot {
    internal var at: LayoutCoordinates? = null
    val rect get() = at?.takeIf { it.isAttached }?.boundsInRoot() ?: Rect.Zero
}

fun Modifier.spot(s: Spot) = onPlaced { s.at = it }

/** Something that comes and goes in place, inside a Box. */
@Composable
private fun Pop(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) = AnimatedVisibility(visible, modifier, M.popIn, M.popOut) { content() }

/**
 * One song: cover (or [number] in an album), title, artist, length, menu. While songs are being selected the mark takes the place of the menu.
 * [grip] = a handle at the right end.
 */
@Composable
fun SongRow(
    s: Song, modifier: Modifier = Modifier, selecting: Boolean = false, selected: Boolean = false, current: Boolean = false, playing: Boolean = false, number: Int = -1,
    sub: String = artistText(s), length: Boolean = true, onMenu: ((Rect) -> Unit)? = null, grip: (@Composable () -> Unit)? = null, onClick: () -> Unit,
) {
    val p = C
    val on by animateFloatAsState(if (selected) 1f else 0f, M.slowFade, label = "")
    val title by animateColorAsState(if (current) p.accent else p.text, M.color, label = "")
    val spot = remember { Spot() }
    val menu by rememberUpdatedState(onMenu)
    Row(
        modifier.fillMaxWidth().semantics { this.selected = selected }.drawBehind { if (on > 0f) drawRect(p.soft, alpha = on * .6f) }
            .tap(S.small, .012f, onClick = onClick).heightIn(min = 60.dp).padding(start = S.margin, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (number < 0) Box(contentAlignment = Alignment.Center) {
            Thumb(s.thumb(), Modifier.size(46.dp), 46.dp, S.shapeSmall, Kind.AUDIO)
            Pop(current) {
                Box(Modifier.size(46.dp).clip(S.shapeSmall).background(p.scrim), Alignment.Center) { Dancing(playing, color = if (p.dark) p.accent else p.onAccent) }
            }
        } else Box(Modifier.width(30.dp), Alignment.Center) {
            AnimatedContent(current, transitionSpec = { M.popIn.togetherWith(M.popOut).using(SizeTransform(false)) }, contentAlignment = Alignment.Center, label = "") {
                if (it) Dancing(playing) else Txt(if (number > 0) Fmt.num(number) else "–", style = T.strong, color = p.faint, align = TextAlign.Center)
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Txt(s.title, style = if (current) T.strong else T.body, color = title)
            if (sub.isNotEmpty()) Txt(sub, style = T.small, color = p.dim)
        }
        if (length && s.dur > 0) Txt(Fmt.time(s.dur.toLong()), Modifier.padding(end = if (onMenu == null && !selecting) 12.dp else 0.dp), T.small, p.faint)
        if (onMenu != null || selecting) AnimatedContent(selecting, transitionSpec = { M.popIn.togetherWith(M.popOut).using(SizeTransform(false)) }, contentAlignment = Alignment.Center, label = "") {
            if (it) Box(Modifier.size(44.dp), Alignment.Center) { Check(selected) }
            else IconBtn(Ic.more, tr("بیشتر", "More"), Modifier.spot(spot), 20.dp, color = p.faint) { menu?.invoke(spot.rect) }
        }
        AnimatedVisibility(grip != null && !selecting, enter = M.popIn, exit = M.popOut) { grip?.invoke() }
    }
}

/** A row for an artist, a folder or a list. */
@Composable
fun GroupRow(title: String, sub: String, modifier: Modifier = Modifier, onLong: (Rect) -> Unit, end: (@Composable () -> Unit)? = null, picture: @Composable () -> Unit, onClick: (Rect) -> Unit) {
    val spot = remember { Spot() }
    val pic = remember { Spot() }
    val long by rememberUpdatedState(onLong)
    Row(
        modifier.fillMaxWidth().tap(S.small, .012f, onLong = { long(spot.rect) }) { onClick(pic.rect) }.heightIn(min = 68.dp).padding(start = S.margin, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.spot(pic)) { picture() }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Txt(title); Txt(sub, style = T.small, color = C.dim) }
        IconBtn(Ic.more, tr("بیشتر", "More"), Modifier.spot(spot), 20.dp, color = C.faint) { long(spot.rect) }
        end?.invoke()
    }
}

/** A cover with its name below. */
@Composable
fun AlbumTile(a: Album, side: Dp, modifier: Modifier = Modifier, sub: String = a.artist, current: Boolean = false, onLong: (Rect) -> Unit, onClick: (Rect) -> Unit) {
    val spot = remember { Spot() }
    Column(modifier.tap(S.card, .025f, onLong = { onLong(spot.rect) }) { onClick(spot.rect) }) {
        Box(contentAlignment = Alignment.BottomEnd) {
            Thumb(a.songs[0].thumb(), Modifier.fillMaxWidth().aspectRatio(1f).spot(spot), side, S.shapeCard, Kind.AUDIO, Ic.album)
            Pop(current, Modifier.padding(8.dp)) {
                Box(Modifier.size(30.dp).background(C.accent, S.shapePill), Alignment.Center) { Dancing(Music.now.value?.playing == true, color = C.onAccent) }
            }
        }
        Column(Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 8.dp)) {
            Txt(a.title, style = T.strong)
            Txt(sub.ifEmpty { tr("هنرمندان گوناگون", "Various artists") }, style = T.small, color = C.dim)
        }
    }
}

/** What a list is known by: the covers of its first songs, one or four. */
@Composable
fun Mosaic(songs: List<Song>, side: Dp, modifier: Modifier = Modifier, icon: Icon = Ic.queue) {
    val shape = if (side > 90.dp) S.shapeCard else S.shapeSmall
    val p = C
    Box(modifier.size(side).clip(shape).background(p.soft), Alignment.Center) {
        when {
            songs.isEmpty() -> Glyph(icon, size = side * .42f, color = p.onSoft)
            songs.size < 4 -> Thumb(songs[0].thumb(), Modifier.size(side), side, RectangleShape, Kind.AUDIO, icon)
            else -> Column { for (r in 0..1) Row { for (c in 0..1) Thumb(songs[r * 2 + c].thumb(), Modifier.size(side / 2), side / 2, RectangleShape, Kind.AUDIO) } }
        }
    }
}

/** The first row of a list: how it is sorted on the left, the main action on the right. */
@Composable
fun TopRow(sort: SortPref?, by: By, turned: Boolean, acts: Acts, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val spot = remember { Spot() }
    val p = C
    Row(modifier.fillMaxWidth().heightIn(min = 54.dp).padding(start = 8.dp, end = S.margin), verticalAlignment = Alignment.CenterVertically) {
        if (sort != null) Row(
            Modifier.spot(spot).tap(S.pill, .04f, label = tr("چینش", "Sort")) {
                acts.menu(spot.rect) { sort.choices.map { b -> Entry(sortText(b), when (b) { By.NAME -> Ic.type; By.ARTIST -> Ic.person; By.ADDED -> Ic.clock; By.LENGTH -> Ic.timer; By.YEAR -> Ic.calendar; By.COUNT -> Ic.hash }, b == by) { sort.pick(b) } } }
            }.height(44.dp).padding(horizontal = 10.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            val turn by animateFloatAsState(if (turned) 180f else 0f, M.move(), label = "")
            Glyph(Ic.arrowDown, Modifier.graphicsLayer { rotationZ = turn }, 18.dp, p.dim)
            SwapText(sortText(by), style = T.strong, color = p.dim)
        }
        Spacer(Modifier.weight(1f))
        action?.invoke()
    }
}

/** Shuffle and play, the main one on the right. */
@Composable
fun PlayRow(songs: List<Song>, modifier: Modifier = Modifier) = Row(modifier.fillMaxWidth().padding(horizontal = S.margin, vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
    Btn(tr("پخش درهم", "Shuffle"), { Music.shuffleAll(songs) }, Modifier.weight(1f), Ic.shuffle, BtnKind.SOFT, songs.isNotEmpty())
    Btn(tr("پخش", "Play"), { Music.play(songs, 0, shuffle = false) }, Modifier.weight(1f), Ic.play, enabled = songs.isNotEmpty())
}

/** Rows that stand in while the library is read. */
fun LazyListScope.waiting(n: Int = 9) = items(n, { "wait$it" }, { "wait" }) {
    Row(Modifier.animateItem().height(60.dp).padding(horizontal = S.margin), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(46.dp).shimmer(S.small))
        Column(Modifier.padding(start = 12.dp), Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.width((120 + it * 37 % 90).dp).height(11.dp).shimmer())
            Spacer(Modifier.width((70 + it * 53 % 60).dp).height(9.dp).shimmer())
        }
    }
}
