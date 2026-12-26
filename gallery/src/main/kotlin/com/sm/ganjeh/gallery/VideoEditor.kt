package com.sm.ganjeh.gallery

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C as M3
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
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
import com.sm.ganjeh.core.Seeker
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
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Menu
import com.sm.ganjeh.design.Over
import com.sm.ganjeh.design.Reads
import com.sm.ganjeh.design.Ring
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.SeekWords
import com.sm.ganjeh.design.Sides
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.ToastStrip
import com.sm.ganjeh.design.Toaster
import androidx.compose.foundation.background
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val TRIM = 0
private const val FRAME = 1
private const val SPEED = 2
private const val SOUND = 3
private const val LIGHT = 4
private const val LOOK = 5

/** How far the saving is. A copy that is being put into its folder cannot be stopped any more. */
private enum class Saving { NO, WRITES, KEEPS }

/**
 * Changes a video; saving always writes a new MP4 beside the original. The picture is as large as it can be and is played, stopped and sought
 * by the finger on it. Under it the time line, then the one tool that is chosen, then the tools and the button that saves.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun VideoEditor(pic: Pic, onClose: () -> Unit, onSaved: (Pic) -> Unit) = Over {
    val p = C
    Sides(p.bg)
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(onClose)
    val come = remember { Animatable(0f) }
    LaunchedEffect(Unit) { come.animateTo(1f, M.settle()) }
    var leaving by remember { mutableStateOf(false) }
    fun leave() { if (!leaving) { leaving = true; scope.launch { come.animateTo(0f, M.settle()); done() } } }

    val f = remember { FilmWork(scope, pic.dur.toLong().coerceAtLeast(1), IntSize(max(1, pic.w), max(1, pic.h))) }
    var tool by remember { mutableIntStateOf(TRIM) }
    var hasAudio by remember { mutableStateOf(true) }
    var ready by remember { mutableStateOf(false) }
    var at by remember { mutableLongStateOf(0) }
    var on by remember { mutableStateOf(true) }
    var held by remember { mutableStateOf<Hold?>(null) }
    // where the film stood when the finger came, whether it ran, and where the finger is
    var origin by remember { mutableLongStateOf(0) }
    var ran by remember { mutableStateOf(true) }
    var finger by remember { mutableStateOf(Offset.Unspecified) }
    var plain by remember { mutableStateOf(false) }
    var taps by remember { mutableIntStateOf(0) }
    var fresh by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(Saving.NO) }
    var part by remember { mutableFloatStateOf(0f) }
    var ask by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<Rect?>(null) }
    val writer = remember { arrayOfNulls<Transformer>(1) }
    // the volume of the player stops at 1: the gain and the limiter of the film player, here and in the saved file
    val lift = remember { Lifter() }
    val player = remember {
        ExoPlayer.Builder(Core.app, renderers(lift)).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(M3.USAGE_MEDIA).setContentType(M3.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            setSeekParameters(SeekParameters.EXACT)
            setMediaItem(MediaItem.fromUri(Uri.fromFile(File(pic.path))))
            repeatMode = Player.REPEAT_MODE_ONE
            addListener(object : Player.Listener {
                override fun onPlayWhenReadyChanged(w: Boolean, reason: Int) { on = w }
                override fun onTracksChanged(tracks: Tracks) { if (!tracks.isEmpty) hasAudio = tracks.containsType(M3.TRACK_TYPE_AUDIO) }
                override fun onVideoSizeChanged(v: VideoSize) {
                    if (v.width > 0 && v.height > 0) f.measured(IntSize(max(1, (v.width * v.pixelWidthHeightRatio).roundToInt()), v.height))
                }
                override fun onPlaybackStateChanged(s: Int) { if (s == Player.STATE_READY) { ready = true; f.lasts(duration) } }
                override fun onPlayerError(e: PlaybackException) {
                    warn("video editor", e)
                    if (saving == Saving.NO) { Toaster.show(tr("این فایل باز نمی‌شود", "This file cannot be opened"), danger = true); leave() }
                }
            })
            prepare()
            playWhenReady = true
        }
    }
    val seeker = remember { Seeker(player) }
    val released = remember { booleanArrayOf(false) }
    DisposableEffect(Unit) { onDispose { released[0] = true; seeker.drop(); writer[0]?.cancel(); player.release() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.pause() }
    LaunchedEffect(f.now.speed) { player.setPlaybackSpeed(f.now.speed) }
    LaunchedEffect(f.now.gain) {
        lift.gain = f.now.gain
        player.volume = if (f.now.gain == 0f) 0f else 1f
    }
    // only the piece that stays is played, round and round
    LaunchedEffect(on) {
        while (on) {
            val ms = player.currentPosition
            if (held == null) { if (ms >= f.now.to || ms < f.now.from - 250) player.seekTo(f.now.from) else at = ms }
            if (f.length < 90_000) withFrameNanos { } else delay(100)
        }
    }
    LaunchedEffect(tool, saving) { f.crop(tool == FRAME && saving == Saving.NO) }
    LaunchedEffect(hasAudio) { if (!hasAudio && tool == SOUND) tool = TRIM }
    LaunchedEffect(taps) { if (taps > 0) { fresh = true; delay(650); fresh = false } }
    // the small pictures of the time line
    val strip by produceState(emptyList<Bitmap>()) {
        withContext(Dispatchers.IO) {
            runCatching {
                MediaMetadataRetriever().use { r ->
                    r.setDataSource(pic.path)
                    val span = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 } ?: f.length
                    val got = ArrayList<Bitmap>(FRAMES)
                    for (i in 0 until FRAMES) {
                        r.getScaledFrameAtTime(span * 1000 * (2 * i + 1) / (2 * FRAMES), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 220, 220)?.let(got::add)
                        value = got.toList()
                    }
                }
            }.onFailure { warn("video strip", it) }
        }
    }
    val changed = f.now.changed(f.length)
    val caps = f.now.caps(f.source)

    fun hold(what: Hold) {
        if (held != null) return
        ran = player.playWhenReady
        player.pause()
        origin = at
        if (what != Hold.PLACE) f.begin()
        held = what
    }
    fun show(ms: Long) {
        when (held) {
            Hold.START -> f.live(f.now.copy(from = ms))
            Hold.END -> f.live(f.now.copy(to = ms))
            else -> { }
        }
        at = ms
        seeker.to(ms.coerceIn(0, max(0, f.length - 1)))
    }
    fun drop() {
        val was = held ?: return
        held = null
        finger = Offset.Unspecified
        if (released[0]) return
        seeker.end(true)
        if (was != Hold.PLACE) f.end()
        // here the exact place counts; after a new end the last moment before it is played
        if (was == Hold.END && ran) at = max(f.now.from, f.now.to - 1500)
        player.seekTo(at.coerceIn(0, max(0, f.length - 1)))
        if (ran && saving == Saving.NO) player.play()
    }
    /** A step may bring another piece: the place goes along. */
    fun stepped() { if (at !in f.now.from..f.now.to) { at = f.now.from; player.seekTo(at) } }
    val film = remember {
        object : OnFilm {
            override fun tap() { if (!ready || saving != Saving.NO) return; if (on) player.pause() else player.play(); taps++ }
            override fun seek(share: Float, spot: Offset) {
                // a second finger does not move the end that the first one holds
                if (saving != Saving.NO || held == Hold.START || held == Hold.END) return
                hold(Hold.PLACE)
                finger = spot
                val n = f.now
                show((origin + (share * min(n.to - n.from, 60_000L)).toLong()).coerceIn(n.from, n.to))
            }
            override fun seekEnd() { if (held == Hold.PLACE) drop() }
            override fun compare(on: Boolean) { plain = on }
        }
    }

    fun quit() { if (changed) ask = true else leave() }
    fun stop() { if (saving == Saving.WRITES) { writer[0]?.cancel(); writer[0] = null; saving = Saving.NO } }
    fun out() = when (saving) { Saving.NO -> quit(); Saving.WRITES -> stop(); Saving.KEEPS -> Unit }
    BackHandler { out() }

    fun save(cap: Int) {
        if (saving != Saving.NO || !ready) return
        player.pause()
        saving = Saving.WRITES
        part = 0f
        val dir = pic.dir
        val folder = File(Core.app.cacheDir, "edited").apply { mkdirs() }
        folder.listFiles()?.forEach { it.delete() }
        val out = File(folder, Render.freeName(pic.name.substringBeforeLast('.').ifEmpty { "video" } + ".mp4", dir))
        val wanted = f.now
        val source = f.source
        val size = wanted.output(source, cap)
        val audio = hasAudio && !wanted.mute
        val length = f.length
        fun failed() { saving = Saving.NO; out.delete(); Toaster.show(tr("ذخیره نشد", "It could not be saved"), danger = true) }
        fun keep() = scope.launch {
            saving = Saving.KEEPS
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
            if (saved != null) { onSaved(saved); leave() } else failed()
        }
        // an HDR film that the phone cannot write again as it is gets a second try in ordinary colours
        fun write(ordinary: Boolean) {
            val w = Transformer.Builder(Core.app).addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, result: ExportResult) { writer[0] = null; keep() }
                override fun onError(composition: Composition, result: ExportResult, e: ExportException) {
                    warn("video save", e)
                    writer[0] = null
                    if (ordinary) failed() else write(true)
                }
            }).build()
            writer[0] = w
            out.delete()
            try {
                val item = EditedMediaItem.Builder(
                    MediaItem.Builder().setUri(Uri.fromFile(File(pic.path)))
                        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(wanted.from)
                            .apply { if (wanted.to < length) setEndPositionMs(wanted.to) }.build())
                        .build(),
                ).setRemoveAudio(!audio).setEffects(effects(wanted, source, cap, audio)).apply {
                    // the writer pairs its own speed processor with the times of the pictures
                    if (audio && wanted.speed != 1f) setSpeed(object : SpeedProvider {
                        override fun getSpeed(timeUs: Long) = wanted.speed
                        override fun getNextSpeedChangeTimeUs(timeUs: Long) = M3.TIME_UNSET
                    })
                }.build()
                val all = Composition.Builder(EditedMediaItemSequence.Builder(item).build())
                if (ordinary) all.setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                w.start(all.build(), out.path)
            } catch (e: Exception) {
                warn("video save", e)
                writer[0] = null
                failed()
            }
        }
        write(false)
    }
    LaunchedEffect(saving) {
        val h = ProgressHolder()
        while (saving == Saving.WRITES) {
            writer[0]?.let { if (it.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE) part = h.progress / 100f }
            delay(200)
        }
        if (saving == Saving.KEEPS) part = 1f
    }

    val busy = saving != Saving.NO
    BoxWithConstraints(
        Modifier.fillMaxSize().graphicsLayer { alpha = come.value.coerceIn(0f, 1f); scaleX = .96f + .04f * come.value; scaleY = scaleX }.background(p.bg)
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } }.statusBarsPadding().navigationBarsPadding(),
    ) {
        val lies = maxWidth > maxHeight
        val beside = minOf(maxWidth * .49f, 400.dp)
        val head: @Composable () -> Unit = {
            EditHead(f.past.isNotEmpty() && !busy, f.future.isNotEmpty() && !busy, { f.back(); stepped() }, { f.forth(); stepped() }, ::out)
        }
        val picture: @Composable (Modifier) -> Unit = { m ->
            Box(m, Alignment.Center) {
                FilmBoard(
                    f, player, released, tool == FRAME && !busy, tool >= LIGHT && !busy, plain, ready, on,
                    // stopped: the sign stays, but not on a picture that is being cropped, sought or compared
                    ready && !busy && held == null && !plain && (fresh || !on && tool != FRAME), !lies, on || busy, film, Modifier.fillMaxSize(),
                )
                if (!ready) Late { Ring() }
                SeekWords(held == Hold.PLACE, origin, at) { if (finger != Offset.Unspecified) finger else Offset(f.areaW / 2, f.middle(f.view) + f.edge * 3) }
            }
        }
        val below: @Composable () -> Unit = {
            AnimatedContent(busy, Modifier.fillMaxWidth(), { (fadeIn(M.slowFade) + slideInVertically(M.place) { it / 6 }).togetherWith(fadeOut(M.fade)) }, label = "") { b ->
                if (b) Progress(part, saving == Saving.WRITES, ::stop) else Column(Modifier.fillMaxWidth()) {
                    val open by animateFloatAsState(if (tool == TRIM) 1f else 0f, M.settle(), label = "")
                    Column(Modifier.fillMaxWidth().height(TOOLS).padding(top = 4.dp).clipToBounds()) {
                        Box(Modifier.fillMaxWidth().height(50.dp * open).graphicsLayer { alpha = open }, Alignment.Center) { if (open > 0f) FilmTimes(f, held, Modifier.wrapContentHeight(unbounded = true)) }
                        FilmLine(f, strip, { at }, { open }, tool == TRIM, held, 36.dp + 46.dp * open, ::hold, ::show, ::drop)
                        AnimatedContent(tool, Modifier.fillMaxWidth().weight(1f), { (fadeIn(M.slowFade) + slideInVertically(M.place) { it / 6 }).togetherWith(fadeOut(M.fade)) }, label = "") { x ->
                            // the height of the tool stays while the time line above it grows
                            Box(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, true).height(TOOLS - 40.dp)) {
                                when (x) {
                                    FRAME -> FrameTool(f)
                                    SPEED -> SpeedTool(f)
                                    SOUND -> SoundTool(f)
                                    LIGHT -> LightTool(f, LIGHTS)
                                    LOOK -> LookTool(f, strip.getOrNull(strip.size / 2))
                                }
                            }
                        }
                    }
                    val e = f.now
                    EditFoot(
                        listOf(
                            EditTool(Ic.scissors, tr("کوتاه کردن", "Trim"), e.trimmed(f.length)),
                            EditTool(Ic.crop, tr("کادر", "Crop"), e.framed),
                            EditTool(Ic.gauge, tr("سرعت", "Speed"), e.speed != 1f),
                            EditTool(Ic.volume, tr("صدا", "Sound"), e.gain != 1f, hasAudio),
                            EditTool(Ic.sun, tr("نور و رنگ", "Light"), LIGHTS.any { it.get(e.tone) != 0f }),
                            EditTool(Ic.sparkles, tr("حال‌وهوا", "Looks"), e.tone.look > 0),
                        ), tool, ready && (changed || caps.isNotEmpty()), false, { if (caps.isEmpty()) save(0) else menu = it },
                    ) { tool = it }
                }
            }
        }
        // a lying phone: the picture gets the height, the tools stand beside it
        if (lies) Hands { Row(Modifier.fillMaxSize()) {
            picture(Modifier.weight(1f).fillMaxHeight())
            Column(Modifier.width(beside).fillMaxHeight()) { Reads { head(); Spacer(Modifier.weight(1f)); below() } }
        } } else Column(Modifier.fillMaxSize()) {
            head()
            picture(Modifier.weight(1f).fillMaxWidth())
            below()
        }
        // messages of the editor itself: those of the viewer lie under it
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = TOOLS + 66.dp), Alignment.Center) { ToastStrip() }
    }
    menu?.let { r ->
        Menu(r, { menu = null }) {
            buildList {
                if (changed) add(Entry(tr("ذخیره یک کپی", "Save a copy"), Ic.copy) { save(0) })
                for (c in caps) add(Entry(tr("کپی سبک‌تر، ", "Smaller copy, ") + Fmt.digits("${c}p"), Ic.minimize) { save(c) })
            }
        }
    }
    if (ask) Ask(tr("تغییرها کنار گذاشته شود؟", "Discard the changes?"), tr("کنار گذاشتن", "Discard"), { ask = false }) { leave() }
}

/** How far the new video is, in the place of the tools; the button to stop stands where the one to save was. */
@Composable
private fun Progress(part: Float, stops: Boolean, onStop: () -> Unit) = Column(
    Modifier.fillMaxWidth().height(TOOLS + 58.dp).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Spacer(Modifier.weight(1f))
    Rolling(Fmt.percent((part * 100).roundToInt()), style = T.big, color = C.text)
    Bar(part, Modifier.padding(top = 14.dp), height = 6.dp)
    Spacer(Modifier.weight(1f))
    Hands { Row(Modifier.fillMaxWidth().height(58.dp), Arrangement.End, Alignment.CenterVertically) {
        AnimatedVisibility(stops, enter = M.popIn, exit = M.popOut) { Btn(tr("توقف", "Stop"), onStop, kind = BtnKind.SOFT) }
    } }
}

/** Every try of the writer gets fresh processors. */
@OptIn(UnstableApi::class)
private fun effects(t: Take, source: IntSize, cap: Int, audio: Boolean): Effects {
    val processors = if (audio && t.gain != 1f) listOf(LiftProcessor(Lifter().apply { gain = t.gain; reset() })) else emptyList()
    val video = buildList<Effect> {
        // a video without sound has no clock of its own for the speed
        if (!audio && t.speed != 1f) add(SpeedChangeEffect(t.speed))
        if (t.turns != 0) add(ScaleAndRotateTransformation.Builder().setRotationDegrees(360f - 90f * t.turns).build())
        if (t.flip) add(ScaleAndRotateTransformation.Builder().setScale(-1f, 1f).build())
        t.edges(source)?.let { (l, r, b, top) -> add(androidx.media3.effect.Crop(l, r, b, top)) }
        if (!t.tone.plain) {
            val matrix = glMatrix(t.tone.colours())
            add(object : RgbMatrix {
                override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean) = matrix
            })
        }
        val size = t.output(source, cap)
        if (size != t.cropped(source)) add(Presentation.createForHeight(size.height))
    }
    return Effects(processors, video)
}
