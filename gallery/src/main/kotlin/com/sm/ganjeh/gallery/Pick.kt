package com.sm.ganjeh.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Field
import com.sm.ganjeh.design.FullPage
import com.sm.ganjeh.design.Glass
import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.Lang
import com.sm.ganjeh.design.Loading
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.LocalShell
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.MenuButton
import com.sm.ganjeh.design.MicButton
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.Selection
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.ToastStrip
import com.sm.ganjeh.design.hush
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/** Which pictures can be chosen: 0 both, 1 photos, 2 videos. */
internal enum class Only { ANY, PHOTOS, VIDEOS }

/** What stands in the middle of the chooser. */
private enum class Shown { READING, NOTHING, ALL, FOUND, NOT_FOUND }

/**
 * Choosing pictures from the whole library, with search. [many] = select and confirm with [buttons], which float at the bottom; else a tap
 * is the answer. The page fills its window or [FullPage].
 */
@Composable
internal fun Chooser(title: String, only: Only, many: Boolean, onBack: () -> Unit, onOne: (Pic) -> Unit, modifier: Modifier = Modifier, buttons: @Composable (() -> List<Pic>) -> Unit = {}) {
    val lib by Albums.library.collectAsStateWithLifecycle()
    var album by rememberSaveable { mutableStateOf<String?>(null) }
    val l = lib
    val pics by produceState<List<Pic>?>(null, l, album, only) {
        value = l?.let { withContext(Dispatchers.Default) { (album?.let { k -> it.album(k)?.pics } ?: it.all).let { a -> when (only) { Only.ANY -> a; Only.PHOTOS -> a.filter { x -> !x.isVideo }; Only.VIDEOS -> a.filter { x -> x.isVideo } } } } }
    }
    val sel = remember { Selection<Long>() }
    val wall = rememberWallState(Level.DAY)

    // the search: prepared when it is first asked for, the choice stays whatever it shows
    var searching by rememberSaveable { mutableStateOf(false) }
    var asked by remember { mutableStateOf(false) }
    if (searching) asked = true
    var round by rememberSaveable { mutableIntStateOf(0) }
    val query = rememberTextFieldState()
    val fa = Lang.fa
    val book by produceState<PickSearch?>(null, l, asked, fa) {
        value = if (l == null || !asked) null else withContext(Dispatchers.Default) { PickSearch(l.all + l.hidden.flatMap { it.pics }, Albums::name, System.currentTimeMillis()) }
    }
    val found by produceState<List<Pic>?>(null, pics, book, searching) {
        val from = pics
        val by = book
        snapshotFlow { query.text.toString() }.collectLatest { q ->
            value = if (!searching || q.isBlank() || from == null || by == null) null else withContext(Dispatchers.Default) { by.filter(from, q) }
        }
    }
    // results have a wall of their own: the whole library keeps its place
    val hits = key(round) { rememberWallState(Level.DAY) }
    var last by remember { mutableStateOf(emptyList<Pic>()) }
    found?.let { if (it.isNotEmpty()) last = it }
    val shown = when {
        pics == null -> Shown.READING
        found?.isEmpty() == true -> Shown.NOT_FOUND
        found != null -> Shown.FOUND
        pics?.isEmpty() == true -> Shown.NOTHING
        else -> Shown.ALL
    }

    val shell = LocalShell.current
    val density = LocalDensity.current
    val keys = LocalSoftwareKeyboardController.current
    fun close() { hush(); searching = false; query.clearText(); keys?.hide() }
    BackHandler(searching) { close() }

    Box(Modifier.fillMaxSize()) {
        // a lying phone with its keyboard has room for the field and the pictures only
        val tight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() - WindowInsets.ime.getBottom(this).toDp() } < 250.dp
        Page(
            title, modifier, onBack = { if (searching) close() else onBack() }, bare = searching && tight,
            actions = {
                MenuButton(Ic.folder, tr("آلبوم", "Album")) {
                    listOf(Entry(tr("همه", "All"), Ic.image, album == null) { album = null }) + (l?.places.orEmpty()).map { a -> Entry(a.name, Ic.folder, album == a.key) { album = a.key } }
                }
                MenuButton(Ic.grid, tr("اندازه", "Size")) { levels(if (found != null) hits else wall) }
            },
        ) { pad ->
            AnimatedContent(shown, Modifier.fillMaxSize(), { fadeIn(M.slowFade).togetherWith(fadeOut(M.fade)) }, label = "") { s ->
                when (s) {
                    Shown.READING -> Box(Modifier.padding(pad)) { Late { Loading() } }
                    Shown.NOTHING -> Box(Modifier.fillMaxSize().padding(pad), Alignment.Center) { Empty(Ic.image, tr("اینجا عکسی نیست", "No photos here")) }
                    Shown.NOT_FOUND -> Box(Modifier.fillMaxSize().padding(pad), Alignment.Center) {
                        Empty(Ic.search, tr("چیزی پیدا نشد", "Nothing found"), action = tr("پاک کردن جستجو", "Clear the search")) { query.clearText() }
                    }

                    Shown.ALL, Shown.FOUND -> {
                        val list = if (s == Shown.FOUND) last else pics.orEmpty()
                        PhotoWall(list, pad, state = if (s == Shown.FOUND) hits else wall, sel = if (many) sel else null) { i, _ -> if (many) sel.toggle(list[i].id) else onOne(list[i]) }
                    }
                }
            }
        }

        val p = C
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { shell.bottom = with(density) { it.height.toDp() } }
                .drawBehind { drawRect(Brush.verticalGradient(listOf(p.bg.copy(alpha = 0f), p.bg), 0f, 18.dp.toPx().coerceAtMost(size.height))) }
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)).padding(horizontal = 8.dp, vertical = if (tight) 3.dp else 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // the picker has no dock that would show them
            ToastStrip()
            Hands {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f), Alignment.Center) {
                        androidx.compose.animation.AnimatedVisibility(many && sel.active && !(searching && tight), enter = M.growIn, exit = M.growOut) {
                            Glass(Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
                                Row(Modifier.height(60.dp).padding(horizontal = 7.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                                    IconBtn(Ic.close, tr("لغو انتخاب", "Cancel selection")) { sel.clear() }
                                    Box(Modifier.weight(1f)) { Rolling(Fmt.num(sel.count), style = T.head, color = C.accent) }
                                    buttons { (l?.all.orEmpty() + l?.hidden.orEmpty().flatMap { it.pics }).filter { it.id in sel } }
                                }
                            }
                        }
                    }
                    // the same round button at the same place as in the dock of the app
                    AnimatedVisibility(!searching, enter = M.popIn, exit = M.popOut) {
                        Glass(Modifier.padding(start = 8.dp).size(56.dp)) {
                            IconBtn(Ic.search, tr("جستجو", "Search"), Modifier.align(Alignment.Center), 23.dp) { round++; searching = true }
                        }
                    }
                }
            }
            AnimatedVisibility(searching, enter = M.growIn, exit = M.growOut) {
                Field(
                    query, tr("نام، آلبوم یا تاریخ", "Name, album or date"), Modifier.padding(start = 4.dp, end = 4.dp, top = if (tight) 0.dp else 8.dp),
                    Ic.search, imeAction = ImeAction.Search, action = { keys?.hide() }, focus = true, plain = true, end = { MicButton(query) },
                )
            }
        }
    }
}

/** Fills an album: choose anywhere, then copy or move here. */
@Composable
internal fun AddPage(dir: String, onClose: () -> Unit) = FullPage(onClose) {
    val close = LocalClose.current
    Chooser(tr("افزودن به ", "Add to ") + Albums.name(dir), Only.ANY, true, close, {}) { l ->
        Btn(tr("کپی", "Copy"), { Acts.copy(l().map { it.path }, dir); close() }, kind = BtnKind.SOFT)
        Btn(tr("انتقال", "Move"), { Acts.move(l().map { it.path }, dir); close() })
    }
}
