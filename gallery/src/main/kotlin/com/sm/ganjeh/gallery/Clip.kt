package com.sm.ganjeh.gallery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.Store
import com.sm.ganjeh.core.Watch
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.BigBtn
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Glass
import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.Slide
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One video of the viewer. It starts by itself as soon as it can; other sound of the phone pauses while it is heard. */
@Stable
internal class Clip(val pic: Pic, muted: Boolean, private val onEnd: () -> Unit) {
    private val player = MediaPlayer()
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
    private var want = true
    private var ready = false
    private var ended = false
    private var closed = false
    private var surface: Surface? = null

    /** plays again when the page comes back / the finger leaves the bar / the call is over */
    private var held = false
    private var scrubbing = false
    private var waits = false
    private var focused = false
    private var seeking = false
    private var next = -1L

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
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
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
        player.setOnPreparedListener {
            if (closed) return@setOnPreparedListener
            ready = true
            if (it.duration > 0) dur = it.duration.toLong()
            volume()
            if (want) play()
        }
        player.setOnInfoListener { _, what, _ -> if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) seen = true; false }
        player.setOnCompletionListener { if (!closed && !scrubbing) { on = false; want = false; ended = true; at = dur; onEnd() } }
        player.setOnSeekCompleteListener { seeking = false; val n = next; next = -1; if (n >= 0) seek(n, !scrubbing) }
        player.setOnErrorListener { _, a, b -> if (!closed) { warn("clip $a $b"); fail() }; true }
        Core.scope.launch(Lanes.film) {
            try { pic.open().use { player.setDataSource(it.fileDescriptor) }; player.prepareAsync() } catch (e: Exception) { warn("clip", e); Core.main.post(::fail) }
        }
    }

    private fun fail() { if (closed) return; ready = false; on = false; broken = true; onEnd() }

    fun attach(t: SurfaceTexture) {
        if (closed) return
        surface = Surface(t).also(player::setSurface)
        // back in the app: the same picture again
        if (ready && !want) seek(at, true) else if (want) play()
    }

    fun detach() {
        if (!closed) player.setSurface(null)
        surface?.release()
        surface = null
    }

    fun toggle() { if (on || want) pause() else play() }

    fun play() {
        want = true
        held = false
        waits = false
        if (!ready || surface == null || closed || on) return
        if (!mute && !listen()) { want = false; return }
        if (ended) { ended = false; at = 0; player.seekTo(0) }
        player.start()
        on = true
    }

    fun pause() {
        look()
        want = false
        held = false
        waits = false
        if (on) { player.pause(); on = false }
    }

    /** The page is swiped away: silence at once, but it may come back. */
    fun hold() { if (held) return; val was = on || want; pause(); held = was }
    fun unhold() { if (held) play() }

    private fun listen(): Boolean { if (!focused) focused = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED; return focused }
    private fun quiet() { if (focused) { focused = false; audio.abandonAudioFocusRequest(focus) } }
    private fun volume() { val v = if (mute) 0f else 1f; player.setVolume(v, v) }

    fun sound() {
        mute = !mute
        if (mute) quiet() else if (on) listen()
        if (ready) volume()
    }

    /** Takes over the place from the player. */
    fun look() { if (on && !seeking && !scrubbing) at = player.currentPosition.toLong() }

    private fun seek(ms: Long, exact: Boolean) {
        if (!ready || closed) return
        if (seeking) { next = ms; return }
        seeking = true
        player.seekTo(ms, if (exact) MediaPlayer.SEEK_CLOSEST else MediaPlayer.SEEK_CLOSEST_SYNC)
    }

    private var ran = false

    /** The finger is on the seek bar, [part] 0..1. */
    fun scrub(part: Float) {
        if (!ready) return
        if (!scrubbing) { ran = on; if (on) { player.pause(); on = false }; scrubbing = true; ended = false }
        at = (part * dur).toLong()
        seek(at, false)
    }

    fun drop() {
        if (!scrubbing) return
        scrubbing = false
        seek(at, true)
        if (ran) play()
    }

    fun close() {
        if (closed) return
        pause()
        quiet()
        closed = true
        Core.app.unregisterReceiver(noisy)
        // letting go of a decoder takes its time
        Core.scope.launch(Lanes.film) { player.release() }
    }

    // ---- to the big player ----

    private var lent: Watch? = null
    private var before: Watch? = null

    /** Leaves the place where the film player looks for it. It starts two seconds before a remembered place, and from the top below ten. */
    fun lend() {
        pause()
        val path = pic.path
        val old = Store.watched.value[path]
        val from = if (ended) 0 else at
        if (old == null && from < 8000) return
        before = old
        lent = Watch(path, from + 2000, if (from + 2000 >= dur * 95 / 100) 0 else dur, System.currentTimeMillis(), old?.setup ?: "").also(Store::setWatch)
    }

    /** The player does not remember short films, so ours must not stay behind either. */
    fun returned() {
        val l = lent ?: return
        lent = null
        if (Store.watched.value[l.path] !== l) return
        val b = before
        if (b != null) Store.setWatch(b) else if (dur < 45_000) Store.forgetWatch(listOf(l.path)) else Store.setWatch(l.copy(dur = dur))
    }
}

/** The running picture, always exactly over the still one. */
@Composable
internal fun Reel(clip: Clip, stage: Stage, gap: Float) {
    val density = LocalDensity.current
    val box by remember(stage) { derivedStateOf { stage.filmSize(clip) } }
    val shown by animateFloatAsState(if (clip.seen && !clip.broken) 1f else 0f, M.fade, label = "")
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { clip.pause() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { clip.returned() }
    if (box.width == 0) return
    AndroidView(
        { ctx ->
            TextureView(ctx).apply {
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
            .drawWithContent { stage.cut(clip, this, gap) },
        update = { it.keepScreenOn = clip.on },
    )
}

/** Time, seek bar, sound, play: all there is. */
@Composable
internal fun Reins(clip: Clip) {
    val p = C
    LaunchedEffect(clip, clip.on) { while (clip.on) { clip.look(); delay(250) } }
    Glass(Modifier.padding(horizontal = 8.dp).widthIn(max = 420.dp).fillMaxWidth().pointerInput(Unit) { detectTapGestures { } }) {
        Hands {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 16.dp, end = 6.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                Rolling(Fmt.time(clip.at), style = T.small)
                Slide(if (clip.dur > 0) clip.at.toFloat() / clip.dur else 0f, clip::scrub, Modifier.weight(1f), label = tr("جای پخش", "Position"), onDone = clip::drop)
                Rolling(Fmt.time(clip.dur), style = T.small, color = p.dim)
                IconBtn(if (clip.mute) Ic.mute else Ic.volume, if (clip.mute) tr("با صدا", "Sound on") else tr("بی‌صدا", "Mute"), active = clip.mute) { clip.sound() }
                BigBtn(if (clip.on) Ic.pause else Ic.play, if (clip.on) tr("مکث", "Pause") else tr("پخش", "Play"), size = 44.dp) { clip.toggle() }
            }
        }
    }
}
