package com.sm.ganjeh.gallery

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.FullPage
import com.sm.ganjeh.design.Glass
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.Loading
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.LocalShell
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.MenuButton
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.Selection
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Which pictures can be chosen: 0 both, 1 photos, 2 videos. */
internal enum class Only { ANY, PHOTOS, VIDEOS }

/**
 * Choosing pictures from the whole library. [many] = select and confirm with [buttons], which float at the bottom; else a tap is the answer.
 * The page fills its window or [FullPage].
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
    val shell = LocalShell.current
    LaunchedEffect(Unit) { shell.bottom = if (many) 84.dp else 24.dp }
    Box(Modifier.fillMaxSize()) {
        Page(
            title, modifier, onBack = onBack,
            actions = {
                MenuButton(Ic.folder, tr("آلبوم", "Album")) {
                    listOf(Entry(tr("همه", "All"), Ic.image, album == null) { album = null }) + (l?.places.orEmpty()).map { a -> Entry(a.name, Ic.folder, album == a.key) { album = a.key } }
                }
                MenuButton(Ic.grid, tr("اندازه", "Size")) { levels(wall) }
            },
        ) { pad ->
            val now = pics
            when {
                now == null -> Box(Modifier.padding(pad)) { Late { Loading() } }
                now.isEmpty() -> Box(Modifier.fillMaxSize().padding(pad), Alignment.Center) { Empty(Ic.image, tr("اینجا عکسی نیست", "No photos here")) }
                else -> PhotoWall(now, pad, state = wall, sel = if (many) sel else null) { i, _ -> if (many) sel.toggle(now[i].id) else onOne(now[i]) }
            }
        }
        if (many) AnimatedVisibility(sel.active, Modifier.align(Alignment.BottomCenter), enter = M.growIn, exit = M.growOut) {
            Glass(Modifier.navigationBarsPadding().padding(8.dp).widthIn(max = 420.dp).fillMaxWidth()) {
                com.sm.ganjeh.design.Hands { Row(Modifier.height(60.dp).padding(horizontal = 7.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    IconBtn(Ic.close, tr("لغو انتخاب", "Cancel selection")) { sel.clear() }
                    Box(Modifier.weight(1f)) { Rolling(Fmt.num(sel.count), style = T.head, color = C.accent) }
                    buttons { (l?.all.orEmpty() + l?.hidden.orEmpty().flatMap { it.pics }).filter { it.id in sel } }
                } }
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
