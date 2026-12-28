package com.sm.ganjeh.video

import android.os.Process
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Speech
import com.sm.ganjeh.core.text.Align
import com.sm.ganjeh.core.text.CleanName
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.Release
import com.sm.ganjeh.core.text.SubTrack
import com.sm.ganjeh.core.text.Subtitles
import com.sm.ganjeh.core.text.VideoNames
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Lang
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The times a subtitle got from the sound of a film. They are kept beside the app, not in the file: the subtitle of the viewer stays as it
 * was. The key holds sizes and dates and not the folder, so a film that moved keeps them and a changed file does not.
 */
internal object Synced {
    private fun file(film: File, sub: File) = File(File(Core.app.filesDir, "synced").apply { mkdirs() }, "%08x-%x-%x-%x".format(sub.name.hashCode(), sub.length(), sub.lastModified(), film.length()))

    fun load(film: File, sub: File, t: SubTrack): SubTrack? = runCatching {
        val f = file(film, sub)
        if (f.length() != t.size * 8L || t.isEmpty) return null
        val b = ByteBuffer.wrap(f.readBytes()).asIntBuffer()
        t.retimed(IntArray(t.size) { b.get() }, IntArray(t.size) { b.get() })
    }.onFailure { warn("synced times", it) }.getOrNull()

    fun save(film: File, sub: File, from: IntArray, to: IntArray) {
        val b = ByteBuffer.allocate(from.size * 8)
        b.asIntBuffer().put(from).put(to)
        val f = file(film, sub)
        val tmp = File(f.path + ".new")
        tmp.writeBytes(b.array())
        if (!tmp.renameTo(f)) throw IOException("synced times were not kept")
        // some hundred films are enough
        f.parentFile!!.listFiles()?.takeIf { it.size > 400 }?.sortedBy { it.lastModified() }?.take(100)?.forEach { it.delete() }
    }

    fun drop(film: File, sub: File) { file(film, sub).delete() }
}

/** Finds a subtitle for the film on the internet, brings it, and puts its lines in time with the sound. All calls on the main thread. */
@Stable
class Hunt(private val cin: Cinema, private val scope: CoroutineScope) {
    var hits by mutableStateOf<List<Hit>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    /** what was asked last; null = nothing yet */
    var asked by mutableStateOf<String?>(null)
        private set

    /** the key of the subtitle that is on its way */
    var getting by mutableStateOf<String?>(null)
        private set
    var got by mutableStateOf<Set<String>>(emptySet())
        private set

    /** 0..1 while the lines are being timed, else null */
    var timing by mutableStateOf<Float?>(null)
        private set
    private var look: Job? = null
    private var bring: Job? = null
    private var time: Job? = null

    fun reset() {
        look?.cancel(); bring?.cancel(); time?.cancel()
        hits = emptyList(); busy = false; failed = false; asked = null; getting = null; got = emptySet(); timing = null
    }

    /** The words a search begins with: "Dune 2021", "Dark S01E02". */
    fun words(): String = if (cin.path?.let(::isNameless) == true) "" else words(cin.name)

    fun search(text: String) {
        look?.cancel()
        asked = text
        hits = emptyList(); failed = false; busy = false
        val q = ask(text) ?: return
        busy = true
        look = scope.launch {
            try { seek(q) { hits = it } } catch (e: IOException) { warn("subtitle search", e); failed = hits.isEmpty() }
            busy = false
        }
    }

    private suspend fun seek(q: Ask, found: (List<Hit>) -> Unit) {
        val video = Release(cin.path!!.substringAfterLast('/').substringBeforeLast('.'))
        val all = ArrayList<Hit>()
        withContext(Dispatchers.IO) {
            val job = this
            SubNet.search(q, langs(), video, { job.isActive }) { l ->
                all += l
                val now = SubNet.ranked(all)
                scope.launch { if (job.isActive) found(now) }
            }
        }
        coroutineContextAlive()
        found(SubNet.ranked(all))
    }

    private suspend fun coroutineContextAlive() = kotlin.coroutines.coroutineContext.ensureActive()

    /** Brings [h], shows it, and times it when it was made for another version of the film. */
    fun get(h: Hit) {
        val film = File(cin.path ?: return)
        if (getting != null) return
        getting = h.key
        bring = scope.launch {
            try {
                val f = withContext(Dispatchers.IO) { SubNet.fetch(h, film, File(Core.app.filesDir, "subs")) }
                got = got + h.key
                cin.added(f)
                if (h.kind == Release.EXACT) Toaster.show(tr("زیرنویس اضافه شد", "Subtitle added")) else sync(f)
            } catch (e: IOException) {
                warn("subtitle ${h.key}", e)
                Toaster.show(tr("این زیرنویس دریافت نشد", "This subtitle could not be downloaded"), danger = true)
            }
            getting = null
        }
    }

    /** The lines of a subtitle file go where somebody speaks in the film. */
    fun sync(sub: File? = cin.subNow.takeIf { it.startsWith("f:") }?.let { File(it.substring(2)) }) {
        val film = File(cin.path ?: return)
        if (sub == null || timing != null) return
        val sound = cin.audios.indexOfFirst { it.on }.coerceAtLeast(0)
        val fps = cin.fps
        val durSec = cin.dur / 1000.0
        timing = 0f
        time = scope.launch {
            try {
                val r = withContext(quiet) {
                    val alive = { p: Float -> ensureActive(); scope.launch { if (timing != null && this@withContext.isActive) timing = p }; Unit }
                    val t = Subtitles.parse(sub.name, sub.readBytes(), fps)
                    if (t.size < 5) return@withContext null
                    val startSec = DoubleArray(t.size) { t.start[it] / 1000.0 }
                    val endSec = DoubleArray(t.size) { t.end[it] / 1000.0 }
                    val spoken = BooleanArray(t.size) { Align.isSpoken(t.text[it]) }

                    var found: Align.Result? = null
                    val effectiveDur = if (durSec > 0.0) durSec else (endSec.maxOrNull() ?: 0.0)
                    // Fast path: probe 3 speech-rich 25 s windows via direct seek (with 3 backup centers in one open)
                    // instead of decoding an entire multi-hour movie.
                    if (effectiveDur > 150.0) {
                        val primary = Align.pickProbeWindows(startSec, endSec, spoken, effectiveDur, windowSec = 25.0, maxWindows = 3)
                        val backup = Align.pickProbeWindows(startSec, endSec, spoken, effectiveDur, windowSec = 25.0, maxWindows = 3, avoid = primary)
                        val candidates = primary + backup
                        val p1 = if (primary.size >= 2) try {
                            Speech.probe(film.path, sound, candidates, targetWindows = 3, windowSec = 25.0, durationSec = effectiveDur) { alive(it * .55f) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            warn("probe sync of ${sub.name}", e)
                            null
                        } else null
                        if (p1 != null && p1.size >= 2) {
                            val o1 = Align.runProbes(startSec, endSec, spoken, p1, effectiveDur) { alive(.55f + .1f * it) }
                            when (o1.status) {
                                Align.ProbeStatus.MATCH -> found = o1.result
                                Align.ProbeStatus.WEAK -> {
                                    val tried = DoubleArray(p1.size) { p1[it].startSec + 12.5 }
                                    val extra = Align.pickProbeWindows(startSec, endSec, spoken, effectiveDur, windowSec = 25.0, maxWindows = 3, avoid = tried)
                                    val p2 = if (extra.isNotEmpty()) try {
                                        Speech.probe(film.path, sound, extra, targetWindows = 3, windowSec = 25.0, durationSec = effectiveDur) { alive(.65f + .2f * it) }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        warn("probe sync 2 of ${sub.name}", e)
                                        null
                                    } else null
                                    if (p2 != null && p2.isNotEmpty()) {
                                        val o2 = Align.runProbes(startSec, endSec, spoken, p1 + p2, effectiveDur) { alive(.85f + .1f * it) }
                                        if (o2.status == Align.ProbeStatus.MATCH) found = o2.result
                                    }
                                }
                                // Strong disagreement between probes means a cut/added scene: fall through to full alignment.
                                Align.ProbeStatus.SPLIT -> {}
                            }
                        }
                    }

                    val best = found ?: run {
                        val speech = Speech.of(film.path, sound) { alive(it * .85f) }
                        if (speech == null) null else Align.run(startSec, endSec, spoken, speech) { alive(.85f + .15f * it) }
                    }
                    best?.takeIf { it.confidence >= Align.SAFE }?.also { a ->
                        if (a.inTime) Synced.drop(film, sub) else Synced.save(film, sub, IntArray(t.size) { ms(a.start[it]) }, IntArray(t.size) { ms(a.end[it]) })
                    }
                }
                timing = null
                if (r == null) { Toaster.show(tr("این زیرنویس با صدای فیلم جور نشد", "This subtitle does not match the sound of the film"), danger = true); return@launch }
                val old = cin.setup.subDelay
                // the times belong to the sound: a sound that was moved takes its text along
                cin.retimed(cin.setup.audioDelay)
                if (r.inTime) Toaster.show(tr("زیرنویس با صدا هم‌زمان است", "The subtitle is in time")) else
                    Toaster.undo(tr("زیرنویس هم‌زمان شد", "Subtitle put in time") + moved(r)) { Synced.drop(film, sub); cin.retimed(old) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                warn("sync of ${sub.name}", e)
                timing = null
                Toaster.show(tr("صدای این فیلم برای هم‌زمانی خوانده نشد", "The sound of this film could not be read"), danger = true)
            }
        }
    }

    fun stopSync() { time?.cancel(); timing = null }

    /** Back to the times of the file. */
    fun unsync() {
        val film = File(cin.path ?: return)
        val sub = File(cin.subNow.removePrefix("f:"))
        scope.launch { withContext(Io.disk) { Synced.drop(film, sub) }; cin.retimed(cin.setup.subDelay) }
    }

    /** A film without a subtitle in the language of the app: looks for one by itself, and only says so when a fitting one is there. */
    suspend fun offer() {
        val k = cin.key
        delay(4000)
        if (cin.key != k || asked != null || !VideoPrefs.subOffer.value || k in offered || !wantsOne()) return
        offered += k
        var all = emptyList<Hit>()
        try { seek(ask(words()) ?: return) { all = it } } catch (e: IOException) { warn("subtitle offer", e); return }
        val h = all.firstOrNull { it.lang == mine() && !it.auto && it.kind <= Release.NEAR } ?: return
        if (cin.key == k && asked == null && wantsOne()) Toaster.show(tr("زیرنویس فارسی این فیلم پیدا شد", "Found English subtitles for this film"), tr("افزودن", "Add")) { if (cin.key == k) get(h) }
    }

    private fun wantsOne(): Boolean {
        val n = cin.name
        val l = mine()
        return cin.path != null && cin.dur >= 15 * 60_000 && cin.setup.sub != "off" && (n.year > 0 || n.isEpisode || n.quality.isNotEmpty()) && !n.dubbed && n.title.none { it in '\u0600'..'\u06FF' } &&
            // a file that does not tell its language is most likely the right one
            cin.files.none { it.lang == null || it.lang == l } && cin.texts.none { it.ok && it.lang.startsWith(l) } && cin.audios.none { it.on && it.lang.startsWith(l) }
    }

    companion object {
        private val offered = HashSet<String>()
        private fun mine() = if (Lang.fa) "fa" else "en"
        private fun langs() = if (Lang.fa) listOf("fa", "en") else listOf("en", "fa")
        private fun ms(s: Double) = (s * 1000).coerceIn(0.0, 1e9).roundToInt()

        /** slightly behind playback and UI so sync stays fast without stuttering the film */
        private val quiet by lazy { Executors.newSingleThreadExecutor { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 1); r.run() }, "sync") }.asCoroutineDispatcher() }

        /** Its name is only a number: the player shows its date instead, and that is nothing to search for. */
        internal fun isNameless(path: String) = Shelves.isNumber(VideoNames.clean(path.substringAfterLast('/'), path.substringBeforeLast('/')).title)

        internal fun words(n: CleanName): String = n.title + when {
            n.episode >= 0 -> " S%02dE%02d".format(java.util.Locale.ROOT, n.season.coerceAtLeast(1), n.episode)
            n.year > 0 -> " ${n.year}"
            else -> ""
        }

        /** Reads typed words the way file names are read. */
        internal fun ask(text: String): Ask? {
            if (text.isBlank()) return null
            val n = VideoNames.clean(text.trim())
            return Ask(n.title, n.year, if (n.episode >= 0) n.season.coerceAtLeast(1) else n.season, n.episode)
        }

        private fun moved(r: Align.Result): String {
            if (abs(r.shift) < .1) return ""
            val v = "%.1f".format(java.util.Locale.ROOT, abs(r.shift))
            val s = Fmt.digits(if (Fmt.fa) v.replace('.', '٫') else v)
            return if (r.shift > 0) tr("، $s ثانیه دیرتر", ", $s s later") else tr("، $s ثانیه زودتر", ", $s s earlier")
        }
    }
}
