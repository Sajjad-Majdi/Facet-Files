package com.sm.ganjeh.core

import android.os.Bundle
import android.provider.MediaStore
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** One hit of the file search. */
class Found(val path: String, val isDir: Boolean, val size: Long, val modified: Long, val id: Long) {
    val name get() = path.substring(path.lastIndexOf('/') + 1)
    val kind get() = if (isDir) Kind.FOLDER else Kinds.of(name)
}

/** Filters of the search; 0 = any. */
data class Sieve(val kinds: Set<Kind> = emptySet(), val minSize: Long = 0, val since: Long = 0, val inside: String = "", val until: Long = 0)

/** Search over the names of every file on the phone, through the phone's own database (nothing is indexed twice). */
object Finder {
    /** Letters that are written in more than one way: matched by the database as "any letter", checked exactly afterwards. */
    private const val LOOSE = "يیىكکةهۀأإآاؤوئ٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹0123456789 "

    /** The word as the database looks for it: half spaces and vowel signs may be there or not. */
    internal fun like(w: String) = w.map { if (it == '\u200c' || it in '\u064b'..'\u065f' || it == '\u0670') '%' else if (it in LOOSE || it == '%' || it == '_') '_' else it }.joinToString("", "%", "%")

    /** [match] = the exact test on the bare name (core.text.SearchText). Newest first. */
    suspend fun files(query: String, sieve: Sieve = Sieve(), limit: Int = 400, match: (String) -> Boolean): List<Found> {
        val q = query.trim()
        return if (q.isEmpty() && sieve == Sieve()) emptyList() else ask(q, sieve, limit, match)
    }

    /** Every file of these filters, newest first: what a forgiving search looks through, and what knows which months exist. */
    suspend fun all(sieve: Sieve): List<Found> = ask("", sieve, Int.MAX_VALUE) { true }

    private suspend fun ask(q: String, sieve: Sieve, limit: Int, match: (String) -> Boolean): List<Found> = withContext(Io.disk) {
        val sel = StringBuilder("_data NOT LIKE '%/.ganjeh-trash/%'")
        val args = ArrayList<String>()
        for (w in q.split(' ').filter { it.isNotEmpty() }) {
            sel.append(" AND _display_name LIKE ?")
            args.add(like(w))
        }
        if (sieve.minSize > 0) sel.append(" AND _size >= ${sieve.minSize}")
        if (sieve.since > 0) sel.append(" AND date_modified >= ${sieve.since / 1000}")
        if (sieve.until > 0) sel.append(" AND date_modified < ${sieve.until / 1000}")
        if (sieve.inside.isNotEmpty()) { sel.append(" AND _data LIKE ?"); args.add("${sieve.inside}/%") }
        if (!Prefs.showHidden.value) sel.append(" AND _data NOT LIKE '%/.%'")
        val out = ArrayList<Found>()
        val b = Bundle().apply {
            putString("android:query-arg-sql-selection", sel.toString())
            putStringArray("android:query-arg-sql-selection-args", args.toTypedArray())
            putString("android:query-arg-sql-sort-order", "date_modified DESC")
        }
        Core.app.contentResolver.query(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), arrayOf("_id", "_data", "_size", "date_modified", "format"), b, null,
        )?.use { c ->
            while (c.moveToNext() && out.size < limit) {
                if (c.position and 255 == 0) coroutineContext.ensureActive()
                val p = c.getString(1) ?: continue
                // "_" in the name of the folder stands for any letter in the question above
                if (sieve.inside.isNotEmpty() && !p.startsWith("${sieve.inside}/")) continue
                val f = Found(p, c.getInt(4) == 0x3001, c.getLong(2), c.getLong(3) * 1000, c.getLong(0))
                if (sieve.kinds.isNotEmpty() && f.kind !in sieve.kinds) continue
                if (q.isEmpty() || match(f.name)) out.add(f)
            }
        }
        out
    }

    /** The newest files of the phone, any type, without folders and hidden ones. */
    suspend fun recent(limit: Int = 30): List<Found> = files("", Sieve(since = 1), limit * 3) { true }.filter { !it.isDir && it.size > 0 }.take(limit)
}
