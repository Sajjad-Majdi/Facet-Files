package com.sm.ganjeh.files

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.FastScroll
import com.sm.ganjeh.design.FullPage
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Loading
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.MenuButton
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.Scroller
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.say
import com.sm.ganjeh.design.tr
import com.sm.ganjeh.core.ops.Reason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job as Work
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** The open document. The platform renderer takes one page at a time, so everything runs on one thread. */
@OptIn(ExperimentalCoroutinesApi::class)
private class Doc(path: String) {
    private val fd = ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
    private val r = try { PdfRenderer(fd) } catch (e: Exception) { fd.close(); throw e }
    private var shut = false
    val count = r.pageCount

    // nothing to show: every place that asks for "the page" would break
    init { if (count <= 0) { close(); throw java.io.IOException("empty pdf") } }

    @Synchronized
    fun aspect(i: Int): Float = if (shut) 1.4142f else r.openPage(i).use { it.height.toFloat() / it.width.coerceAtLeast(1) }

    /** Draws page [i] at [scale] pixels per page width, moved by ([dx], [dy]), into [b]. */
    @Synchronized
    fun draw(i: Int, b: Bitmap, width: Float, dx: Float, dy: Float) {
        if (shut) return
        r.openPage(i).use { p ->
            val k = width / p.width
            val clip = Rect(dx.roundToInt().coerceIn(0, b.width), dy.roundToInt().coerceIn(0, b.height), (dx + width).roundToInt().coerceIn(0, b.width), (dy + p.height * k).roundToInt().coerceIn(0, b.height))
            if (clip.isEmpty) return
            Canvas(b).drawRect(clip, white)
            p.render(b, clip, Matrix().apply { setScale(k, k); postTranslate(dx, dy) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        }
    }

    @Synchronized
    fun close() { if (!shut) { shut = true; r.close(); fd.close() } }

    companion object {
        val one = Dispatchers.IO.limitedParallelism(1)
        private val white = Paint().apply { color = -1 }
    }
}

/** A picture of exactly what the window shows at one zoom, laid over the soft pages. */
private class Sharp(val b: Bitmap, val zoom: Float, val x: Float, val y: Float)

/** Pages under one another, their place and size. All lengths are in pixels at zoom 1 times [zoom]. */
@Stable
private class PdfState(val doc: Doc, private val scope: CoroutineScope, density: Density) : Scroller {
    val gap = with(density) { 10.dp.toPx() }
    var w by mutableFloatStateOf(0f)
    var h by mutableFloatStateOf(0f)
    var head = 0f
    var foot = 0f
    var zoom by mutableFloatStateOf(1f)
    var x by mutableFloatStateOf(0f)
    var y by mutableFloatStateOf(0f)

    /** Top of each page and, last, the end; in page widths plus gaps. */
    private var ratio = FloatArray(doc.count) { 1.4142f }
    var tops by mutableStateOf(FloatArray(doc.count + 1))
        private set
    var hot by mutableIntStateOf(0)
    var ink by mutableIntStateOf(0)
    var sharp by mutableStateOf<Sharp?>(null)
    /** goes up when pictures were drawn with a wrong page size: they are drawn again */
    var redo by mutableIntStateOf(0)
        private set
    private val cache = LruCache<Int, Bitmap>(7)
    private var run: Work? = null

    fun ratioOf(i: Int) = ratio[i]
    fun page(i: Int): Bitmap? = cache.get(i)

    private fun lay() { val t = FloatArray(doc.count + 1); for (i in 0 until doc.count) t[i + 1] = t[i] + ratio[i] * w + gap; tops = t }

    fun size(ww: Float, hh: Float) {
        if (ww == w && hh == h) return
        val part = if (w > 0) at() else null
        if (ww != w) { cache.evictAll(); sharp = null }
        w = ww; h = hh
        lay()
        if (part != null) go(part.first, part.second) else { y = -head }
        fix()
    }

    /** Takes the true page sizes; what is on screen stays where it is. */
    fun ratios(r: FloatArray) {
        val p = at()
        for (i in r.indices) if (r[i] != ratio[i]) cache.remove(i)
        ratio = r
        lay()
        if (y > -head) go(p.first, p.second)
        fix()
        sharp = null
        redo++
    }

    /** The page at the top and the part of it that is above the window. */
    fun at(): Pair<Int, Float> { val i = first; return i to ((y + head) / zoom - tops[i]) / (ratio[i] * w).coerceAtLeast(1f) }
    fun go(i: Int, part: Float) { val n = i.coerceIn(0, doc.count - 1); y = (tops[n] + part * ratio[n] * w) * zoom - head; fix() }

    private fun fix() {
        x = x.coerceIn(0f, (w * zoom - w).coerceAtLeast(0f))
        val end = (tops[doc.count] - gap) * zoom + foot - h
        y = y.coerceIn(-head, end.coerceAtLeast(-head))
    }

    fun pan(dx: Float, dy: Float) { x -= dx; y -= dy; fix() }
    fun scale(k: Float, cx: Float, cy: Float) {
        val z = (zoom * k).coerceIn(1f, 8f)
        val f = z / zoom
        x = (x + cx) * f - cx
        y = (y + cy) * f - cy
        zoom = z
        fix()
    }

    fun stop() { run?.cancel(); run = null; hot = 0 }

    fun fling(vx: Float, vy: Float, density: Density) {
        stop()
        run = scope.launch {
            hot++
            try {
                val decay = splineBasedDecay<Float>(density)
                val a = launch { var l = 0f; AnimationState(0f, vy).animateDecay(decay) { val o = y; pan(0f, value - l); l = value; if (o == y && kotlin.math.abs(velocity) > 0 && l != 0f) cancelAnimation() } }
                if (zoom > 1f) { var l = 0f; AnimationState(0f, vx).animateDecay(decay) { pan(value - l, 0f); l = value } }
                a.join()
            } finally { hot = 0 }
        }
    }

    /** Double tap: near and back, around the finger. */
    fun jump(o: Offset) {
        stop()
        val goal = if (zoom < 1.6f) 2.5f else 1f
        run = scope.launch {
            hot++
            try { val from = zoom; Animatable(0f).animateTo(1f, M.settle()) { scale((from + (goal - from) * value) / zoom, o.x, o.y) } } finally { hot = 0 }
        }
    }

    /** Draws the soft pages around the window. */
    suspend fun paint(a: Int, b: Int) {
        val side = w.coerceAtMost(1600f)
        for (i in sequenceOf(*(a..b).toList().toTypedArray(), b + 1, a - 1)) {
            if (i !in 0 until doc.count || cache.get(i) != null || w <= 0) continue
            var of = 0f
            val bmp = withContext(Doc.one) {
                of = ratio[i]
                // an endless page (a web page in one piece) must not take all the memory
                val k = kotlin.math.sqrt(12e6f / (side * side * of)).coerceAtMost(1f)
                runCatching { Bitmap.createBitmap((side * k).toInt().coerceAtLeast(1), (side * k * of).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { doc.draw(i, it, it.width.toFloat(), 0f, 0f) } }.onFailure { warn("pdf page $i", it) }.getOrNull()
            } ?: continue
            // its true size came in while it was drawn: not to be kept
            if (ratio[i] != of) continue
            cache.put(i, bmp)
            ink++
        }
    }

    /** Draws what is in the window once more at its true size. */
    suspend fun clear() {
        if (zoom < 1.1f || w <= 0 || h <= 0) { sharp = null; return }
        val z = zoom; val px = x; val py = y
        val a = first
        val l = last
        val b = withContext(Doc.one) {
            runCatching {
                Bitmap.createBitmap(w.toInt(), h.toInt(), Bitmap.Config.ARGB_8888).also { for (i in a..l) doc.draw(i, it, w * z, -px, tops[i] * z - py) }
            }.onFailure { warn("pdf sharp", it) }.getOrNull()
        } ?: return
        sharp = Sharp(b, z, px, py)
    }

    private fun pageAt(p: Float): Int { val i = java.util.Arrays.binarySearch(tops, p); return (if (i >= 0) i else -i - 2).coerceIn(0, doc.count - 1) }
    override val first get() = pageAt((y + head) / zoom + 1f)
    val last get() = pageAt((y + h) / zoom)

    /** The page most of the window shows. */
    val main get() = pageAt((y + head + (h - head) * .4f) / zoom)
    override val visible get() = 1
    override val total get() = doc.count
    override val moving get() = hot > 0
    override suspend fun to(index: Int) { stop(); go(index, 0f) }
    override suspend fun by(px: Float) = pan(0f, -px)
    override fun keyAt(o: Offset): Any? = null
}

/** One finger moves, two fingers zoom, a double tap jumps near and back. */
private suspend fun PointerInputScope.hands(s: PdfState) {
    var lastTap = 0L
    var lastAt = Offset.Zero
    awaitEachGesture {
        val d = awaitFirstDown(false)
        s.stop()
        val v = VelocityTracker()
        var moved = false
        var far = Offset.Zero
        var many = false
        while (true) {
            val e = awaitPointerEvent()
            if (e.changes.any { it.isConsumed }) { s.hot = 0; return@awaitEachGesture }
            val on = e.changes.count { it.pressed }
            if (on == 0) {
                val up = e.changes[0]
                if (moved) { if (many) s.hot = 0 else v.calculateVelocity().let { s.fling(it.x, it.y, this) } } else if (up.uptimeMillis - d.uptimeMillis < 300) {
                    if (d.uptimeMillis - lastTap < 300 && (d.position - lastAt).getDistance() < 60.dp.toPx()) { s.jump(d.position); lastTap = 0 } else { lastTap = up.uptimeMillis; lastAt = d.position }
                }
                break
            }
            val pan = e.calculatePan()
            if (on > 1) { many = true; moved = true } else e.changes.find { it.pressed }?.let { v.addPosition(it.uptimeMillis, it.position) }
            far += pan
            if (!moved && far.getDistance() > viewConfiguration.touchSlop) moved = true
            if (moved) {
                s.hot = 1
                if (on > 1) { val c = e.calculateCentroid(); if (c != Offset.Unspecified) s.scale(e.calculateZoom(), c.x, c.y) } else if (many) { many = false; v.resetTracking() }
                s.pan(pan.x, pan.y)
                e.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        }
    }
}

/** A PDF, page under page. The place in it is remembered. */
@Composable
fun PdfPage(path: String, onClose: () -> Unit) = FullPage(onClose) {
    val desk = LocalDesk.current
    val p = C
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var s by remember { mutableStateOf<PdfState?>(null) }
    var bad by remember { mutableStateOf<Reason?>(null) }
    val key = "files.pdf:$path"
    LaunchedEffect(Unit) {
        var d: Doc? = null
        try {
            withContext(Doc.one) {
                try { d = Doc(path) } catch (e: SecurityException) { bad = Reason.Encrypted } catch (e: Exception) { warn("pdf", e); bad = Reason.ReadError }
            }
            s = PdfState(d ?: return@LaunchedEffect, scope, density)
        } finally {
            // left while it was still opening: nobody else will close it
            if (s == null) d?.let { Core.scope.launch(Doc.one) { it.close() } }
        }
    }
    fun keep() {
        val st = s ?: return
        if (st.w > 0) st.at().let { (i, f) -> Core.sp.edit().apply { if (i == 0 && f < .1f) remove(key) else putString(key, "$i $f") }.apply() }
    }
    // a process that dies in the background never disposes
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { keep() }
    DisposableEffect(Unit) {
        onDispose {
            keep()
            s?.let { st -> Core.scope.launch(Doc.one) { st.doc.close() } }
        }
    }
    val nav = with(density) { WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().toPx() }
    Page(
        nameOf(path), onBack = LocalClose.current,
        actions = {
            s?.let { Rolling(Fmt.digits("${it.main + 1}/${it.total}"), Modifier.padding(horizontal = 6.dp), T.small, p.dim) }
            MenuButton(Ic.more, tr("بیشتر", "More")) {
                listOf(
                    Entry(tr("فرستادن", "Share"), Ic.share) { desk.go.share(listOf(path)) },
                    Entry(tr("باز کردن با", "Open with"), Ic.openWith) { desk.go.openWith(path) },
                    Entry(tr("جزئیات", "Details"), Ic.info) { desk.job = Job.Details(listOf(path)) },
                )
            }
        },
    ) { pad ->
        Swap(if (bad != null) 0 else if (s == null) 1 else 2) { ph ->
            when (ph) {
                0 -> Box(Modifier.padding(pad).fillMaxSize(), Alignment.Center) {
                    Empty(if (bad == Reason.Encrypted) Ic.lock else Ic.warning, if (bad == Reason.Encrypted) tr("این PDF رمز دارد", "This PDF has a password") else say(Reason.ReadError), action = tr("باز کردن با", "Open with")) { desk.go.openWith(path) }
                }
                1 -> Box(Modifier.padding(pad)) { Loading() }
                else -> s?.let { Pages(it, pad, nav, key) }
            }
        }
    }
}

@Composable
private fun Pages(s: PdfState, pad: androidx.compose.foundation.layout.PaddingValues, nav: Float, key: String) {
    val density = LocalDensity.current
    var ready by remember { mutableStateOf(false) }
    with(density) { s.head = pad.calculateTopPadding().toPx(); s.foot = nav + 16.dp.toPx() }
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        Core.sp.getString(key, null)?.split(' ')?.let { l -> s.go(l[0].toIntOrNull() ?: 0, l.getOrNull(1)?.toFloatOrNull() ?: 0f) }
        launch {
            // most documents have one page size: the first pages tell it, the rest is corrected when it differs
            val r = FloatArray(s.total) { s.ratioOf(it) }
            var i = 0
            while (i < r.size) {
                val end = minOf(i + 40, r.size)
                withContext(Doc.one) { for (k in i until end) r[k] = runCatching { s.doc.aspect(k) }.getOrDefault(1.4142f) }
                if (i == 0) for (k in end until r.size) r[k] = r[0]
                if ((0 until r.size).any { r[it] != s.ratioOf(it) }) s.ratios(r.copyOf())
                i = end
            }
        }
        launch { snapshotFlow { listOf(s.first, s.last, s.w.toInt(), s.redo) }.collectLatest { (a, b) -> s.paint(a, b) } }
        snapshotFlow { floatArrayOf(s.zoom, s.x, s.y, s.hot.toFloat(), s.w, s.h, s.redo.toFloat()).toList() }.collectLatest { if (s.hot == 0) { delay(120); s.clear() } }
    }
    val edge = C.line
    val label = tr("صفحه‌ها", "Pages")
    Box(Modifier.fillMaxSize()) {
        Spacer(
            Modifier.fillMaxSize().clipToBounds().onSizeChanged { s.size(it.width.toFloat(), it.height.toFloat()); ready = true }.semantics { contentDescription = label }
                .pointerInput(s) { hands(s) }
                .drawBehind {
                    s.ink
                    if (s.w <= 0f) return@drawBehind
                    val z = s.zoom
                    for (i in s.first..s.last) {
                        val o = Offset(-s.x, s.tops[i] * z - s.y)
                        val size = Size(s.w * z, s.ratioOf(i) * s.w * z)
                        val b = s.page(i)
                        if (b == null) drawRect(PAPER, o, size) else drawImage(
                            b.asImageBitmap(), IntOffset.Zero, IntSize(b.width, b.height), IntOffset(o.x.roundToInt(), o.y.roundToInt()), IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Medium,
                        )
                        drawRect(edge, Offset(o.x, o.y + size.height), Size(size.width, 1f))
                    }
                    s.sharp?.let { h ->
                        val k = z / h.zoom
                        // only while it still fits: far away the soft page is right
                        if (k in .5f..2f) drawImage(
                            h.b.asImageBitmap(), IntOffset.Zero, IntSize(h.b.width, h.b.height), IntOffset((h.x * k - s.x).roundToInt(), (h.y * k - s.y).roundToInt()),
                            IntSize((h.b.width * k).roundToInt(), (h.b.height * k).roundToInt()), filterQuality = FilterQuality.Low,
                        )
                    }
                },
        )
        FastScroll(s, pad.calculateTopPadding(), with(density) { s.foot.toDp() }, 3) { Fmt.num(it + 1) }
    }
}

private val PAPER = Color(0xFFF7F7F5)
