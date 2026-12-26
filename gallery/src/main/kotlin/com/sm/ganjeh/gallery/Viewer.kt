package com.sm.ganjeh.gallery

import com.sm.ganjeh.design.SafeOrWipe
import com.sm.ganjeh.design.BackBtn
import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.HandRow
import com.sm.ganjeh.design.fromRight
import android.app.Activity
import android.app.WallpaperManager
import android.content.ClipData
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.content.Intent
import android.graphics.Paint
import android.view.animation.AnimationUtils
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Out
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.Thumbs
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Ask
import com.sm.ganjeh.design.BigBtn
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.Glass
import com.sm.ganjeh.design.Go
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.LocalBackdrop
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.MenuButton
import com.sm.ganjeh.design.Palette
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Tint
import com.sm.ganjeh.design.ToastStrip
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.backdrop
import com.sm.ganjeh.design.isDark
import com.sm.ganjeh.design.rememberBackdrop
import com.sm.ganjeh.design.tell
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign

/** lies in the trash of the app */
internal val Pic.isBinned get() = "/.ganjeh-trash/" in dir

internal fun Pic.with(name: String = this.name, fav: Boolean = this.fav, time: Long = this.time, modified: Long = this.modified, size: Long = this.size, w: Int = this.w, h: Int = this.h) =
    Pic(id, dir, name, time, modified, size, w, h, dur, fav)

/** The photo viewer over everything of the window. Grows from [from] (root bounds) and calls [onClose] when it has left. */
@Composable
fun PhotoViewer(list: List<Pic>, index: Int, from: Rect?, onClose: () -> Unit) = Viewer(list, index, from, false, onClose)

/** [list] may grow around the picture that is on screen. [editing] = go straight to the editor. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Viewer(list: List<Pic>, index: Int, from: Rect?, editing: Boolean, onClose: () -> Unit) {
    val hue = C.hue
    // pictures are looked at in the dark, in the tone of the pane
    val p = remember(hue) { Palette.of(hue, true) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val stage = remember { Stage(list, index.coerceIn(0, max(0, list.lastIndex)), scope) }
    val back = rememberBackdrop()
    val go = LocalGo.current
    val done by rememberUpdatedState(onClose)
    var details by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(if (editing) list.getOrNull(index) else null) }
    val first = remember { list }
    LaunchedEffect(list) {
        if (list === first) return@LaunchedEffect
        stage.among(list, index)
        // the editor was opened on a bare link: it saves to the file that the link turned out to be
        if (edit?.isLink == true) edit = list.getOrNull(index)
    }
    val pic = stage.list.getOrNull(stage.index)
    stage.palette = p
    stage.radius = with(density) { S.tile.toPx() }
    stage.onClosed = { done() }
    stage.onDetails = { details = true }
    val gap = with(density) { 22.dp.toPx() }
    // the next picture waits on the side where the reading goes to, as in the wall
    stage.way = if (fromRight) -1 else 1
    DisposableEffect(stage) { onDispose { stage.dispose() } }
    val act = LocalContext.current as? Activity
    val upright = remember { act?.requestedOrientation }
    DisposableEffect(act) { onDispose { if (act != null && upright != null && act.requestedOrientation != upright) act.requestedOrientation = upright } }
    LaunchedEffect(stage) { snapshotFlow { stage.due() to stage.fate() }.collect { (p, fate) -> stage.direct(p, fate) } }
    SystemBars(stage)
    com.sm.ganjeh.design.Sides(p.bg)
    PredictiveBackHandler(edit == null) { flow ->
        try { flow.collect { stage.peek = it.progress }; stage.close() } catch (e: CancellationException) { stage.unpeek() }
    }
    Tint(p) {
        CompositionLocalProvider(LocalBackdrop provides back) {
            Box(Modifier.fillMaxSize()) {
                var ready by remember { mutableStateOf(false) }
                val lying = LocalConfiguration.current.let { it.screenHeightDp < 480 && it.screenWidthDp > it.screenHeightDp }
                // the film lies between the picture and the fingers
                Box(Modifier.fillMaxSize().pointerInput(stage) { with(stage) { touch(gap) } }, AbsoluteAlignment.TopLeft) {
                    Spacer(
                        Modifier.fillMaxSize().backdrop(back, p.bg).onSizeChanged { stage.size(it.width, it.height); ready = true }
                            .semantics { contentDescription = pic?.let { (if (it.isVideo) tr("ویدیو", "Video") else tr("عکس", "Photo")) + " " + Fmt.dateTime(it.time) } ?: "" }
                            .drawBehind { with(stage) { paint(gap) } },
                    )
                    stage.film?.let { f -> key(f) { Reel(f, stage, gap) } }
                }
                LaunchedEffect(ready) { if (ready) stage.open(from) }
                val calm by remember { derivedStateOf { !stage.busy } }
                val broken by remember { derivedStateOf { stage.tick >= 0 && stage.index >= 0 && stage.cur?.broken == true } }
                AnimatedVisibility(calm && (if (pic?.isVideo == true) stage.film?.broken == true else broken), Modifier.align(Alignment.Center), enter = M.popIn, exit = M.popOut) {
                    Empty(if (pic?.isVideo == true) Ic.video else Ic.image, tr("این فایل باز نمی‌شود", "This file cannot be opened"))
                }
                val clip = stage.film?.takeIf { pic?.isVideo == true && !it.broken }
                // the bars go by themselves while a film runs, and leave the picture alone under a seeking finger
                LaunchedEffect(clip, clip?.on, stage.bars, stage.woke, clip?.scrub == null) { if (clip != null && clip.on && stage.bars && clip.scrub == null) { delay(2600); stage.bars = false } }
                val bars = calm && stage.bars && clip?.scrub == null
                var foot by remember { mutableIntStateOf(0) }
                AnimatedVisibility(clip != null && calm, Modifier.fillMaxSize(), enter = fadeIn(M.slowFade), exit = fadeOut(M.fade)) {
                    var last by remember { mutableStateOf(clip) }
                    if (clip != null) last = clip
                    last?.let { Box(Modifier.fillMaxSize()) { key(it) { Reins(it, stage, bars) { foot.toFloat() } } } }
                }
                AnimatedVisibility(bars, Modifier.align(Alignment.TopCenter), enter = fadeIn(M.slowFade) + slideInVertically(M.place) { -it / 2 }, exit = fadeOut(M.fade) + slideOutVertically(M.place) { -it / 2 }) {
                    TopBar(pic, stage) { details = true }
                }
                AnimatedVisibility(bars, Modifier.align(Alignment.BottomCenter), enter = fadeIn(M.slowFade) + slideInVertically(M.place) { it / 2 }, exit = fadeOut(M.fade) + slideOutVertically(M.place) { it / 2 }) {
                    Column(
                        Modifier.fillMaxWidth().onSizeChanged { foot = it.height - with(density) { 14.dp.roundToPx() } }.drawBehind { drawRect(Brush.verticalGradient(0f to p.bg.copy(alpha = 0f), .4f to p.bg.copy(alpha = .6f), 1f to p.bg.copy(alpha = .92f))) }
                            .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility).padding(top = 18.dp, bottom = 8.dp),
                        Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.padding(horizontal = 8.dp)) { ToastStrip() }
                        // a phone that lies has no room for the strip beside a film; it stays while the finger runs it past one
                        AnimatedVisibility(stage.list.size > 1 && !(pic?.isVideo == true && lying && !stage.scrubbing), enter = M.growIn, exit = M.growOut) { Film(stage) }
                        if (pic != null) Actions(pic, stage, go, { if (pic.isVideo) stage.film?.lend(); edit = pic }) { details = true }
                    }
                }
            }
            if (details && pic != null) Details(pic, { details = false }) { stage.replace(pic, it) }
            edit?.let { x ->
                if (x.isVideo) VideoEditor(x, { edit = null }) { stage.insert(it, stage.index) }
                else Editor(x, { edit = null }) { new, copy -> if (copy) stage.insert(new, stage.index) else stage.replace(x, new) }
            }
        }
    }
}

/** Light icons in the system bars while the viewer is open; the bars leave together with ours. */
@Composable
private fun SystemBars(stage: Stage) {
    val view = LocalView.current
    val dark = isDark()
    val win = (view.context as? Activity)?.window ?: return
    val ctl = remember(win, view) { WindowCompat.getInsetsController(win, view) }
    LaunchedEffect(stage.bars) {
        ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (stage.bars) ctl.show(WindowInsetsCompat.Type.systemBars()) else ctl.hide(WindowInsetsCompat.Type.systemBars())
    }
    val open by remember { derivedStateOf { stage.grow > .5f } }
    val lying = LocalConfiguration.current.orientation
    LaunchedEffect(open, dark, lying, stage.bars) {
        // a turned window gets the colours of its theme back a moment later
        repeat(2) { ctl.isAppearanceLightStatusBars = !open && !dark; ctl.isAppearanceLightNavigationBars = !open && !dark; delay(400) }
    }
    DisposableEffect(ctl) {
        onDispose { ctl.show(WindowInsetsCompat.Type.systemBars()); ctl.isAppearanceLightStatusBars = !dark; ctl.isAppearanceLightNavigationBars = !dark }
    }
}

/**
 * Turns the screen by hand, as in the film player: a wide picture fills it although the phone does not turn by itself. It holds for the
 * pictures that follow; the wall gets the screen back as it was.
 */
@Composable
private fun Turn(stage: Stage) {
    val act = LocalContext.current as? Activity ?: return
    val lying = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    IconBtn(Ic.turn, if (lying) tr("صفحه ایستاده", "Upright screen") else tr("چرخاندن صفحه", "Turn the screen")) {
        act.requestedOrientation = if (lying) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        stage.bars = lying
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopBar(pic: Pic?, stage: Stage, onInfo: () -> Unit) {
    val p = C
    HandRow(
        Modifier.fillMaxWidth().drawBehind { drawRect(Brush.verticalGradient(0f to p.bg.copy(alpha = .88f), .6f to p.bg.copy(alpha = .5f), 1f to p.bg.copy(alpha = 0f))) }
            .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility).padding(start = 4.dp, end = 4.dp, bottom = 22.dp),
        left = { BackBtn { stage.close() } },
        hand = { Turn(stage); IconBtn(Ic.info, tr("جزئیات", "Details"), onClick = onInfo) },
    ) {
        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            if (pic != null) {
                SwapText(if (pic.time > 0) Fmt.dayTitle(pic.time, System.currentTimeMillis()) else tr("عکس", "Photo"), style = T.strong)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (pic.time > 0) SwapText(Fmt.clock(pic.time), style = T.small, color = p.dim)
                    if (!pic.isLink && !pic.isBinned) SwapText(Albums.name(pic.dir), style = T.small, color = p.dim)
                    if (pic.isBinned) daysLeft(pic.time, com.sm.ganjeh.core.Prefs.trashDays.value, System.currentTimeMillis())?.let { d -> SwapText(tr("${Fmt.count(d, "روز", "day", "days")} مانده", "${Fmt.count(d, "روز", "day", "days")} left"), style = T.small, color = p.dim) }
                }
            }
        }
    }
}

@Composable
private fun Actions(pic: Pic, stage: Stage, go: Go, onEdit: () -> Unit, onDetails: () -> Unit) {
    val p = C
    val ctx = LocalContext.current
    var name by remember { mutableStateOf<Pic?>(null) }
    var album by remember { mutableStateOf<Pic?>(null) }
    var ask by remember { mutableStateOf<Pic?>(null) }
    // a tap between the buttons is not a tap on the picture
    Glass(Modifier.padding(horizontal = 8.dp).widthIn(max = 420.dp).fillMaxWidth().pointerInput(Unit) { detectTapGestures { } }) {
        Hands { Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            if (pic.isBinned) {
                SafeOrWipe(
                    tr("برگرداندن", "Restore"), Ic.restore, { FileOps.restore(listOf(pic.dir.substringAfterLast('/'))).tell(); stage.remove(pic) },
                    tr("حذف همیشگی", "Delete forever"), { ask = pic },
                )
                return@Row
            }
            MenuButton(Ic.more, tr("بیشتر", "More")) { more(pic, ctx, go, onDetails, { name = pic }) { album = pic } }
            if (pic.id > 0) IconBtn(Ic.heart, if (pic.fav) tr("برداشتن از پسندیده‌ها", "Remove from favourites") else tr("افزودن به پسندیده‌ها", "Add to favourites"), filled = pic.fav, color = if (pic.fav) p.accent else null) {
                val new = pic.with(fav = !pic.fav)
                Acts.favourite(listOf(pic), !pic.fav) { stage.replace(new, pic) }
                stage.replace(pic, new)
            }
            AnimatedVisibility((if (pic.isVideo) !pic.isLink && stage.film?.broken != true else stage.cur?.broken != true) && stage.tick >= 0, enter = M.popIn, exit = M.popOut) { IconBtn(Ic.edit, tr("ویرایش", "Edit"), onClick = onEdit) }
            AnimatedVisibility(pic.isVideo, enter = M.popIn, exit = M.popOut) { IconBtn(Ic.maximize, tr("باز کردن در پخش‌کننده", "Open in the player")) { go.film(pic.path, at = stage.film?.lend() ?: -1) } }
            if (pic.isLink) BigBtn(Ic.share, tr("فرستادن", "Share"), size = 46.dp, filled = false) { shareLink(ctx, pic) } else {
                IconBtn(Ic.trash, tr("حذف", "Delete"), color = p.danger) {
                    var at = 0
                    Acts.delete(listOf(pic), { stage.insert(pic, at) }) { at = stage.list.indexOf(pic).coerceAtLeast(0); stage.remove(pic) }
                }
                BigBtn(Ic.share, tr("فرستادن", "Share"), size = 46.dp, filled = false) { go.share(listOf(pic.path)) }
            }
        } }
    }
    name?.let { x ->
        NameSheet(tr("تغییر نام", "Rename"), x.name, tr("ذخیره", "Save"), x.dir, { name = null }) { n ->
            val op = FileOps.rename(x.path, n)
            // its own message, so that undo takes the picture on screen back to the old name as well
            op.tell(quiet = true) { s ->
                if (s.files > 0) {
                    val renamed = x.with(name = n)
                    stage.replace(x, renamed)
                    Toaster.undo(tr("نام تغییر کرد", "Renamed")) {
                        op.undo()?.tell(quiet = true) { stage.list.find { it.path == renamed.path }?.let { stage.replace(it, it.with(name = x.name)) } }
                    }
                }
            }
        }
    }
    val from = remember { intArrayOf(0) }
    album?.let { x ->
        AlbumSheet(listOf(x.path), { album = null }, back = { stage.insert(x, from[0]) }) { moved, _ -> if (moved) { from[0] = stage.list.indexOf(x); stage.remove(x) } }
    }
    ask?.let { x ->
        Ask(tr("این مورد برای همیشه حذف شود؟", "Delete this forever?"), tr("حذف", "Delete"), { ask = null }) { FileOps.deleteFromTrash(listOf(x.dir.substringAfterLast('/'))).tell(); stage.remove(x) }
    }
}

private fun more(pic: Pic, ctx: Context, go: Go, onDetails: () -> Unit, onName: () -> Unit, onAlbum: () -> Unit): List<Entry> = if (pic.isLink) listOf(
    Entry(tr("جزئیات", "Details"), Ic.info, onClick = onDetails),
    Entry(tr("تصویر زمینه", "Set as wallpaper"), Ic.wallpaper) { wallpaper(ctx, pic) },
) else listOfNotNull(
    Entry(tr("افزودن به آلبوم", "Add to album"), Ic.folderPlus, onClick = onAlbum),
    Entry(tr("به سینی", "Put on the tray"), Ic.tray) { go.carry(listOf(pic.path)); Toaster.show(tr("در سینی گذاشته شد", "Put on the tray")) },
    Entry(tr("نمایش در فایل‌ها", "Show in Files"), Ic.folder) { go.folder(pic.dir, pic.path) },
    Entry(tr("تغییر نام", "Rename"), Ic.type, onClick = onName),
    if (pic.isVideo) null else Entry(tr("تصویر زمینه", "Set as wallpaper"), Ic.wallpaper) { wallpaper(ctx, pic) },
    Entry(tr("باز کردن با برنامه دیگر", "Open with another app"), Ic.openWith) { go.openWith(pic.path) },
)

private fun shareLink(ctx: Context, pic: Pic) {
    val i = Intent(Intent.ACTION_SEND).setType(ctx.contentResolver.getType(pic.link) ?: "image/*").putExtra(Intent.EXTRA_STREAM, pic.link).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    i.clipData = ClipData.newRawUri(null, pic.link)
    runCatching { ctx.startActivity(Intent.createChooser(i, null)) }.onFailure { warn("share", it) }
}

/** The system's own page for cropping and setting; else the chooser of apps that can do it. */
private fun wallpaper(ctx: Context, pic: Pic) {
    val u = if (pic.isLink) pic.link else Out.uri(pic.path)
    val i = runCatching { WallpaperManager.getInstance(ctx).getCropAndSetWallpaperIntent(u) }.getOrNull()
        // the chooser passes the inner intent on: that one carries the right to read
        ?: Intent.createChooser(Intent(Intent.ACTION_ATTACH_DATA).addCategory(Intent.CATEGORY_DEFAULT).setDataAndType(u, Kinds.mime(pic.name)).putExtra("mimeType", Kinds.mime(pic.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { ctx.startActivity(i) }.onFailure { warn("wallpaper", it); Toaster.show(tr("انجام نشد", "It did not work"), danger = true) }
}

/** The film strip: always in step with the picture above it. Drag it to run through hundreds of pictures. */
@Composable
private fun Film(stage: Stage) {
    val p = C
    val buzz = LocalHapticFeedback.current
    val density = LocalDensity.current
    var tick by remember { mutableIntStateOf(0) }
    val shots = remember { Shots { tick++ } }
    val known = remember { arrayOfNulls<Any>(1) }
    DisposableEffect(shots) { onDispose { shots.clear() } }
    val step = with(density) { 44.dp.toPx() }
    val cell = with(density) { 41.dp.toPx() }
    val wide = with(density) { 20.dp.toPx() }
    val air = with(density) { 7.dp.toPx() }
    val fill = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    fun x(i: Int, page: Float, mid: Float): Float { val d = i - page; return mid + (d * step + sign(d) * min(abs(d), 1f) * (wide / 2 + air)) * stage.way }
    LaunchedEffect(stage.index) { if (stage.scrubbing) buzz.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) }
    Spacer(
        Modifier.fillMaxWidth().height(54.dp)
            .pointerInput(stage) {
                awaitEachGesture {
                    val d = awaitFirstDown()
                    val s = awaitHorizontalTouchSlopOrCancellation(d.id) { c, _ -> c.consume() }
                    if (s == null) {
                        if (currentEvent.changes.any { it.isConsumed || it.pressed }) return@awaitEachGesture
                        val mid = floor(stage.page).toInt()
                        val i = (mid - 30..mid + 30).minByOrNull { abs(x(it, stage.page, size.width / 2f) - d.position.x) } ?: mid
                        stage.jump(i.coerceIn(0, max(0, stage.list.lastIndex)))
                        return@awaitEachGesture
                    }
                    val speed = VelocityTracker()
                    var fling = 0f
                    stage.holdStrip()
                    try {
                        horizontalDrag(s.id) { c ->
                            val dx = c.position.x - c.previousPosition.x
                            c.consume()
                            speed.addPosition(c.uptimeMillis, c.position)
                            stage.page = (stage.page - dx * stage.way / step).coerceIn(-.4f, stage.list.lastIndex + .4f)
                        }
                        fling = -speed.calculateVelocity().x * stage.way / step
                    } finally {
                        // also when the strip is taken away under the finger: the stage must not stay held
                        stage.settleStrip(fling)
                    }
                }
            }
            .drawBehind {
                tick
                val list = stage.list
                if (known[0] !== list) { shots.clear(); known[0] = list }
                val c = drawContext.canvas.nativeCanvas
                val now = AnimationUtils.currentAnimationTimeMillis()
                val page = stage.page
                val half = (size.width / 2 / step).toInt() + 1
                val a = (page - half).roundToInt().coerceAtLeast(0)
                val b = (page + half).roundToInt().coerceAtMost(list.lastIndex)
                if (a > b) return@drawBehind
                shots.keep(a, b)
                val r = S.tile.toPx() * .8f
                for (i in b downTo a) {
                    val e = (1f - abs(i - page)).coerceIn(0f, 1f)
                    val w = cell + wide * e
                    val h = size.height * (.86f + .14f * e)
                    val q = shots.at(i, list)
                    q.look(now)
                    c.save()
                    c.translate(x(i, page, size.width / 2) - w / 2, (size.height - h) / 2)
                    val s = q.skin
                    if (s != null) s.draw(c, w, h, r, .62f + .38f * e) else {
                        val t = q.tone()
                        fill.color = if (t != 0) t else p.card.toArgb()
                        c.drawRoundRect(0f, 0f, w, h, r, r, fill)
                    }
                    c.restore()
                    q.want(Thumbs.S, shots)
                }
            },
    )
}
