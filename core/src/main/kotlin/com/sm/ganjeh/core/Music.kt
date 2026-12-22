package com.sm.ganjeh.core

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Timeline
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.sm.ganjeh.core.text.Fmt
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.random.Random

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
 * The playing order over the player's own item list: at place p plays item [at] of p. The queue the user sees is always the playing order,
 * so "next", moving and shuffling only change this and never touch the items (cheap with 10,000 songs, no gap in the sound).
 * [rank] of an item = where it stood before anything was shuffled.
 */
class Order(val at: IntArray, val rank: IntArray = IntArray(at.size) { it }) {
    val size get() = at.size
    fun placeOf(item: Int) = at.indexOf(item)

    /** [n] new items, which the player gets at the end of its list, play from [place] on. */
    fun insert(place: Int, n: Int): Order {
        val r = IntArray(size + n)
        at.copyInto(r, 0, 0, place)
        for (i in 0 until n) r[place + i] = size + i
        at.copyInto(r, place + n, place, size)
        // unshuffled they stay behind the item they were put behind
        val after = if (place == 0) -1 else rank[at[place - 1]]
        return Order(r, IntArray(size + n) { i -> if (i >= size) after + 1 + i - size else if (rank[i] > after) rank[i] + n else rank[i] })
    }

    /** Without the item at [place]; the player drops it from its list too. */
    fun remove(place: Int): Order {
        val gone = at[place]
        return Order(
            IntArray(size - 1) { i -> val v = at[if (i < place) i else i + 1]; if (v > gone) v - 1 else v },
            IntArray(size - 1) { i -> val v = rank[if (i < gone) i else i + 1]; if (v > rank[gone]) v - 1 else v },
        )
    }

    /** Moves by hand; [keep] = this is the order to come back to as well. */
    fun move(from: Int, to: Int, keep: Boolean): Order {
        val r = at.copyOf()
        if (from < to) at.copyInto(r, from, from + 1, to + 1) else at.copyInto(r, to + 1, to, from)
        r[to] = at[from]
        return Order(r, if (keep) IntArray(size).also { for (p in r.indices) it[r[p]] = p } else rank)
    }

    /** All items in chance order, [first] at the start: nothing is left out of a shuffled list. */
    fun mixed(first: Int, rnd: Random = Random): Order {
        val r = IntArray(size) { it }
        r.shuffle(rnd)
        val i = r.indexOf(first)
        if (i > 0) { r[i] = r[0]; r[0] = first }
        return Order(r, rank)
    }

    /** Back to the order before the shuffling. */
    fun sorted() = Order(IntArray(size).also { for (i in rank.indices) it[rank[i]] = i }, rank)

    /** The same playing order with other item numbers: the one at [place] is 0, those after it follow. So the player can start with a few. */
    fun from(place: Int): Order {
        val n = size
        return Order(IntArray(n) { p -> Math.floorMod(p - place, n) }, IntArray(n) { i -> rank[at[(place + i) % n]] })
    }

    companion object {
        fun straight(n: Int) = Order(IntArray(n) { it })
    }
}

/**
 * The music player as the UI sees it. All calls on the main thread. The real player lives in [PlayService];
 * until the first play only the saved queue is shown and nothing heavy is loaded.
 */
@androidx.annotation.OptIn(UnstableApi::class)
object Music {
    /** Draws the picture of a song that has no cover, for the player card of the system. Set once at the start of the app. */
    @Volatile var picture: ((Song) -> Bitmap)? = null

    private val main = MainScope()
    private val _now = MutableStateFlow<Now?>(null)
    private val _queue = MutableStateFlow<List<Song>>(emptyList())
    private val _sleep = MutableStateFlow<Long?>(null)
    private val _error = MutableStateFlow<Song?>(null)
    val now: StateFlow<Now?> get() = _now

    /** The songs in the order they play (shuffled when shuffle is on). */
    val queue: StateFlow<List<Song>> get() = _queue

    /** When the sleep timer ends (wall clock ms), 0 = at the end of this song, null = off. */
    val sleepAt: StateFlow<Long?> get() = _sleep

    /** The song that could not be played last (then the next one starts). Reset with [errorSeen]. */
    val error: StateFlow<Song?> get() = _error
    fun errorSeen() { _error.value = null }

    private val savedIndex = Pref("music.index", 0)
    private val savedPos = Pref("music.pos", 0L)
    private val savedMode = Pref("music.mode", 0)
    private val savedSpeed = Pref("music.speed", 1f)

    /** The queue has its own file: a long one would make every small setting slow to save. One line per song in playing order: its rank, tab, path. */
    private val file by lazy { File(Core.app.noBackupFilesDir, "queue") }

    internal var player: ExoPlayer? = null
    private var controller: ListenableFuture<MediaController>? = null
    private var sleepJob: Job? = null
    private var order = Order.straight(0)

    /** the user has ended the music: nothing brings the old queue back */
    private var ended = false

    init {
        // files that were renamed, retagged or removed: the queue follows
        main.launch { Index.songs.filterNotNull().collectLatest { follow(it) } }
    }

    /** Shows the last song again after a start of the app. Cheap; waits for the library. */
    fun restore() { main.launch { wake() } }

    /** The same for callers that need it now (widget, headset). False = there is nothing to play. */
    suspend fun wake(): Boolean = withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
        if (_now.value != null) return@withContext true
        if (ended || !Core.hasAccess()) return@withContext false
        val lines = withContext(Io.disk) { runCatching { file.readLines() }.getOrDefault(emptyList()) }
        if (lines.isEmpty()) return@withContext false
        Index.start()
        val songs = Index.songs.filterNotNull().first()
        val r = withContext(Io.disk) { resolve(lines, songs) }
        if (_now.value != null) return@withContext true
        if (ended) return@withContext false
        val (q, o, i) = r ?: return@withContext false
        order = o
        _queue.value = q
        _now.value = Now(q[i], i, false, savedMode.value and 1 != 0, savedMode.value shr 1, savedSpeed.value)
        true
    }

    private fun resolve(lines: List<String>, songs: List<Song>): Triple<List<Song>, Order, Int>? {
        val m = HashMap<String, Song>(songs.size * 2)
        for (s in songs) m[s.path] = s
        val q = ArrayList<Song>(lines.size)
        val items = ArrayList<Int>(lines.size)
        var at = 0
        lines.forEachIndexed { n, l ->
            val path = l.substringAfter('\t')
            val s = m[path] ?: if (path.startsWith("/") && File(path).isFile) looseSong(path, path.substringAfterLast('/').substringBeforeLast('.')) else return@forEachIndexed
            if (n <= savedIndex.value) at = q.size
            q.add(s)
            items.add(l.substringBefore('\t').toIntOrNull() ?: n)
        }
        if (q.isEmpty()) return null
        // numbers of songs that are gone leave holes: close them
        val rank = IntArray(items.size)
        items.indices.sortedBy { items[it] }.forEachIndexed { r, place -> rank[place] = r }
        return Triple(q, Order(IntArray(rank.size) { it }, rank), at)
    }

    /** Where the song is now, in ms. Read it per frame only while something shows it. */
    fun position(): Long = player?.takeIf { it.mediaItemCount > 0 }?.currentPosition ?: savedPos.value
    fun duration(): Long = player?.duration?.takeIf { it > 0 } ?: _now.value?.song?.dur?.toLong() ?: 0

    fun play(list: List<Song>, index: Int = 0, startMs: Long = 0, shuffle: Boolean? = null) {
        if (list.isEmpty()) return
        ended = false
        val i = index.coerceIn(list.indices)
        val mix = shuffle ?: _now.value?.shuffle ?: false
        order = Order.straight(list.size).let { if (mix) it.mixed(i) else it }
        _queue.value = if (mix) order.at.map { list[it] } else list
        _now.value = Now(list[i], if (mix) 0 else i, true, mix, _now.value?.repeat ?: (savedMode.value shr 1), savedSpeed.value)
        savedPos.value = startMs
        withPlayer { p ->
            load(p, startMs)
            p.play()
        }
    }

    fun shuffleAll(list: List<Song>) { if (list.isNotEmpty()) play(list, list.indices.random(), shuffle = true) }

    /** The songs as the player holds them: by item number. */
    private fun items(): List<Song> {
        val q = _queue.value
        val r = arrayOfNulls<Song>(q.size)
        for (p in q.indices) r[order.at[p]] = q[p]
        @Suppress("UNCHECKED_CAST")
        return r.asList() as List<Song>
    }

    private fun load(p: ExoPlayer, pos: Long) {
        val n = _now.value ?: return
        resuming = false
        p.repeatMode = mode(n.repeat)
        p.pauseAtEndOfMediaItems = _sleep.value == 0L
        p.playbackParameters = PlaybackParameters(savedSpeed.value)
        // the player starts with the next few songs; a list of thousands follows in pieces, so that a tap never stalls the screen
        order = order.from(n.index)
        val all = items()
        p.setMediaItems(all.subList(0, minOf(FIRST, all.size)).map(::item), 0, pos)
        arrange(p)
        p.prepare()
        save()
        filling?.cancel()
        filling = if (all.size <= FIRST) null else main.launch {
            var at = FIRST
            while (at < all.size) {
                val to = minOf(at + PIECE, all.size)
                val piece = withContext(kotlinx.coroutines.Dispatchers.Default) { all.subList(at, to).map(::item) }
                p.addMediaItems(piece)
                arrange(p)
                at = to
                delay(30)
            }
            filling = null
        }
    }

    private const val FIRST = 40
    private const val PIECE = 400
    private var filling: Job? = null

    /** Before the queue is changed or left out of turn, the player must hold all of it. */
    private fun fill(p: ExoPlayer) {
        val f = filling ?: return
        f.cancel()
        filling = null
        p.addMediaItems(items().let { it.subList(p.mediaItemCount, it.size) }.map(::item))
        arrange(p)
    }

    /** Gives the player our order. It always plays "shuffled"; a straight order is one of them. */
    private fun arrange(p: ExoPlayer) {
        val n = p.mediaItemCount
        p.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(if (n == order.size) order.at else order.at.filter { it < n }.toIntArray(), 0))
        p.shuffleModeEnabled = true
    }

    private fun loaded() = player?.takeIf { it.mediaItemCount > 0 }

    /** The player with the whole queue in it, null when nothing is loaded. */
    private fun whole() = loaded()?.also(::fill)

    fun toggle() = ready { p ->
        if (p.playWhenReady && p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE && (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING)) p.pause()
        else start(p)
    }

    /** Plays on from here, also after the end, an error or a loss of the sound to another app. */
    fun resume() = ready(::start)

    private fun start(p: ExoPlayer) {
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(order.at[0], 0)
        if (p.playWhenReady) p.pause()
        p.play()
    }

    fun pause() { player?.pause() }
    fun next() = ready { it.seekToNextMediaItem() }

    /** Back to the start of the song, or to the one before when it has just begun. */
    fun prev() = ready { if (!it.hasPreviousMediaItem()) fill(it); if (it.currentPosition > 4000 || !it.hasPreviousMediaItem()) it.seekTo(0) else it.seekToPreviousMediaItem() }

    /** The song before, always (for the cover swipe). */
    fun prevSong() = ready { if (!it.hasPreviousMediaItem()) fill(it); it.seekToPreviousMediaItem() }
    fun seek(ms: Long) { savedPos.value = ms; loaded()?.seekTo(ms) }

    /** To a place of the queue; [play] false keeps a paused player paused. */
    fun jump(index: Int, play: Boolean = true) = ready { p ->
        val item = order.at.getOrNull(index) ?: return@ready
        if (item >= p.mediaItemCount) fill(p)
        p.seekTo(item, 0)
        if (play) start(p)
    }

    /** The neighbours in playing order (shuffle respected), null at the ends. */
    fun peekNext(): Song? = neighbour(1)
    fun peekPrev(): Song? = neighbour(-1)
    private fun neighbour(d: Int): Song? {
        val n = _now.value ?: return null
        val q = _queue.value
        return q.getOrNull(n.index + d) ?: if (n.repeat == 1 && q.size > 1) q[Math.floorMod(n.index + d, q.size)] else null
    }

    /** Runs on a player that already holds the queue. */
    private fun ready(f: (ExoPlayer) -> Unit) = withPlayer { p ->
        if (_now.value == null) return@withPlayer
        if (p.mediaItemCount == 0) load(p, savedPos.value)
        f(p)
    }

    fun playNext(songs: List<Song>) = insert(songs, (_now.value?.index ?: -1) + 1)
    fun enqueue(songs: List<Song>) = insert(songs, _queue.value.size)

    /** Puts songs at a place of the queue (undo of a removal). */
    fun insert(songs: List<Song>, at: Int) {
        if (songs.isEmpty()) return
        if (_now.value == null) { play(songs); return }
        val q = _queue.value
        val place = at.coerceIn(0, q.size)
        val p = whole()
        order = order.insert(place, songs.size)
        _queue.value = ArrayList<Song>(q.size + songs.size).apply { addAll(q); addAll(place, songs) }
        _now.value?.let { if (place <= it.index) _now.value = it.copy(index = it.index + songs.size) }
        p?.let { it.addMediaItems(songs.map(::item)); arrange(it) }
        save()
    }

    fun removeAt(index: Int) {
        val q = _queue.value
        if (index !in q.indices) return
        if (q.size == 1) { stop(); return }
        val item = order.at[index]
        val whole = whole()
        order = order.remove(index)
        _queue.value = q.toMutableList().apply { removeAt(index) }
        _now.value?.let { n ->
            val i = (if (index < n.index) n.index - 1 else n.index).coerceAtMost(q.size - 2)
            _now.value = n.copy(song = _queue.value[i], index = i)
            if (index == n.index) savedPos.value = 0
        }
        whole?.let { p ->
            // the player would go on in item order: tell it where first
            if (p.currentMediaItemIndex == item) _now.value?.let { n -> order.at[n.index].let { new -> p.seekTo(if (new >= item) new + 1 else new, 0) } }
            p.removeMediaItem(item)
            arrange(p)
        }
        save()
    }

    fun move(from: Int, to: Int) {
        val q = _queue.value.toMutableList()
        if (from !in q.indices || to !in q.indices || from == to) return
        q.add(to, q.removeAt(from))
        val p = whole()
        order = order.move(from, to, _now.value?.shuffle != true)
        _queue.value = q
        _now.value?.let { n ->
            val i = when (n.index) { from -> to; in (from + 1)..to -> n.index - 1; in to until from -> n.index + 1; else -> n.index }
            _now.value = n.copy(index = i)
        }
        p?.let(::arrange)
        save()
    }

    /** On: the rest of the queue plays in chance order. Off: back to the order it came in. */
    fun setShuffle(on: Boolean) {
        val n = _now.value ?: return
        if (n.shuffle == on) return
        val songs = items()
        val p = whole()
        val item = order.at[n.index]
        order = if (on) order.mixed(item) else order.sorted()
        _queue.value = order.at.map { songs[it] }
        _now.value = n.copy(shuffle = on, index = order.placeOf(item))
        p?.let(::arrange)
        save()
    }

    fun setRepeat(m: Int) { _now.value = _now.value?.copy(repeat = m); player?.repeatMode = mode(m); saveMode() }
    fun setSpeed(v: Float) { savedSpeed.value = v; _now.value = _now.value?.copy(speed = v); player?.playbackParameters = PlaybackParameters(v) }
    private fun mode(m: Int) = when (m) { 1 -> Player.REPEAT_MODE_ALL; 2 -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF }

    /** Stops after [minutes], fading out; 0 = at the end of this song; null = off. */
    fun sleep(minutes: Int?) {
        sleepJob?.cancel()
        player?.volume = 1f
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
        ended = true
        filling?.cancel()
        filling = null
        sleep(null)
        savedPos.value = 0
        _now.value = null
        _queue.value = emptyList()
        order = Order.straight(0)
        save()
        player?.run { stop(); clearMediaItems() }
        letGo()
        Core.app.stopService(Intent(Core.app, PlayService::class.java))
    }

    /** Nothing plays: the service may end. The next play starts it again. */
    internal fun letGo() {
        controller?.let { MediaController.releaseFuture(it) }
        controller = null
    }

    private fun withPlayer(again: Boolean = true, f: (ExoPlayer) -> Unit) {
        player?.let { f(it); return }
        val c = Core.app
        val fut = controller ?: MediaController.Builder(c, SessionToken(c, ComponentName(c, PlayService::class.java))).buildAsync().also { controller = it }
        fut.addListener({
            val p = player
            if (p != null) f(p) else {
                if (controller === fut) controller = null
                // an old connection to a service that has ended: make a new one, once
                if (again) withPlayer(false, f) else { warn("player service did not start"); _now.value = _now.value?.copy(playing = false) }
            }
        }, ContextCompat.getMainExecutor(c))
    }

    private fun item(s: Song) = MediaItem.Builder().setMediaId(s.id.toString()).setUri(s.uri).setMediaMetadata(
        MediaMetadata.Builder().setTitle(s.title).setArtist(s.artist.ifEmpty { null }).setAlbumTitle(s.album.ifEmpty { null }).setArtworkUri(Covers.uri(s)).setIsPlayable(true).setIsBrowsable(false).build(),
    ).build()

    private fun saveMode() { _now.value?.let { savedMode.value = (if (it.shuffle) 1 else 0) or (it.repeat shl 1) } }

    private var written: Pair<List<Song>, Order>? = null
    private fun save() {
        val q = _queue.value
        val o = order
        savedIndex.value = _now.value?.index ?: 0
        saveMode()
        if (written?.let { it.first === q && it.second === o } == true) return
        written = q to o
        Core.scope.launch(Io.serial) {
            if (written?.first !== q || written?.second !== o) return@launch
            runCatching {
                val tmp = File(file.path + ".tmp")
                tmp.bufferedWriter().use { w -> q.forEachIndexed { i, s -> w.write(o.rank[o.at[i]].toString()); w.write("\t"); w.write(s.path); w.write("\n") } }
                tmp.renameTo(file)
            }.onFailure { warn("queue not saved", it) }
        }
    }

    internal fun savePos() { loaded()?.let { savedPos.value = if (it.playbackState == Player.STATE_ENDED) 0 else it.currentPosition } }

    /** The library changed: songs of the queue get their new names, songs that are gone leave it. */
    private suspend fun follow(songs: List<Song>) {
        val q = _queue.value
        if (q.isEmpty()) return
        val changes = withContext(Io.disk) {
            val m = HashMap<Long, Song>(songs.size * 2)
            for (s in songs) m[s.id] = s
            q.mapNotNull { s -> if (s.id <= 0) null else { val n = m[s.id]; if (n === s || n == s) null else if (n == null && File(s.path).exists()) null else s to n } }
        }
        if (changes.isEmpty() || _queue.value !== q) return
        val new = changes.filter { it.second != null }.associate { it.first.id to it.second!! }
        if (new.isNotEmpty()) {
            _queue.value = q.map { new[it.id] ?: it }
            _now.value?.let { n -> _now.value = n.copy(song = new[n.song.id] ?: n.song) }
            save()
        }
        for (gone in changes) if (gone.second == null) { val i = _queue.value.indexOfFirst { it.id == gone.first.id }; if (i >= 0) removeAt(i) }
    }

    // ---- called by the service ----

    /** The sound of a film goes on in the track that was chosen there: the [track]th one, from [startMs]. */
    fun playFilm(s: Song, startMs: Long, track: Int) {
        filmSound = if (track > 0) s.path to track else null
        play(listOf(s), 0, startMs)
    }

    private var filmSound: Pair<String, Int>? = null

    internal val listener = object : Player.Listener {
        override fun onTracksChanged(t: Tracks) {
            val (path, n) = filmSound ?: return
            if (t.isEmpty || _now.value?.song?.path != path) return
            filmSound = null
            val g = t.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.getOrNull(n) ?: return
            player?.let { it.trackSelectionParameters = it.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0)).build() }
        }

        private var tick: Job? = null
        override fun onEvents(p: Player, e: Player.Events) {
            val n = _now.value ?: return
            if (p.mediaItemCount == 0 || resuming) return
            val i = order.placeOf(p.currentMediaItemIndex)
            val s = _queue.value.getOrNull(i) ?: return
            val playing = p.playWhenReady && p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE && p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE
            _now.value = n.copy(
                song = s, index = i, playing = playing, speed = p.playbackParameters.speed,
                repeat = when (p.repeatMode) { Player.REPEAT_MODE_ALL -> 1; Player.REPEAT_MODE_ONE -> 2; else -> 0 },
            )
            savedIndex.value = i
            saveMode()
        }

        /** Items that came through [resumeItems] get their order here. */
        override fun onTimelineChanged(t: Timeline, reason: Int) {
            if (resuming && reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED && t.windowCount == order.size) {
                resuming = false
                player?.let { it.repeatMode = mode(savedMode.value shr 1); it.playbackParameters = PlaybackParameters(savedSpeed.value); arrange(it) }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            savePos()
            hear(isPlaying)
            tick?.cancel()
            if (isPlaying) tick = main.launch { while (true) { delay(20_000); savePos() } }
        }

        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            savePos()
            hear(false)
            heard = 0
            if (player?.isPlaying == true) hear(true)
        }

        override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && _sleep.value == 0L) sleep(null)
        }

        override fun onPlayerError(error: PlaybackException) {
            val p = player ?: return
            warn("play ${p.currentMediaItem?.localConfiguration?.uri}", error)
            _error.value = _queue.value.getOrNull(order.placeOf(p.currentMediaItemIndex))
            if (p.hasNextMediaItem() && ++fails < 5) { p.seekToNextMediaItem(); p.prepare() } else fails = 0
        }

        override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) fails = 0 }
    }
    private var fails = 0
    private var resuming = false

    /** ms of the present song that were heard; -1 = already counted */
    private var heard = 0L
    private var hearingFrom = 0L
    private var hearing: Job? = null

    /** A song counts as played after half a minute of listening (or half of a short one). */
    private fun hear(on: Boolean) {
        hearing?.let { it.cancel(); if (heard >= 0) heard += SystemClock.elapsedRealtime() - hearingFrom }
        hearing = null
        if (!on || heard < 0) return
        val p = player ?: return
        val s = _queue.value.getOrNull(order.placeOf(p.currentMediaItemIndex)) ?: return
        val need = if (s.dur in 1..59_999) s.dur / 2L else 30_000L
        hearingFrom = SystemClock.elapsedRealtime()
        hearing = main.launch {
            delay(need - heard)
            heard = -1
            hearing = null
            // the song of this moment: item numbers can be old when the queue has just changed
            _now.value?.song?.let { Store.played(it.path) }
        }
    }

    /** For a play button pressed on a headset or in the system's player card after our process was gone. */
    internal suspend fun resumeItems(forPlayback: Boolean): MediaSession.MediaItemsWithStartPosition? {
        if (!wake()) return null
        val n = _now.value ?: return null
        if (!forPlayback) return MediaSession.MediaItemsWithStartPosition(listOf(item(n.song)), 0, savedPos.value)
        val l = withContext(kotlinx.coroutines.Dispatchers.Default) { items().map(::item) }
        resuming = true
        return MediaSession.MediaItemsWithStartPosition(l, order.at[n.index], savedPos.value)
    }

    /** The service has ended. */
    internal fun gone() {
        savePos()
        hear(false)
        player = null
        resuming = false
        filling?.cancel()
        filling = null
        _now.value = _now.value?.copy(playing = false)
    }
}

/** The covers for the system's player card, lock screen and watch: ours, small, also those that lie beside the song. */
@androidx.annotation.OptIn(UnstableApi::class)
private object Covers : BitmapLoader {
    fun uri(s: Song): Uri = Uri.fromParts("ganjeh", "${s.id}|${s.modified}|${s.path}", null)

    override fun supportsMimeType(mimeType: String) = false
    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = Futures.immediateFailedFuture(UnsupportedOperationException())
    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val f = SettableFuture.create<Bitmap>()
        Core.scope.launch(Io.disk) {
            val p = uri.schemeSpecificPart.split('|', limit = 3)
            val b = runCatching { Thumbs.load(ThumbKey(ThumbKey.AUDIO, p[0].toLong(), p[2], p[1].toLong()), Thumbs.L)?.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                ?: (Music.now.value?.song?.takeIf { it.path == p[2] } ?: Index.songs.value?.find { it.path == p[2] })?.let { s -> runCatching { Music.picture?.invoke(s) }.getOrNull() }
            if (b != null) f.set(b) else f.setException(IllegalStateException("no cover"))
        }
        return f
    }
}

/** Shared by the music and the video player: platform decoders first, our software sound decoder for AC3, DTS and friends. */
@androidx.annotation.OptIn(UnstableApi::class)
fun renderers() = DefaultRenderersFactory(Core.app)
    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
    .setEnableDecoderFallback(true)

@androidx.annotation.OptIn(UnstableApi::class)
class PlayService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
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
        // a library session (not a plain one): only this gives the system a "play on" card after a restart of the phone
        session = MediaLibrarySession.Builder(this, p, Callback())
            .setSessionActivity(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setBitmapLoader(CacheBitmapLoader(Covers))
            .build()
        main.launch { Store.hearts.collect { buttons() } }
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
                    .setDisplayName(if (Fmt.fa) "محبوب" else "Favourite").setSessionCommand(heart).build(),
            ),
        )
    }

    private inner class Callback : MediaLibrarySession.Callback {
        override fun onConnect(s: MediaSession, c: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            MediaSession.ConnectionResult.AcceptedResultBuilder(s)
                .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().add(heart).build())
                // the queue stays here: sending 10,000 songs to every listener costs more than playing them. Shuffle is our own affair.
                .setAvailablePlayerCommands(
                    MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon().removeAll(Player.COMMAND_GET_TIMELINE, Player.COMMAND_SET_SHUFFLE_MODE, Player.COMMAND_CHANGE_MEDIA_ITEMS).build(),
                )
                .build()

        override fun onCustomCommand(s: MediaSession, c: MediaSession.ControllerInfo, cmd: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            if (cmd.customAction == "heart") Music.now.value?.song?.path?.let { Store.setHeart(it, it !in Store.hearts.value) }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onPlaybackResumption(s: MediaSession, c: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val f = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            main.launch {
                val r = Music.resumeItems(isForPlayback)
                if (r != null) f.set(r) else f.setException(IllegalStateException("nothing to resume"))
            }
            return f
        }
    }

    override fun onGetSession(c: MediaSession.ControllerInfo) = session

    /** The app was swiped away: music that plays goes on, a paused player leaves. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = Music.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) { Music.savePos(); Music.letGo(); stopSelf() }
    }

    override fun onDestroy() {
        Music.gone()
        Eq.detach()
        main.cancel()
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }
}
