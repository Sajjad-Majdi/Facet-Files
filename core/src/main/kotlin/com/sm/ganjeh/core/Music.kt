package com.sm.ganjeh.core

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.withContext

/** What plays now (or stands paused). */
data class Now(
    val song: Song,
    /** place in [Music.queue] */
    val index: Int,
    val playing: Boolean,
    val shuffle: Boolean,
    /** 0 = off, 1 = the whole queue, 2 = this song */
    val repeat: Int,
    val speed: Float,
)

/**
 * The music player as the UI sees it. All calls on the main thread. The real player lives in [PlayService];
 * until the first play only the saved queue is shown and nothing heavy is loaded.
 */
@androidx.annotation.OptIn(UnstableApi::class)
object Music {
    private val main = MainScope()
    private val _now = MutableStateFlow<Now?>(null)
    private val _queue = MutableStateFlow<List<Song>>(emptyList())
    private val _sleep = MutableStateFlow<Long?>(null)
    private val _error = MutableStateFlow<Song?>(null)
    val now: StateFlow<Now?> get() = _now
    val queue: StateFlow<List<Song>> get() = _queue

    /** When the sleep timer ends (wall clock ms), 0 = at the end of this song, null = off. */
    val sleepAt: StateFlow<Long?> get() = _sleep

    /** The song that could not be played last (then the next one starts). Reset with [errorSeen]. */
    val error: StateFlow<Song?> get() = _error
    fun errorSeen() { _error.value = null }

    private val savedQueue = Pref("music.queue", "")
    private val savedIndex = Pref("music.index", 0)
    private val savedPos = Pref("music.pos", 0L)
    private val savedMode = Pref("music.mode", 0)
    private val savedSpeed = Pref("music.speed", 1f)

    internal var player: ExoPlayer? = null
    private var controller: ListenableFuture<MediaController>? = null
    private var sleepJob: Job? = null
    private var restored = false

    /** Shows the last song again after a start of the app. Cheap; waits for the library. */
    fun restore() {
        if (restored) return
        restored = true
        main.launch {
            val saved = savedQueue.value
            if (saved.isEmpty() || _now.value != null) return@launch
            val songs = Index.songs.filterNotNull().first()
            val (q, i) = withContext(Io.disk) { resolve(saved, songs) } ?: return@launch
            if (_now.value != null) return@launch
            _queue.value = q
            _now.value = Now(q[i], i, false, savedMode.value and 1 != 0, savedMode.value shr 1, savedSpeed.value)
        }
    }

    private fun resolve(saved: String, songs: List<Song>): Pair<List<Song>, Int>? {
        val m = HashMap<String, Song>(songs.size * 2)
        for (s in songs) m[s.path] = s
        val paths = saved.split('\n')
        val want = paths.getOrNull(savedIndex.value)
        val q = paths.mapNotNull { m[it] }
        return if (q.isEmpty()) null else q to q.indexOfFirst { it.path == want }.coerceAtLeast(0)
    }

    /** Where the song is now, in ms. Read it per frame only while something shows it. */
    fun position(): Long = player?.currentPosition ?: savedPos.value
    fun duration(): Long = player?.duration?.takeIf { it > 0 } ?: _now.value?.song?.dur?.toLong() ?: 0

    fun play(list: List<Song>, index: Int = 0, startMs: Long = 0, shuffle: Boolean? = null) {
        if (list.isEmpty()) return
        _queue.value = list
        val i = index.coerceIn(list.indices)
        _now.value = Now(list[i], i, true, shuffle ?: _now.value?.shuffle ?: false, _now.value?.repeat ?: 0, savedSpeed.value)
        savedPos.value = startMs
        withPlayer { p ->
            load(p, i, startMs)
            p.play()
        }
    }

    fun shuffleAll(list: List<Song>) { if (list.isNotEmpty()) play(list, list.indices.random(), shuffle = true) }

    private fun load(p: ExoPlayer, index: Int, pos: Long) {
        val n = _now.value ?: return
        p.shuffleModeEnabled = n.shuffle
        p.repeatMode = mode(n.repeat)
        p.playbackParameters = PlaybackParameters(savedSpeed.value)
        p.setMediaItems(_queue.value.map(::item), index, pos)
        p.prepare()
        save()
    }

    fun toggle() = withPlayer { p ->
        if (p.mediaItemCount == 0) _now.value?.let { load(p, it.index, savedPos.value) }
        if (p.isPlaying) p.pause() else {
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(0, 0)
            p.play()
        }
    }

    fun pause() { player?.pause() }
    fun next() = ready { it.seekToNextMediaItem() }

    /** Back to the start of the song, or to the one before when it has just begun. */
    fun prev() = ready { if (it.currentPosition > 4000 || !it.hasPreviousMediaItem()) it.seekTo(0) else it.seekToPreviousMediaItem() }

    /** The song before, always (for the cover swipe). */
    fun prevSong() = ready { it.seekToPreviousMediaItem() }
    fun seek(ms: Long) { savedPos.value = ms; player?.seekTo(ms) }
    fun jump(index: Int) = ready { it.seekTo(index, 0); it.play() }

    /** The neighbours in playing order (shuffle respected), null at the ends. */
    fun peekNext(): Song? = neighbour(true)
    fun peekPrev(): Song? = neighbour(false)
    private fun neighbour(next: Boolean): Song? {
        val p = player
        val i = if (p != null && p.mediaItemCount > 0) (if (next) p.nextMediaItemIndex else p.previousMediaItemIndex)
        else (_now.value?.index ?: return null) + if (next) 1 else -1
        return _queue.value.getOrNull(i)
    }

    /** Runs on a player that already holds the queue. */
    private fun ready(f: (ExoPlayer) -> Unit) = withPlayer { p ->
        if (p.mediaItemCount == 0) _now.value?.let { load(p, it.index, savedPos.value) }
        f(p)
    }

    fun playNext(songs: List<Song>) = insert(songs, (_now.value?.index ?: -1) + 1)
    fun enqueue(songs: List<Song>) = insert(songs, _queue.value.size)
    private fun insert(songs: List<Song>, at: Int) {
        if (_now.value == null) { play(songs); return }
        _queue.value = _queue.value.toMutableList().apply { addAll(at.coerceIn(0, size), songs) }
        player?.takeIf { it.mediaItemCount > 0 }?.addMediaItems(at, songs.map(::item))
        save()
    }

    fun removeAt(index: Int) {
        val q = _queue.value
        if (index !in q.indices) return
        if (q.size == 1) { stop(); return }
        _queue.value = q.toMutableList().apply { removeAt(index) }
        val p = player
        if (p != null && p.mediaItemCount > 0) p.removeMediaItem(index)
        else _now.value?.let { n ->
            val i = (if (index < n.index) n.index - 1 else n.index).coerceAtMost(_queue.value.lastIndex)
            _now.value = n.copy(song = _queue.value[i], index = i)
        }
        save()
    }

    fun move(from: Int, to: Int) {
        val q = _queue.value.toMutableList()
        if (from !in q.indices || to !in q.indices || from == to) return
        q.add(to, q.removeAt(from))
        _queue.value = q
        val p = player
        if (p != null && p.mediaItemCount > 0) p.moveMediaItem(from, to)
        else _now.value?.let { n -> _now.value = n.copy(index = q.indexOf(n.song)) }
        save()
    }

    fun setShuffle(on: Boolean) { _now.value = _now.value?.copy(shuffle = on); player?.shuffleModeEnabled = on; saveMode() }
    fun setRepeat(m: Int) { _now.value = _now.value?.copy(repeat = m); player?.repeatMode = mode(m); saveMode() }
    fun setSpeed(v: Float) { savedSpeed.value = v; _now.value = _now.value?.copy(speed = v); player?.playbackParameters = PlaybackParameters(v) }
    private fun mode(m: Int) = when (m) { 1 -> Player.REPEAT_MODE_ALL; 2 -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF }

    /** Stops after [minutes], fading out; 0 = at the end of this song; null = off. */
    fun sleep(minutes: Int?) {
        sleepJob?.cancel()
        player?.pauseAtEndOfMediaItems = minutes == 0
        _sleep.value = when (minutes) { null -> null; 0 -> 0L; else -> System.currentTimeMillis() + minutes * 60_000L }
        if (minutes == null || minutes == 0) return
        sleepJob = main.launch {
            delay(minutes * 60_000L - 6000)
            for (i in 30 downTo 0) { player?.volume = i / 30f; delay(200) }
            player?.pause()
            player?.volume = 1f
            _sleep.value = null
        }
    }

    /** Ends playing and forgets the queue (the disc leaves the dock). */
    fun stop() {
        sleep(null)
        savedQueue.value = ""
        savedPos.value = 0
        _now.value = null
        _queue.value = emptyList()
        player?.run { stop(); clearMediaItems() }
        controller?.let { MediaController.releaseFuture(it) }
        controller = null
    }

    private fun withPlayer(f: (ExoPlayer) -> Unit) {
        player?.let { f(it); return }
        val c = Core.app
        val fut = controller ?: MediaController.Builder(c, SessionToken(c, ComponentName(c, PlayService::class.java))).buildAsync().also { controller = it }
        fut.addListener({
            val p = player
            if (p != null) f(p) else { controller = null; warn("player service did not start") }
        }, ContextCompat.getMainExecutor(c))
    }

    private fun item(s: Song) = MediaItem.Builder().setMediaId(s.id.toString()).setUri(s.uri).setMediaMetadata(
        MediaMetadata.Builder().setTitle(s.title).setArtist(s.artist.ifEmpty { null }).setAlbumTitle(s.album.ifEmpty { null }).setIsPlayable(true).setIsBrowsable(false).build(),
    ).build()

    private fun saveMode() { _now.value?.let { savedMode.value = (if (it.shuffle) 1 else 0) or (it.repeat shl 1) } }
    private fun save() {
        val q = _queue.value
        val i = _now.value?.index ?: 0
        val from = if (q.size > 3000) (i - 1000).coerceIn(0, q.size - 3000) else 0
        savedIndex.value = i - from
        Core.scope.launch(Io.serial) { savedQueue.value = q.subList(from, minOf(q.size, from + 3000)).joinToString("\n") { it.path } }
        saveMode()
    }

    internal fun savePos() { player?.takeIf { it.mediaItemCount > 0 }?.let { savedPos.value = it.currentPosition } }

    // ---- called by the service ----

    internal val listener = object : Player.Listener {
        private var tick: Job? = null
        override fun onEvents(p: Player, e: Player.Events) {
            val n = _now.value ?: return
            if (p.mediaItemCount == 0) return
            val i = p.currentMediaItemIndex
            val s = _queue.value.getOrNull(i) ?: return
            val playing = p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE
            _now.value = n.copy(song = s, index = i, playing = playing)
            savedIndex.value = i
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            savePos()
            tick?.cancel()
            if (isPlaying) tick = main.launch { while (true) { delay(20_000); savePos() } }
        }

        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            savePos()
            countLater()
            if (_sleep.value == 0L && reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) sleep(null)
        }

        override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && _sleep.value == 0L) sleep(null)
        }

        override fun onPlayerError(error: PlaybackException) {
            val p = player ?: return
            warn("play ${p.currentMediaItem?.localConfiguration?.uri}", error)
            _error.value = _queue.value.getOrNull(p.currentMediaItemIndex)
            if (p.hasNextMediaItem() && ++fails < 5) { p.seekToNextMediaItem(); p.prepare() } else fails = 0
        }

        override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) fails = 0 }
    }
    private var fails = 0

    /** A song counts as played after half a minute (or half of it). */
    private fun countLater() {
        val p = player ?: return
        val s = _queue.value.getOrNull(p.currentMediaItemIndex) ?: return
        val at = if (s.dur in 1..59_999) s.dur / 2L else 30_000L
        p.createMessage { _, _ -> Store.played(s.path) }.setPosition(p.currentMediaItemIndex, at).setLooper(Core.app.mainLooper).send()
    }

    /** For a play button pressed on a headset or in the system's player card after our process was gone. */
    internal suspend fun resumeItems(): MediaSession.MediaItemsWithStartPosition? {
        Index.start()
        val songs = Index.songs.filterNotNull().first()
        val (q, i) = resolve(savedQueue.value, songs) ?: return null
        return withContext(kotlinx.coroutines.Dispatchers.Main) {
            _queue.value = q
            _now.value = Now(q[i], i, false, savedMode.value and 1 != 0, savedMode.value shr 1, savedSpeed.value)
            MediaSession.MediaItemsWithStartPosition(q.map(::item), i, savedPos.value)
        }
    }
}

/** Shared by the music and the video player: platform decoders first, our software sound decoder for AC3, DTS and friends. */
@androidx.annotation.OptIn(UnstableApi::class)
fun renderers() = DefaultRenderersFactory(Core.app)
    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
    .setEnableDecoderFallback(true)

@androidx.annotation.OptIn(UnstableApi::class)
class PlayService : MediaSessionService() {
    private var session: MediaSession? = null
    private val main = MainScope()
    private val heart = SessionCommand("heart", Bundle.EMPTY)

    override fun onCreate() {
        super.onCreate()
        val p = ExoPlayer.Builder(this, renderers())
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
        p.addListener(Music.listener)
        Music.player = p
        Eq.attach(p)
        val open = packageManager.getLaunchIntentForPackage(packageName)!!.setAction("com.sm.ganjeh.NOW").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        session = MediaSession.Builder(this, p)
            .setSessionActivity(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setCallback(Callback())
            .build()
        main.launch { Store.hearts.drop(1).collect { buttons() } }
        main.launch { Music.now.collect { buttons() } }
    }

    private var shown: Boolean? = null
    private fun buttons() {
        val s = Music.now.value?.song ?: return
        val on = s.path in Store.hearts.value
        if (on == shown) return
        shown = on
        session?.setMediaButtonPreferences(
            listOf(
                CommandButton.Builder(if (on) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                    .setDisplayName("♥").setSessionCommand(heart).build(),
            ),
        )
    }

    private inner class Callback : MediaSession.Callback {
        override fun onConnect(s: MediaSession, c: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            MediaSession.ConnectionResult.AcceptedResultBuilder(s)
                .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(heart).build())
                .build()

        override fun onCustomCommand(s: MediaSession, c: MediaSession.ControllerInfo, cmd: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            if (cmd.customAction == "heart") Music.now.value?.song?.path?.let { Store.setHeart(it, it !in Store.hearts.value) }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onPlaybackResumption(s: MediaSession, c: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val f = com.google.common.util.concurrent.SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            main.launch {
                val r = Music.resumeItems()
                if (r != null) f.set(r) else f.setException(IllegalStateException("nothing to resume"))
            }
            return f
        }
    }

    override fun onGetSession(c: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = Music.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        Music.savePos()
        Music.player = null
        Eq.detach()
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }
}
