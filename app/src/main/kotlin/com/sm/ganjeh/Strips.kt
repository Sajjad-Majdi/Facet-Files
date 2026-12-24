package com.sm.ganjeh

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Carried
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Tray
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.Op
import com.sm.ganjeh.core.ops.OpKind
import com.sm.ganjeh.core.ops.OpState
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.files.isKept
import com.sm.ganjeh.files.rootOf
import com.sm.ganjeh.design.HandRow
import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.Bar
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.Buttons
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Glass
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.design.LocalShell
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Pane
import com.sm.ganjeh.design.Reads
import com.sm.ganjeh.design.Ring
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Sheet
import com.sm.ganjeh.design.Strip
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.T
import androidx.compose.runtime.produceState
import kotlinx.coroutines.ensureActive
import com.sm.ganjeh.design.Thumb
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.parts
import com.sm.ganjeh.design.placeName
import com.sm.ganjeh.design.say
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tell
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Puts files on the tray and says so. */
fun pickUp(paths: List<String>, move: Boolean? = null) {
    Core.scope.launch {
        val l = paths.map { p -> val f = File(p); Carried(p, f.isDirectory, f.length(), f.lastModified()) }
        withContext(Dispatchers.Main) { Tray.add(l, move) }
    }
}

private fun Carried.thumb() = if (isDir) null else Kinds.thumb(path, modified)
private val Carried.name get() = path.substringAfterLast('/')
private val Carried.kind get() = if (isDir) Kind.FOLDER else Kinds.of(name)

/** The tray in every pane: a fan of what lies on it; in a folder also "put down here". */
@Composable
fun TrayStrip(pane: Int) {
    val items by Tray.items.collectAsStateWithLifecycle()
    var last by remember { mutableStateOf(items) }
    if (items.isNotEmpty()) last = items
    var open by remember { mutableStateOf(false) }
    // the same work must not start twice
    val ops by FileOps.active.collectAsStateWithLifecycle()
    val busy = ops.any { (it.kind == OpKind.Copy || it.kind == OpKind.Move) && it.items.any { p -> items.any { c -> c.path == p } } }
    val folder = LocalShell.current.folder.takeIf { pane == Pane.FILES || pane == Pane.GALLERY }
    // in a folder the full strip with its two actions; elsewhere only a small pill, so that the bottom stays calm
    AnimatedVisibility(items.isNotEmpty() && folder == null && Toaster.now == null, enter = M.growIn, exit = M.growOut) {
        Hands { Glass {
            Row(Modifier.height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.tap(S.pill, .05f) { open = true }.padding(start = 8.dp, end = 2.dp).height(40.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Fan(last, 26)
                    Lying(last.size, T.small)
                }
                IconBtn(Ic.close, tr("خالی کردن سینی", "Empty the tray"), size = 17.dp) { emptyTray() }
            }
        } }
    }
    // everything on it comes from this very folder: there is nothing to put down here yet
    val here = folder != null && last.all { it.path.substringBeforeLast('/') == folder }
    val wish by Tray.move.collectAsStateWithLifecycle()
    // a main folder can be copied, never moved away
    val fixed = remember(last) { last.any { isKept(it.path, rootOf(it.path)) } }
    Strip(items.isNotEmpty() && folder != null && Toaster.now == null, Modifier.tap(S.card, .015f) { open = true }, hand = {
        AnimatedContent(if (here) 0 else if (fixed) 3 else if (wish == null) 1 else if (wish == true) 2 else 3, transitionSpec = { M.popIn.togetherWith(M.popOut).using(SizeTransform(false)) }, contentAlignment = Alignment.CenterEnd, label = "") { k ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // both weigh the same when nobody said which one it is
                if (k == 1) Btn(tr("انتقال", "Move"), { putDown(folder, true) }, Modifier.height(40.dp), kind = BtnKind.SOFT, enabled = !busy)
                if (k == 1) Btn(tr("کپی", "Copy"), { putDown(folder, false) }, Modifier.height(40.dp), kind = BtnKind.SOFT, enabled = !busy)
                if (k == 2) Btn(tr("انتقال به اینجا", "Move here"), { putDown(folder, true) }, Modifier.height(40.dp), enabled = !busy)
                if (k == 3) Btn(tr("کپی در اینجا", "Copy here"), { putDown(folder, false) }, Modifier.height(40.dp), enabled = !busy)
            }
        }
        IconBtn(Ic.close, tr("خالی کردن سینی", "Empty the tray"), size = 18.dp) { emptyTray() }
    }) {
        Fan(last, 34)
        Box(Modifier.weight(1f)) { AnimatedContent(here, transitionSpec = { fadeIn(M.slowFade).togetherWith(fadeOut(M.fade)).using(SizeTransform(false)) }, label = "") { h ->
            if (h) Reads { Txt(tr("پوشه مقصد را باز کنید", "Open the target folder"), Modifier.fillMaxWidth(), T.body) } else Lying(last.size, T.body)
        } }
    }
    if (open) TraySheet { open = false }
}

/** "3 on the tray", read in the direction of the language wherever it stands. */
@Composable
private fun Lying(n: Int, style: androidx.compose.ui.text.TextStyle) = Reads {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        Rolling(Fmt.num(n), style = T.strong, color = C.accent)
        Txt(tr("در سینی", "on the tray"), style = style, color = C.dim)
    }
}

/** The things on the tray as a small fan of pictures. */
@Composable
private fun Fan(l: List<Carried>, side: Int) {
    val n = l.size.coerceAtMost(3)
    Box(Modifier.size((side + (n - 1) * side * 6 / 10).dp, side.dp)) {
        for (i in 0 until n) Thumb(l[i].thumb(), Modifier.offset((i * side * 6 / 10).dp).rotate((i - 1) * 6f).size(side.dp), side.dp, S.shapeSmall, l[i].kind)
    }
}

private fun emptyTray() {
    val old = Tray.items.value
    val to = Tray.move.value
    Tray.clear()
    Toaster.undo(tr("سینی خالی شد", "The tray is empty")) { Tray.add(old, to) }
}

private fun putDown(folder: String?, move: Boolean) {
    folder ?: return
    val paths = Tray.items.value.map { it.path }
    if (move && paths.any { isKept(it, rootOf(it)) }) { Toaster.show(tr("پوشه‌های اصلی حذف یا جابه‌جا نمی‌شوند", "Main folders cannot be deleted or moved"), danger = true); return }
    // what was stopped or failed stays on the tray
    (if (move) FileOps.move(paths, folder) else FileOps.copy(paths, folder)).tell(whole = { Tray.clear() })
}

@Composable
private fun TraySheet(onClose: () -> Unit) {
    val items by Tray.items.collectAsStateWithLifecycle()
    val go = LocalGo.current
    val folder = LocalShell.current.folder
    // folders are counted; until then there is no number
    val size by produceState(if (items.none { it.isDir }) items.sumOf { it.size } else -1L, items) {
        value = withContext(Dispatchers.IO) { items.sumOf { c -> if (c.isDir) File(c.path).walk().onEach { ensureActive() }.sumOf { if (it.isFile) it.length() else 0L } else c.size } }
    }
    Sheet(onClose, tr("سینی", "Tray"), scroll = false, tail = { AnimatedVisibility(size >= 0, enter = M.popIn, exit = M.popOut) { SwapText(Fmt.size(size.coerceAtLeast(0)), style = T.small, color = C.dim) } }) {
        val close = LocalClose.current
        LaunchedEffect(items.isEmpty()) { if (items.isEmpty()) close() }
        LazyColumn(Modifier.weight(1f, false).heightIn(min = 60.dp)) {
            items(items, { it.path }) { c ->
                HandRow(Modifier.animateItem().fillMaxWidth().padding(start = 20.dp, end = 8.dp).height(56.dp), 12.dp, hand = { IconBtn(Ic.close, tr("برداشتن از سینی", "Take off the tray"), size = 18.dp) { Tray.remove(c.path) } }) {
                    Thumb(c.thumb(), Modifier.size(42.dp), 42.dp, S.shapeSmall, c.kind)
                    Column(Modifier.weight(1f)) {
                        Txt(c.name, middle = true)
                        Txt(placeName(c.path.substringBeforeLast('/')), style = T.small, color = C.dim)
                    }
                }
            }
        }
        // three words side by side: only the main one has room for an icon too
        Hands { Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            Btn(tr("خالی کردن", "Empty"), { emptyTray() }, Modifier.weight(1f), kind = BtnKind.PLAIN)
            Btn(tr("فشرده‌سازی", "Zip"), {
                val l = Tray.items.value.map { it.path }
                if (l.isEmpty()) return@Btn
                val dir = folder ?: l.first().substringBeforeLast('/')
                val name = (if (l.size == 1) l[0].substringAfterLast('/').substringBeforeLast('.') else dir.substringAfterLast('/')).ifBlank { "archive" }
                close()
                FileOps.zip(l, "$dir/$name.zip").tell(whole = { Tray.clear() }) { s -> s.results.firstOrNull()?.let { go.folder(dir, it) } }
            }, Modifier.weight(1.12f), kind = BtnKind.PLAIN)
            Btn(tr("فرستادن", "Share"), { go.share(items.map { it.path }) }, Modifier.weight(1.25f), kind = BtnKind.SOFT, icon = Ic.share)
        } }
    }
}

/** A copy that takes longer shows itself here. */
@Composable
fun OpStrip() {
    val op by FileOps.current.collectAsStateWithLifecycle()
    var shown by remember { mutableStateOf<Op?>(null) }
    var last by remember { mutableStateOf<Op?>(null) }
    LaunchedEffect(op) { if (op == null) shown = null else { if (shown == null) delay(600); shown = op; last = op } }
    var open by remember { mutableStateOf(false) }
    Strip(shown != null, Modifier.tap(S.card, .015f) { open = true }, hand = { IconBtn(Ic.close, tr("توقف", "Stop")) { last?.cancel() } }) {
        val o = last ?: return@Strip
        val st by o.state.collectAsStateWithLifecycle()
        val run = st as? OpState.Running
        Ring(run?.part ?: -1f, size = 24.dp)
        Column(Modifier.weight(1f)) {
            SwapText(say(o.kind), style = T.strong)
            Txt(run?.name ?: "", style = T.small, color = C.dim, middle = true)
        }
        if (run != null) Rolling(Fmt.percent((run.part * 100).toInt()), style = T.strong, color = C.accent)
    }
    if (open) OpsSheet { open = false }
}

@Composable
private fun OpsSheet(onClose: () -> Unit) {
    val ops by FileOps.active.collectAsStateWithLifecycle()
    Sheet(onClose, tr("کارهای فایل", "File work")) {
        val close = LocalClose.current
        LaunchedEffect(ops.isEmpty()) { if (ops.isEmpty()) { delay(400); close() } }
        for (o in ops) {
            val st by o.state.collectAsStateWithLifecycle()
            val run = st as? OpState.Running
            Line(
                parts(say(o.kind), o.dest?.let(::placeName)),
                sub = when (val s = st) {
                    is OpState.Running -> parts(Fmt.size(s.bytes) + tr(" از ", " of ") + Fmt.size(s.total), Fmt.speed(s.speed))
                    is OpState.Counting -> tr("شمردن", "Counting")
                    is OpState.Asking -> tr("منتظر پاسخ", "Waiting for an answer")
                    else -> tr("در نوبت", "In the queue")
                },
                end = { IconBtn(Ic.close, tr("توقف", "Stop")) { o.cancel() } },
            )
            Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) { Bar(run?.part ?: -1f) }
        }
        Buttons { Btn(tr("ادامه در پس‌زمینه", "Go on in the background"), close, Modifier.weight(1f), kind = BtnKind.SOFT) }
    }
}
