package com.sm.ganjeh.gallery

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C as M3
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.OpState
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Ask
import com.sm.ganjeh.design.Bar
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.HandRow
import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.Over
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.tell
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.Dispatchers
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

/** The part of the picture that stays, in shares of the picture as it is seen. */
internal data class Window(val l: Float = 0f, val t: Float = 0f, val r: Float = 1f, val b: Float = 1f) {
    val whole get() = l <= .001f && t <= .001f && r >= .999f && b >= .999f

    /** the same part after a quarter turn to the right */
    fun turned() = Window(1f - b, l, 1f - t, r)

    /** the side or corner that moves ([x], [y]: -1 = left or top, 1 = right or bottom, 0 = stays) by shares of the picture */
    fun pulled(x: Int, y: Int, dx: Float, dy: Float) = Window(
        if (x < 0) (l + dx).coerceIn(0f, r - LEAST) else l, if (y < 0) (t + dy).coerceIn(0f, b - LEAST) else t,
        if (x > 0) (r + dx).coerceIn(l + LEAST, 1f) else r, if (y > 0) (b + dy).coerceIn(t + LEAST, 1f) else b,
    )

    companion object { const val LEAST = .15f }
}

/** What is wanted of the video: the time from [from] to [to], [turns] quarter turns to the right, the [window] of it, with or without sound. */
internal data class Take(val from: Long, val to: Long, val turns: Int = 0, val window: Window = Window(), val mute: Boolean = false)

/**
 * Changes a video: the two ends of the line cut off its start and end, the corners of the frame crop it, a key turns it and one takes
 * the sound away. It is always saved as a new file beside the original. [onSaved] gets that file.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun VideoEditor(pic: Pic, onClose: () -> Unit, onSaved: (Pic) -> Unit) = Over {
    val p = C
    com.sm.ganjeh.design.Sides(p.bg)
    val scope = rememberCoroutineScope()
    val whole = pic.dur.toLong().coerceAtLeast(1)
    var take by remember { mutableStateOf(Take(0, whole)) }
    var length by remember { mutableLongStateOf(whole) }
    var at by remember { mutableLongStateOf(0) }
    var on by remember { mutableStateOf(true) }
    var held by remember { mutableStateOf(false) }
    var seen by remember { mutableStateOf(IntSize(max(1, pic.w), max(1, pic.h))) }
    var saving by remember { mutableStateOf(false) }
    var done by remember { mutableFloatStateOf(0f) }
    var ask by remember { mutableStateOf(false) }
    // whether it ran when a finger came to the line
    var ran by remember { mutableStateOf(true) }
    val writer = remember { arrayOfNulls<Transformer>(1) }
    val player = remember {
        ExoPlayer.Builder(Core.app).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(M3.USAGE_MEDIA).setContentType(M3.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            setSeekParameters(SeekParameters.EXACT)
            setMediaItem(MediaItem.fromUri(Uri.fromFile(File(pic.path))))
            repeatMode = Player.REPEAT_MODE_ONE
            addListener(object : Player.Listener {
                override fun onPlayWhenReadyChanged(w: Boolean, reason: Int) { on = w }
                override fun onVideoSizeChanged(v: androidx.media3.common.VideoSize) {
                    if (v.width > 0 && v.height > 0) seen = IntSize((v.width * v.pixelWidthHeightRatio).roundToInt(), v.height)
                }
                override fun onPlaybackStateChanged(s: Int) { if (s == Player.STATE_READY && duration > 0 && duration != length) {
                    if (take.to == length || take.to > duration) take = take.copy(from = take.from.coerceAtMost(duration), to = duration)
                    length = duration
                } }
            })
            prepare()
            playWhenReady = true
        }
    }
    val released = remember { booleanArrayOf(false) }
    DisposableEffect(Unit) { onDispose { released[0] = true; writer[0]?.cancel(); player.release() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.pause() }
    LaunchedEffect(take.mute) { player.volume = if (take.mute) 0f else 1f }
    // only the part that stays is played, round and round
    LaunchedEffect(on) {
        while (on) {
            val t = player.currentPosition
            if (!held && (t >= take.to || t < take.from - 250)) player.seekTo(take.from) else if (!held) at = t
            delay(40)
        }
    }
    // the small pictures under the line
    val strip by produceState(emptyList<Bitmap>()) {
        withContext(Dispatchers.IO) {
            runCatching {
                MediaMetadataRetriever().use { r ->
                    r.setDataSource(pic.path)
                    val span = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 } ?: whole
                    val got = ArrayList<Bitmap>()
                    for (i in 0 until FRAMES) {
                        r.getScaledFrameAtTime(span * 1000 * (2 * i + 1) / (2 * FRAMES), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160)?.let(got::add)
                        value = got.toList()
                    }
                }
            }.onFailure { warn("video strip", it) }
        }
    }
    val changed = take.from > 0 || take.to < length || take.turns != 0 || !take.window.whole || take.mute
    fun leave() { if (saving) return; if (changed) ask = true else onClose() }
    fun stop() { writer[0]?.cancel(); writer[0] = null; saving = false }
    BackHandler { if (saving) stop() else leave() }

    fun save() {
        player.pause()
        saving = true
        done = 0f
        val dir = pic.dir
        val folder = File(Core.app.cacheDir, "edited").apply { mkdirs() }
        folder.listFiles()?.forEach { it.delete() }
        val out = File(folder, Render.freeName(pic.name.substringBeforeLast('.').ifEmpty { "video" } + ".mp4", dir))
        val wanted = take
        fun keep() = scope.launch {
            val saved = try {
                val since = System.currentTimeMillis() / 1000 * 1000 - 1000
                val end = FileOps.copy(listOf(out.path), dir).tell(quiet = true).await()
                if (end !is OpState.Done || end.summary.failedCount > 0) null else {
                    val path = end.summary.results.firstOrNull() ?: "$dir/${out.name}"
                    withTimeoutOrNull(3000) { Index.pics.filterNotNull().map { l -> l.find { it.path == path && it.modified >= since } }.filterNotNull().first() }
                        ?: Pic(0, dir, File(path).name, pic.time, File(path).lastModified() / 1000 * 1000, File(path).length(), pic.w, pic.h, (wanted.to - wanted.from).toInt(), false)
                }
            } finally { out.delete() }
            saving = false
            if (saved != null) { onSaved(saved); onClose() } else Toaster.show(tr("ذخیره نشد", "It could not be saved"), danger = true)
        }
        // an HDR film that the phone cannot write again as it is gets a second try in ordinary colours
        fun write(plain: Boolean) {
            val t = Transformer.Builder(Core.app).addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, result: ExportResult) { writer[0] = null; keep() }
                override fun onError(composition: Composition, result: ExportResult, e: ExportException) {
                    warn("video save", e)
                    writer[0] = null
                    if (!plain) write(true) else { saving = false; out.delete(); Toaster.show(tr("ذخیره نشد", "It could not be saved"), danger = true) }
                }
            }).build()
            writer[0] = t
            out.delete()
            try {
                val item = EditedMediaItem.Builder(
                    MediaItem.Builder().setUri(Uri.fromFile(File(pic.path)))
                        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(wanted.from)
                            .apply { if (wanted.to < length) setEndPositionMs(wanted.to) }.build())
                        .build(),
                ).setRemoveAudio(wanted.mute).setEffects(Effects(emptyList(), effects(wanted))).build()
                val all = Composition.Builder(EditedMediaItemSequence.Builder(item).build())
                if (plain) all.setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                t.start(all.build(), out.path)
            } catch (e: Exception) {
                warn("video save", e)
                writer[0] = null
                saving = false
                Toaster.show(tr("ذخیره نشد", "It could not be saved"), danger = true)
            }
        }
        write(false)
    }
    LaunchedEffect(saving) {
        val h = ProgressHolder()
        while (saving) {
            writer[0]?.let { if (it.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE) done = h.progress / 100f }
            delay(200)
        }
    }

    Column(
        Modifier.fillMaxSize().drawBehind { drawRect(p.bg) }
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } }.statusBarsPadding().navigationBarsPadding(),
    ) {
        HandRow(
            Modifier.fillMaxWidth().height(56.dp).padding(start = 4.dp, end = 10.dp),
            left = { IconBtn(Ic.close, tr("بستن", "Close")) { if (saving) stop() else leave() } },
            hand = { Btn(tr("ذخیره", "Save"), ::save, enabled = changed && !saving, busy = saving) },
        ) {}
        Picture(player, released, seen, take.turns, take.window, Modifier.weight(1f).fillMaxWidth(), saving, on || saving) { take = take.copy(window = it) }
        if (saving) Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            Txt(tr("در حال ساختن ویدیو… ", "Writing the video… ") + Fmt.num((done * 100).toInt()) + tr("٪", "%"), style = T.strong)
            Bar(done, height = 6.dp)
            Btn(tr("توقف", "Stop"), ::stop, kind = BtnKind.SOFT)
        } else Hands {
            Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.SpaceBetween) {
                    Txt(Fmt.time(take.from), style = T.small, color = p.dim)
                    Txt(Fmt.time(take.to - take.from), style = T.strong)
                    Txt(Fmt.time(take.to), style = T.small, color = p.dim)
                }
                Line(strip, length, take.from, take.to, at, Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                    onHold = { h -> held = h; if (h) { ran = player.playWhenReady; player.pause() } else if (ran) player.play() },
                ) { from, to, where ->
                    take = take.copy(from = from, to = to)
                    at = where
                    player.seekTo(where)
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.SpaceEvenly) {
                    IconBtn(if (on) Ic.pause else Ic.play, if (on) tr("مکث", "Pause") else tr("پخش", "Play"), filled = true) { if (on) player.pause() else player.play() }
                    IconBtn(if (take.mute) Ic.mute else Ic.volume, if (take.mute) tr("بی‌صدا", "Muted") else tr("صدا دارد", "With sound"), active = take.mute) { take = take.copy(mute = !take.mute) }
                    IconBtn(Ic.rotateCw, tr("چرخش", "Turn")) { take = take.copy(turns = (take.turns + 1) % 4, window = take.window.turned()) }
                }
            }
        }
    }
    if (ask) Ask(tr("تغییرها کنار گذاشته شود؟", "Discard the changes?"), tr("کنار گذاشتن", "Discard"), { ask = false }) { onClose() }
}

private const val FRAMES = 8

/** turn first, then the window: the window is in the picture as it is seen */
@OptIn(UnstableApi::class)
private fun effects(t: Take): List<Effect> = buildList {
    // the angle of Media3 runs against the clock
    if (t.turns != 0) add(ScaleAndRotateTransformation.Builder().setRotationDegrees(360f - 90f * t.turns).build())
    if (!t.window.whole) add(Crop(t.window.l * 2 - 1, t.window.r * 2 - 1, 1 - t.window.b * 2, 1 - t.window.t * 2))
}

/** The running video, turned as wanted, with the frame that crops it. */
@Composable
private fun Picture(player: ExoPlayer, released: BooleanArray, seen: IntSize, turns: Int, window: Window, modifier: Modifier, locked: Boolean, awake: Boolean, onWindow: (Window) -> Unit) {
    val p = C
    val surface = remember { arrayOfNulls<Surface>(1) }
    BoxWithConstraints(modifier.padding(22.dp), Alignment.Center) {
        if (maxWidth <= 0.dp || maxHeight <= 0.dp) return@BoxWithConstraints
        val side = turns % 2 == 1
        val wide = if (side) seen.height.toFloat() / seen.width else seen.width.toFloat() / seen.height
        val w = if (maxWidth / maxHeight > wide) maxHeight * wide else maxWidth
        val h = if (maxWidth / maxHeight > wide) maxHeight else maxWidth / wide
        AndroidView(
            { ctx ->
                TextureView(ctx).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(t: SurfaceTexture, width: Int, height: Int) { if (!released[0]) surface[0] = Surface(t).also(player::setVideoSurface) }
                        override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, width: Int, height: Int) = Unit
                        override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { if (!released[0]) player.setVideoSurface(null); surface[0]?.release(); surface[0] = null; return true }
                        override fun onSurfaceTextureUpdated(t: SurfaceTexture) = Unit
                    }
                }
            },
            Modifier.requiredSize(if (side) h else w, if (side) w else h).graphicsLayer { rotationZ = 90f * turns },
            update = { it.keepScreenOn = awake },
        )
        val now by androidx.compose.runtime.rememberUpdatedState(window)
        val change by androidx.compose.runtime.rememberUpdatedState(onWindow)
        val off by androidx.compose.runtime.rememberUpdatedState(locked)
        // a little larger than the picture: a corner is taken from outside as well
        Spacer(
            Modifier.requiredSize(w + 44.dp, h + 44.dp).semantics { contentDescription = tr("کادر برش", "Crop frame") }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val d = awaitFirstDown()
                        d.consume()
                        if (off) return@awaitEachGesture
                        val pad = 22.dp.toPx()
                        val iw = size.width - 2 * pad
                        val ih = size.height - 2 * pad
                        val near = 30.dp.toPx()
                        val l = pad + now.l * iw
                        val r = pad + now.r * iw
                        val t = pad + now.t * ih
                        val b = pad + now.b * ih
                        val o = d.position
                        val x = if (abs(o.x - l) < near && abs(o.x - l) <= abs(o.x - r)) -1 else if (abs(o.x - r) < near) 1 else 0
                        val y = if (abs(o.y - t) < near && abs(o.y - t) <= abs(o.y - b)) -1 else if (abs(o.y - b) < near) 1 else 0
                        while (true) {
                            val e = awaitPointerEvent()
                            val c = e.changes.find { it.id == d.id } ?: break
                            if (!c.pressed) break
                            val m = c.positionChange()
                            c.consume()
                            if (x != 0 || y != 0) change(now.pulled(x, y, m.x / iw, m.y / ih))
                        }
                    }
                }
                .drawBehind {
                    val pad = 22.dp.toPx()
                    val iw = size.width - 2 * pad
                    val ih = size.height - 2 * pad
                    val l = pad + window.l * iw
                    val r = pad + window.r * iw
                    val t = pad + window.t * ih
                    val b = pad + window.b * ih
                    val veil = p.bg.copy(alpha = .65f)
                    drawRect(veil, Offset(pad, pad), Size(iw, max(0f, t - pad)))
                    drawRect(veil, Offset(pad, b), Size(iw, max(0f, pad + ih - b)))
                    drawRect(veil, Offset(pad, t), Size(max(0f, l - pad), b - t))
                    drawRect(veil, Offset(r, t), Size(max(0f, pad + iw - r), b - t))
                    drawRect(p.text.copy(alpha = .8f), Offset(l, t), Size(r - l, b - t), style = Stroke(1.2.dp.toPx()))
                    val a = min(18.dp.toPx(), min(r - l, b - t) * .3f)
                    val thick = 3.4.dp.toPx()
                    for (i in 0..3) {
                        val cx = if (i and 1 == 0) l else r
                        val cy = if (i and 2 == 0) t else b
                        drawLine(p.accent, Offset(cx, cy), Offset(cx + if (i and 1 == 0) a else -a, cy), thick, StrokeCap.Round)
                        drawLine(p.accent, Offset(cx, cy), Offset(cx, cy + if (i and 2 == 0) a else -a), thick, StrokeCap.Round)
                    }
                },
        )
    }
}

/**
 * The time of the video as a row of its pictures, left to right in every language. The handle at each end moves that end of the part
 * that stays; a finger between them looks around. [onMove] gets the two ends and the place that is to be shown.
 */
@Composable
private fun Line(strip: List<Bitmap>, length: Long, from: Long, to: Long, at: Long, modifier: Modifier, onHold: (Boolean) -> Unit, onMove: (Long, Long, Long) -> Unit) {
    val p = C
    val density = LocalDensity.current
    val handle = with(density) { 14.dp.toPx() }
    val a by androidx.compose.runtime.rememberUpdatedState(from)
    val b by androidx.compose.runtime.rememberUpdatedState(to)
    val all by androidx.compose.runtime.rememberUpdatedState(length)
    val move by androidx.compose.runtime.rememberUpdatedState(onMove)
    val hold by androidx.compose.runtime.rememberUpdatedState(onHold)
    Box(modifier) {
        Spacer(
            Modifier.fillMaxSize().semantics { contentDescription = tr("بازه‌ی ویدیو", "Part of the video") }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val d = awaitFirstDown()
                        d.consume()
                        val wide = size.width - 2 * handle
                        if (wide <= 0f || all <= 0L) return@awaitEachGesture
                        fun time(x: Float) = ((x - handle) / wide * all).toLong().coerceIn(0, all)
                        val xa = handle + a.toFloat() / all * wide
                        val xb = handle + b.toFloat() / all * wide
                        val x0 = d.position.x
                        val near = 28.dp.toPx()
                        val which = if (abs(x0 - (xa - handle / 2)) < near && abs(x0 - xa) <= abs(x0 - xb)) -1 else if (abs(x0 - (xb + handle / 2)) < near) 1 else 0
                        val shift = if (which < 0) x0 - xa else if (which > 0) x0 - xb else 0f
                        val least = min(500L, all)
                        fun to(x: Float) {
                            val t = time(x - shift)
                            when {
                                which < 0 -> { val n = t.coerceAtMost(b - least).coerceAtLeast(0); move(n, b, n) }
                                which > 0 -> { val n = t.coerceAtLeast(a + least).coerceAtMost(all); move(a, n, n) }
                                else -> move(a, b, t.coerceIn(a, b))
                            }
                        }
                        hold(true)
                        try {
                            if (which == 0) to(x0)
                            while (true) {
                                val e = awaitPointerEvent()
                                val c = e.changes.find { it.id == d.id } ?: break
                                if (!c.pressed) break
                                c.consume()
                                to(c.position.x)
                            }
                        } finally { hold(false) }
                    }
                }
                .drawBehind {
                    val wide = size.width - 2 * handle
                    if (wide <= 0f || length <= 0L) return@drawBehind
                    val xa = handle + from.toFloat() / length * wide
                    val xb = handle + to.toFloat() / length * wide
                    drawRect(p.soft, Offset(handle, 0f), Size(wide, size.height))
                    val cell = wide / FRAMES
                    for ((i, s) in strip.withIndex()) {
                        val img = s.asImageBitmap()
                        // the middle of the picture fills its place
                        val k = max(cell / s.width, size.height / s.height)
                        val cw = (cell / k).roundToInt().coerceIn(1, s.width)
                        val ch = (size.height / k).roundToInt().coerceIn(1, s.height)
                        drawImage(img, IntOffset((s.width - cw) / 2, (s.height - ch) / 2), IntSize(cw, ch), IntOffset((handle + i * cell).roundToInt(), 0), IntSize(cell.roundToInt() + 1, size.height.roundToInt()))
                    }
                    val veil = p.bg.copy(alpha = .7f)
                    drawRect(veil, Offset(handle, 0f), Size(xa - handle, size.height))
                    drawRect(veil, Offset(xb, 0f), Size(handle + wide - xb, size.height))
                    val line = 2.5.dp.toPx()
                    drawRect(p.accent, Offset(xa, 0f), Size(xb - xa, line))
                    drawRect(p.accent, Offset(xa, size.height - line), Size(xb - xa, line))
                    val round = CornerRadius(6.dp.toPx())
                    for (x in listOf(xa - handle, xb)) {
                        drawRoundRect(p.accent, Offset(x, 0f), Size(handle, size.height), round)
                        drawLine(p.onAccent, Offset(x + handle / 2, size.height * .34f), Offset(x + handle / 2, size.height * .66f), 2.dp.toPx(), StrokeCap.Round)
                    }
                    val xc = handle + at.coerceIn(from, to).toFloat() / length * wide
                    clipRect(left = xa, right = xb) { drawLine(p.text, Offset(xc, 0f), Offset(xc, size.height), 2.dp.toPx()) }
                },
        )
    }
}
