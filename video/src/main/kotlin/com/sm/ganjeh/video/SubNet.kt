package com.sm.ganjeh.video

import com.sm.ganjeh.core.text.Encoding
import com.sm.ganjeh.core.text.Release
import com.sm.ganjeh.core.text.Subtitles
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipInputStream

/** A subtitle that can be had from the internet. [kind] is one of [Release]; [id] is the place at its source. */
class Hit(val src: String, val id: String, val lang: String, val name: String, val hi: Boolean, val auto: Boolean, val kind: Int, val score: Float) {
    val key get() = "$src:$id"
}

/** What is asked: a film, or one episode. */
data class Ask(val title: String, val year: Int = 0, val season: Int = -1, val episode: Int = -1)

/** One line of the answer of the service. */
internal class Answer(val hits: List<Hit>, val end: Boolean, val error: Boolean)

/**
 * Subtitles from the internet, through Sajjad's own service (the one of RPlayer): it asks SubDL and subf2m and answers in lines, each sent
 * as soon as it is known. Only the name of the film goes out. Everything here blocks.
 */
internal object SubNet {
    private const val HOST = "https://rvp-subs.ource--ode.workers.dev"
    private const val FILES = "https://dl.subdl.com/subtitle/"
    private const val MOST = 8 shl 20

    fun address(q: Ask, langs: List<String>): String = buildString {
        append(HOST).append("/v2/search?t=").append(URLEncoder.encode(q.title.trim().take(120), "UTF-8"))
        if (q.year > 0) append("&y=").append(q.year)
        if (q.season >= 0) { append("&s=").append(q.season); if (q.episode >= 0) append("&e=").append(q.episode) }
        append("&l=").append(langs.joinToString(","))
    }

    /** Hands on every part of the answer. [alive] is asked between them. */
    fun search(q: Ask, langs: List<String>, video: Release, alive: () -> Boolean, found: (List<Hit>) -> Unit) {
        val c = open(address(q, langs), 25_000)
        try {
            if (c.responseCode != 200) throw IOException("search ${c.responseCode}")
            var end = false
            c.inputStream.bufferedReader().use { r ->
                while (alive()) {
                    val a = answer(r.readLine() ?: break, video)
                    if (a.hits.isNotEmpty()) found(a.hits)
                    if (a.error) throw IOException("the service gave up")
                    if (a.end) { end = true; break }
                }
            }
            if (!end && alive()) throw IOException("the answer broke off")
        } finally { c.disconnect() }
    }

    fun answer(line: String, video: Release): Answer {
        val o = runCatching { JSONObject(line) }.getOrNull() ?: return Answer(emptyList(), false, false)
        val list = ArrayList<Hit>()
        val subs = o.optJSONArray("subs")
        for (i in 0 until (subs?.length() ?: 0)) {
            val s = subs!!.optJSONObject(i) ?: continue
            val src = s.optString("src")
            val id = s.optString("id")
            // the id goes into an address: nothing but its own letters may be in it
            if (src != "subdl" && src != "subf2m" || !ID.matches(id)) continue
            val n = s.optJSONArray("names") ?: continue
            val names = List(n.length()) { n.optString(it).trim() }.filter { it.isNotEmpty() }
            if (names.isEmpty()) continue
            // a whole season says so by itself: its names speak of other episodes
            val fit = video.fit(names) ?: if (s.optJSONArray("ep") != null) Release.Fit(Release.TITLE, 0f, names[0]) else continue
            list.add(Hit(src, id, s.optString("lang"), fit.name, s.optBoolean("hi"), s.optBoolean("auto"), fit.kind, fit.score))
        }
        return Answer(list, o.has("end"), o.has("error"))
    }

    private val ID = Regex("[a-z0-9_-]+(/[a-z0-9_-]+)*")

    /** Best first: made by people, for this very version. The same subtitle from two sources stands once. */
    fun ranked(all: List<Hit>): List<Hit> = all.sortedWith(compareBy<Hit> { it.auto }.thenBy { it.kind }.thenByDescending { it.score })
        .distinctBy { it.key }.distinctBy { h -> h.lang + h.hi + h.name.filter { it.isLetterOrDigit() }.lowercase() }

    /** Brings [h] and writes it beside [film] without ever writing over a file; into [spare] when that folder takes nothing. */
    fun fetch(h: Hit, film: File, spare: File): File {
        val from = if (h.src == "subdl") listOf("$FILES${h.id}.zip", "$HOST/v1/file/subdl/${h.id}") else listOf("$HOST/v1/file/subf2m/${h.id}")
        var why: IOException? = null
        for (u in from) {
            val b = try { load(u) } catch (e: IOException) { why = e; continue }
            val (ext, text) = best(b, Release(film.nameWithoutExtension)) ?: continue
            return save(film.nameWithoutExtension, h.lang, ext, text, film.parentFile!!, spare)
        }
        throw why ?: IOException("no subtitle in it")
    }

    /** The subtitle in the archive that fits [video] best, with its ending. */
    fun best(archive: ByteArray, video: Release): Pair<String, ByteArray>? {
        var top: Pair<String, ByteArray>? = null
        var most = intArrayOf()
        // the names in old archives are in any encoding; read so, none of them stops the reading
        ZipInputStream(ByteArrayInputStream(archive), Charsets.ISO_8859_1).use { z ->
            var room = 4 * MOST
            while (true) {
                val e = z.nextEntry ?: break
                val name = e.name.replace('\\', '/')
                val file = name.substringAfterLast('/')
                val ext = file.substringAfterLast('.', "").lowercase()
                val kind = KINDS.indexOf(ext)
                if (e.isDirectory || kind < 0 || file.startsWith("._")) continue
                val b = z.some(room)
                room -= b.size
                if (b.isEmpty() || Subtitles.parse(file, Encoding.decode(b)).isEmpty) continue
                val r = Release(file.substringBeforeLast('.'))
                val part = if (video.season < 0 || video.episode < 0 || r.season < 0 || r.episode < 0) 1 else if (r.season == video.season && r.episode == video.episode) 2 else 0
                val fit = video.fit(listOf(file.substringBeforeLast('.')))
                val v = intArrayOf(part, kind, 3 - (fit?.kind ?: 3), ((fit?.score ?: 0f) * 1000).toInt())
                if (top == null || v.indices.firstOrNull { v[it] != most[it] }?.let { v[it] > most[it] } == true) { top = ext to b; most = v }
            }
        }
        return top
    }

    private val KINDS = listOf("vtt", "ssa", "ass", "srt")

    private fun save(base: String, lang: String, ext: String, b: ByteArray, dir: File, spare: File): File {
        for (d in listOf(dir, spare.apply { mkdirs() })) for (n in 1..99) {
            val f = File(d, "$base.$lang${if (n > 1) ".$n" else ""}.$ext")
            val new = try { f.createNewFile() } catch (e: IOException) { break }
            if (!new) continue
            try { f.writeBytes(b); return f } catch (e: IOException) { f.delete(); break }
        }
        throw IOException("no place for the subtitle")
    }

    private fun load(u: String): ByteArray {
        val c = open(u, 20_000)
        try {
            if (c.responseCode != 200) throw IOException("file ${c.responseCode}")
            val b = c.inputStream.use { it.some(MOST) }
            if (b.size < 4 || b[0] != 'P'.code.toByte() || b[1] != 'K'.code.toByte()) throw IOException("not an archive")
            return b
        } finally { c.disconnect() }
    }

    /** All of it, but never more than [most]. */
    private fun InputStream.some(most: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val b = ByteArray(1 shl 15)
        while (true) { val n = read(b); if (n < 0) break; if (out.size() + n > most) throw IOException("too large"); out.write(b, 0, n) }
        return out.toByteArray()
    }

    private fun open(u: String, wait: Int) = (URL(u).openConnection() as HttpURLConnection).apply {
        connectTimeout = 8000
        readTimeout = wait
        setRequestProperty("User-Agent", "Ganjeh")
        // packed lines would come late, all at once
        setRequestProperty("Accept-Encoding", "identity")
    }
}
