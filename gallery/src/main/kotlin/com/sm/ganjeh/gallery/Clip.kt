package com.sm.ganjeh.gallery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C as M3
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.Seeker
import com.sm.ganjeh.core.renderers
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Leaping
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.PlaySign
import com.sm.ganjeh.design.Pulse
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.SeekWords
import com.sm.ganjeh.design.Sign
import com.sm.ganjeh.design.SwapIcon
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.above
import com.sm.ganjeh.design.halo
import com.sm.ganjeh.design.lit
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import java.io.File
import kotlin.math.roundToInt

/**
 * One video of the viewer. It starts by itself as soon as it can; other sound of the phone pauses while it is heard. The same player as for films,
 * so a finger seeks in the same way, and at its end the very last picture stays.
 */
@OptIn(UnstableApi::class)
@Stable
internal class Clip(val pic: Pic, muted: Boolean, private val onEnd: () -> Unit) {
    private val player: ExoPlayer = ExoPlayer.Builder(Core.app, renderers()).build()
    private val seeker = Seeker(player)
    private val audio = Core.app.getSystemService(AudioManager::class.java)

    /** it runs */
    var on by mutableStateOf(false)
        private set

    /** its first picture is there */
    var seen by mutableStateOf(false)
        private set
    var at by mutableLongStateOf(0)
        private set
    var dur by mutableLongStateOf(pic.dur.toLong().coerceAtLeast(0))
        private set
    var broken by mutableStateOf(false)
        private set
    var mute by mutableStateOf(muted)
        private set
    var ended by mutableStateOf(false)
        private set

    /** where a finger wants to go, null = no finger */
    var scrub by mutableStateOf<Long?>(null)
        private set
    val origin get() = seeker.from
    private var closed = false
    private var surface: Surface? = null

    /** The picture that stood here when the app was left; it bridges the moment until the player has drawn it again. */
    var still by mutableStateOf<Bitmap?>(null)
        private set
    private var lost = false
    private var away = false

    /** counts the pictures that came after a jump */
    var drawn by mutableIntStateOf(0)
        private set

    /** plays again when the page comes back / the call is over */
    private var held = false
    private var waits = false
    private var focused = false

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE).build())
        .setOnAudioFocusChangeListener({ c ->
            when (c) {
                AudioManager.AUDIOFOCUS_LOSS -> { focused = false; pause() }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> { val was = on; pause(); waits = was }
                AudioManager.AUDIOFOCUS_GAIN -> if (waits) play()
            }
        }, Core.main).build()

    /** the headphones were pulled out */
    private val noisy = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = pause() }

    init {
        ContextCompat.registerReceiver(Core.app, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        // the focus is ours: a song that paused for the video goes on after it
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(M3.USAGE_MEDIA).setContentType(M3.AUDIO_CONTENT_TYPE_MOVIE).build(), false)
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(w: Boolean, reason: Int) { on = w && !ended }
            override fun onPlaybackStateChanged(s: Int) {
                if (s == Player.STATE_READY && player.duration > 0) dur = player.duration
                if (s == Player.STATE_ENDED && scrub == null && !ended) { ended = true; at = dur; player.pause(); on = false; onEnd() }
            }

            // a jump to a key frame lands a little beside the wish: the line says where the picture really is
            override fun onPositionDiscontinuity(o: Player.PositionInfo, n: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT && scrub == null && !ended) at = n.positionMs.coerceIn(0, dur.coerceAtLeast(0))
            }

            override fun onRenderedFirstFrame() { seen = true; drawn++; away = false; if (lost) { lost = false; still = null } }
            override fun onPlayerError(e: PlaybackException) { warn("clip", e); if (!closed) { broken = true; on = false; onEnd() } }
        })
        player.volume = if (muted) 0f else 1f
        player.setMediaItem(MediaItem.fromUri(if (pic.isLink) pic.link else Uri.fromFile(File(pic.path))))
        player.prepare()
        play()
    }

    fun attach(t: SurfaceTexture) {
        if (closed) return
        surface = Surface(t).also(player::setVideoSurface)
        // back in the app: exactly the same picture again, also when it was the last one
        if (lost && !player.playWhenReady) player.seekTo(if (ended) dur else at)
    }

    /** The app is left: what is seen now stays. */
    fun leave(b: Bitmap?) { pause(); still = b; lost = true }

    /** Back before the surface was taken away (a dialog lay over the app): the film itself is still there. */
    fun back() { if (surface != null && !away) { lost = false; still = null } }

    fun detach() {
        if (!closed) player.setVideoSurface(null)
        surface?.release()
        surface = null
        lost = true
        away = true
    }

    fun toggle() { if (player.playWhenReady && !ended) pause() else play() }

    fun play() {
        held = false
        waits = false
        if (closed || broken) return
        if (!mute && !listen()) return
        if (ended) { ended = false; at = 0; player.seekTo(0) }
        player.play()
    }

    fun pause() {
        look()
        held = false
        waits = false
        player.pause()
    }

    /** The page is swiped away: silence at once, but it may come back. */
    fun hold() { if (held) return; val was = player.playWhenReady && !ended; pause(); held = was }
    fun unhold() { if (held) play() }

    private fun listen(): Boolean { if (!focused) focused = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED; return focused }
    private fun quiet() { if (focused) { focused = false; audio.abandonAudioFocusRequest(focus) } }

    fun sound() {
        mute = !mute
        if (mute) quiet() else if (on) listen()
        player.volume = if (mute) 0f else 1f
    }

    /** Takes over the place from the player. */
    fun look() { if (!closed && scrub == null && !ended) at = player.currentPosition.coerceIn(0, dur.coerceAtLeast(0)) }

    // ---- fingers ----

    /** The last picture lies a little before the end; a place behind it would end the video under the finger. */
    private val last get() = (dur - 40).coerceAtLeast(0)

    fun scrub(ms: Long) {
        if (closed || broken || dur <= 0) return
        ended = false
        val t = ms.coerceIn(0, dur)
        scrub = t
        at = t
        seeker.to(t.coerceAtMost(last))
    }

    fun drop(keep: Boolean = true) { if (scrub == null) return; scrub = null; seeker.end(keep); if (!keep) at = seeker.from }

    fun jump(by: Long) {
        if (closed || broken || dur <= 0) return
        // back from the end: it goes on from there
        val over = ended
        if (over && by > 0) return
        ended = false
        seeker.jump(by, last)
        look()
        if (over) play()
    }

    /** Twice as fast while a finger rests on it. */
    fun fast(on: Boolean) = player.setPlaybackSpeed(if (on) 2f else 1f)

    fun close() {
        if (closed) return
        pause()
        quiet()
        closed = true
        seeker.drop()
        Core.app.unregisterReceiver(noisy)
        // the player lets its decoder go on its own thread; only the short last step is left for this one
        player.setVideoSurface(null)
        player.stop()
        Core.main.postDelayed({ player.release() }, 400)
    }

    /** Stops here and tells the place where the film player goes on. */
    fun lend(): Long { pause(); return if (ended) 0 else at }
}

/** The running picture, always exactly over the still one. */
@Composable
internal fun Reel(clip: Clip, stage: Stage, gap: Float) {
    val density = LocalDensity.current
    val box by remember(stage) { derivedStateOf { stage.filmSize(clip) } }
    val shown by animateFloatAsState(if (clip.seen && !clip.broken) 1f else 0f, M.fade, label = "")
    val view = remember { arrayOfNulls<TextureView>(1) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { stage.bars = true; clip.leave(if (clip.seen) runCatching { view[0]?.bitmap }.getOrNull() else null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { clip.back() }
    // A view takes one picture of the film per drawn frame. On a busy phone some still wait when the film stops, and the last one would never be
    // seen: they are taken one after the other until none is left
    LaunchedEffect(clip, clip.on, clip.drawn) {
        if (clip.on) return@LaunchedEffect
        var was = -1L
        var calm = 0
        while (calm < 5) {
            withFrameNanos { }
            val v = view[0] ?: return@LaunchedEffect
            val t = v.surfaceTexture?.timestamp ?: return@LaunchedEffect
            if (t == was) calm++ else { calm = 0; was = t }
            v.setTransform(null)
        }
    }
    if (box.width == 0) return
    AndroidView(
        { ctx ->
            TextureView(ctx).apply {
                view[0] = this
                isOpaque = false
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) = clip.attach(t)
                    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) = Unit
                    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { clip.detach(); return true }
                    override fun onSurfaceTextureUpdated(t: SurfaceTexture) = Unit
                }
            }
        },
        with(density) { Modifier.size(box.width.toDp(), box.height.toDp()) }
            .graphicsLayer { stage.place(clip, this, gap, shown) }
            .drawWithContent {
                stage.cut(clip, this, gap)
                clip.still?.let { b -> drawImage(b.asImageBitmap(), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())) }
            },
        update = { it.keepScreenOn = clip.on },
    )
}

/**
 * What lies on the running picture: a thin line at its foot that says where it is, with times and sound while the bars are there, the play sign in the
 * middle, and the answers to the fingers (see [Stage.film] gestures). No box anywhere. [foot] = how much the bars cover at the bottom, px.
 */
@Composable
internal fun BoxScope.Reins(clip: Clip, stage: Stage, bars: Boolean, foot: () -> Float) {
    val p = C
    LaunchedEffect(clip, clip.on) { while (clip.on) { clip.look(); if (clip.dur < 90_000) withFrameNanos { } else kotlinx.coroutines.delay(200) } }
    val seeking = clip.scrub != null
    // a drag on the picture wants the picture alone; a finger on the line keeps the line, its times and its own gesture
    var held by remember { mutableStateOf(false) }
    val live = bars || held
    val up by animateFloatAsState(if (held || bars && !seeking) 1f else 0f, M.settle(), label = "")
    val there by animateFloatAsState(if (seeking && !held || clip.broken) 0f else 1f, M.fade, label = "")
    val grow by animateFloatAsState(if (held) 1f else 0f, M.touch(), label = "")
    val part = { if (clip.dur > 0) ((clip.scrub ?: clip.at).toFloat() / clip.dur).coerceIn(0f, 1f) else 0f }

    Leaping(stage.leap)
    Pulse(stage.pulse, clip.on)
    Hands {
        // the sign in the middle: only while the bars are there, or when it stands still
        AnimatedVisibility(bars && !seeking && !clip.broken && stage.leap == null, Modifier.align(Alignment.Center), M.popIn, M.popOut) {
            // a double tap here means the same as one
            val last = remember { longArrayOf(0) }
            Box(Modifier.tap(S.pill, .1f, label = if (clip.on) tr("مکث", "Pause") else tr("پخش", "Play")) { val t = android.os.SystemClock.uptimeMillis(); if (t - last[0] > 320) clip.toggle(); last[0] = t; stage.woke++ }.size(92.dp).halo(.34f, .8f), Alignment.Center) { PlaySign(clip.on, 56.dp) }
        }
        val h = 44.dp
        Row(
            Modifier.fillMaxSize().layout { m, c ->
                val f = stage.filmBox
                val side = 12.dp.roundToPx() * up
                val l = f.left.coerceAtLeast(0f) + side
                val r = f.right.coerceAtMost(c.maxWidth.toFloat()) - side
                val q = m.measure(c.copy(minWidth = (r - l).roundToInt().coerceAtLeast(1), maxWidth = (r - l).roundToInt().coerceAtLeast(1), minHeight = h.roundToPx(), maxHeight = h.roundToPx()))
                layout(c.maxWidth, c.maxHeight) {
                    // at the foot of the picture, never under the bars. At rest its middle lies on the very edge of the picture
                    val low = minOf(f.bottom, c.maxHeight - foot() * up)
                    q.place(l.roundToInt(), (low - q.height * (.5f + .5f * up) - 1.dp.toPx()).roundToInt())
                }
            }.graphicsLayer { alpha = there },
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            val style = T.small.merge(fontWeight = T.strong.fontWeight).lit()
            AnimatedVisibility(live, enter = M.sideIn, exit = M.sideOut) { Rolling(Fmt.time(clip.scrub ?: clip.at), style = style, color = p.text) }
            Spacer(
                Modifier.weight(1f).height(h)
                    .semantics {
                        contentDescription = tr("جای پخش", "Position")
                        progressBarRangeInfo = ProgressBarRangeInfo(part(), 0f..1f)
                        setProgress { clip.scrub((it * clip.dur).toLong()); clip.drop(); true }
                    }
                    // without the bars no finger is caught here: it belongs to the picture
                    .then(if (!live) Modifier else Modifier.pointerInput(clip) {
                        awaitEachGesture {
                            val f = awaitFirstDown()
                            f.consume()
                            var ms = (f.position.x / size.width).coerceIn(0f, 1f) * clip.dur
                            held = true
                            clip.scrub(ms.toLong())
                            var ok = false
                            try {
                                ok = drag(f.id) { c -> ms = (ms + c.positionChange().x / size.width * clip.dur).coerceIn(0f, clip.dur.toFloat()); c.consume(); clip.scrub(ms.toLong()) }
                            } finally { clip.drop(ok); held = false; stage.woke++ }
                        }
                    })
                    .drawBehind {
                        val y = size.height / 2
                        val th = (2f + 1.2f * up + 4f * grow).dp.toPx()
                        val x = size.width * part()
                        drawLine(p.scrim, Offset(0f, y), Offset(size.width, y), th + 1.5.dp.toPx(), StrokeCap.Round, alpha = .28f)
                        drawLine(p.text, Offset(0f, y), Offset(size.width, y), th, StrokeCap.Round, alpha = .34f)
                        if (x > 0f) drawLine(p.accent, Offset(0f, y), Offset(x, y), th, StrokeCap.Round)
                        if (up > 0f) drawCircle(p.accent, (5.5f * up + 5f * grow).dp.toPx(), Offset(x, y))
                    },
            )
            AnimatedVisibility(live, enter = M.sideIn, exit = M.sideOut) { Rolling(Fmt.time(clip.dur), style = style, color = p.text) }
            // a video without its sound says so also when everything else is gone
            AnimatedVisibility(live, enter = M.sideIn, exit = M.sideOut) {
                Box(Modifier.tap(S.pill, .1f, label = if (clip.mute) tr("با صدا", "Sound on") else tr("بی‌صدا", "Mute")) { clip.sound(); stage.woke++ }.size(44.dp).halo(.3f, .8f), Alignment.Center) {
                    SwapIcon(if (clip.mute) Ic.mute else Ic.volume, 22.dp, if (clip.mute) p.accent else p.text)
                }
            }
        }
    }
    val spot = { if (stage.hand != Offset.Unspecified) stage.hand else stage.filmBox.let { Offset(it.left + it.width * part(), minOf(it.bottom, stage.h - foot()) - 24f) } }
    SeekWords(seeking, clip.origin, clip.scrub ?: 0, spot)
    AnimatedVisibility(stage.fast, Modifier.fillMaxSize(), M.popIn, M.popOut) { Hands { Sign(Ic.forward, if (Fmt.fa) "۲×" else "2×", Modifier.above(48.dp) { stage.restAt }) } }
}
