package com.sm.ganjeh.core

import android.content.ContentUris
import android.content.ContentValues
import android.database.ContentObserver
import android.database.Cursor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Arrays

/** A photo or a video. [w] and [h] are as seen (rotation applied). [time] is when it was taken, in ms. */
class Pic(
    @JvmField val id: Long,
    @JvmField val dir: String,
    @JvmField val name: String,
    @JvmField val time: Long,
    @JvmField val modified: Long,
    @JvmField val size: Long,
    @JvmField val w: Int,
    @JvmField val h: Int,
    /** video length in ms, -1 = photo */
    @JvmField val dur: Int,
    @JvmField val fav: Boolean,
    /** a video in a folder that says "no media here": only the plain file list of the phone knows it */
    @JvmField val hidden: Boolean = false,
) {
    val isVideo get() = dur >= 0
    val path get() = "$dir/$name"
    val uri: Uri
        get() = ContentUris.withAppendedId(
            if (hidden) MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL) else if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id,
        )
    val aspect get() = if (w > 0 && h > 0) w.toFloat() / h else 1f

    override fun equals(other: Any?) =
        other is Pic && other.id == id && other.modified == modified && other.fav == fav && other.time == time && other.name == name && other.dir == dir &&
            // the length of a hidden video comes later than the video
            other.dur == dur && other.hidden == hidden

    override fun hashCode() = id.hashCode()
}

/** A sound file. [title], [artist], [album] are already repaired for display; "" = unknown. */
class Song(
    @JvmField val id: Long,
    @JvmField val dir: String,
    @JvmField val name: String,
    @JvmField val title: String,
    @JvmField val artist: String,
    @JvmField val album: String,
    @JvmField val albumArtist: String,
    @JvmField val genre: String,
    @JvmField val albumId: Long,
    @JvmField val dur: Int,
    @JvmField val track: Int,
    @JvmField val year: Int,
    @JvmField val added: Long,
    @JvmField val modified: Long,
    @JvmField val size: Long,
    /** ringtone, alarm, notification or recording: not music */
    @JvmField val other: Boolean,
) {
    val path get() = "$dir/$name"

    /** id 0 = not from the library: a plain file or a link given by another app */
    val uri: Uri
        get() = when {
            id > 0 -> ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
            "://" in dir -> Uri.parse(path)
            else -> Uri.fromFile(java.io.File(path))
        }

    override fun equals(other: Any?) = other is Song && other.id == id && (id > 0 || other.path == path) &&
        // the texts count too: a list with repaired names must not look equal to the old one (a flow would drop it)
        other.title == title && other.artist == artist && other.album == album && other.modified == modified && other.name == name && other.dir == dir
    override fun hashCode() = id.hashCode()
}

/** A song that is not in the library (another app's file, the sound of a film). */
fun looseSong(uriOrPath: String, title: String, artist: String = "", dur: Int = 0): Song {
    val s = uriOrPath.lastIndexOf('/')
    return Song(0, uriOrPath.substring(0, s), uriOrPath.substring(s + 1), title, artist, "", "", "", 0, dur, 0, 0, 0, 0, 0, false)
}

/**
 * The library: every photo, video and song, newest first. It comes from the phone's own media database;
 * a compact copy in our cache makes the first frame instant, then only the changes are read.
 */
object Index {
    private val _pics = MutableStateFlow<List<Pic>?>(null)
    private val _songs = MutableStateFlow<List<Song>?>(null)

    /** null = not read yet (show nothing or a shimmer, never "empty") */
    val pics: StateFlow<List<Pic>?> get() = _pics
    val songs: StateFlow<List<Song>?> get() = _songs

    /** How tags are repaired; set by the app at start (core.text.Repair). */
    @Volatile
    var repair: (String) -> String = { it }

    /**
     * Songs whose tags were read from the file itself: Android guesses the code page of old Persian tags and can turn them into other valid
     * letters, which no repair can see. Each file is read once and its texts stay in the cache.
     */
    private val tagged = HashSet<Long>()

    /** Hidden videos whose length was read from the file itself, or could not be: id -> when they had changed last. */
    private val measured = HashMap<Long, Long>()

    private const val FORMAT = 6
    private var version = ""
    private var gen = 0L
    private var started = false

    /** the cache was compared with the phone in this process */
    private var sure = false
    private var pending: Job? = null
    private val file by lazy { File(Core.app.noBackupFilesDir, "index.bin") }
    private val external: Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)

    /** Call when the app is shown and has access. Cheap when nothing changed. */
    fun start() {
        if (!Core.hasAccess()) return
        if (!started) {
            started = true
            Core.scope.launch(Io.serial) {
                if (_pics.value == null) runCatching { read() }.onFailure { warn("index cache", it) }
                refresh()
            }
            Core.app.contentResolver.registerContentObserver(MediaStore.AUTHORITY_URI, true, object : ContentObserver(null) {
                override fun onChange(selfChange: Boolean) = poke()
            })
        } else poke()
    }

    private var hadRemovable = false

    /** Something changed on disk: look again soon (many calls become one). */
    @Synchronized
    fun poke(waitMs: Long = 350) {
        if (pending?.isActive == true) return
        pending = Core.scope.launch(Io.serial) {
            delay(waitMs)
            synchronized(this@Index) { pending = null }
            refresh()
        }
    }

    private fun refresh() {
        val c = Core.app
        try {
            val v = MediaStore.getVersion(c)
            val g = MediaStore.getGeneration(c, MediaStore.VOLUME_EXTERNAL_PRIMARY)
            // an empty library is never trusted: right after access is given the phone may still answer with nothing
            // the numbers above know only the inner storage: with a card, and once after it is gone, everything is read again
            val rem = removable()
            val full = _pics.value.isNullOrEmpty() || v != version || rem || hadRemovable
            if (!full && g == gen && sure) return
            if (full) {
                _pics.value = queryPics(null).sortedPics()
                _songs.value = querySongs(null).sortedSongs()
            } else {
                val since = "${FileColumns.GENERATION_MODIFIED} > $gen"
                val p = picIds()
                merge(_pics.value!!, queryPics(since), p, { it.id })?.let { _pics.value = it.sortedPics() }
                val s = ids(SONG_SEL)
                merge(_songs.value!!, querySongs(since), s, { it.id })?.let { _songs.value = it.sortedSongs() }
                // Files can become visible without a new number (they were still being written): then the changes alone are not enough.
                if (_pics.value!!.size != p.size) _pics.value = queryPics(null).sortedPics()
                if (_songs.value!!.size != s.size) _songs.value = querySongs(null).sortedSongs()
            }
            sure = true
            hadRemovable = rem
            version = v
            gen = g
            readTags()
            readLengths()
            write()
            Thumbs.tidy(_pics.value.orEmpty())
        } catch (e: Exception) {
            warn("index refresh", e)
            if (_pics.value == null) _pics.value = emptyList()
            if (_songs.value == null) _songs.value = emptyList()
        }
    }

    private fun odd(s: String) = s.any { it >= '\u0080' }

    private fun readTags() {
        val l = _songs.value ?: return
        val new = HashMap<Long, Song>()
        for (s in l) {
            if (s.id in tagged || !s.name.endsWith(".mp3", true) || !odd(s.title) && !odd(s.artist) && !odd(s.album)) continue
            val t = com.sm.ganjeh.core.text.Tags.read(File(s.path))
            tagged.add(s.id)
            val x = Song(
                s.id, s.dir, s.name, t.title?.ifBlank { null } ?: s.title, t.artist ?: s.artist, t.album ?: s.album, t.albumArtist ?: s.albumArtist, t.genre ?: s.genre,
                s.albumId, s.dur, s.track, s.year, s.added, s.modified, s.size, s.other,
            )
            if (x.title != s.title || x.artist != s.artist || x.album != s.album || x.albumArtist != s.albumArtist || x.genre != s.genre) new[s.id] = x
        }
        if (new.isNotEmpty()) _songs.value = l.map { new[it.id] ?: it }
    }

    /** The phone tells no length and no shape of a video in a hidden folder: they are read from the file, once. No decoder is needed for it. */
    private fun readLengths() {
        val l = _pics.value ?: return
        val todo = l.filter { it.hidden && measured[it.id] != it.modified }
        if (todo.isEmpty()) return
        val new = HashMap<Long, Pic>()
        for (p in todo) {
            var dur = 0; var w = 0; var h = 0
            runCatching {
                MediaMetadataRetriever().use { r ->
                    r.setDataSource(p.path)
                    fun n(k: Int) = r.extractMetadata(k)?.toIntOrNull() ?: 0
                    dur = n(MediaMetadataRetriever.METADATA_KEY_DURATION); w = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH); h = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    if (n(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0) { val x = w; w = h; h = x }
                }
            }.onFailure { warn("length of a hidden video", it) }
            measured[p.id] = p.modified
            if (dur != p.dur || w != p.w || h != p.h) new[p.id] = Pic(p.id, p.dir, p.name, p.time, p.modified, p.size, w, h, dur, p.fav, true)
        }
        if (new.isNotEmpty()) _pics.value = l.map { new[it.id] ?: it }
        measured.keys.retainAll(l.mapTo(HashSet()) { it.id })
    }

    /** SD cards keep their own generation counters: read everything when one is in. */
    private fun removable() = MediaStore.getExternalVolumeNames(Core.app).size > 1

    private fun <T> merge(old: List<T>, changed: List<T>, alive: LongArray, id: (T) -> Long): List<T>? {
        val new = HashMap<Long, T>(changed.size * 2)
        for (x in changed) new[id(x)] = x
        val out = ArrayList<T>(old.size + changed.size)
        var dirty = false
        for (x in old) {
            val n = new.remove(id(x))
            when {
                n != null -> { out.add(n); if (n != x) dirty = true }
                Arrays.binarySearch(alive, id(x)) >= 0 -> out.add(x)
                else -> dirty = true
            }
        }
        if (new.isNotEmpty()) { out.addAll(new.values); dirty = true }
        return if (dirty) out else null
    }

    private fun List<Pic>.sortedPics() = sortedWith { a, b -> val t = b.time.compareTo(a.time); if (t != 0) t else b.id.compareTo(a.id) }
    private fun List<Song>.sortedSongs() = sortedByDescending { it.added }

    private const val SEEN = "media_type IN (1,3)"

    /** videos in hidden folders; [Listed] decides about each */
    private const val HIDDEN = "media_type = 0 AND mime_type LIKE 'video/%'"
    private const val PIC_SEL = "($SEEN OR $HIDDEN)"
    // songs have their own table: album ids are not in the files table
    private const val SONG_SEL = "_id > 0"
    private val sounds: Uri = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)

    private fun query(cols: Array<String>, sel: String): Cursor? =
        Core.app.contentResolver.query(if (sel.startsWith(SONG_SEL)) sounds else external, cols, Bundle().apply { putString("android:query-arg-sql-selection", sel) }, null)

    private fun ids(sel: String): LongArray = query(arrayOf("_id"), sel)?.use { c ->
        LongArray(c.count) { c.moveToNext(); c.getLong(0) }.also { it.sort() }
    } ?: LongArray(0)

    private fun picIds(): LongArray {
        val a = ids(SEEN)
        val b = query(arrayOf("_id", "_data", "mime_type"), HIDDEN)?.use { c ->
            val o = ArrayList<Long>(0)
            while (c.moveToNext()) if (Listed.shows(0, c.getString(2), c.getString(1) ?: continue)) o.add(c.getLong(0))
            o
        } ?: emptyList()
        return if (b.isEmpty()) a else (a + b).also { it.sort() }
    }

    private fun queryPics(more: String?): List<Pic> {
        // what was read from the files themselves stays
        val known = _pics.value.orEmpty().filter { it.isVideo && (it.hidden || it.dur > 0) }.associateBy { it.id }
        val cols = arrayOf("_id", "_data", "datetaken", "date_modified", "_size", "width", "height", "orientation", "duration", "is_favorite", "media_type", "mime_type")
        val sel = if (more == null) PIC_SEL else "$PIC_SEL AND $more"
        val dirs = HashMap<String, String>()
        return query(cols, sel)?.use { c ->
            val out = ArrayList<Pic>(c.count)
            while (c.moveToNext()) {
                val p = c.getString(1) ?: continue
                val type = c.getInt(10)
                if (!Listed.shows(type, c.getString(11), p)) continue
                val s = p.lastIndexOf('/')
                val mod = c.getLong(3) * 1000
                val taken = c.getLong(2)
                val turned = c.getInt(7) % 180 != 0
                val w = c.getInt(5)
                val h = c.getInt(6)
                val d = p.substring(0, s)
                if (type == 0) {
                    val id = c.getLong(0)
                    val k = known[id]?.takeIf { it.modified == mod && it.size == c.getLong(4) }
                    // it was a plain video until its folder was hidden: its length is known
                    if (k != null && k.dur > 0) measured[id] = mod
                    out.add(Pic(id, dirs.getOrPut(d) { d }, p.substring(s + 1), if (taken > 0) taken else k?.time ?: mod, mod, c.getLong(4), k?.w ?: 0, k?.h ?: 0, k?.dur ?: 0, c.getInt(9) == 1, true))
                    continue
                }
                out.add(
                    Pic(
                        c.getLong(0), dirs.getOrPut(d) { d }, p.substring(s + 1), if (taken > 0) taken else mod, mod, c.getLong(4),
                        if (turned) h else w, if (turned) w else h, if (type == 3) c.getInt(8).coerceAtLeast(0) else -1, c.getInt(9) == 1,
                    ),
                )
            }
            out
        } ?: emptyList()
    }

    private fun querySongs(more: String?): List<Song> {
        val cols = arrayOf(
            "_id", "_data", "title", "artist", "album", "album_artist", "genre", "album_id", "duration", "track", "year", "date_added",
            "date_modified", "_size", "is_music",
        )
        val sel = if (more == null) SONG_SEL else "$SONG_SEL AND $more"
        val pool = HashMap<String, String>()
        val known = if (tagged.isEmpty()) emptyMap() else _songs.value.orEmpty().filter { it.id in tagged }.associateBy { it.id }
        fun fix(s: String?): String = if (s.isNullOrEmpty() || s == "<unknown>") "" else pool.getOrPut(s) { repair(s).trim() }
        return query(cols, sel)?.use { c ->
            val out = ArrayList<Song>(c.count)
            while (c.moveToNext()) {
                val p = c.getString(1) ?: continue
                val s = p.lastIndexOf('/')
                val name = p.substring(s + 1)
                val d = p.substring(0, s)
                val k = known[c.getLong(0)]
                if (k != null) {
                    if (k.modified == c.getLong(12) * 1000 && k.size == c.getLong(13)) {
                        out.add(Song(k.id, pool.getOrPut(d) { d }, name, k.title, k.artist, k.album, k.albumArtist, k.genre, c.getLong(7), c.getInt(8), c.getInt(9), c.getInt(10), k.added, k.modified, k.size, c.getInt(14) == 0))
                        continue
                    }
                    tagged.remove(k.id)
                }
                out.add(
                    Song(
                        c.getLong(0), pool.getOrPut(d) { d }, name, fix(c.getString(2)).ifEmpty { name.substringBeforeLast('.') },
                        fix(c.getString(3)), fix(c.getString(4)), fix(c.getString(5)), fix(c.getString(6)), c.getLong(7), c.getInt(8),
                        c.getInt(9), c.getInt(10), c.getLong(11) * 1000, c.getLong(12) * 1000, c.getLong(13), c.getInt(14) == 0,
                    ),
                )
            }
            out
        } ?: emptyList()
    }

    @Volatile
    private var dirMap: Pair<List<Pic>, Map<String, List<Pic>>>? = null

    /** Photos and videos by folder, newest first. Built when first asked after a change; ask off the main thread. */
    fun byDir(): Map<String, List<Pic>> {
        val l = _pics.value ?: return emptyMap()
        dirMap?.let { if (it.first === l) return it.second }
        return l.groupBy { it.dir }.also { dirMap = l to it }
    }

    /** Marks photos or videos as favourite in the phone's own database (other galleries see it too). */
    suspend fun setFavourite(items: List<Pic>, on: Boolean): Boolean = withContext(Io.serial) {
        val v = ContentValues().apply { put(MediaStore.MediaColumns.IS_FAVORITE, if (on) 1 else 0) }
        var ok = true
        val set = items.mapTo(HashSet()) { it.id }
        // seen at once; the database follows
        _pics.value = _pics.value?.map {
            if (it.id in set && it.fav != on) Pic(it.id, it.dir, it.name, it.time, it.modified, it.size, it.w, it.h, it.dur, on, it.hidden) else it
        }
        val c = Core.app.contentResolver
        // many in one step; one by one only where that did not reach all of them
        for (part in items.chunked(400)) {
            val all = part.size > 1 && try {
                c.update(external, v, part.joinToString(",", "_id IN (", ")") { it.id.toString() }, null) == part.size
            } catch (e: Exception) { warn("favourites", e); false }
            if (!all) for (p in part) try {
                if (c.update(p.uri, v, null, null) < 1) ok = false
            } catch (e: Exception) {
                warn("favourite", e); ok = false
            }
        }
        // the database did not change, so only a full look brings the true marks back
        if (!ok) { version = ""; poke() }
        ok
    }

    // ---- the cache ----

    private fun read() {
        if (!file.exists()) return
        DataInputStream(BufferedInputStream(file.inputStream(), 1 shl 16)).use { i ->
            if (i.readInt() != FORMAT) return
            val v = i.readUTF()
            val g = i.readLong()
            val dirs = Array(i.readInt()) { i.readUTF() }
            val n = i.readInt()
            val p = ArrayList<Pic>(n)
            repeat(n) {
                p.add(
                    Pic(i.readLong(), dirs[i.readInt()], i.readUTF(), i.readLong(), i.readLong(), i.readLong(), i.readInt(), i.readInt(), i.readInt(), i.readBoolean(), i.readBoolean()),
                )
            }
            _pics.value = p
            val words = Array(i.readInt()) { i.readUTF() }
            val m = i.readInt()
            val s = ArrayList<Song>(m)
            repeat(m) {
                s.add(
                    Song(
                        i.readLong(), dirs[i.readInt()], i.readUTF(), i.readUTF(), words[i.readInt()], words[i.readInt()], words[i.readInt()],
                        words[i.readInt()], i.readLong(), i.readInt(), i.readInt(), i.readInt(), i.readLong(), i.readLong(), i.readLong(), i.readBoolean(),
                    ),
                )
            }
            _songs.value = s
            repeat(i.readInt()) { tagged.add(i.readLong()) }
            repeat(i.readInt()) { measured[i.readLong()] = i.readLong() }
            version = v
            gen = g
        }
    }

    private fun write() {
        val p = _pics.value ?: return
        val s = _songs.value ?: return
        if (p.isEmpty() && s.isEmpty()) { file.delete(); return }
        val dirs = LinkedHashMap<String, Int>()
        val words = LinkedHashMap<String, Int>()
        fun d(x: String) = dirs.getOrPut(x) { dirs.size }
        fun w(x: String) = words.getOrPut(x) { words.size }
        for (x in p) d(x.dir)
        for (x in s) { d(x.dir); w(x.artist); w(x.album); w(x.albumArtist); w(x.genre) }
        val tmp = File(file.path + ".tmp")
        DataOutputStream(BufferedOutputStream(tmp.outputStream(), 1 shl 16)).use { o ->
            o.writeInt(FORMAT); o.writeUTF(version); o.writeLong(gen)
            o.writeInt(dirs.size); dirs.keys.forEach(o::writeUTF)
            o.writeInt(p.size)
            for (x in p) {
                o.writeLong(x.id); o.writeInt(d(x.dir)); o.writeUTF(x.name); o.writeLong(x.time); o.writeLong(x.modified); o.writeLong(x.size)
                o.writeInt(x.w); o.writeInt(x.h); o.writeInt(x.dur); o.writeBoolean(x.fav); o.writeBoolean(x.hidden)
            }
            o.writeInt(words.size); words.keys.forEach { o.writeUTF(it.take(8000)) }
            o.writeInt(s.size)
            for (x in s) {
                o.writeLong(x.id); o.writeInt(d(x.dir)); o.writeUTF(x.name); o.writeUTF(x.title.take(8000)); o.writeInt(w(x.artist)); o.writeInt(w(x.album))
                o.writeInt(w(x.albumArtist)); o.writeInt(w(x.genre)); o.writeLong(x.albumId); o.writeInt(x.dur); o.writeInt(x.track); o.writeInt(x.year)
                o.writeLong(x.added); o.writeLong(x.modified); o.writeLong(x.size); o.writeBoolean(x.other)
            }
            val t = s.filter { it.id in tagged }
            o.writeInt(t.size)
            for (x in t) o.writeLong(x.id)
            o.writeInt(measured.size)
            for ((id, at) in measured) { o.writeLong(id); o.writeLong(at) }
        }
        if (!tmp.renameTo(file)) warn("index cache not saved")
    }
}
