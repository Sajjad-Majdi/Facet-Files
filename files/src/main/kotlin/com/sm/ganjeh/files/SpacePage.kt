package com.sm.ganjeh.files

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.Volume
import com.sm.ganjeh.core.ops.VolumeKind
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Icon
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.LocalOnScreen
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Palette
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.Reads
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.fromRight
import com.sm.ganjeh.design.rememberScroller
import com.sm.ganjeh.design.shimmer
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

val VolumeKind.icon: Icon get() = when (this) { VolumeKind.Internal -> Ic.phone; VolumeKind.Sd -> Ic.memoryStick; VolumeKind.Usb -> Ic.usb }

/** The colour of a part of the storage, the same on the band, on its row and on the map. "Other files" must not look like the grey of the system. */
fun Palette.part(g: Group): Color = if (g == Group.REST) tone(310f) else of(g.kind)

/** "۹٫۳ GB": the number rolls, the unit stands small beside it in Latin letters, the same order in both languages. */
@Composable
fun Free(bytes: Long, style: TextStyle, color: Color, word: String? = null) = Hands {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        val (n, unit) = Fmt.sizeParts(bytes)
        // Rolling slides digits vertically, which shifts its reported FirstBaseline while animating; override FirstBaseline with a static hidden digit.
        Layout(
            {
                Txt("0", Modifier.clearAndSetSemantics {}.graphicsLayer { alpha = 0f }, style)
                Rolling(n, style = style, color = color)
            },
            Modifier.alignByBaseline(),
        ) { m, c ->
            val a = m[0].measure(c)
            val p = m[1].measure(c)
            val base = a[FirstBaseline]
            layout(p.width, p.height, if (base != AlignmentLine.Unspecified) mapOf(FirstBaseline to base) else emptyMap()) {
                p.place(0, 0)
            }
        }
        // plain text: a unit that changes (GB to MB) must stay on the line of the number
        // where a word follows, the unit goes with the number and only the word stays light
        Txt(unit, Modifier.alignByBaseline(), T.small, if (word == null) C.dim else color)
        if (word != null) Txt(word, Modifier.alignByBaseline(), T.small, C.dim)
    }
}

/** The space of every storage: how much is free, what takes the rest, and the ways to the map and to the files of one type. */
@Composable
fun SpacePage() {
    val desk = LocalDesk.current
    val seen = LocalOnScreen.current
    val volumes by Volumes.flow.collectAsStateWithLifecycle()
    val types by Home.types.collectAsStateWithLifecycle()
    LaunchedEffect(seen) {
        if (!seen) return@LaunchedEffect
        launch { FileOps.active.drop(1).collect { if (it.isEmpty()) Volumes.refresh() } }
        Volumes.refresh()
        Home.refreshTypes()
        Home.changes().collect { Home.refreshTypes(); Volumes.refresh() }
    }
    val grid = rememberLazyGridState()
    TopTap(rememberScroller(grid), desk) { !grid.canScrollBackward }
    Grown(desk) {
        Page(tr("فضای حافظه", "Storage space"), onBack = { desk.stack.pop() }) { pad ->
            val one = (volumes?.size ?: 1) < 2
            LazyVerticalGrid(if (one) GridCells.Fixed(1) else GridCells.Adaptive(320.dp), Modifier.fillMaxSize(), grid, SidePad(pad, 12.dp)) {
                val v = volumes
                if (v == null) item("wait") { Box(Modifier.animateItem().padding(4.dp).fillMaxWidth().height(420.dp).shimmer(S.card)) }
                else items(v, { it.path }) { x -> Storage(x, types[x.path], one, Modifier.animateItem()) }
            }
        }
    }
}

/** The page opens out of the button that was touched and closes into it. Coming back from a deeper page it simply is there. */
@Composable
private fun Grown(desk: Desk, content: @Composable () -> Unit) {
    val p = C
    val from = remember { desk.from }
    var grown by rememberSaveable { mutableStateOf(from == null) }
    val t = remember { Animatable(if (grown) 1f else 0f) }
    val here by remember { derivedStateOf { desk.stack.list.any { it.page == Place.Space } } }
    LaunchedEffect(here) {
        grown = true
        if (here) t.animateTo(1f, M.settle()) else if (from != null) t.animateTo(0f, M.settle())
    }
    val path = remember { Path() }
    Box(
        Modifier.fillMaxSize().drawWithContent {
            val k = t.value
            if (from == null || k >= 1f) { drawContent(); return@drawWithContent }
            val r = lerp(from, Rect(0f, 0f, size.width, size.height), k)
            path.rewind()
            path.addRoundRect(RoundRect(r, CornerRadius(from.height / 2 + (S.sheet.toPx() - from.height / 2) * k)))
            // solid all the way: the page below never looks through between the cards
            drawPath(path, lerp(p.soft, p.bg, (k * 2).coerceIn(0f, 1f)))
            clipPath(path) { this@drawWithContent.drawContent() }
        },
    ) { Box(Modifier.fillMaxSize().graphicsLayer { alpha = ((t.value - .1f) * 2f).coerceIn(0f, 1f) }) { content() } }
}

/** One storage: its head and the band open the map, a colour or a type opens those files. */
@Composable
private fun Storage(v: Volume, types: LongArray?, one: Boolean, modifier: Modifier) {
    val desk = LocalDesk.current
    val p = C
    Column(modifier.fillMaxWidth().padding(vertical = 5.dp, horizontal = 2.dp).drawBehind { drawRoundRect(p.card, cornerRadius = CornerRadius(S.card.toPx())) }) {
        Row(
            Modifier.fillMaxWidth().tap(S.card, .015f) { desk.stack.push(Place.Map(v.path)) }.heightIn(min = 68.dp).padding(horizontal = 14.dp, vertical = 8.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            Glyph(v.kind.icon, color = p.accent)
            Column(Modifier.weight(1f)) {
                Txt(v.title(), style = T.small, color = p.dim)
                Free(v.free, T.head, p.text)
            }
            SwapText(tr("از ${Fmt.size(v.total)}", "of ${Fmt.size(v.total)}"), style = T.small, color = p.dim)
        }
        Band(v, types, Modifier.padding(horizontal = 14.dp)) { g -> desk.stack.push(if (g == null) Place.Map(v.path) else Place.Type(v.path, g)) }
        // two columns only where one would leave half of a lying phone empty
        val wide = if (one && LocalConfiguration.current.screenWidthDp >= 600) 2 else 1
        // the parts and the rest of the system add up to the used space
        val rest = if (types == null) 0 else (v.total - v.free - types.sum()).coerceAtLeast(0)
        Column(Modifier.animateContentSize(M.size).padding(top = 6.dp, bottom = 8.dp)) {
            for (two in Group.entries.filter { (types?.get(it.ordinal) ?: 0) > 0 }.chunked(wide)) Row(Modifier.fillMaxWidth()) {
                for (g in two) Line(
                    g.title, Modifier.weight(1f), pad = 14.dp, onward = true, lead = { Glyph(g.icon, color = p.part(g)) },
                    tail = { SwapText(Fmt.size(types!![g.ordinal]), style = T.small, color = p.dim) },
                ) { desk.stack.push(Place.Type(v.path, g)) }
                if (two.size < wide) Spacer(Modifier.weight(1f))
            }
            if (rest > 0) Line(
                tr("سیستم و برنامه‌ها", "System and apps"), pad = 14.dp, lead = { Glyph(Ic.settings, color = p.faint) },
                // in line with the sizes above, which have an arrow after them
                tail = { SwapText(Fmt.size(rest), style = T.small, color = p.dim); Spacer(Modifier.width(18.dp)) },
            )
            Line(tr("نقشه و پاک‌سازی", "Map and clean-up"), icon = Ic.pie, pad = 14.dp, onward = true) { desk.stack.push(Place.Map(v.path)) }
        }
    }
}

/** The used space as panes of coloured glass, the free space as the empty frame. Parts slide to their new width. */
@Composable
private fun Band(v: Volume, types: LongArray?, modifier: Modifier, onPart: (Group?) -> Unit) {
    val p = C
    val n = Group.entries.size
    // parts: the groups, then what the system and the apps use
    var width by remember { mutableIntStateOf(0) }
    val thin = with(LocalDensity.current) { 8.dp.toPx() }
    val goal = remember(v.total, v.free, types, width) {
        val total = v.total.coerceAtLeast(1).toFloat()
        val parts = FloatArray(n + 2) { if (it < n) (types?.get(it) ?: 0) / total else if (it == n) ((v.total - v.free - (types?.sum() ?: 0)).coerceAtLeast(0)) / total else 0f }
        // the free rest is a part too: it gives room and keeps its own
        parts[n + 1] = (1f - parts.sum()).coerceAtLeast(0f)
        // a part that is there is seen
        if (width > 0) widen(parts, thin / width) else parts
    }
    val from = remember { arrayOf(FloatArray(n + 2), goal) }
    val t = remember { Animatable(0f) }
    LaunchedEffect(goal) {
        val k = t.value
        if (from[1] !== goal) { from[0] = FloatArray(n + 2) { from[0][it] + (from[1][it] - from[0][it]) * k }; from[1] = goal }
        t.snapTo(0f)
        t.animateTo(1f, M.settle())
    }
    val part by rememberUpdatedState(onPart)
    // the first part lies where the reading begins
    val rtl = fromRight
    val name = tr("نقشه حافظه", "Storage map")
    Spacer(
        modifier.fillMaxWidth().height(26.dp).onSizeChanged { width = it.width }.semantics { contentDescription = name }.pointerInput(rtl) {
            detectTapGestures { o ->
                val at = if (rtl) size.width - o.x else o.x
                var x = 0f
                var hit: Group? = null
                for (i in 0 until n) { val w = from[1][i] * size.width; if (at >= x && at < x + w && w >= 18.dp.toPx()) hit = Group.entries[i]; x += w }
                part(hit)
            }
        }.drawWithCache {
            val shape = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(S.small.toPx()))) }
            val gap = 2.dp.toPx()
            onDrawBehind {
                clipPath(shape) {
                    drawRect(p.line)
                    var x = 0f
                    val k = t.value
                    for (i in 0..n) {
                        val w = (from[0][i] + (from[1][i] - from[0][i]) * k) * size.width
                        if (w > gap) drawRect(if (i < n) p.part(Group.entries[i]) else p.faint, Offset(if (rtl) size.width - x - w + gap else x, 0f), Size(w - gap, size.height))
                        x += w
                    }
                }
            }
        },
    )
}
