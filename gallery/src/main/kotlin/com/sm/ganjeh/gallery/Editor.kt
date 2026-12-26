package com.sm.ganjeh.gallery

import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.Reads
import android.graphics.Bitmap
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.OpState
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Ask
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Menu
import com.sm.ganjeh.design.Over
import com.sm.ganjeh.design.Ring
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.ToastStrip
import com.sm.ganjeh.design.Toaster
import androidx.compose.foundation.background
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tell
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The photo being worked on: a bitmap for the screen, the full size, and all steps back and forward. */
internal class Work(val bitmap: Bitmap, val small: Bitmap, val w: Int, val h: Int, val scope: CoroutineScope) : Toned {
    val pad = Pad(w, h, scope)
    private var state by mutableStateOf(Edits())
    private var quiet = false
    var now: Edits
        get() = state
        set(e) { pad.change(state.marks, e.marks, quiet); state = e }
    val past = mutableStateListOf<Edits>()
    val future = mutableStateListOf<Edits>()
    private var before: Edits? = null

    // what is on screen, always moving towards what is wanted
    var view by mutableStateOf(now.whole(w, h))
    var frame by mutableStateOf(view)
    var tilt by mutableFloatStateOf(0f)
    var spin by mutableFloatStateOf(0f)
    var squeeze by mutableFloatStateOf(1f)
    var mirror by mutableFloatStateOf(1f)
    var colours by mutableStateOf(Colours.ONE)
    var dark by mutableFloatStateOf(0f)
    private var job: Job? = null

    var areaW = 1f
    var areaH = 1f

    /** the part that is looked at while drawing, null = all of it */
    var near: Cut? = null
        private set

    fun look(c: Cut) { near = c; live(now) }

    /** The fingers leave the picture: it goes to a good place. */
    fun rest() { near = near?.let { if (it.w > frame.w * .97f) null else it.within(frame) }; settle(0) }
    fun drawing(on: Boolean) { pad.on = on; if (!on) { pad.pick(0); if (near != null) { near = null; settle(0) } } }

    /** The drawing as the finger makes it: nothing flows. */
    fun slip(e: Edits) { quiet = true; now = e; quiet = false }

    /** What was done since [b] is one step back. */
    fun step(b: Edits) { if (b != now) { past.add(b); if (past.size > 200) past.removeAt(0); future.clear() } }

    fun scale(c: Cut) = min(areaW / c.w, areaH / c.h)

    /** A finger goes down on something that changes the picture. */
    override fun begin() { if (before == null) before = now }

    /** The finger leaves: one step back is one gesture. */
    override fun end() {
        val b = before ?: return
        before = null
        if (b != now) { past.add(b); if (past.size > 60) past.removeAt(0); future.clear() }
        settle(140)
    }

    /** Changes while a finger moves: shown at once. */
    fun live(e: Edits, follow: Boolean = true) {
        job?.cancel()
        spin = 0f; squeeze = 1f; mirror = 1f
        now = e
        tilt = e.angle
        frame = e.real(w, h)
        if (follow) view = near ?: frame
        colours = e.colours()
        dark = e.vignette
    }

    /** A change by a tap: everything flows to it. */
    fun set(e: Edits, step: Boolean = true) {
        if (step && e != now) { past.add(now); future.clear() }
        if (e.cut != now.cut || e.turns != now.turns || e.flip != now.flip || e.angle != now.angle) near = null
        now = e
        settle(0)
    }

    override val tone get() = now
    override fun tint(e: Edits) = live(e)
    override fun toned(e: Edits) = set(e)

    fun back() { if (past.isNotEmpty()) { future.add(now); set(past.removeAt(past.lastIndex), false) } }
    fun forth() { if (future.isNotEmpty()) { past.add(now); set(future.removeAt(future.lastIndex), false) } }

    fun turn() {
        val old = scale(view)
        val e = now.turn()
        past.add(now); future.clear(); now = e
        val c = e.real(w, h)
        view = c; frame = c; tilt = e.angle
        squeeze = old / scale(c)
        spin = -90f
        settle(0)
    }

    fun flip() {
        val e = now.mirror()
        past.add(now); future.clear(); now = e
        val c = e.real(w, h)
        view = c; frame = c; tilt = e.angle
        mirror = -1f
        settle(0)
    }

    private fun settle(wait: Long) {
        job?.cancel()
        job = scope.launch {
            delay(wait)
            val v0 = view; val f0 = frame; val t0 = tilt; val s0 = spin; val q0 = squeeze; val m0 = mirror; val c0 = colours; val d0 = dark
            val goal = now.real(w, h)
            val seen = near ?: goal
            val col = now.colours()
            coroutineScope {
                animate(0f, 1f, animationSpec = M.settle(.0008f)) { t, _ ->
                    view = v0.mix(seen, t); frame = f0.mix(goal, t); tilt = t0 + (now.angle - t0) * t; spin = s0 * (1 - t); squeeze = q0 + (1 - q0) * t; mirror = m0 + (1 - m0) * t
                    colours = Colours.mix(c0, col, t.coerceIn(0f, 1f)); dark = d0 + (now.vignette - d0) * t
                }
            }
            view = seen; frame = goal; tilt = now.angle; spin = 0f; squeeze = 1f; mirror = 1f; colours = col; dark = now.vignette
        }
    }
}

/** Changes a photo. [onSaved] gets the new picture, and whether it is a copy. */
@Composable
internal fun Editor(pic: Pic, onClose: () -> Unit, onSaved: (Pic, Boolean) -> Unit) = Over {
    val p = C
    com.sm.ganjeh.design.Sides(p.bg)
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(onClose)
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) { t.animateTo(1f, M.settle()) }
    fun leave() { scope.launch { t.animateTo(0f, M.settle()); done() } }
    var tool by remember { mutableIntStateOf(0) }
    // crop and drawing are one tool, the finger does both; this only says whose options stand under the photo
    var pens by remember { mutableStateOf(pic.isShot) }
    val work by produceState<Work?>(null) {
        // the pen is ready together with the photo: the very first stroke counts
        value = withContext(Lanes.whole) { load(pic, scope) }?.also { it.pad.on = true }
        if (value == null) { Toaster.show(tr("این فایل باز نمی‌شود", "This file cannot be opened"), danger = true); leave() }
    }
    LaunchedEffect(tool, work) { work?.drawing(tool == 0) }
    var saving by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<Rect?>(null) }
    val changed = work?.now?.plain == false
    fun quit() { if (!saving) { if (changed) ask = true else leave() } }
    fun save(replace: Boolean) {
        val w = work ?: return
        saving = true
        scope.launch {
            val new = store(pic, w.now, replace)
            saving = false
            if (new != null) { onSaved(new, !replace); leave() } else Toaster.show(tr("ذخیره نشد", "It could not be saved"), danger = true)
        }
    }
    BackHandler { quit() }
    Column(
        Modifier.fillMaxSize().graphicsLayer { alpha = t.value.coerceIn(0f, 1f); scaleX = .96f + .04f * t.value; scaleY = scaleX }.background(p.bg)
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } }.statusBarsPadding().navigationBarsPadding(),
    ) {
        val w = work
        val head: @Composable () -> Unit = {
            EditHead(!w?.past.isNullOrEmpty() && !saving, !w?.future.isNullOrEmpty() && !saving, { w?.back() }, { w?.forth() }, ::quit)
        }
        val photo: @Composable (Modifier) -> Unit = { m -> Box(m, Alignment.Center) { if (w == null) Late { Ring() } else Board(w, tool == 0) { pens = it } } }
        val tools: @Composable (Modifier) -> Unit = { m ->
            AnimatedContent(tool, m, { (fadeIn(M.slowFade) + slideInVertically(M.place) { it / 6 }).togetherWith(fadeOut(M.fade)) }, label = "") { x ->
                if (w != null && t.value > 0f) when (x) { 0 -> CutDrawTool(w, pens) { pens = it }; 1 -> LightTool(w, KNOBS); else -> LookTool(w, w.small) } else Box(Modifier.fillMaxSize())
            }
        }
        val foot: @Composable () -> Unit = {
            val e = w?.now ?: Edits()
            EditFoot(
                listOf(
                    EditTool(Ic.edit, tr("ویرایش عکس", "Edit"), e.turns != 0 || e.flip || e.cut != null || e.angle != 0f || e.marks.isNotEmpty()),
                    EditTool(Ic.sun, tr("نور و رنگ", "Light"), KNOBS.any { it.get(e) != 0f }),
                    EditTool(Ic.sparkles, tr("حال‌وهوا", "Looks"), e.look > 0),
                ), tool, changed, saving, { if (pic.isLink) save(false) else menu = it },
            ) { tool = it }
        }
        // a lying phone: the photo gets the height, the tools stand beside it
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
            val side = minOf(maxWidth * .48f, 380.dp)
            if (maxWidth > maxHeight) Hands { Row(Modifier.fillMaxSize()) {
                photo(Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.width(side).fillMaxHeight()) { Reads { head(); tools(Modifier.fillMaxWidth().weight(1f)); foot() } }
            } } else Column(Modifier.fillMaxSize()) {
                head()
                photo(Modifier.weight(1f).fillMaxWidth())
                tools(Modifier.fillMaxWidth().height(TOOLS))
                foot()
            }
            // messages of the editor itself: those of the viewer lie under it
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = TOOLS + 66.dp), Alignment.Center) { ToastStrip() }
        }
    }
    menu?.let { r ->
        Menu(r, { menu = null }) {
            listOf(
                Entry(tr("ذخیره یک کپی", "Save a copy"), Ic.copy) { save(false) },
                Entry(tr("جایگزینی عکس اصلی", "Replace the original"), Ic.save) { save(true) },
            )
        }
    }
    if (ask) Ask(tr("تغییرها کنار گذاشته شود؟", "Discard the changes?"), tr("کنار گذاشتن", "Discard"), { ask = false }) { leave() }
}

private fun load(pic: Pic, scope: CoroutineScope): Work? = try {
    var w = 0
    var h = 0
    fun read(pixels: Float) = ImageDecoder.decodeBitmap(pic.source()) { d, info, _ ->
        w = info.size.width; h = info.size.height
        val k = sqrt(pixels / w / h)
        if (k < 1f) d.setTargetSize(max(1, (w * k).toInt()), max(1, (h * k).toInt()))
    }
    val b = read(5e6f)
    Work(b, read(50_000f), w, h, scope)
} catch (e: Throwable) { warn("editor", e); null }

/** Makes the result and puts it into the folder. Null = it did not work. */
private suspend fun store(pic: Pic, e: Edits, replace: Boolean): Pic? = withContext(Io.disk) {
    try {
        val since = System.currentTimeMillis() / 1000 * 1000 - 1000
        val inPlace = replace && Facts.writable(pic.name)
        val dir = if (pic.isLink) Acts.HOME else pic.dir
        // the tail of a link is no file name: the other app is asked what it calls the picture
        val from = if (pic.isLink) pic.with(name = Render.safe(pic.shownName())) else pic
        val file = Render.run(pic, e, if (inPlace) pic.name else Render.freeName(Render.name(from), dir))
        val end = (if (inPlace) FileOps.replace(pic.path, file.path) else FileOps.copy(listOf(file.path), dir)).tell(quiet = true).await()
        if (end !is OpState.Done || end.summary.failedCount > 0) return@withContext null
        val path = if (inPlace) pic.path else end.summary.results.firstOrNull() ?: "$dir/${file.name}"
        if (replace && !inPlace) FileOps.trash(listOf(pic.path)).tell(quiet = true)
        // the library knows it a moment later
        withTimeoutOrNull(2500) { Index.pics.filterNotNull().map { l -> l.find { it.path == path && it.modified >= since } }.filterNotNull().first() } ?: File(path).let {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(path, o)
            Pic(if (inPlace) pic.id else 0, dir, it.name, pic.time, it.lastModified() / 1000 * 1000, it.length(), o.outWidth, o.outHeight, -1, inPlace && pic.fav)
        }
    } catch (x: Throwable) { warn("save", x); null }
}

/** The picture with the frame on it. */
@Composable
private fun Board(w: Work, cutting: Boolean, onTouch: (pens: Boolean) -> Unit) {
    val p = C
    val buzz = LocalHapticFeedback.current
    val cut by animateFloatAsState(if (cutting) 1f else 0f, M.slowFade, label = "")
    var held by remember { mutableStateOf(false) }
    var plain by remember { mutableStateOf(false) }
    val grid by animateFloatAsState(if (held && cutting) 1f else 0f, M.slowFade, label = "")
    val orig by animateFloatAsState(if (plain) 1f else 0f, M.fade, label = "")
    val pic = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    val bare = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    val veil = remember { Paint() }
    val shade = remember { Paint(Paint.DITHER_FLAG) }
    val place = remember { Matrix() }
    val filter = remember(w.colours) { if (w.colours.contentEquals(Colours.ONE)) null else ColorMatrixColorFilter(w.colours) }
    val edge = remember(w.dark, w.frame.w, w.frame.h) { if (w.dark > 0f) vignette(w.dark, w.frame.w, w.frame.h) else null as Shader? }
    val ink = remember { Matrix() }
    val now by rememberUpdatedState(cutting)
    val touched by rememberUpdatedState(onTouch)
    Spacer(
        Modifier.fillMaxSize().clipToBounds()
            .semantics { contentDescription = tr("عکس", "Photo") }
            .pointerInput(w) {
                w.areaW = size.width - 44.dp.toPx()
                w.areaH = size.height - 40.dp.toPx()
                board(w, { now }, { touched(it) }, { on -> if (on) buzz.performHapticFeedback(HapticFeedbackType.LongPress); plain = on }) { held = it }
            }
            .drawBehind {
                val pad = 22.dp.toPx()
                w.areaW = size.width - 2 * pad
                w.areaH = size.height - 40.dp.toPx()
                val c = drawContext.canvas.nativeCanvas
                val v = w.view
                val s = w.scale(v) * w.squeeze
                c.save()
                c.translate(size.width / 2, size.height / 2)
                c.rotate(w.spin)
                c.scale(s * w.mirror, s)
                c.translate(-v.cx, -v.cy)
                w.now.place(place, w.w, w.h, w.tilt)
                place.preScale(w.w.toFloat() / w.bitmap.width, w.h.toFloat() / w.bitmap.height)
                pic.colorFilter = filter
                c.drawBitmap(w.bitmap, place, pic)
                val f = w.frame
                val l = f.cx - f.w / 2
                val t = f.cy - f.h / 2
                if (edge != null) {
                    shade.shader = edge
                    c.save(); c.translate(l, t); c.drawRect(0f, 0f, f.w, f.h, shade); c.restore()
                }
                if (orig > 0f) { bare.alpha = (255 * orig).toInt(); c.drawBitmap(w.bitmap, place, bare) }
                // the drawing lies on top: no light and no look colours it
                w.pad.fit = min(w.areaW / w.w, w.areaH / w.h)
                c.save()
                c.onPhoto(ink, w.now, w.w, w.h, w.tilt)
                w.pad.paint(c, w.now.marks, s, if (w.now.flip == w.mirror < 0) 1f else -1f, 1f - orig)
                w.pad.hands(c, w.now.marks, density / s, p.accent.toArgb(), p.bg.toArgb())
                c.restore()
                // what is cut away stays visible only while cutting
                val far = (w.w + w.h) * 3f
                c.cropFrame(f, far, far, 1 / s, density, cut, grid, veil, p)
                c.restore()
            },
    )
}

/** The finger is on an edge or a corner of the frame, or just outside of it: it crops, also while a pen is in the hand. */
private fun PointerInputScope.onFrame(w: Work, o: Offset): Boolean {
    val s = w.scale(w.view)
    val f = w.frame
    val x = (o.x - size.width / 2f) / s + w.view.cx - f.cx
    val y = (o.y - size.height / 2f) / s + w.view.cy - f.cy
    val out = 26.dp.toPx() / s
    val inside = 9.dp.toPx() / s
    val near = abs(x) < f.w / 2 + out && abs(y) < f.h / 2 + out
    return near && !(abs(x) < f.w / 2 - inside && abs(y) < f.h / 2 - inside)
}

/**
 * Fingers on the picture. While cutting, one finger on a side or corner of the frame moves it and one finger inside
 * draws, both at once; two fingers zoom. [touched] says which of the two it was. Elsewhere: hold to compare.
 */
private suspend fun PointerInputScope.board(w: Work, cutting: () -> Boolean, touched: (pens: Boolean) -> Unit, compare: (Boolean) -> Unit, hold: (Boolean) -> Unit) = awaitEachGesture {
    val d = awaitFirstDown()
    d.consume()
    if (w.pad.on && !(cutting() && onFrame(w, d.position))) { touched(true); sketch(w, d); return@awaitEachGesture }
    if (!cutting()) {
        val quick = withTimeoutOrNull(160) { while (true) { val e = awaitPointerEvent(); if (e.changes.none { it.pressed }) break } }
        if (quick != null) return@awaitEachGesture
        compare(true)
        try { while (true) { val e = awaitPointerEvent(); e.changes.forEach { it.consume() }; if (e.changes.none { it.pressed }) break } } finally { compare(false) }
        return@awaitEachGesture
    }
    touched(false)
    val s = w.scale(w.view)
    val f = w.frame
    val v = w.view
    fun sx(x: Float) = size.width / 2f + (x - v.cx) * s
    fun sy(y: Float) = size.height / 2f + (y - v.cy) * s
    val l = sx(f.cx - f.w / 2); val r = sx(f.cx + f.w / 2); val t = sy(f.cy - f.h / 2); val b = sy(f.cy + f.h / 2)
    val o = d.position
    val near = 26.dp.toPx()
    var hx = Crop.side(o.x, l, r, near)
    var hy = Crop.side(o.y, t, b, near)
    if (o.y < t - near || o.y > b + near) { hx = 0; hy = 0 }
    if (o.x < l - near || o.x > r + near) { hx = 0; hy = 0 }
    val pw = w.now.pw(w.w, w.h)
    val ph = w.now.ph(w.w, w.h)
    val least = max(48f, min(pw, ph) * .04f)
    var moved = false
    hold(true)
    try {
        while (true) {
            val e = awaitPointerEvent()
            e.changes.forEach { it.consume() }
            val n = e.changes.count { it.pressed }
            if (n == 0) break
            val cur = w.now
            val c = w.frame
            if (n > 1) {
                hx = 0; hy = 0
                val z = e.calculateZoom()
                val pan = e.calculatePan()
                if (z == 1f && pan == Offset.Zero || e.calculateCentroid() == Offset.Unspecified) continue
                if (!moved) { moved = true; w.begin() }
                val k = w.scale(w.view)
                val nw = max(least, c.w / z)
                val to = Cut(c.cx - pan.x / k, c.cy - pan.y / k, nw, c.h * nw / c.w)
                w.live(cur.copy(cut = c.towards(to, cur.angle, pw, ph)))
                continue
            }
            // taken above, so that no other gesture gets it: the way must be asked for all the same
            val m = e.changes.first { it.pressed }.positionChangeIgnoreConsumed()
            if (m == Offset.Zero) continue
            if (!moved) { moved = true; w.begin() }
            val dx = m.x / s
            val dy = m.y / s
            if (hx == 0 && hy == 0) {
                // the picture follows the finger, the frame stays
                w.live(cur.copy(cut = Crop.moved(c, -dx, -dy, cur.angle, pw, ph)))
                continue
            }
            w.live(cur.copy(cut = Crop.pulled(c, hx, hy, dx, dy, cur.ratio, least, cur.angle, pw, ph)), false)
        }
    } finally { hold(false); w.end() }
}

/** Turn and mirror, then the pens. Under them what belongs to what was touched last: the pen or the frame. */
@Composable
private fun CutDrawTool(w: Work, pens: Boolean, onPens: (Boolean) -> Unit) = Column(Modifier.fillMaxSize(), Arrangement.SpaceEvenly) {
    val pad = w.pad
    fun choose(x: Pen) { if (pad.pen != x) { pad.pen = x; pad.pick(0) }; onPens(true) }
    Hands { Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Ic.flipV, tr("قرینه", "Mirror")) { w.flip() }
        IconBtn(Ic.rotateCw, tr("چرخش", "Turn")) { w.turn() }
        Spacer(Modifier.weight(1f))
        for ((pen, icon, name) in listOf(Triple(Pen.ERASER, Ic.eraser, tr("پاک‌کن", "Eraser")), Triple(Pen.TEXT, Ic.type, tr("نوشته", "Text")),
            Triple(Pen.MARKER, Ic.highlighter, tr("ماژیک", "Highlighter")), Triple(Pen.PEN, Ic.edit, tr("قلم", "Pen")))) {
            IconBtn(icon, name, active = pad.pen == pen) { choose(pen) }
        }
    } }
    AnimatedContent(pens, Modifier.fillMaxWidth().weight(1f), { fadeIn(M.slowFade).togetherWith(fadeOut(M.fade)) }, label = "") { pen ->
        if (pen) DrawTool(w) else CutTool(w)
    }
}

/** Ratio, and the dial that puts the horizon straight. */
@Composable
private fun CutTool(w: Work) = Column(Modifier.fillMaxSize(), Arrangement.SpaceEvenly) {
    val e = w.now
    val own = e.pw(w.w, w.h) / e.ph(w.w, w.h)
    Shapes(e.ratio, own) { q ->
        val now = w.now
        if (q == 0f) w.set(now.copy(ratio = 0f), false)
        else {
            val pw = now.pw(w.w, w.h)
            val ph = now.ph(w.w, w.h)
            w.set(now.copy(ratio = q, cut = Crop.shaped(now.real(w.w, w.h), q, now.angle, pw, ph).orNull(pw, ph)))
        }
    }
    Hands { Dial(e.angle, Modifier.fillMaxWidth().padding(horizontal = 24.dp), w::begin, { w.live(w.now.copy(angle = it)) }, w::end) }
}

/** A ruler of degrees that runs under a fixed mark. */
@Composable
private fun Dial(value: Float, modifier: Modifier, onStart: () -> Unit, onChange: (Float) -> Unit, onEnd: () -> Unit) {
    val p = C
    val buzz = LocalHapticFeedback.current
    val v by rememberUpdatedState(value)
    val shown by animateFloatAsState(value, M.move(), label = "")
    val change by rememberUpdatedState(onChange)
    Column(
        modifier.semantics {
            contentDescription = tr("صاف کردن", "Straighten")
            progressBarRangeInfo = ProgressBarRangeInfo(value, -45f..45f)
            setProgress { onStart(); change(it.coerceIn(-45f, 45f)); onEnd(); true }
        }.pointerInput(Unit) {
            var raw = 0f
            detectHorizontalDragGestures({ raw = v; onStart() }, onEnd, onEnd) { c, d ->
                c.consume()
                raw = (raw - d / 9.dp.toPx()).coerceIn(-45f, 45f)
                val n = if (abs(raw) < .7f) 0f else (raw * 10).roundToInt() / 10f
                if (n != v) { if (n == 0f || n.toInt() != v.toInt()) buzz.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick); change(n) }
            }
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Rolling(Fmt.digits((if (value > 0) "+" else "") + (if (value == value.toInt().toFloat()) value.toInt().toString() else value.toString()) + "°"), style = T.small, color = if (value == 0f) p.dim else p.accent)
        Spacer(
            Modifier.fillMaxWidth().height(34.dp).drawBehind {
                val step = 9.dp.toPx()
                val mid = size.width / 2
                val from = max(-45, (shown - mid / step).toInt())
                val to = min(45, (shown + mid / step).toInt() + 1)
                for (i in from..to) {
                    val x = mid + (i - shown) * step
                    val fade = (1f - abs(x - mid) / mid).coerceIn(0f, 1f)
                    val big = i % 5 == 0
                    val h = (if (big) 15 else 9).dp.toPx()
                    drawLine(if (i == 0) p.accent else p.dim, Offset(x, (size.height - h) / 2), Offset(x, (size.height + h) / 2), (if (big) 1.8f else 1.2f).dp.toPx(), StrokeCap.Round, alpha = fade * if (big) 1f else .6f)
                }
                drawLine(p.accent, Offset(mid, 2.dp.toPx()), Offset(mid, size.height - 2.dp.toPx()), 2.6.dp.toPx(), StrokeCap.Round)
            },
        )
    }
}

private val KNOBS = LIGHTS + Knob(Ic.aperture, "حاشیه تیره", "Vignette", 0f, { it.vignette }) { e, v -> e.copy(vignette = v) }
