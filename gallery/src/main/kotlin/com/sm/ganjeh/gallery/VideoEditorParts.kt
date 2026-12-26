package com.sm.ganjeh.gallery

import android.graphics.Bitmap
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Chip
import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.PlaySign
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.Slide
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.flow
import com.sm.ganjeh.design.tr
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** What a finger holds: an end of the piece that stays, or the place that is shown. */
internal enum class Hold { START, PLACE, END }

/** What the picture tells the editor. */
internal interface OnFilm {
    fun tap()
    /** A drag along the picture; [share] = how far across it, from where the finger came down. */
    fun seek(share: Float, spot: Offset)
    fun seekEnd()
    fun compare(on: Boolean)
}

/** Change the picture layer of the video itself. */
private fun TextureView.tinted(filter: ColorMatrixColorFilter?) {
    if (Build.VERSION.SDK_INT >= 31) setRenderEffect(filter?.let { RenderEffect.createColorFilterEffect(it) })
    else setLayerPaint(filter?.let { Paint().apply { colorFilter = it } })
}

/**
 * The running video. A tap plays and stops it, a drag seeks; while [cropping] a finger moves the frame, with light and looks ([compares])
 * a resting finger shows the original. [low] = the picture stands at the lower end of its room.
 */
@Composable
internal fun FilmBoard(
    f: FilmWork, player: ExoPlayer, released: BooleanArray, cropping: Boolean, compares: Boolean, plain: Boolean, ready: Boolean, on: Boolean, sign: Boolean, low: Boolean, awake: Boolean,
    does: OnFilm, modifier: Modifier,
) {
    val p = C
    with(LocalDensity.current) { f.edge = 22.dp.toPx(); f.gap = if (low) 14.dp.toPx() else -1f }
    var held by remember { mutableStateOf(false) }
    val grid by animateFloatAsState(if (held) 1f else 0f, M.slowFade, label = "")
    val orig by animateFloatAsState(if (plain) 1f else 0f, M.fade, label = "")
    val there by animateFloatAsState(if (ready) 1f else 0f, M.slowFade, label = "")
    val filter = remember(f.colours, orig) {
        val m = if (orig > 0f) Colours.mix(f.colours, Colours.ONE, orig) else f.colours
        if (m.contentEquals(Colours.ONE)) null else ColorMatrixColorFilter(m)
    }
    val paint = remember { Paint() }
    val crops by rememberUpdatedState(cropping)
    val rests by rememberUpdatedState(compares)
    val act by rememberUpdatedState(does)
    Box(
        modifier.clipToBounds().onSizeChanged { f.areaW = it.width.toFloat(); f.areaH = it.height.toFloat() }
            .semantics {
                contentDescription = tr("ویدیو", "Video")
                onClick(if (on) tr("مکث", "Pause") else tr("پخش", "Play")) { act.tap(); true }
            }
            .pointerInput(f) { fingers(f, { crops }, { rests }, { act }) { held = it } },
        Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxSize().drawWithContent {
                drawContent()
                val v = f.view
                val s = f.scale(v) * f.squeeze
                val c = drawContext.canvas.nativeCanvas
                c.save()
                c.translate(size.width / 2, f.middle(v))
                c.rotate(f.spin)
                c.scale(s * f.mirror, s)
                c.translate(-v.cx, -v.cy)
                c.cropFrame(f.frame, f.now.pw(f.source) / 2 + .5f / s, f.now.ph(f.source) / 2 + .5f / s, 1 / s, density, f.cut, grid, paint, p)
                c.restore()
            },
        ) {
            AndroidView(
                { ctx ->
                    TextureView(ctx).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            private var surface: Surface? = null
                            override fun onSurfaceTextureAvailable(t: SurfaceTexture, width: Int, height: Int) {
                                if (!released[0]) surface = Surface(t).also(player::setVideoSurface)
                            }
                            override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, width: Int, height: Int) = Unit
                            override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean {
                                if (!released[0]) surface?.let { player.clearVideoSurface(it) }
                                surface?.release()
                                surface = null
                                return true
                            }
                            override fun onSurfaceTextureUpdated(t: SurfaceTexture) = Unit
                        }
                    }
                },
                // the view keeps one size; turning, cutting and zooming are only its layer
                Modifier.layout { m, c ->
                    val z = f.source
                    val k = min(c.maxWidth.toFloat() / z.width, c.maxHeight.toFloat() / z.height)
                    val q = m.measure(Constraints.fixed(max(1, (z.width * k).roundToInt()), max(1, (z.height * k).roundToInt())))
                    layout(c.maxWidth, c.maxHeight) { q.place((c.maxWidth - q.width) / 2, (c.maxHeight - q.height) / 2) }
                }.graphicsLayer {
                    // the outer layer mirrors what is seen, after the inner one turned the source
                    val v = f.view
                    val s = f.scale(v) * f.squeeze
                    val k = s * f.source.width / size.width.coerceAtLeast(1f)
                    scaleX = k * f.mirror * if (f.now.flip) -1f else 1f
                    scaleY = k
                    alpha = there
                    rotationZ = f.spin
                    val a = Math.toRadians(f.spin.toDouble())
                    val x = -v.cx * s * f.mirror
                    val y = -v.cy * s
                    translationX = (x * cos(a) - y * sin(a)).toFloat()
                    translationY = (x * sin(a) + y * cos(a)).toFloat() + f.middle(v) - f.areaH / 2
                }.graphicsLayer { rotationZ = f.now.turns * 90f },
                update = { view ->
                    view.keepScreenOn = awake
                    if (view.tag !== filter) { view.tinted(filter); view.tag = filter }
                },
            )
        }
        Box(Modifier.graphicsLayer { translationY = f.middle(f.view) - f.areaH / 2 }) {
            AnimatedVisibility(sign, enter = M.popIn, exit = M.popOut) {
                Box(Modifier.size(76.dp).drawBehind { drawCircle(p.glass) }, Alignment.Center) { PlaySign(on, 42.dp) }
            }
        }
    }
}

private suspend fun PointerInputScope.fingers(f: FilmWork, cropping: () -> Boolean, compares: () -> Boolean, act: () -> OnFilm, hold: (Boolean) -> Unit) = awaitEachGesture {
    val d = awaitFirstDown()
    d.consume()
    val crop = cropping()
    val s = f.scale(f.view)
    val pw = f.now.pw(f.source)
    val ph = f.now.ph(f.source)
    var hx = 0
    var hy = 0
    var inside = true
    if (crop) {
        val near = 28.dp.toPx()
        val r = f.frame
        val x = size.width / 2f + (r.cx - f.view.cx) * s
        val y = f.middle(f.view) + (r.cy - f.view.cy) * s
        val w = r.w * s / 2
        val h = r.h * s / 2
        inside = abs(d.position.x - x) < w + near && abs(d.position.y - y) < h + near
        if (inside) { hx = Crop.side(d.position.x, x - w, x + w, near); hy = Crop.side(d.position.y, y - h, y + h, near) }
    }
    val rests = compares()
    var way = Offset.Zero
    var begun = false
    var plain = false
    try {
        while (true) {
            // a finger that rests shows the original
            val e = if (rests && !begun) withTimeoutOrNull((240 - (SystemClock.uptimeMillis() - d.uptimeMillis)).coerceAtLeast(1)) { awaitPointerEvent() } else awaitPointerEvent()
            if (e == null) { begun = true; plain = true; act().compare(true); continue }
            val c = e.changes.find { it.id == d.id } ?: break
            // one that the system took for a gesture of its own arrives as used
            if (!c.pressed) { if (!begun && !c.isConsumed) act().tap(); break }
            var m = c.positionChangeIgnoreConsumed()
            c.consume()
            if (plain) continue
            way += m
            if (!begun) {
                if (way.getDistance() < viewConfiguration.touchSlop) continue
                begun = true
                m = way
                if (crop && inside) { f.begin(); hold(true) }
            }
            if (!crop) act().seek(way.x / size.width, c.position)
            else if (inside) {
                val now = f.now
                val r = f.frame
                f.live(now.cutTo(
                    if (hx == 0 && hy == 0) Crop.moved(r, m.x / s, m.y / s, 0f, pw, ph)
                    else Crop.pulled(r, hx, hy, m.x / s, m.y / s, now.ratio, min(pw, ph) * .15f, 0f, pw, ph), f.source,
                ))
            }
        }
    } finally {
        if (plain) act().compare(false)
        if (begun && !plain) { if (!crop) act().seekEnd() else if (inside) { hold(false); f.end() } }
    }
}

/** 1:07.2 */
internal fun filmTime(ms: Long) = Fmt.time(ms) + tr("٫", ".") + Fmt.digits((ms / 100 % 10).toString())

/** Where the piece begins, how long the result is, where it ends. The one that a finger holds lights up. */
@Composable
internal fun FilmTimes(f: FilmWork, held: Hold?, modifier: Modifier) = Hands {
    val p = C
    val from by flow(if (held == Hold.START) p.accent else p.dim)
    val to by flow(if (held == Hold.END) p.accent else p.dim)
    Row(modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f), Alignment.CenterStart) { Rolling(filmTime(f.now.from), style = T.strong, color = from) }
        Rolling(filmTime(f.now.duration), style = T.head, color = p.text)
        Box(Modifier.weight(1f), Alignment.CenterEnd) { Rolling(filmTime(f.now.to), style = T.strong, color = to) }
    }
}

internal const val FRAMES = 8
private val HANDLE = 16.dp

/**
 * The time of the video as a row of its pictures, left to right in every language. [open] 1 = the handles at both ends can be taken; 0 = it is low
 * and only the place moves. The higher the finger goes above it, the finer it works.
 */
@Composable
internal fun FilmLine(f: FilmWork, strip: List<Bitmap>, at: () -> Long, open: () -> Float, trims: Boolean, held: Hold?, height: Dp, onHold: (Hold) -> Unit, onMove: (Long) -> Unit, onLeave: () -> Unit) = Hands {
    val p = C
    val pictures = remember(strip) { strip.map { it.asImageBitmap() } }
    val seen by animateFloatAsState(strip.size.toFloat(), M.slowFade, label = "")
    val long = f.length.toFloat()
    val motion = if (held != null) snap<Float>() else M.settle(.0005f)
    val a by animateFloatAsState(f.now.from / long, motion, label = "")
    val b by animateFloatAsState(f.now.to / long, motion, label = "")
    val less by animateFloatAsState(if (f.now.trimmed(f.length)) 1f else 0f, M.slowFade, label = "")
    val grow by animateFloatAsState(if (held == Hold.PLACE) 1f else 0f, M.touch(), label = "")
    val left by animateFloatAsState(if (held == Hold.START) 1f else 0f, M.touch(), label = "")
    val right by animateFloatAsState(if (held == Hold.END) 1f else 0f, M.touch(), label = "")
    val ends by rememberUpdatedState(trims)
    val hold by rememberUpdatedState(onHold)
    val move by rememberUpdatedState(onMove)
    val leave by rememberUpdatedState(onLeave)
    Spacer(
        Modifier.fillMaxWidth().height(height).padding(horizontal = 12.dp).systemGestureExclusion()
            .semantics { contentDescription = tr("بازه ویدیو", "Part of the video") }
            .pointerInput(f) {
                awaitEachGesture {
                    val d = awaitFirstDown()
                    d.consume()
                    val pad = HANDLE.toPx()
                    val wide = size.width - 2 * pad
                    val all = f.length
                    if (wide <= 0f || all <= 0) return@awaitEachGesture
                    val x = d.position.x
                    val which = if (!ends) 0 else Crop.side(x, pad / 2 + f.now.from.toFloat() / all * wide, pad * 1.5f + f.now.to.toFloat() / all * wide, 28.dp.toPx())
                    var ms = when (which) { -1 -> f.now.from.toDouble(); 1 -> f.now.to.toDouble(); else -> ((x - pad) / wide).toDouble() * all }
                    fun go() {
                        val least = min(FilmWork.LEAST, all)
                        val n = f.now
                        ms = when (which) {
                            -1 -> ms.coerceIn(0.0, (n.to - least).coerceAtLeast(0).toDouble())
                            1 -> ms.coerceIn((n.from + least).coerceAtMost(all).toDouble(), all.toDouble())
                            else -> ms.coerceIn(n.from.toDouble(), n.to.toDouble())
                        }
                        move(ms.toLong())
                    }
                    hold(if (which < 0) Hold.START else if (which > 0) Hold.END else Hold.PLACE)
                    try {
                        go()
                        while (true) {
                            val e = awaitPointerEvent()
                            val c = e.changes.find { it.id == d.id } ?: break
                            if (!c.pressed) break
                            val dx = c.positionChangeIgnoreConsumed().x
                            c.consume()
                            if (dx == 0f) continue
                            val fine = 1f + (-c.position.y).coerceAtLeast(0f) / 40.dp.toPx()
                            ms += dx.toDouble() / wide * all / (fine * fine)
                            go()
                        }
                    } finally { leave() }
                }
            }
            .drawWithCache {
                val pad = HANDLE.toPx()
                val top = 5.dp.toPx()
                val box = Rect(pad, top, max(pad + 1, size.width - pad), max(top + 1, size.height - top))
                val round = Path().apply { addRoundRect(RoundRect(box, CornerRadius(8.dp.toPx()))) }
                val corner = CornerRadius(6.dp.toPx())
                onDrawBehind {
                    val o = open().coerceIn(0f, 1f)
                    val xa = pad + a * box.width
                    val xb = pad + b * box.width
                    val cell = box.width / FRAMES
                    clipPath(round) {
                        drawRect(p.soft, box.topLeft, box.size)
                        for (i in pictures.indices) {
                            val img = pictures[i]
                            // the middle of the picture fills its place
                            val k = max(cell / img.width, box.height / img.height)
                            val cw = (cell / k).roundToInt().coerceIn(1, img.width)
                            val ch = (box.height / k).roundToInt().coerceIn(1, img.height)
                            drawImage(
                                img, IntOffset((img.width - cw) / 2, (img.height - ch) / 2), IntSize(cw, ch), IntOffset((pad + i * cell).roundToInt(), top.roundToInt()),
                                IntSize(cell.roundToInt() + 1, box.height.roundToInt()), alpha = (seen - i).coerceIn(0f, 1f),
                            )
                        }
                        drawRect(p.bg, box.topLeft, Size(max(0f, xa - pad), box.height), alpha = .74f)
                        drawRect(p.bg, Offset(xb, top), Size(max(0f, box.right - xb), box.height), alpha = .74f)
                    }
                    // the low line shows the ends only when something was cut off
                    val see = max(o, less)
                    if (see > 0f) {
                        val line = (1.5f + 1.2f * o).dp.toPx()
                        val hand = 3.dp.toPx() + (pad - 3.dp.toPx()) * o
                        val more = 3.dp.toPx() * o
                        drawRect(p.accent, Offset(xa, top), Size(xb - xa, line), alpha = see)
                        drawRect(p.accent, Offset(xa, box.bottom - line), Size(xb - xa, line), alpha = see)
                        drawRoundRect(p.accent, Offset(xa - hand, top - more * left), Size(hand, box.height + 2 * more * left), corner, alpha = see)
                        drawRoundRect(p.accent, Offset(xb, top - more * right), Size(hand, box.height + 2 * more * right), corner, alpha = see)
                        if (o > 0f) {
                            val y1 = size.height * .36f
                            val y2 = size.height * .64f
                            drawLine(p.onAccent, Offset(xa - hand / 2, y1), Offset(xa - hand / 2, y2), 2.4.dp.toPx(), StrokeCap.Round, alpha = o)
                            drawLine(p.onAccent, Offset(xb + hand / 2, y1), Offset(xb + hand / 2, y2), 2.4.dp.toPx(), StrokeCap.Round, alpha = o)
                        }
                    }
                    val x = (pad + at().toFloat() / f.length * box.width).coerceIn(xa, max(xa, xb))
                    val thick = (3f + 2f * grow).dp.toPx()
                    val y1 = thick / 2
                    val y2 = size.height - thick / 2
                    drawLine(p.bg, Offset(x, y1), Offset(x, y2), thick + 2.dp.toPx(), StrokeCap.Round, alpha = .6f)
                    drawLine(p.text, Offset(x, y1), Offset(x, y2), thick, StrokeCap.Round)
                }
            },
    )
}

/** Shapes, mirror and turn. The way back to the whole picture stands at the right while there is one. */
@Composable
internal fun FrameTool(f: FilmWork) = Column(Modifier.fillMaxSize(), Arrangement.SpaceEvenly) {
    val e = f.now
    Shapes(e.ratio, e.pw(f.source) / e.ph(f.source)) { f.set(f.now.shaped(it, f.source)) }
    Hands { Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Ic.flipV, tr("قرینه", "Mirror")) { f.set(f.now.mirror()) }
        IconBtn(Ic.rotateCw, tr("چرخش", "Turn")) { f.set(f.now.turn()) }
        Spacer(Modifier.weight(1f))
        AnimatedVisibility(e.framed, enter = M.popIn, exit = M.popOut) { IconBtn(Ic.restore, tr("تصویر کامل", "Whole picture")) { f.set(f.now.unframed()) } }
    } }
}

private val SPEEDS = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)

/** The speeds, and how long the result will be. */
@Composable
internal fun SpeedTool(f: FilmWork) = Column(Modifier.fillMaxSize(), Arrangement.SpaceEvenly, Alignment.CenterHorizontally) {
    Rolling(filmTime(f.now.duration), style = T.head, color = C.text)
    Hands { Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        for (s in SPEEDS) {
            val number = s.toString().removeSuffix(".0").replace(".", tr("٫", "."))
            Chip(Fmt.digits("$number×"), on = f.now.speed == s) { f.set(f.now.copy(speed = s)) }
        }
    } }
}

/** Mute, and loudness up to twice as it was. */
@Composable
internal fun SoundTool(f: FilmWork) = Column(Modifier.fillMaxSize(), Arrangement.Center) {
    val e = f.now
    Hands { Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(if (e.mute) Ic.mute else Ic.volume, if (e.mute) tr("با صدا", "Sound on") else tr("بی‌صدا", "Mute"), active = e.mute) { f.set(f.now.copy(mute = !f.now.mute)) }
        Slide(if (e.mute) 0f else e.volume, { f.begin(); f.live(f.now.copy(volume = (it * 100).roundToInt() / 100f, mute = false)) }, Modifier.weight(1f), 0f..2f, 1f, tr("بلندی صدا", "Volume"), onDone = f::end)
        Box(Modifier.width(56.dp), Alignment.CenterEnd) { Rolling(Fmt.percent((e.gain * 100).roundToInt()), style = T.strong, color = C.dim) }
    } }
}
