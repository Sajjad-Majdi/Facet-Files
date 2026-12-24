package com.sm.ganjeh.core

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the user stopped in a film and how it was set. */
data class Watch(
    val path: String,
    val pos: Long = 0,
    val dur: Long = 0,
    val at: Long = 0,
    /** free text of the player: tracks, subtitle file, delays, zoom, speed … */
    val setup: String = "",
) {
    val part get() = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    val finished get() = dur > 0 && pos >= dur * 95 / 100
}

class Playlist(val id: Long, val name: String, val paths: List<String>)
class Plays(val count: Int, val last: Long)

/**
 * What the user made here: playlists, song favourites, play counts, watch positions, pinned folders.
 * Files are remembered by path; [moved] keeps everything when files are moved or renamed in this app.
 * All flows are filled by [start]; all writes happen in the background, in order.
 */
object Store {
    private class Db : SQLiteOpenHelper(Core.app, "ganjeh.db", null, 1) {
        override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging(); db.setForeignKeyConstraintsEnabled(true) }
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE list(id INTEGER PRIMARY KEY, name TEXT NOT NULL, ord INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE entry(list INTEGER NOT NULL REFERENCES list(id) ON DELETE CASCADE, ord INTEGER NOT NULL, path TEXT NOT NULL)")
            db.execSQL("CREATE INDEX entry_list ON entry(list, ord)")
            db.execSQL("CREATE TABLE heart(path TEXT PRIMARY KEY, at INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE play(path TEXT PRIMARY KEY, n INTEGER NOT NULL, at INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE watch(path TEXT PRIMARY KEY, pos INTEGER, dur INTEGER, at INTEGER, setup TEXT NOT NULL DEFAULT '')")
            db.execSQL("CREATE TABLE pin(path TEXT PRIMARY KEY, ord INTEGER NOT NULL)")
        }

        override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit
    }

    private val db by lazy { Db().writableDatabase }
    private val _lists = MutableStateFlow<List<Playlist>>(emptyList())
    private val _hearts = MutableStateFlow<Set<String>>(emptySet())
    private val _plays = MutableStateFlow<Map<String, Plays>>(emptyMap())
    private val _watch = MutableStateFlow<Map<String, Watch>>(emptyMap())
    private val _pins = MutableStateFlow<List<String>>(emptyList())
    val playlists: StateFlow<List<Playlist>> get() = _lists

    /** favourite songs, newest first */
    val hearts: StateFlow<Set<String>> get() = _hearts
    val plays: StateFlow<Map<String, Plays>> get() = _plays
    val watched: StateFlow<Map<String, Watch>> get() = _watch
    val pins: StateFlow<List<String>> get() = _pins

    /**
     * Edits show at once and are written a moment later. A load that comes in between would bring back the state before them: it waits
     * until the last of them is written.
     */
    private class Table(val read: () -> Unit) { val waiting = java.util.concurrent.atomic.AtomicInteger(); @Volatile var missed = false }
    private val lists = Table(::readLists)
    private val heart = Table(::readHearts)
    private val play = Table(::readPlays)
    private val watch = Table(::readWatch)
    private val pin = Table(::readPins)
    private fun load(vararg t: Table) { for (x in t) if (x.waiting.get() > 0) x.missed = true else x.read() }

    private fun edit(t: Table, show: () -> Unit, write: () -> Unit) {
        t.waiting.incrementAndGet()
        show()
        bg { try { write() } finally { if (t.waiting.decrementAndGet() == 0 && t.missed) { t.missed = false; t.read() } } }
    }

    fun start() = bg { load(lists, heart, play, watch, pin) }

    private fun bg(f: () -> Unit) {
        Core.scope.launch(Io.serial) { runCatching(f).onFailure { warn("store", it) } }
    }

    private fun <T> rows(sql: String, vararg a: String, f: (android.database.Cursor) -> T): List<T> =
        db.rawQuery(sql, a).use { c -> List(c.count) { c.moveToNext(); f(c) } }

    private inline fun tx(f: () -> Unit) {
        db.beginTransaction()
        try { f(); db.setTransactionSuccessful() } finally { db.endTransaction() }
    }

    private fun values(vararg p: Pair<String, Any>) = ContentValues().apply {
        for ((k, v) in p) when (v) { is Int -> put(k, v); is Long -> put(k, v); else -> put(k, v as String) }
    }

    private fun put(table: String, v: ContentValues) = db.insertWithOnConflict(table, null, v, SQLiteDatabase.CONFLICT_REPLACE)

    private fun readLists() {
        val e = rows("SELECT list, path FROM entry ORDER BY list, ord") { it.getLong(0) to it.getString(1) }.groupBy({ it.first }, { it.second })
        _lists.value = rows("SELECT id, name FROM list ORDER BY ord") { Playlist(it.getLong(0), it.getString(1), e[it.getLong(0)]?.distinct() ?: emptyList()) }
    }

    private fun readHearts() { _hearts.value = rows("SELECT path FROM heart ORDER BY at DESC") { it.getString(0) }.toCollection(LinkedHashSet()) }
    private fun readPlays() { _plays.value = rows("SELECT path, n, at FROM play") { it.getString(0) to Plays(it.getInt(1), it.getLong(2)) }.toMap() }
    private fun readWatch() {
        _watch.value = rows("SELECT path, pos, dur, at, setup FROM watch") { Watch(it.getString(0), it.getLong(1), it.getLong(2), it.getLong(3), it.getString(4)) }.associateBy { it.path }
    }

    private fun readPins() { _pins.value = rows("SELECT path FROM pin ORDER BY ord") { it.getString(0) } }

    // ---- playlists ----

    /** Returns the id of the new list. */
    suspend fun newList(name: String, paths: List<String> = emptyList()): Long = withContext(Io.serial) {
        var id = 0L
        tx {
            id = db.insertOrThrow("list", null, values("name" to name, "ord" to (rows("SELECT IFNULL(MAX(ord), 0) FROM list") { it.getInt(0) }[0] + 1)))
            paths.forEachIndexed { i, p -> db.insertOrThrow("entry", null, values("list" to id, "ord" to i, "path" to p)) }
        }
        load(lists)
        id
    }

    fun renameList(id: Long, name: String) = bg { db.update("list", values("name" to name), "id=$id", null); load(lists) }
    fun deleteList(id: Long) = bg { db.delete("list", "id=$id", null); load(lists) }

    /** Replaces the songs of a list (reorder, remove). The flow changes at once. */
    fun setList(id: Long, paths: List<String>) {
        edit(lists, { _lists.value = _lists.value.map { if (it.id == id) Playlist(id, it.name, paths) else it } }) {
            tx {
                db.delete("entry", "list=$id", null)
                paths.forEachIndexed { i, p -> db.insertOrThrow("entry", null, values("list" to id, "ord" to i, "path" to p)) }
            }
        }
    }

    fun addToList(id: Long, paths: List<String>) {
        val l = _lists.value.find { it.id == id } ?: return
        val have = l.paths.toHashSet()
        setList(id, l.paths + paths.filter(have::add))
    }

    fun orderLists(ids: List<Long>) {
        val m = _lists.value.associateBy { it.id }
        edit(lists, { _lists.value = ids.mapNotNull { m[it] } + _lists.value.filter { it.id !in ids } }) { tx { ids.forEachIndexed { i, id -> db.update("list", values("ord" to i), "id=$id", null) } } }
    }

    // ---- marks ----

    /** Many at once; the first of [paths] ends up first. */
    fun setHearts(paths: List<String>, on: Boolean) {
        if (paths.isEmpty()) return
        val now = System.currentTimeMillis()
        edit(heart, { _hearts.value = if (on) LinkedHashSet(paths).apply { addAll(_hearts.value) } else _hearts.value - paths.toSet() }) { tx { paths.forEachIndexed { i, p -> if (on) put("heart", values("path" to p, "at" to now - i)) else db.delete("heart", "path=?", arrayOf(p)) } } }
    }

    fun setHeart(path: String, on: Boolean) {
        edit(heart, { _hearts.value = if (on) linkedSetOf(path).apply { addAll(_hearts.value) } else _hearts.value - path }) { if (on) put("heart", values("path" to path, "at" to System.currentTimeMillis())) else db.delete("heart", "path=?", arrayOf(path)) }
    }

    fun played(path: String) {
        val p = Plays((_plays.value[path]?.count ?: 0) + 1, System.currentTimeMillis())
        edit(play, { _plays.value = _plays.value + (path to p) }) { put("play", values("path" to path, "n" to p.count, "at" to p.last)) }
    }

    fun setWatch(w: Watch) {
        edit(watch, { _watch.value = _watch.value + (w.path to w) }) { put("watch", values("path" to w.path, "pos" to w.pos, "dur" to w.dur, "at" to w.at, "setup" to w.setup)) }
    }

    fun forgetWatch(paths: Collection<String>) {
        edit(watch, { _watch.value = _watch.value - paths.toSet() }) { tx { for (p in paths) db.delete("watch", "path=?", arrayOf(p)) } }
    }

    fun setPins(paths: List<String>) {
        edit(pin, { _pins.value = paths }) { tx { db.delete("pin", null, null); paths.forEachIndexed { i, p -> put("pin", values("path" to p, "ord" to i)) } } }
    }

    /**
     * Files or folders now live at other paths: everything we remember goes with them. A folder pair stands for all that is inside it;
     * all pairs hold at the same time (names can swap).
     */
    fun moved(pairs: List<Pair<String, String>>) = bg {
        val m = Moves(pairs)
        tx {
            for (t in arrayOf("entry", "heart", "play", "watch", "pin")) {
                val hit = rows("SELECT DISTINCT path FROM $t") { it.getString(0) }.mapNotNull { p -> m.of(p)?.let { p to it } }
                for ((old, new) in hit) db.execSQL("UPDATE $t SET path=char(1)||? WHERE path=?", arrayOf(new, old))
                if (hit.isNotEmpty()) db.execSQL("UPDATE OR REPLACE $t SET path=substr(path, 2) WHERE substr(path, 1, 1)=char(1)")
            }
        }
        load(lists, heart, play, watch, pin)
        Core.main.post { Tray.moved(m) }
    }
}

/** Finds the new place of a path; the longest fitting pair wins. */
internal class Moves(pairs: List<Pair<String, String>>) {
    private val map = pairs.toMap()
    fun of(path: String): String? {
        var end = path.length
        while (end > 0) {
            val head = path.substring(0, end)
            map[head]?.let { return it + path.substring(end) }
            end = path.lastIndexOf('/', end - 1)
        }
        return null
    }
}

/** One thing on the tray. */
data class Carried(val path: String, val isDir: Boolean, val size: Long, val modified: Long)

/** Things picked up in any pane to be put down somewhere else. Survives a restart. */
object Tray {
    private val saved = Pref("tray", "")
    private val f by lazy { MutableStateFlow(load()) }
    val items: StateFlow<List<Carried>> get() = f

    /** What the things were taken for: true = to be moved, false = to be copied, null = not said. */
    val move = MutableStateFlow<Boolean?>(null)

    private fun load() = saved.value.split('\n').mapNotNull { l ->
        val p = l.split('\t')
        if (p.size == 4) Carried(p[3], p[0] == "d", p[1].toLongOrNull() ?: 0, p[2].toLongOrNull() ?: 0) else null
    }

    private fun set(l: List<Carried>) {
        f.value = l
        if (l.isEmpty()) move.value = null
        saved.value = l.joinToString("\n") { "${if (it.isDir) "d" else "f"}\t${it.size}\t${it.modified}\t${it.path}" }
    }

    /** [to] = copy or move. Things with different wishes on one tray: nothing is decided for the user, both ways are offered again. */
    fun add(l: List<Carried>, to: Boolean? = null) {
        move.value = if (f.value.isEmpty() || move.value == to) to else null
        val have = f.value.mapTo(HashSet()) { it.path }
        set(f.value + l.filter { it.path !in have })
    }
    fun remove(path: String) = set(f.value.filter { it.path != path })
    fun clear() = set(emptyList())
    internal fun moved(m: Moves) {
        if (f.value.any { m.of(it.path) != null }) set(f.value.map { c -> m.of(c.path)?.let { c.copy(path = it) } ?: c })
    }
}
