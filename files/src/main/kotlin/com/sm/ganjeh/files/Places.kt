package com.sm.ganjeh.files

import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.MediaStore
import android.util.LruCache
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Finder
import com.sm.ganjeh.core.Found
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Pref
import com.sm.ganjeh.core.Prefs
import com.sm.ganjeh.core.ThumbKey
import com.sm.ganjeh.core.ops.Dirs
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.OpError
import com.sm.ganjeh.core.ops.Reason
import com.sm.ganjeh.core.ops.Volume
import com.sm.ganjeh.core.ops.VolumeKind
import com.sm.ganjeh.core.thumb
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Icon
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import com.sm.ganjeh.core.ops.Entry as Disk

fun nameOf(path: String) = path.substring(path.lastIndexOf('/') + 1)
fun parentOf(path: String) = path.substring(0, path.lastIndexOf('/').coerceAtLeast(0)).ifEmpty { "/" }

/** The volume a path lies on: /storage/emulated/0 or /storage/1234-5678. */
fun rootOf(path: String): String {
    val from = if (path.startsWith("/storage/emulated/")) 18 else if (path.startsWith("/storage/")) 9 else return "/"
    val i = path.indexOf('/', from)
    return if (i < 0) path else path.substring(0, i)
}

fun Volume.title(): String = when (kind) {
    VolumeKind.Internal -> tr("حافظه داخلی", "Internal storage")
    VolumeKind.Sd -> tr("کارت حافظه", "SD card")
    VolumeKind.Usb -> tr("حافظه USB", "USB storage")
}

/** The storages that are in right now. */
object Volumes {
    private val f = MutableStateFlow<List<Volume>?>(null)
    val flow: StateFlow<List<Volume>?> get() = f
    private var started = false

    fun start() {
        if (!started) {
            started = true
            Core.app.getSystemService(StorageManager::class.java).registerStorageVolumeCallback(Core.app.mainExecutor, object : StorageManager.StorageVolumeCallback() {
                override fun onStateChanged(volume: StorageVolume) {
                    refresh()
                    // a card that comes back may still hold the half copy of a card that was pulled out
                    if (volume.state == android.os.Environment.MEDIA_MOUNTED) FileOps.recover()
                }
            })
        }
        refresh()
    }

    fun refresh() {
        Core.scope.launch(Io.disk) { runCatching { Dirs.volumes(Core.app).filter { it.mounted } }.onSuccess { f.value = it }.onFailure { warn("volumes", it) } }
    }

    fun of(path: String): Volume? = rootOf(path).let { r -> f.value?.find { it.path == r } }

    /** The name of the first path chip and the title of a storage page. */
    fun title(root: String): String = of(root)?.title() ?: if (root.startsWith("/storage/emulated")) tr("حافظه داخلی", "Internal storage") else nameOf(root)
    fun readOnly(path: String) = of(path)?.readOnly == true
}

/** The parts of the storage band. [kind] gives the colour. */
enum class Group(private val fa: String, private val en: String, val icon: Icon, val kind: Kind, vararg val kinds: Kind) {
    PHOTOS("عکس‌ها", "Photos", Ic.image, Kind.IMAGE, Kind.IMAGE),
    FILMS("ویدیوها", "Videos", Ic.video, Kind.VIDEO, Kind.VIDEO),
    SONGS("صداها", "Audio", Ic.music, Kind.AUDIO, Kind.AUDIO),
    DOCS("سندها", "Documents", Ic.doc, Kind.TEXT, Kind.DOC, Kind.PDF, Kind.TEXT, Kind.SUBTITLE),
    ZIPS("فشرده‌ها", "Archives", Ic.zip, Kind.ZIP, Kind.ZIP),
    APPS("فایل‌های نصب", "App installers", Ic.box, Kind.APK, Kind.APK),
    REST("فایل‌های دیگر", "Other files", Ic.file, Kind.OTHER, Kind.OTHER);

    val title get() = tr(fa, en)

    companion object { val of = IntArray(Kind.entries.size).apply { for (g in entries) for (k in g.kinds) set(k.ordinal, g.ordinal) } }
}

/** The filters of the trash; several can be on together. Folders count as files. */
enum class Bin(private val fa: String, private val en: String, val icon: Icon) {
    PHOTOS("عکس", "Photos", Ic.image), FILMS("ویدیو", "Videos", Ic.video), SONGS("موسیقی", "Music", Ic.music), FILES("فایل", "Files", Ic.file);

    val title get() = tr(fa, en)
    val bit get() = 1 shl ordinal

    companion object {
        fun of(k: Kind) = when (k) { Kind.IMAGE -> PHOTOS; Kind.VIDEO -> FILMS; Kind.AUDIO -> SONGS; else -> FILES }
        /** [bins] = the bits of the chosen ones, 0 = no filter. */
        fun shows(bins: Int, k: Kind) = bins == 0 || bins and of(k).bit != 0
    }
}

/** What the root page shows. Everything comes from the media database; the last sizes are kept for the first frame. */
object Home {
    private val saved = Pref("files.types", "")
    private val _types by lazy { MutableStateFlow(load()) }
    private val _recent = MutableStateFlow<List<Found>?>(null)

    /** Bytes per [Group] for every volume. */
    val types: StateFlow<Map<String, LongArray>> get() = _types
    val recent: StateFlow<List<Found>?> get() = _recent


    private fun load(): Map<String, LongArray> = saved.value.split('\n').mapNotNull { l ->
        val p = l.split('|')
        val n = p.getOrNull(1)?.split(',')?.map { it.toLongOrNull() ?: 0 }
        if (n?.size == Group.entries.size) p[0] to n.toLongArray() else null
    }.toMap()


    suspend fun refreshRecent() = withContext(Io.disk) {
        try { _recent.value = Finder.recent(90).filterNot { isHelper(it.name) }.take(30) } catch (e: CancellationException) { throw e } catch (e: RuntimeException) { warn("recent", e); if (_recent.value == null) _recent.value = emptyList() }
    }

    suspend fun refreshTypes() = withContext(Io.disk) {
        try {
            val out = HashMap<String, LongArray>()
            val b = Bundle().apply { putString("android:query-arg-sql-selection", "_size > 0") }
            Core.app.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), arrayOf("_data", "_size"), b, null)?.use { c ->
                var root = "\u0000"
                var sums = LongArray(0)
                while (c.moveToNext()) {
                    val p = c.getString(0) ?: continue
                    if ("/.ganjeh-trash/" in p) continue
                    if (!p.startsWith(root) || p.getOrNull(root.length) != '/') { root = rootOf(p); sums = out.getOrPut(root) { LongArray(Group.entries.size) } }
                    sums[Group.of[Kinds.of(nameOf(p)).ordinal]] += c.getLong(1)
                }
            }
            _types.value = out
            saved.value = out.entries.joinToString("\n") { (k, v) -> k + "|" + v.joinToString(",") }
        } catch (e: Exception) {
            warn("types", e)
        }
    }

    /** A signal when the media database changed, at most every [every] ms. */
    fun changes(every: Long = 1200): Flow<Unit> = callbackFlow {
        val o = object : ContentObserver(null) { override fun onChange(selfChange: Boolean, uri: Uri?) { trySend(Unit) } }
        Core.app.contentResolver.registerContentObserver(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), true, o)
        awaitClose { Core.app.contentResolver.unregisterContentObserver(o) }
    }.conflate().transform { delay(every); emit(it) }
}

/** One row or tile. Its type and picture are worked out once, off the main thread. [real] = false for things inside an archive. */
class Item(@JvmField val e: Disk, id: Long = 0, real: Boolean = true) {
    @JvmField val kind: Kind = if (e.isDir) Kind.FOLDER else Kinds.of(e.name)
    @JvmField val thumb: ThumbKey? = if (e.isDir || !real) null else Kinds.thumb(e.path, e.modified, id)
    val path get() = e.path
    val name get() = e.name
    override fun equals(other: Any?) = other === this || other is Item && other.e == e
    override fun hashCode() = e.path.hashCode()
}

/** A folder as its page sees it. */
@Stable
class FolderState(val path: String) {
    /** null = not read yet */
    var items by mutableStateOf(cache.get(path))
        private set
    var error by mutableStateOf<Reason?>(null)
        private set
    var way by mutableStateOf(saved(path) ?: smart.get(path) ?: Way())
        private set

    /** Photos, films and songs right in this folder that the other panes know. */
    var pics by mutableStateOf(0)
        private set
    var films by mutableStateOf(0)
        private set
    var songs by mutableStateOf(0)
        private set
    private var raw: List<Disk> = emptyList()
    private val lock = Mutex()
    @Volatile private var prefetched = false

    /** True once when [ahead] already started the first scan for this folder. */
    fun consumePrefetch(): Boolean = if (prefetched) { prefetched = false; true } else false

    /** Reads the folder again. Gives the paths that were not there before. */
    suspend fun load(): List<String> = lock.withLock {
        withContext(Io.disk) {
            val before = items
            try {
                val l = Dirs.list(path, Prefs.showHidden.value)
                raw = l
                if (saved(path) == null && before == null) smart(l)?.let { smart.put(path, it); way = it }
                publish(before, withMedia = true)
                error = null
                if (before == null) emptyList() else { val old = before.mapTo(HashSet(before.size * 2)) { it.path }; l.mapNotNull { e -> e.path.takeIf { it !in old } } }
            } catch (e: OpError) {
                warn("list $path: ${e.reason} ${e.detail}")
                error = e.reason
                cache.remove(path)
                // the error takes the place of the old rows
                items = null
                emptyList()
            }
        }
    }

    suspend fun show(w: Way) {
        if (w == way) return
        Core.sp.edit().putString(if (oneForAll) "files.way" else "files.way:$path", w.save()).apply()
        val sameOrder = w.by == way.by && w.down == way.down
        way = w
        if (!sameOrder) lock.withLock { withContext(Io.disk) { publish(items) } }
    }

    private fun publish(before: List<Item>?, withMedia: Boolean = false) {
        val old = HashMap<String, Item>((before?.size ?: 0) * 2)
        before?.forEach { old[it.path] = it }
        val sorted = raw.sortedWith(order(way))
        var ids: HashMap<String, Long>? = null
        val new = sorted.map { e ->
            old[e.path]?.takeIf { it.e == e } ?: Item(e, if (e.isDir) 0 else (ids ?: ids().also { ids = it })[e.name] ?: 0)
        }
        // counted here, so that the rows and the doors to the other panes come in one frame
        if (withMedia) media()
        if (new != before) items = new
        cache.put(path, new)
    }

    private fun ids() = HashMap<String, Long>().also { m ->
        Index.byDir()[path]?.forEach { m[it.name] = it.id }
        Index.songs.value?.forEach { if (it.dir == path) m[it.name] = it.id }
    }

    /** Off the main thread. */
    fun media() {
        val l = Index.byDir()[path].orEmpty()
        films = l.count { it.isVideo }
        pics = l.size - films
        songs = Index.songs.value?.count { it.dir == path } ?: 0
    }

    companion object {
        /** The last folders, so that going back shows them at once and at the same place. Weighed by rows. */
        private val cache = object : LruCache<String, List<Item>>(40_000) { override fun sizeOf(key: String, value: List<Item>) = value.size + 1 }
        private val smart = LruCache<String, Way>(200)
        private var next: FolderState? = null

        /** Starts reading at the tap, so that the page can come in with its rows. */
        fun ahead(path: String) { next = FolderState(path).also { it.prefetched = true; Core.scope.launch { it.load() } } }

        /** The state that [ahead] started for this folder, or a new one. */
        fun of(path: String) = next?.takeIf { it.path == path }?.also { next = null } ?: FolderState(path)

        private fun saved(path: String) = Way.load(Core.sp.getString("files.way:$path", null)) ?: Way.load(Core.sp.getString("files.way", null))

        /** A folder full of photos opens as tiles, newest first. */
        private fun smart(l: List<Disk>): Way? {
            var files = 0
            var seen = 0
            for (e in l) if (!e.isDir) { files++; val k = Kinds.of(e.name); if (k == Kind.IMAGE || k == Kind.VIDEO) seen++ }
            return if (files >= 9 && seen * 10 >= files * 8) Way(By.DATE, true, 1) else null
        }

        /** One view and order for every folder: a change in any of them is a change of all. */
        val oneForAll get() = Core.sp.getBoolean("files.way.all", false)

        fun forAll(on: Boolean, w: Way) {
            val e = Core.sp.edit().putBoolean("files.way.all", on)
            if (on) {
                for (k in Core.sp.all.keys) if (k.startsWith("files.way:")) e.remove(k)
                e.putString("files.way", w.save())
            }
            e.apply()
        }
    }
}

/** What a folder icon shows of its inside. [count] -1 = closed. */
class Peek(val count: Int, val pics: List<ThumbKey>)

/** Looks into folders for their icons, a few at a time and only for those on screen. */
object Peeks {
    private val cache = LruCache<String, Pair<Long, Peek>>(800)
    private fun key(path: String) = if (Prefs.showHidden.value) "$path/." else path

    /** From memory: right for the state of the folder, or the last known one. */
    fun now(path: String): Peek? = cache.get(key(path))?.second

    suspend fun load(path: String, stamp: Long): Peek {
        val k = key(path)
        cache.get(k)?.let { if (it.first == stamp && stamp != 0L) return it.second }
        return withContext(Io.disk) { read(path).also { cache.put(k, stamp to it) } }
    }

    private fun read(path: String): Peek {
        val hidden = Prefs.showHidden.value
        var n = 0
        val names = ArrayList<String>(3)
        val songs = ArrayList<String>(1)
        try {
            Files.newDirectoryStream(File(path).toPath()).use { s ->
                for (c in s) {
                    val name = c.fileName.toString()
                    if (name[0] == '.' && (!hidden || name == ".ganjeh-trash")) continue
                    n++
                    if (names.size < 3) when (Kinds.of(name)) {
                        Kind.IMAGE, Kind.VIDEO, Kind.APK, Kind.PDF -> names += name
                        Kind.AUDIO -> if (songs.isEmpty()) songs += name
                        else -> Unit
                    }
                }
            }
        } catch (_: IOException) { return Peek(-1, emptyList()) } catch (_: java.nio.file.DirectoryIteratorException) { return Peek(-1, emptyList()) }
        val known = Index.byDir()
        val out = ArrayList<ThumbKey>(3)
        known[path]?.let { l -> for (i in 0 until minOf(3, l.size)) out += l[i].thumb() }
        if (out.isEmpty()) for (x in names + songs) { if (out.size == 3) break; Kinds.thumb("$path/$x", File(path, x).lastModified())?.let { out += it } }
        // DCIM itself is empty, its photos lie one floor deeper
        if (out.isEmpty() && n > 0) for ((d, l) in known) { if (out.size == 3) break; if (d.length > path.length && d.startsWith(path) && d[path.length] == '/') out += l[0].thumb() }
        return Peek(n, out)
    }
}
