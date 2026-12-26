package com.sm.ganjeh.video

import androidx.media3.extractor.DefaultExtractorsFactory
import com.sm.ganjeh.design.parts
import android.content.Context
import android.graphics.Typeface
import android.media.AudioManager
import android.media.MediaFormat
import android.net.Uri
import android.os.Looper
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import androidx.annotation.OptIn
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.MediaExtractorCompat
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.extractor.text.CueDecoder
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Lifter
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Music
import com.sm.ganjeh.core.Pref
import com.sm.ganjeh.core.Store
import com.sm.ganjeh.core.Watch
import com.sm.ganjeh.core.renderers
import com.sm.ganjeh.core.text.CleanName
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.SubFile
import com.sm.ganjeh.core.text.SubSpan
import com.sm.ganjeh.core.text.SubText
import com.sm.ganjeh.core.text.SubTrack
import com.sm.ganjeh.core.text.Subtitles
import com.sm.ganjeh.core.text.VideoNames
import com.sm.ganjeh.core.Seeker
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Lang
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.abs

/** Settings of the player for all films. */
object VideoPrefs {
    val resume = Pref("video.resume", true)
    val autoNext = Pref("video.next", true)
    val backgroundAudio = Pref("video.background", true)
    val subOffer = Pref("video.sub.offer", true)

    val fit = Pref("video.fit", Frame.FIT)
    const val BY_VIDEO = 0
    const val PHONE = 1
    const val LANDSCAPE = 2
    val orientation = Pref("video.orientation", BY_VIDEO)
    val hideSeconds = Pref("video.hide.seconds", 3)
    val rememberBrightness = Pref("video.light.remember", false)
    /** The level on the player's own scale, -1 until the viewer adjusts it. */
    val brightness = Pref("video.light", -1f)

    val seekSeconds = Pref("video.tap.seconds", 10)
    val holdSpeed = Pref("video.hold.speed", 2f)
    val swipeLevels = Pref("video.swipe.levels", true)
    val swipeSeek = Pref("video.swipe.seek", true)
    val pinchZoom = Pref("video.pinch", true)

    val subSize = Pref("video.sub.size", 1f)

    /** index into the colours of the subtitle sheet */
    val subColour = Pref("video.sub.colour", 0)

    /** 0 = outline, 1 = soft shadow, 2 = box */
    val subBack = Pref("video.sub.back", 0)

    /** height above the lower edge of the picture, in parts of it */
    val subAt = Pref("video.sub.at", .05f)
}

/** A sound or text track inside the film. [id] stays the same for the next episode of the same release. */
class Track(val id: String, val name: String, val lang: String, val detail: String, val group: Tracks.Group, val index: Int, val ok: Boolean, val on: Boolean)

/** What a subtitle says now: logical text, or a [picture] (disc subtitles). */
class Said(val text: String, val spans: List<SubSpan>, val top: Boolean, val picture: Cue? = null) {
    override fun equals(other: Any?) = other is Said && other.text == text && other.top == top && other.picture == picture
    override fun hashCode() = text.hashCode()
}

enum class Fault { GONE, LINK, BAD }

fun langName(l: String): String =
    if (l.isEmpty() || l == "und") "" else Locale.forLanguageTag(l).getDisplayLanguage(Locale.forLanguageTag(if (Lang.fa) "fa" else "en")).replaceFirstChar { it.uppercase() }

/** The place of [id] among the text tracks that [Cinema.readInside] finds in the file: closed captions and the like are not among them. */
internal fun insideTrack(tracks: List<Pair<String, String?>>, id: String): Int = tracks.filter { it.second == MimeTypes.APPLICATION_MEDIA3_CUES }.indexOfFirst { it.first == id }

/** «فصل ۱، قسمت ۲» */
fun partName(n: CleanName, season: Boolean = true): String {
    val e = Fmt.num(n.episode)
    val s = Fmt.num(n.season)
    return if (season && n.season > 0) tr("فصل\u00A0$s، قسمت\u00A0$e", "Season $s, episode $e") else tr("قسمت\u00A0$e", "Episode $e")
}

/** One film being played and everything the window shows of it. All calls on the main thread. */
@OptIn(UnstableApi::class)
@Stable
class Cinema(private val c: Context, private val scope: CoroutineScope) {
    /** The picture runs this much ahead of the sound (a later sound), the text this much ahead of it, in µs. */
    @Volatile private var videoShift = 0L
    @Volatile private var textShift = 0L

    private class Shifted(r: Renderer, val by: () -> Long) : ForwardingRenderer(r) {
        override fun render(positionUs: Long, elapsedRealtimeUs: Long) = super.render(positionUs + by(), elapsedRealtimeUs)
    }

    private val lift = Lifter()
    private val base = renderers(lift)
    val player: ExoPlayer = ExoPlayer.Builder(
        c,
        RenderersFactory { h, v, a, t, m ->
            base.createRenderers(h, v, a, t, m).map {
                when (it.trackType) {
                    C.TRACK_TYPE_VIDEO -> Shifted(it) { videoShift }
                    C.TRACK_TYPE_TEXT -> Shifted(it) { textShift }
                    else -> it
                }
            }.toTypedArray()
        },
        DefaultMediaSourceFactory(
            DefaultDataSource.Factory(c, DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(8000).setReadTimeoutMs(10_000)),
            // the clock of a rich .ts film comes only every 100 ms, up to 60 Mbit/s: with a shorter search it has no length and cannot be sought
            DefaultExtractorsFactory().setTsExtractorTimestampSearchBytes(4000 * 188),
        ).setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(1)), // a dead link says so within some seconds
    )
        .setLoadControl(
            // what was just seen stays in memory: a step back needs no reading
            DefaultLoadControl.Builder().setBackBuffer(12_000, true).setBufferDurationsMsForLocalPlayback(3000, 25_000, 100, 200).setBufferDurationsMsForStreaming(30_000, 60_000, 800, 2500).build(),
        )
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .build()

    // ---- what plays ----

    /** path or link; also the name it is remembered by */
    var key by mutableStateOf("")
        private set

    /** the file, when there is one we can reach */
    var path by mutableStateOf<String?>(null)
        private set
    var name by mutableStateOf(CleanName(""))
        private set
    /** the films before and after this one */
    var before = emptyList<String>()
        private set
    var after = emptyList<String>()
        private set
    var prev by mutableStateOf<String?>(null)
        private set
    var next by mutableStateOf<String?>(null)
        private set

    /** the small card of the next film is wanted */
    var offer by mutableStateOf(false)
    var wanted by mutableStateOf(true)
        private set
    var playing by mutableStateOf(false)
        private set
    var waiting by mutableStateOf(false)
        private set
    var ended by mutableStateOf(false)
        private set
    var fault by mutableStateOf<Fault?>(null)
        private set
    var dur by mutableLongStateOf(0)
        private set

    /** [dur] comes from the player itself; before that it is what the library says */
    private var known = false

    /** Changes with every jump, so that waiting loops look again. */
    var jumps by mutableIntStateOf(0)
        private set

    /** width / height as seen, 0 = not known */
    var aspect by mutableFloatStateOf(0f)
        private set
    var size by mutableStateOf(VideoSize.UNKNOWN)
        private set
    var setup by mutableStateOf(Setup())
        private set
    private var defaultFit by mutableIntStateOf(VideoPrefs.fit.value)
    val mode: Int get() = setup.mode ?: defaultFit

    /** where the film went on from, as long as it is told */
    var begun by mutableStateOf<Long?>(null)

    private val seeker = Seeker(player)

    /** where the film stood when the finger came */
    val origin: Long get() = seeker.from

    /** where the finger wants to go, null = no finger */
    var scrub by mutableStateOf<Long?>(null)
        private set
    val pos: Long get() = player.currentPosition.coerceAtLeast(0)

    var audios by mutableStateOf<List<Track>>(emptyList())
        private set
    var texts by mutableStateOf<List<Track>>(emptyList())
        private set
    var files by mutableStateOf<List<SubFile>>(emptyList())
        private set
    private var filesReady = false
    private val badFiles = HashSet<String>()

    /** ids of the subtitles on screen, "" = none */
    var subNow by mutableStateOf("")
        private set
    var sub2Now by mutableStateOf("")
        private set
    var cues by mutableStateOf<SubTrack?>(null)
        private set
    var cues2 by mutableStateOf<SubTrack?>(null)
        private set
    var live by mutableStateOf<List<Said>>(emptyList())
        private set

    /** The whole text of the inside subtitle on screen, once somebody asked for it ([readInside]); empty = it has none. */
    var inside by mutableStateOf<SubTrack?>(null)
        private set
    private var insideJob: Job? = null

    /** The subtitle on screen has its times from the sound of the film. */
    var synced by mutableStateOf(false)
        private set
    val hunt = Hunt(this, scope)

    var repeat by mutableStateOf(false)
        private set

    /** the loop, -1 = not set */
    var a by mutableLongStateOf(-1)
        private set
    var b by mutableLongStateOf(-1)
        private set
    private var loop: PlayerMessage? = null
    private var offerAt: PlayerMessage? = null

    /** when the sleep timer ends (wall clock ms), 0 = at the end of this film, null = off */
    var sleepAt by mutableStateOf<Long?>(null)
        private set
    private var sleepJob: Job? = null
    private var saving: Job? = null
    private var guard: Job? = null
    private var stuck: Job? = null
    private var opening: Job? = null
    private var reading: Job? = null
    private var reading2: Job? = null

    /** The film has a new shape (width / height); comes early for films of the library. */
    var onShape: (Float) -> Unit = {}
    var onState: () -> Unit = {}

    /** The first picture is on screen. */
    var onPicture: () -> Unit = {}

    init {
        scope.launch { VideoPrefs.fit.flow.collect { defaultFit = it } }
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(on: Boolean) {
                playing = on
                saving?.cancel()
                guard?.cancel()
                if (on) guard = scope.launch { watchEnd() }
                if (on) saving = scope.launch { while (true) { delay(5000); save() } } else save()
                onState()
            }

            override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) { wanted = on; onState() }

            override fun onPlaybackStateChanged(s: Int) {
                waiting = s == Player.STATE_BUFFERING
                stuck?.cancel()
                if (waiting) stuck = scope.launch { giveUp() }
                ended = s == Player.STATE_ENDED
                if (s == Player.STATE_READY) { fault = null; length() }
                // the end that was only shown once more is no new end; under a finger it is none either
                if (s == Player.STATE_ENDED) { if (again) again = false else if (scrub == null) finished() }
                onState()
            }

            // some files (.ts) tell their length only while they play
            override fun onTimelineChanged(t: androidx.media3.common.Timeline, reason: Int) = length()

            override fun onPositionDiscontinuity(o: Player.PositionInfo, n: Player.PositionInfo, reason: Int) {
                jumps++
                // a film that repeats itself never ends: "sleep at the end of the film" looks here
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION && sleepAt == 0L) { sleep(null); player.pause() }
                if (reason == Player.DISCONTINUITY_REASON_SEEK) offer = next != null && dur > SHORT && dur - n.positionMs < OFFER
            }

            override fun onVideoSizeChanged(v: VideoSize) {
                if (v.width == 0 || v.height == 0) return
                size = v
                val r = v.width * v.pixelWidthHeightRatio / v.height
                if (abs(r - aspect) > .01f) { aspect = r; onShape(r) }
            }

            override fun onRenderedFirstFrame() = onPicture()
            override fun onTracksChanged(t: Tracks) = tracks(t)
            override fun onCues(g: CueGroup) { live = g.cues.mapNotNull(::said) }
            override fun onPlayerError(e: PlaybackException) {
                warn("film $key", e)
                if (e.errorCode == PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED) { player.prepare(); return }
                fault = when (e.errorCode) {
                    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> Fault.GONE
                    in 2000..2999, PlaybackException.ERROR_CODE_TIMEOUT -> if (key.startsWith("http")) Fault.LINK else if (path?.let { !File(it).exists() } == true) Fault.GONE else Fault.BAD
                    else -> Fault.BAD
                }
            }
        })
    }

    // ---- opening ----

    /** Plays [u] (a path, content:// or http(s)://); [next] = the films after it; [at] = the place somebody else played it to, -1 = the remembered one. */
    fun open(u: String, next: List<String> = emptyList(), at: Long = -1, prev: List<String> = emptyList()) {
        save()
        before = prev
        after = next
        load(u, null, at)
    }

    private fun load(u: String, carry: Setup?, at: Long = -1) {
        opening?.cancel(); reading?.cancel(); reading2?.cancel(); insideJob?.cancel(); insideJob = null; inside = null
        loop?.cancel(); loop = null; offerAt?.cancel(); offerAt = null
        hunt.reset()
        again = false
        key = u
        path = if (u.startsWith("/")) u else null
        a = -1; b = -1; dur = 0; known = false; offer = false; fault = null; ended = false; scrub = null; seeker.drop(); begun = null
        audios = emptyList(); texts = emptyList(); files = emptyList(); filesReady = false; badFiles.clear()
        subNow = ""; sub2Now = ""; cues = null; cues2 = null; live = emptyList(); synced = false
        neighbours()

        val base = u.substringAfterLast('/').let { if (u.startsWith("http")) Uri.decode(it.substringBefore('?')) else it }
        val dir = u.substringBeforeLast('/')
        name = CleanName(base.substringBeforeLast('.').ifEmpty { base })
        // the library already knows length and shape
        aspect = 0f
        size = VideoSize.UNKNOWN
        if (path != null) Index.pics.value?.find { it.isVideo && it.name == base && it.dir == dir }?.let {
            dur = it.dur.toLong()
            if (it.w > 0 && it.h > 0) aspect = it.aspect
        }

        val w = Store.watched.value[u]
        setup = if (w != null && w.setup.isNotEmpty()) Setup.parse(w.setup) else carry ?: Setup()
        val sound = Music.now.value?.song?.path == u
        val start = when {
            sound -> Music.position().let { if (dur > 0 && it >= dur * 95 / 100) 0L else it }
            at >= 0 -> at
            w != null -> Frame.startAt(w.pos, w.dur, VideoPrefs.resume.value)
            else -> 0L
        }
        if (sound) Music.stop()
        use()
        player.repeatMode = Player.REPEAT_MODE_OFF
        repeat = false
        player.setMediaItem(item(name.title), start)
        player.prepare()
        player.play()
        if (start > 0 && !sound && at < 0) resumed(start)
        // turning the window holds this thread for a while: the film is already being read then
        if (aspect > 0f) onShape(aspect)

        opening = scope.launch {
            if (!sound && at < 0 && w == null && Store.watched.value.isEmpty()) launch { late(u) }
            val real = path ?: if (u.startsWith("content:")) withContext(Io.disk) { fileOf(Uri.parse(u)) } else null
            path = real
            val file = real?.substringAfterLast('/') ?: if (u.startsWith("content:")) withContext(Io.disk) { nameOf(Uri.parse(u)) } ?: base else base
            val n = withContext(Dispatchers.Default) { VideoNames.clean(file, real?.substringBeforeLast('/') ?: "") }.let { x ->
                if (real == null || !Shelves.isNumber(x.title)) x else {
                    val at = Index.pics.value?.find { it.name == file && it.dir == dir }?.time ?: withContext(Io.disk) { File(real).lastModified() }
                    CleanName(Fmt.dateTime(at))
                }
            }
            if (n.title != name.title) player.replaceMediaItem(0, item(n.title))
            name = n
            if (real != null) {
                files = withContext(Io.disk) { runCatching { Subtitles.findFor(real) }.onFailure { warn("subtitles", it) }.getOrDefault(emptyList()) }
                if (n.isEpisode && (before.isEmpty() || after.isEmpty())) {
                    val s = withContext(Io.disk) {
                        val names = File(real).parentFile?.list()?.filter { Kinds.of(it) == Kind.VIDEO } ?: emptyList()
                        if (names.size > 1) Shelves.siblings(real, names) else emptyList()
                    }
                    val i = s.indexOf(real)
                    if (i >= 0) { if (before.isEmpty()) before = s.subList(0, i); if (after.isEmpty()) after = s.subList(i + 1, s.size); neighbours() }
                }
                // a new episode starts the way the last one of the show was set
                if (w == null && carry == null && n.isEpisode) before.lastOrNull()?.let { Store.watched.value[it] }?.let {
                    if (it.setup.isNotEmpty()) { setup = Setup.parse(it.setup).carried(); use(); audio() }
                }
            }
            filesReady = true
            subs()
            hunt.offer()
        }
    }

    /** A new subtitle file: into the list and on the screen. */
    suspend fun added(f: File) {
        val real = path ?: return
        files = withContext(Io.disk) { runCatching { Subtitles.findFor(real) }.getOrDefault(files) }
        sub("f:" + f.path)
    }

    /** The subtitle file on screen got other times: it is read again. */
    fun retimed(delay: Int) {
        subDelay(delay)
        if (subNow.startsWith("f:")) { reading?.cancel(); reading = read(subNow) { cues = it } }
    }

    /** pictures per second, 0 = not known */
    val fps: Double get() = player.videoFormat?.frameRate?.takeIf { it > 0 }?.toDouble() ?: 0.0

    /** How large the film is when one of its points fills one point of the screen, against the fitted picture. Null = not known yet. */
    fun real(w: Float, h: Float): Float? = if (size.width <= 0 || w <= 0f || h <= 0f) null else (size.width * size.pixelWidthHeightRatio / Frame.fit(w, h, aspect).first).coerceIn(Frame.MIN, Frame.MAX)

    private fun item(title: String) = MediaItem.Builder().setMediaId(key).setUri(if (key.startsWith("/")) Uri.fromFile(File(key)) else Uri.parse(key))
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build()).build()

    /** The app was started by another app for this film: what we remember is read a moment later. */
    private suspend fun late(u: String) {
        val w = withTimeoutOrNull(1500) { Store.watched.first { it.isNotEmpty() } }?.get(u) ?: return
        if (key != u || pos > 6000) return
        setup = Setup.parse(w.setup)
        use(); audio(); subs()
        val s = Frame.startAt(w.pos, w.dur, VideoPrefs.resume.value)
        if (s > 0) { player.seekTo(s); resumed(s) }
    }

    private fun resumed(at: Long) { begun = at }

    private fun neighbours() { prev = before.lastOrNull(); next = after.firstOrNull(); arm() }

    private fun arm() {
        offerAt?.cancel()
        offerAt = if (next == null || dur <= SHORT) null else
            player.createMessage { _, _ -> offer = next != null }.setPosition(dur - OFFER).setDeleteAfterDelivery(false).setLooper(Looper.getMainLooper()).send()
        // taken up behind that point: a message in the past never comes
        if (next != null && dur > SHORT && pos >= dur - OFFER) offer = true
    }

    private fun length() { if (player.playbackState != Player.STATE_IDLE && player.duration > 0 && (!known || dur != player.duration)) { known = true; dur = player.duration; ready() } }

    private fun ready() = arm()

    fun next() { val u = next ?: return; save(); before = before + key; after = after.drop(1); load(u, setup.carried()) }
    fun prev() { val u = prev ?: return; save(); after = listOf(key) + after; before = before.dropLast(1); load(u, setup.carried()) }

    private fun finished() {
        save()
        when {
            b > 0 -> player.seekTo(a)
            sleepAt == 0L -> { sleep(null); player.pause() }
            // a card that was sent away means: stay here
            VideoPrefs.autoNext.value && next != null && (offer || dur <= SHORT) -> next()
        }
    }

    /**
     * Some decoders never say that the film is over: the clock runs on past the length until the player gives up with an error.
     * All of the file was read and its length is behind us: then this is the end.
     */
    private suspend fun watchEnd() {
        while (true) {
            val left = if (dur > 0) dur - pos else 2000
            delay((left / setup.speed).toLong().coerceIn(300, 5000))
            val behind = known && dur > 0 && pos >= dur + 1000 && player.bufferedPosition <= pos
            // without a length: everything was read and the clock has left it behind
            if (!behind && (player.isLoading || player.bufferedPosition > pos - 1000)) continue
            if (b > 0) { player.seekTo(a); continue }
            if (repeat && sleepAt != 0L) { player.seekTo(0); continue }
            scope.launch { ended = true; player.pause(); finished(); onState() }
            return
        }
    }

    /** A film that only spins: when for a long while nothing is read and nothing moves, it does not work. */
    private suspend fun giveUp() {
        val most = if (key.startsWith("http")) 45 else 30
        var last = -1L
        var n = 0
        while (n < most) {
            delay(1000)
            val now = player.bufferedPosition + pos
            if (now != last || !wanted) { last = now; n = 0 } else n++
        }
        warn("film $key spins")
        save()
        scope.launch { fault = if (key.startsWith("http")) Fault.LINK else Fault.BAD; player.stop() }
    }

    fun retry() { fault = null; player.prepare(); player.play() }

    /** Keeps place and settings. Very short clips leave no trace unless they were seen to the end or something was set. */
    fun save() {
        // some files never tell their length: seen to the end counts all the same
        val d = player.duration.let { if (it <= 0 && ended) maxOf(dur, pos, 1) else it }
        if (key.isEmpty() || d <= 0 || tooShort(d, ended, setup, key in Store.watched.value)) return
        Store.setWatch(Watch(key, if (ended) d else pos, d, System.currentTimeMillis(), setup.text()))
    }

    /** Only the sound plays on, behind a dark screen. */
    var dark = false
        private set

    fun dark(on: Boolean) {
        if (dark == on) return
        dark = on
        player.setWakeMode(if (!on) C.WAKE_MODE_NONE else if (key.startsWith("http")) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL)
        // no picture is made that nobody sees
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, on).build()
    }

    /** The window is not seen: the decoders are given back, the place stays. */
    fun rest() { player.pause(); save(); if (!ended && fault == null) player.stop() }
    fun wake() {
        if (player.playbackState == Player.STATE_IDLE && fault == null && key.isNotEmpty()) player.prepare()
        // the window has a new surface: the last picture is drawn on it once more
        else if (ended && fault == null && dur > 0) { again = true; player.pause(); player.seekTo(dur) }
    }
    private var again = false

    fun close() {
        save()
        seeker.drop()
        player.release()
    }

    // ---- moving ----

    fun toggle() {
        when {
            ended -> { player.seekTo(0); player.play() }
            player.playWhenReady -> player.pause()
            else -> { wake(); player.play() }
        }
    }

    fun seek(ms: Long) = player.seekTo(ms.coerceIn(0, last()))
    fun jump(by: Long) { if (scrub == null) seeker.jump(by, last()) }
    private fun last() = if (dur > 200) dur - 200 else Long.MAX_VALUE
    /** The film itself follows the finger. */
    fun scrubTo(ms: Long) { val t = ms.coerceIn(0, dur.coerceAtLeast(0)); scrub = t; seeker.to(t.coerceAtMost(last())) }
    fun scrubEnd(go: Boolean = true) { scrub = null; seeker.end(go) }

    fun speed(v: Float) { change(setup.copy(speed = v)); player.setPlaybackSpeed(v) }

    /** Another speed only while a finger rests; null = back to the set one. */
    fun hold(v: Float?) { player.setPlaybackSpeed(v ?: setup.speed); jumps++ }

    fun repeatOne() { repeat = !repeat; player.repeatMode = if (repeat) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF }

    /** First call: start of the loop, second: its end, third: off. */
    fun ab() {
        val p = pos
        when {
            a < 0 -> a = p
            b < 0 -> if (p > a + 500) {
                b = p
                loop = player.createMessage { _, _ -> if (b > 0) player.seekTo(a) }.setPosition(p).setDeleteAfterDelivery(false).setLooper(Looper.getMainLooper()).send()
                player.seekTo(a)
            } else a = p
            else -> { loop?.cancel(); loop = null; a = -1; b = -1 }
        }
    }

    /** Stops after [minutes], fading out; 0 = at the end of this film; null = off. */
    fun sleep(minutes: Int?) {
        sleepJob?.cancel()
        player.volume = 1f
        sleepAt = when (minutes) { null -> null; 0 -> 0L; else -> System.currentTimeMillis() + minutes * 60_000L }
        if (minutes == null || minutes == 0) return
        sleepJob = scope.launch {
            delay(minutes * 60_000L - 6000)
            for (i in 30 downTo 0) { player.volume = i / 30f; delay(200) }
            player.pause()
            player.volume = 1f
            sleepAt = null
        }
    }

    // ---- settings of this film ----

    private fun change(s: Setup) { setup = s; save() }

    /** Gives speed and delays of [setup] to the player. */
    private fun use() { player.setPlaybackSpeed(setup.speed); shift() }

    private fun shift() {
        videoShift = setup.audioDelay * 1000L
        textShift = (setup.audioDelay - setup.subDelay) * 1000L
        jumps++
        // inside subtitles are read once, on the way forward: a seek brings them again at their new time.
        // Not when the film is over: that seek would end it once more and go on to the next one
        val s = player.playbackState
        if ((subNow.startsWith("t:") || sub2Now.startsWith("t:")) && s != Player.STATE_IDLE && s != Player.STATE_ENDED) player.seekTo(pos)
    }

    fun picture(mode: Int, zoom: Float, x: Float, y: Float) = change(setup.picture(mode, zoom, x, y, defaultFit))
    fun audioDelay(ms: Int) { change(setup.copy(audioDelay = ms.coerceIn(-5000, 5000))); shift() }
    fun subDelay(ms: Int) { change(setup.copy(subDelay = ms.coerceIn(-3_600_000, 3_600_000))); shift() }

    /** The time inside the subtitle file that belongs to the picture on screen. */
    val subPos: Long get() = pos + setup.audioDelay - setup.subDelay

    fun audio(id: String) { change(setup.copy(audio = id)); audio() }

    /** [id] = "off", a track id or "f:" + path */
    fun sub(id: String) {
        badFiles.clear()
        change(setup.copy(sub = id, sub2 = if (setup.sub2 == id || id == "off") "" else setup.sub2))
        subs()
    }

    fun sub2(id: String) { badFiles.clear(); change(setup.copy(sub2 = id)); subs() }

    // ---- tracks ----

    private fun tracks(t: Tracks) {
        val au = ArrayList<Track>()
        val tx = ArrayList<Track>()
        val seen = HashMap<String, Int>()
        for (g in t.groups) {
            val sound = g.type == C.TRACK_TYPE_AUDIO
            if (!sound && g.type != C.TRACK_TYPE_TEXT) continue
            val list = if (sound) au else tx
            for (i in 0 until g.length) {
                val f = g.getTrackFormat(i)
                val l = f.language ?: "und"
                val n = seen.merge("${g.type}$l", 1, Int::plus)!! - 1
                val label = f.label?.takeIf { it.isNotBlank() }
                val number = Fmt.num(list.size + 1)
                val main = langName(l).ifEmpty { label ?: if (sound) tr("صدای $number", "Audio $number") else tr("زیرنویس $number", "Subtitle $number") }
                val channels = if (!sound) null else when (f.channelCount) { 1 -> tr("تک‌کاناله", "Mono"); 2 -> tr("استریو", "Stereo"); 6 -> tr("۵٫۱", "5.1"); 8 -> tr("۷٫۱", "7.1"); else -> null }
                list.add(Track("t:$l#$n", main, l, parts(label.takeIf { it != main }, channels), g, i, g.isTrackSupported(i), g.isTrackSelected(i)))
            }
        }
        audios = au
        texts = tx
        if (t.isEmpty) return
        if (t.containsType(C.TRACK_TYPE_VIDEO) && !t.isTypeSupported(C.TRACK_TYPE_VIDEO, true)) {
            if (au.none { it.ok }) fault = Fault.BAD else Toaster.show(tr("تصویر این فیلم روی این گوشی پخش نمی‌شود", "This phone cannot show the picture of this film"), danger = true)
        } else if (au.isNotEmpty() && au.none { it.ok }) Toaster.show(tr("صدای این فیلم روی این گوشی پخش نمی‌شود", "This phone cannot play the sound of this film"), danger = true)
        audio()
        subs()
    }

    private fun pick(list: List<Track>, id: String): Track? = list.find { it.id == id && it.ok } ?: list.find { it.ok && it.id.substringBefore('#') == id.substringBefore('#') }

    private fun audio() {
        if (setup.audio.isEmpty()) return
        val t = pick(audios, setup.audio) ?: return
        if (!t.on) player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.index)).build()
    }

    /** The subtitle to show when the viewer did not choose: one in the language of the app first, then any file beside the film. */
    private fun auto(): String {
        val mine = if (Lang.fa) "fa" else "en"
        val f = files.filter { it.file.path !in badFiles }
        return f.find { it.lang == mine }?.let { "f:" + it.file.path }
            ?: texts.find { it.ok && it.lang.startsWith(mine) }?.id
            ?: f.firstOrNull()?.let { "f:" + it.file.path }
            ?: texts.find { it.ok && it.group.getTrackFormat(it.index).selectionFlags and C.SELECTION_FLAG_FORCED != 0 }?.id
            ?: ""
    }

    private fun resolve(want: String): String? = when {
        want == "off" -> ""
        want.startsWith("f:") -> want.takeIf { it.substring(2) !in badFiles }
        want.startsWith("t:") -> pick(texts, want)?.id
        else -> null
    }

    private fun subs() {
        if (!filesReady) return
        val one = resolve(setup.sub) ?: auto()
        var two = if (setup.sub2.isEmpty() || one.isEmpty()) "" else resolve(setup.sub2) ?: ""
        // the player gives out one inside track at a time
        if (two == one || two.startsWith("t:") && one.startsWith("t:")) two = ""
        if (one != subNow) { subNow = one; insideJob?.cancel(); insideJob = null; inside = null; reading?.cancel(); reading = read(one) { cues = it } }
        if (two != sub2Now) { sub2Now = two; reading2?.cancel(); reading2 = read(two) { cues2 = it } }
        val t = texts.find { it.id == one || it.id == two }
        if (t == null) live = emptyList()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, t == null)
            .apply { if (t != null) setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.index)) else clearOverridesOfType(C.TRACK_TYPE_TEXT) }.build()
    }

    private fun read(id: String, set: (SubTrack?) -> Unit): Job? {
        if (!id.startsWith("f:")) { set(null); if (id == subNow) synced = false; return null }
        return scope.launch {
            val f = File(id.substring(2))
            // these count in pictures: the film must tell its rate first
            if (f.extension.equals("sub", true)) withTimeoutOrNull(4000) { while (player.videoFormat == null) delay(60) }
            val fps = fps
            val film = path
            val (t, own) = withContext(Io.disk) {
                val t = runCatching { if (f.length() > 12 shl 20) null else Subtitles.parse(f.name, f.readBytes(), fps) }.onFailure { warn("subtitle ${f.path}", it) }.getOrNull()
                t to if (t == null || film == null) null else Synced.load(File(film), f, t)
            }
            if (id == subNow) synced = own != null
            if (t == null || t.isEmpty) {
                set(null)
                badFiles.add(f.path)
                Toaster.show(tr("این زیرنویس خوانده نشد", "This subtitle could not be read"), danger = true)
                subs()
            } else set(own ?: t)
        }
    }

    /** Collects the text of the inside subtitle for search and sync. The film must be read once from start to end, so this happens only when asked. */
    fun readInside() {
        val n = insideTrack(texts.map { it.id to it.group.getTrackFormat(it.index).sampleMimeType }, subNow)
        val u = path ?: return
        // a closed caption is not among them: without this its page would load for ever
        if (n < 0 && subNow.startsWith("t:")) inside = SubTrack.EMPTY
        if (n < 0 || insideJob != null) return
        insideJob = scope.launch {
            inside = withContext(Io.disk) {
                val x = MediaExtractorCompat(c)
                try {
                    x.setDataSource(u)
                    val t = (0 until x.trackCount).filter { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == MimeTypes.APPLICATION_MEDIA3_CUES }.getOrNull(n) ?: return@withContext SubTrack.EMPTY
                    x.selectTrack(t)
                    val decoder = CueDecoder()
                    var b = ByteBuffer.allocate(1 shl 14)
                    // the core reads plain subtitle text, with all its repairs
                    val out = StringBuilder()
                    while (x.sampleTime >= 0) {
                        ensureActive()
                        val size = x.sampleSize.toInt()
                        if (size > b.capacity()) b = ByteBuffer.allocate(size * 2)
                        b.clear()
                        val got = x.readSampleData(b, 0)
                        val q = decoder.decode(x.sampleTime, b.array(), b.arrayOffset(), got)
                        val text = q.cues.mapNotNull { it.text?.toString()?.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
                        if (text.isNotEmpty()) out.append(stamp(q.startTimeUs)).append(" --> ").append(stamp(if (q.durationUs > 0) q.endTimeUs else q.startTimeUs + 3_000_000)).append('\n').append(text).append("\n\n")
                        if (!x.advance()) break
                    }
                    Subtitles.parse("inside.srt", out.toString())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    warn("inside subtitle", e)
                    SubTrack.EMPTY
                } finally {
                    x.release()
                }
            }
        }
    }

    private fun stamp(us: Long): String { val ms = us / 1000; return "%02d:%02d:%02d,%03d".format(Locale.ROOT, ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000) }

    private fun said(q: Cue): Said? {
        val top = q.lineType == Cue.LINE_TYPE_FRACTION && q.line != Cue.DIMEN_UNSET && q.line < .4f
        val t = q.text ?: return if (q.bitmap != null) Said("", emptyList(), top, q) else null
        val s = t.toString().trim()
        if (s.isEmpty()) return null
        val fixed = SubText.fixRtl(s)
        val spans = ArrayList<SubSpan>(0)
        // styles count only when the letters kept their places
        if (t is Spanned && fixed == t.toString()) {
            for (x in t.getSpans(0, t.length, StyleSpan::class.java))
                spans.add(SubSpan(t.getSpanStart(x), t.getSpanEnd(x), x.style and Typeface.BOLD != 0, x.style and Typeface.ITALIC != 0, 0))
            for (x in t.getSpans(0, t.length, ForegroundColorSpan::class.java))
                if (x.foregroundColor and 0xFFFFFF != 0xFFFFFF) spans.add(SubSpan(t.getSpanStart(x), t.getSpanEnd(x), false, false, x.foregroundColor or (0xFF shl 24)))
        }
        return Said(fixed, spans, top)
    }

    // ---- loudness ----

    private val am = c.getSystemService(AudioManager::class.java)
    private val steps = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

    /** 0..2: up to 1 is the volume of the phone, above it the sound of the film is lifted */
    var loud by mutableFloatStateOf(am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / steps)
        private set

    /** The volume may have been changed from outside. */
    fun hearVolume() {
        val v = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (v != Frame.volume(loud, steps).first) { loud = v.toFloat() / steps; raise() }
    }

    fun loud(v: Float) {
        loud = v.coerceIn(0f, 2f)
        val step = Frame.volume(loud, steps).first
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) != step) runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0) }.onFailure { warn("volume", it) }
        raise()
    }

    /** One press of a volume key. */
    fun loudStep(up: Boolean) {
        val one = 1f / steps
        loud(if (up) if (loud >= .999f) loud + .1f else (loud + one).coerceAtMost(1f) else if (loud > 1.001f) (loud - .1f).coerceAtLeast(1f) else loud - one)
    }

    /** Over 100 % the sound of the film itself is made louder. */
    private fun raise() { lift.gain = Math.pow(10.0, Frame.volume(loud, steps).second / 2000.0).toFloat() }

    // ---- links of other apps ----

    private fun nameOf(u: Uri): String? = runCatching {
        c.contentResolver.query(u, arrayOf("_display_name"), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    /** The file behind a content link, when we can reach it: only then are its subtitles and neighbours known. */
    private fun fileOf(u: Uri): String? {
        val p = runCatching { c.contentResolver.query(u, arrayOf("_data"), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
        if (p != null && File(p).canRead()) return p
        val q = runCatching { c.contentResolver.openFileDescriptor(u, "r")?.use { android.system.Os.readlink("/proc/self/fd/${it.fd}") } }.getOrNull()
        return q?.takeIf { it.startsWith("/storage/") && File(it).canRead() }
    }

    private companion object {
        /** the next card comes this long before the end */
        const val OFFER = 20_000L

        /** films up to this length go on to the next one without a card */
        const val SHORT = 60_000L
    }
}
