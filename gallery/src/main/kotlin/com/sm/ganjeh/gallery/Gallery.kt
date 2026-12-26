package com.sm.ganjeh.gallery

import com.sm.ganjeh.design.ViewSwitch
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.drawBehind
import com.sm.ganjeh.design.C
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.thumb
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.Go
import com.sm.ganjeh.design.Head
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Icon
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.Loading
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.design.LocalShell
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.MenuButton
import com.sm.ganjeh.design.Origin
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Scroller
import com.sm.ganjeh.design.Selection
import com.sm.ganjeh.design.Stack
import com.sm.ganjeh.design.StackHost
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Tabs
import com.sm.ganjeh.design.Thumb
import com.sm.ganjeh.design.ToTop
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.lying
import com.sm.ganjeh.design.origin
import com.sm.ganjeh.design.paneName
import com.sm.ganjeh.design.rememberStack
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How the rest of the app sends the user into this pane. The pane takes the request and sets it back to null. */
object GalleryDoor {
    /** a folder to show as an album */
    var album by mutableStateOf<String?>(null)
}

/** The albums "People" and "Documents" are worked out from here on, without any page being open. */
fun watchFinds(c: android.content.Context) = Finds.start(c)

/** The gallery: all pictures and the albums side by side, an album page and the trash over them. */
@Composable
fun GalleryPane(active: Boolean) {
    val lib by Albums.library.collectAsStateWithLifecycle()
    val stack = rememberStack("", { it }, { it })
    val wall = rememberWallState(Marks.level)
    LaunchedEffect(wall.level) { Marks.level = wall.level }
    LaunchedEffect(GalleryDoor.album) {
        val a = GalleryDoor.album ?: return@LaunchedEffect
        if (stack.top.page != a) { stack.root(); stack.push(a) }
        GalleryDoor.album = null
    }
    StackHost(stack, active) { page ->
        when (page) {
            "" -> Root(lib, wall, stack, active)
            Albums.BIN -> TrashWall(active, stack)
            else -> AlbumPage(page, lib, active, stack)
        }
    }
}

/** A second tap on the pane icon: first to the top, then back to the first page. */
@Composable
internal fun Climb(s: Scroller, stack: Stack<String>, active: Boolean) {
    if (!active) return
    val shell = LocalShell.current
    val seen = remember { shell.toTop }
    LaunchedEffect(shell.toTop) { if (shell.toTop != seen && s.first == 0) stack.root() }
    ToTop(s)
}

/** Shows [content] only when the wait is long enough to be noticed. */
@Composable
internal fun Late(content: @Composable () -> Unit) {
    var on by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(350); on = true }
    AnimatedVisibility(on, enter = M.popIn, exit = M.popOut) { content() }
}

/** The four kinds of level as a menu, for the photo picker. */
internal fun levels(s: WallState): List<Entry> {
    val kind = Level.kind(s.level)
    fun entry(text: String, icon: Icon, l: Int) = Entry(text, icon, kind == l) { if (Level.kind(s.level) != l) s.zoomTo(l) }
    return listOf(
        entry(tr("عکس کامل", "Whole photos"), Ic.image, Level.WHOLE), entry(tr("روزها", "Days"), Ic.grid, Level.DAY),
        entry(tr("ماه‌ها", "Months"), Ic.calendar, Level.MONTH), entry(tr("سال‌ها", "Years"), Ic.clock, Level.YEAR),
    )
}

/** The four kinds of level side by side, out of any menu; the pinch knows the steps between them. */
@Composable
internal fun LevelSwitch(s: WallState, modifier: Modifier = Modifier) {
    val names = mapOf(Level.WHOLE to tr("کامل", "Full"), Level.DAY to tr("روز", "Day"), Level.MONTH to tr("ماه", "Month"), Level.YEAR to tr("سال", "Year"))
    ViewSwitch(names.keys.toList(), Level.kind(s.level), { names.getValue(it) }, { s.zoomTo(it) }, modifier) { l, ink ->
        Txt(names.getValue(l), style = T.small.merge(fontWeight = T.strong.fontWeight), color = ink)
    }
}

@Composable
private fun Root(lib: Library?, wall: WallState, stack: Stack<String>, active: Boolean) {
    val go = LocalGo.current
    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    val sel = remember { Selection<Long>() }
    var naming by remember { mutableStateOf(false) }
    val tab = pager.targetPage
    if (active && tab == 0) PickBar(sel, lib?.all.orEmpty(), go)
    Page(
        paneName(1),
        actions = {
            AnimatedVisibility(tab == 0 && !lib?.all.isNullOrEmpty(), enter = M.popIn, exit = M.popOut) { LevelSwitch(wall) }
            AnimatedVisibility(tab == 1, enter = M.popIn, exit = M.popOut) { IconBtn(Ic.plus, tr("آلبوم تازه", "New album")) { naming = true } }
            MenuButton(Ic.more, tr("بیشتر", "More")) {
                listOf(Entry(tr("سطل زباله", "Trash"), Ic.trash) { stack.push(Albums.BIN) }, Entry(tr("تنظیمات", "Settings"), Ic.settings) { go.settings() })
            }
        },
        under = { Tabs(listOf(tr("همه", "All"), tr("آلبوم‌ها", "Albums")), tab) { i ->
            // the other tab has no selection bar: a selection left behind would lock the swipe back
            if (i != 0) sel.clear()
            scope.launch { pager.animateScrollToPage(i, animationSpec = M.settle()) }
        } },
    ) { pad ->
        HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !sel.active, key = { it }) { i ->
            when {
                lib == null -> Box(Modifier.padding(pad)) { Late { Loading() } }
                i == 0 -> {
                    Climb(wall, stack, active && tab == 0)
                    if (lib.all.isEmpty()) Box(Modifier.fillMaxSize().padding(pad), Alignment.Center) { Empty(Ic.image, tr("هنوز عکسی نیست", "No photos yet")) }
                    else {
                        // a lying phone has its height for the pictures
                        val low = lying
                        PhotoWall(lib.all, pad, state = wall, sel = sel, head = { Memories(if (low) emptyList() else lib.memories, go) }) { n, r -> go.photos(lib.all, n, r) }
                    }
                }

                else -> AlbumsTab(lib, pad, stack, active && tab == 1)
            }
        }
    }
    if (naming) NameSheet(tr("آلبوم تازه", "New album"), "", tr("ساختن", "Create"), Acts.HOME, { naming = false }) { n -> Acts.newAlbum(n) { stack.push(it) } }
}

/** This day in earlier years: a card for each year, together as wide as the page; many of them scroll. */
@Composable
private fun Memories(l: List<Memory>, go: Go) = AnimatedVisibility(l.isNotEmpty(), enter = M.growIn, exit = M.growOut) {
    var last by remember { mutableStateOf(l) }
    if (l.isNotEmpty()) last = l
    Column {
        Head(tr("این روز در سال‌های قبل", "On this day"))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val n = last.size.coerceAtLeast(1)
            val wide by animateDpAsState(((maxWidth - S.margin * 2 - 8.dp * (n - 1)) / n).coerceAtLeast(150.dp), M.move(), label = "")
            val high = if (n == 1) 150.dp else 112.dp
            LazyRow(contentPadding = PaddingValues(horizontal = S.margin, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(last, { it.years }) { m ->
                    val at = remember { Origin() }
                    val text = if (Fmt.fa) "${Fmt.num(m.years)} سال پیش" else if (m.years == 1) "1 year ago" else "${m.years} years ago"
                    Box(
                        Modifier.animateItem().origin(at).tap(S.card, .03f, label = text) { go.photos(m.pics, 0, at.rect) }.clip(S.shapeCard).size(wide, high),
                    ) {
                        Thumb(m.pics[0].thumb(), Modifier.fillMaxSize().under(), if (n == 1) 360.dp else 180.dp, S.shapeCard, Kind.IMAGE)
                        Txt(text, Modifier.align(Alignment.BottomStart).padding(horizontal = 11.dp, vertical = 7.dp), T.small, Color.White)
                    }
                }
            }
        }
    }
}

/** A dark foot, so that white words on a picture can be read. */
internal fun Modifier.under() = drawWithContent {
    drawContent()
    drawRect(Brush.verticalGradient(.5f to Color.Transparent, 1f to Color.Black.copy(alpha = .62f)))
}
