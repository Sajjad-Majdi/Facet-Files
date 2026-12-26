package com.sm.ganjeh.gallery

import android.graphics.Bitmap
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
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
import androidx.media3.common.Tracks
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SpeedChangeEffect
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
import com.sm.ganjeh.core.LiftProcessor
import com.sm.ganjeh.core.Lifter
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.OpState
import com.sm.ganjeh.core.renderers
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Ask
import com.sm.ganjeh.design.Bar
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Chip
import com.sm.ganjeh.design.FitTxt
import com.sm.ganjeh.design.HandRow
import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Over
import com.sm.ganjeh.design.Reads
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.Slide
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Tabs
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.lightPool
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

/** Save always writes a new MP4 beside the original. */
@OptIn(UnstableApi::class)
@Composable
internal fun VideoEditor(pic: Pic, onClose: () -> Unit, onSaved: (Pic) -> Unit) = Over {
    val p = C
    com.sm.ganjeh.design.Sides(p.bg)
    val scope = rememberCoroutineScope()
    val whole = pic.dur.toLong().coerceAtLeast(1)
    var take by remember { mutableStateOf(Take(0, whole)) }
    var tool by remember { mutableIntStateOf(0) }
    var hasAudio by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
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
    // ExoPlayer.volume stops at 1. Use the same PCM gain and limiter as the video player, also for export.
    val lift = remember { Lifter() }
    val player = remember {
        ExoPlayer.Builder(Core.app, renderers(lift)).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(M3.USAGE_MEDIA).setContentType(M3.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            setSeekParameters(SeekParameters.EXACT)
            setMediaItem(MediaItem.fromUri(Uri.fromFile(File(pic.path))))
            repeatMode = Player.REPEAT_MODE_ONE
            addListener(object : Player.Listener {
                override fun onPlayWhenReadyChanged(w: Boolean, reason: Int) { on = w }
                override fun onTracksChanged(tracks: Tracks) { hasAudio = tracks.containsType(M3.TRACK_TYPE_AUDIO) }
                override fun onVideoSizeChanged(v: androidx.media3.common.VideoSize) {
                    if (v.width > 0 && v.height > 0) {
                        val size = IntSize(max(1, (v.width * v.pixelWidthHeightRatio).roundToInt()), v.height)
                        if (size != seen && take.ratio > 0f) take = take.withRatio(take.ratio, size)
                        seen = size
                    }
                }
                override fun onPlaybackStateChanged(s: Int) {
                    if (s != Player.STATE_READY) return
                    ready = true
                    if (duration > 0 && duration != length) {
                        if (take.to == length || take.to > duration) take = take.copy(from = take.from.coerceAtMost(duration - min(500L, duration)), to = duration)
                        length = duration
                    }
                }
            })
            prepare()
            playWhenReady = true
        }
    }
    val released = remember { booleanArrayOf(false) }
    DisposableEffect(Unit) { onDispose { released[0] = true; writer[0]?.cancel(); player.release() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.pause() }
    LaunchedEffect(take.speed) { player.setPlaybackSpeed(take.speed) }
    LaunchedEffect(take.gain) {
        lift.gain = take.gain
        player.volume = if (take.gain == 0f) 0f else 1f
    }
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
    val changed = take.changed(length, seen)
    fun leave() { if (saving) return; if (changed) ask = true else onClose() }
    fun stop() { writer[0]?.cancel(); writer[0] = null; saving = false }
    BackHandler { if (saving) stop() else leave() }

    fun save() {
        if (saving || !ready || !changed) return
        player.pause()
        saving = true
        done = 0f
        val dir = pic.dir
        val folder = File(Core.app.cacheDir, "edited").apply { mkdirs() }
        folder.listFiles()?.forEach { it.delete() }
        val out = File(folder, Render.freeName(pic.name.substringBeforeLast('.').ifEmpty { "video" } + ".mp4", dir))
        val wanted = take
        val source = seen
        val size = wanted.output(source)
        val audio = hasAudio && !wanted.mute
        val fullLength = length
        fun keep() = scope.launch {
            val saved = try {
                val since = System.currentTimeMillis() / 1000 * 1000 - 1000
                val end = FileOps.copy(listOf(out.path), dir).tell(quiet = true).await()
                if (end !is OpState.Done || end.summary.failedCount > 0) null else {
                    val path = end.summary.results.firstOrNull() ?: "$dir/${out.name}"
                    withTimeoutOrNull(3000) { Index.pics.filterNotNull().map { l -> l.find { it.path == path && it.modified >= since } }.filterNotNull().first() }
                        ?: Pic(0, dir, File(path).name, pic.time, File(path).lastModified() / 1000 * 1000, File(path).length(), size.width, size.height,
                            wanted.duration.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), false)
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
                            .apply { if (wanted.to < fullLength) setEndPositionMs(wanted.to) }.build())
                        .build(),
                ).setRemoveAudio(!audio).setEffects(effects(wanted, source, audio)).apply {
                    // Transformer pairs its speed processor with audio-clocked video timestamps.
                    if (audio && wanted.speed != 1f) setSpeed(object : SpeedProvider {
                        override fun getSpeed(timeUs: Long) = wanted.speed
                        override fun getNextSpeedChangeTimeUs(timeUs: Long) = M3.TIME_UNSET
                    })
                }.build()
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

    BoxWithConstraints(
        Modifier.fillMaxSize().lightPool(p) { .5f }
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } }.statusBarsPadding().navigationBarsPadding(),
    ) {
        val head: @Composable () -> Unit = {
            HandRow(
                Modifier.fillMaxWidth().height(54.dp).padding(start = 4.dp, end = 10.dp),
                left = { IconBtn(Ic.close, tr("بستن", "Close")) { if (saving) stop() else leave() } },
                hand = { Btn(tr("ذخیره", "Save"), ::save, enabled = ready && changed && !saving, busy = saving) },
            ) {}
        }
        val picture: @Composable (Modifier) -> Unit = { m ->
            Picture(player, released, seen, take, m, tool == 0 && !saving, on || saving) { take = take.copy(window = it) }
        }
        val tools: @Composable () -> Unit = {
            if (saving) Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                Txt(tr("در حال ساختن ویدیو… ", "Writing the video… ") + Fmt.percent((done * 100).toInt()), style = T.strong, color = p.text)
                Bar(done, height = 6.dp)
                Btn(tr("توقف", "Stop"), ::stop, kind = BtnKind.SOFT)
            } else Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                Hands {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Txt(trimTime(take.from), style = T.small, color = p.dim, ltr = true)
                        Rolling(trimTime(take.duration), style = T.strong, color = p.text)
                        Txt(trimTime(take.to), style = T.small, color = p.dim, ltr = true)
                    }
                    Line(strip, length, take.from, take.to, at, Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                        onHold = { h -> held = h; if (h) { ran = player.playWhenReady; player.pause() } else if (ran && !saving && !released[0]) player.play() },
                    ) { from, to, where ->
                        take = take.copy(from = from, to = to)
                        at = where
                        player.seekTo(where)
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconBtn(if (on) Ic.pause else Ic.play, if (on) tr("مکث", "Pause") else tr("پخش", "Play"), filled = true) {
                            if (on) player.pause() else player.play()
                        }
                        Reads {
                            Tabs(listOf(tr("برش", "Trim"), tr("سرعت و صدا", "Speed & audio"), tr("نور و رنگ", "Colour"), tr("کیفیت", "Quality")),
                                tool, Modifier.weight(1f)) { tool = it }
                        }
                    }
                }
                AnimatedContent(tool, Modifier.fillMaxWidth().height(124.dp), {
                    (fadeIn(M.slowFade) + slideInVertically(M.place) { it / 6 }).togetherWith(fadeOut(M.fade))
                }, label = "") { tab ->
                    VideoTools(tab, take, length, seen, hasAudio, { take = it }) {
                        take = Take(0, length)
                        at = 0
                        player.seekTo(0)
                    }
                }
            }
        }
        // In landscape the picture keeps the full height, like the photo editor.
        val side = minOf(maxWidth * .49f, 400.dp)
        if (maxWidth > maxHeight) Hands { Row(Modifier.fillMaxSize()) {
            picture(Modifier.weight(1f).fillMaxHeight())
            Column(Modifier.width(side).fillMaxHeight().verticalScroll(rememberScrollState())) { Reads { head(); tools() } }
        } } else Column(Modifier.fillMaxSize()) {
            head()
            picture(Modifier.weight(1f).fillMaxWidth())
            tools()
        }
    }
    if (ask) Ask(tr("تغییرها کنار گذاشته شود؟", "Discard the changes?"), tr("کنار گذاشتن", "Discard"), { ask = false }) { onClose() }
}

private const val FRAMES = 8

private fun trimTime(ms: Long) = Fmt.time(ms) + tr("٫", ".") + Fmt.digits((ms / 100 % 10).toString())

private val VIDEO_RATIOS = listOf(1 to 1, 4 to 3, 3 to 4, 16 to 9, 9 to 16)
private val VIDEO_SPEEDS = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)

@Composable
private fun Choices(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content,
)

@Composable
private fun VideoTools(tab: Int, take: Take, length: Long, source: IntSize, hasAudio: Boolean, change: (Take) -> Unit, reset: () -> Unit) =
    Column(Modifier.fillMaxSize(), Arrangement.SpaceEvenly) {
        when (tab) {
            0 -> {
                Choices {
                    Chip(tr("آزاد", "Free"), on = take.ratio == 0f) { change(take.withRatio(0f, source)) }
                    for ((a, b) in VIDEO_RATIOS) {
                        val q = a.toFloat() / b
                        Chip(Fmt.digits("$a:$b"), on = abs(take.ratio - q) < .001f) { change(take.withRatio(q, source)) }
                    }
                }
                Hands { Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(Ic.flipV, tr("قرینهٔ افقی", "Mirror horizontally"), active = take.flip) { change(take.mirror()) }
                    IconBtn(Ic.rotateCw, Fmt.digits(tr("چرخش 90 درجه", "Rotate 90°"))) { change(take.turn()) }
                    Spacer(Modifier.weight(1f))
                    Btn(tr("بازنشانی کادر", "Reset frame"), { change(take.resetTransform()) }, icon = Ic.restore, kind = BtnKind.PLAIN,
                        enabled = take.transformed || take.ratio != 0f)
                } }
            }
            1 -> {
                Choices {
                    for (s in VIDEO_SPEEDS) {
                        val number = s.toString().removeSuffix(".0").replace(".", tr("٫", "."))
                        Chip(Fmt.digits("$number×"), on = take.speed == s) { change(take.copy(speed = s)) }
                    }
                }
                if (!hasAudio) Txt(tr("این ویدیو صدا ندارد", "This video has no audio"), Modifier.padding(horizontal = 18.dp), T.small, C.dim)
                else Hands { Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(if (take.mute) Ic.mute else Ic.volume, if (take.mute) tr("وصل صدا", "Unmute") else tr("قطع صدا", "Mute"), active = take.mute) {
                        change(take.copy(mute = !take.mute))
                    }
                    Slide(take.volume, { change(take.copy(volume = (it * 100).roundToInt() / 100f, mute = false)) },
                        Modifier.weight(1f), 0f..2f, 1f, tr("بلندی صدا", "Volume"))
                    Box(Modifier.width(56.dp), Alignment.CenterEnd) { Rolling(Fmt.percent((take.gain * 100).roundToInt()), style = T.strong, color = C.dim) }
                } }
            }
            2 -> ColourTools(take.colour) { change(take.copy(colour = it)) }
            else -> {
                Choices {
                    Chip(tr("اصلی", "Original"), on = take.cap == 0) { change(take.copy(cap = 0)) }
                    for (h in listOf(1080, 720, 480)) Chip(Fmt.digits("${h}p"), on = take.cap == h) { change(take.copy(cap = h)) }
                }
                val output = take.output(source)
                HandRow(Modifier.fillMaxWidth().padding(horizontal = 14.dp), hand = {
                    Btn(tr("بازنشانی همه", "Reset all"), reset, icon = Ic.restore, kind = BtnKind.PLAIN,
                        enabled = take != Take(0, length))
                }) {
                    Hands { FitTxt(Fmt.digits("${output.width} × ${output.height}"), style = T.strong, color = C.dim) }
                }
            }
        }
    }

/** One shared slider leaves room for the preview and the always-visible trim strip. */
@Composable
private fun ColourTools(colour: VideoColour, change: (VideoColour) -> Unit) {
    var knob by remember { mutableIntStateOf(0) }
    Choices {
        for (look in VideoLook.entries) Chip(tr(look.fa, look.en), on = colour.look == look) {
            change(if (look == VideoLook.ORIGINAL) VideoColour() else colour.copy(look = look))
        }
    }
    val labels = listOf(tr("روشنایی", "Brightness"), tr("کنتراست", "Contrast"), tr("اشباع رنگ", "Saturation"))
    val value = when (knob) { 0 -> colour.brightness; 1 -> colour.contrast; else -> colour.saturation }
    Choices {
        labels.forEachIndexed { i, label -> Chip(label, on = knob == i) { knob = i } }
    }
    Hands { Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Slide(value, {
            val v = (it * 100).roundToInt() / 100f
            change(when (knob) { 0 -> colour.copy(brightness = v); 1 -> colour.copy(contrast = v); else -> colour.copy(saturation = v) })
        }, Modifier.weight(1f), -1f..1f, 0f, labels[knob])
        Box(Modifier.width(44.dp), Alignment.CenterEnd) { Rolling(Fmt.num((value * 100).roundToInt()), style = T.strong, color = C.dim) }
    } }
}

/** Each export attempt gets fresh processors, including the HDR fallback. */
@OptIn(UnstableApi::class)
private fun effects(t: Take, source: IntSize, audio: Boolean): Effects {
    val processors = if (audio && t.gain != 1f) listOf(LiftProcessor(Lifter().apply { gain = t.gain; reset() })) else emptyList()
    val video = buildList<Effect> {
        // There is no audio clock for a muted or silent video.
        if (!audio && t.speed != 1f) add(SpeedChangeEffect(t.speed))
        if (t.turns != 0) add(ScaleAndRotateTransformation.Builder().setRotationDegrees(360f - 90f * t.turns).build())
        if (t.flip) add(ScaleAndRotateTransformation.Builder().setScale(-1f, 1f).build())
        if (!t.window.whole) add(Crop(t.window.l * 2 - 1, t.window.r * 2 - 1, 1 - t.window.b * 2, 1 - t.window.t * 2))
        if (t.colour != VideoColour()) {
            val matrix = t.colour.glMatrix()
            add(object : RgbMatrix {
                override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean) = matrix
            })
        }
        if (t.cap in 1 until t.cropped(source).height) add(Presentation.createForHeight(t.cap))
    }
    return Effects(processors, video)
}

/** Change the actual video layer, not a bitmap or the crop handles above it. */
private fun TextureView.applyColour(filter: ColorMatrixColorFilter?) {
    if (Build.VERSION.SDK_INT >= 31) setRenderEffect(filter?.let { RenderEffect.createColorFilterEffect(it) })
    else setLayerPaint(filter?.let { Paint().apply { colorFilter = it } })
}

/** Show the whole frame while cropping, then enlarge just the selected area. */
@Composable
private fun Picture(player: ExoPlayer, released: BooleanArray, seen: IntSize, take: Take, modifier: Modifier, cutting: Boolean, awake: Boolean, onWindow: (Window) -> Unit) {
    val p = C
    val filter = remember(take.colour) { if (take.colour == VideoColour()) null else ColorMatrixColorFilter(take.colour.matrix()) }
    val frame by animateFloatAsState(if (cutting) 1f else 0f, M.slowFade, label = "")
    val mirror by animateFloatAsState(if (take.flip) -1f else 1f, M.settle(), label = "")
    val angle = remember { Animatable(take.turns * 90f) }
    LaunchedEffect(take.turns) {
        // Cross 360° by the short path, also when the picture is mirrored.
        val delta = ((take.turns * 90f - angle.value) % 360f + 540f) % 360f - 180f
        angle.animateTo(angle.value + delta, M.settle())
    }
    val window = take.window
    BoxWithConstraints(modifier.clipToBounds(), Alignment.Center) {
        val roomWidth = maxWidth - 44.dp
        val roomHeight = maxHeight - 44.dp
        if (roomWidth <= 0.dp || roomHeight <= 0.dp || seen.width <= 0 || seen.height <= 0) return@BoxWithConstraints
        val side = take.turns % 2 == 1
        val wide = take.aspect(seen)
        val w = minOf(roomWidth, roomHeight * wide)
        val h = w / wide
        if (w <= 0.dp || h <= 0.dp) return@BoxWithConstraints
        val reveal = 1f - frame
        val zoom = 1f + (min(maxWidth / (w * window.width), maxHeight / (h * window.height)) - 1f) * reveal
        val viewWidth = w * zoom * (frame + reveal * window.width)
        val viewHeight = h * zoom * (frame + reveal * window.height)
        Box(Modifier.requiredSize(viewWidth, viewHeight).clipToBounds(), Alignment.Center) {
            // Outer layer mirrors in screen coordinates, after the inner layer turns the source.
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
                Modifier.requiredSize(if (side) h else w, if (side) w else h).graphicsLayer {
                    scaleX = mirror * zoom
                    scaleY = zoom
                    translationX = (1f - window.l - window.r) * w.toPx() * zoom * reveal / 2
                    translationY = (1f - window.t - window.b) * h.toPx() * zoom * reveal / 2
                }.graphicsLayer { rotationZ = angle.value },
                update = { view ->
                    view.keepScreenOn = awake
                    if (view.tag !== filter) { view.applyColour(filter); view.tag = filter }
                },
            )
        }
        if (frame <= 0f) return@BoxWithConstraints
        val now by rememberUpdatedState(window)
        val change by rememberUpdatedState(onWindow)
        var dragging by remember { mutableStateOf(false) }
        val motion = if (dragging) snap<Float>() else M.settle(.0005f)
        val left by animateFloatAsState(window.l, motion, label = "")
        val right by animateFloatAsState(window.r, motion, label = "")
        val top by animateFloatAsState(window.t, motion, label = "")
        val bottom by animateFloatAsState(window.b, motion, label = "")
        // a little larger than the picture: a corner is taken from outside as well
        Spacer(
            Modifier.requiredSize(w + 44.dp, h + 44.dp).graphicsLayer { alpha = frame }.semantics { contentDescription = tr("کادر برش", "Crop frame") }
                .pointerInput(cutting, take.ratio, wide) {
                    if (!cutting) return@pointerInput
                    awaitEachGesture {
                        val d = awaitFirstDown()
                        d.consume()
                        val pad = 22.dp.toPx()
                        val iw = size.width - 2 * pad
                        val ih = size.height - 2 * pad
                        if (iw <= 0f || ih <= 0f) return@awaitEachGesture
                        val near = 30.dp.toPx()
                        val l = pad + now.l * iw
                        val r = pad + now.r * iw
                        val t = pad + now.t * ih
                        val b = pad + now.b * ih
                        val o = d.position
                        if (o.x !in l - near..r + near || o.y !in t - near..b + near) return@awaitEachGesture
                        val x = if (abs(o.x - l) < near && abs(o.x - l) <= abs(o.x - r)) -1 else if (abs(o.x - r) < near) 1 else 0
                        val y = if (abs(o.y - t) < near && abs(o.y - t) <= abs(o.y - b)) -1 else if (abs(o.y - b) < near) 1 else 0
                        var current = now
                        dragging = true
                        try {
                            while (true) {
                                val e = awaitPointerEvent()
                                val c = e.changes.find { it.id == d.id } ?: break
                                if (!c.pressed) break
                                val m = c.positionChange()
                                c.consume()
                                current = if (x == 0 && y == 0) current.moved(m.x / iw, m.y / ih)
                                    else current.pulled(x, y, m.x / iw, m.y / ih, take.ratio / wide)
                                change(current)
                            }
                        } finally { dragging = false }
                    }
                }
                .drawBehind {
                    val pad = 22.dp.toPx()
                    val iw = size.width - 2 * pad
                    val ih = size.height - 2 * pad
                    if (iw <= 0f || ih <= 0f) return@drawBehind
                    val l = pad + left * iw
                    val r = pad + right * iw
                    val t = pad + top * ih
                    val b = pad + bottom * ih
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
