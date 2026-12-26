package com.sm.ganjeh.gallery

import android.content.ContentUris
import android.graphics.Bitmap
import android.os.BatteryManager
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Size
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.Pref
import com.sm.ganjeh.core.warn
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.os.PowerManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/* the model file that tools/sense_model.py made */
private const val SENSE_SIZE = 176654848L
private const val SENSE_SHA = "58b66ee0e75e73c2b3ba56d774d4b82cffc8b74e500a6a9c356b5b3b738098ea"

/*
 * What is an answer: nearer to the question than the middle photo of the phone by MARGIN, and no further behind
 * the nearest one than SPREAD. On 2000 test photos close to 9 of 10 such answers to a single word were right. A phone with few photos
 * has no telling middle: there FEW_LEAST is the measure.
 */
private const val SENSE_MARGIN = 0.085f
private const val SENSE_SPREAD = 0.045f
private const val SENSE_FEW_LEAST = 0.66f
private const val SENSE_VIDEO_MORE = 0.01f

/**
 * Search of the photos and short videos by what is in them. EmbeddingGemma 2 (Google, 4-bit) puts every photo, the
 * frames of every short video ([SenseFrames]) and the question into the same 768 numbers; the nearest are the answer. The model is a file of its own that is
 * fetched once, when the user asks for this; nothing about the photos leaves the phone.
 */
object Sense {
    /** the user wants it */
    val on = Pref("gallery.sense", false)

    /** what one photo took on this phone the last time, in milliseconds */
    private val each = Pref("gallery.sense.each", 0L)

    /**
     * How far the preparations are. [bytes] of [SIZE] fetched while [fetching], [speed] bytes a second; [done] of [all]
     * photos and videos read.
     */
    data class State(
        val fetching: Boolean = false, val bytes: Long = 0, val done: Int = 0, val all: Int = 0, val failed: String? = null,
        val each: Long = 0, val speed: Long = 0,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> get() = _state

    /*
     * The model lies in parts of PIECE bytes (.00, .01, ...), the same ones at both addresses: a fetch goes on at the other one
     * where the first one stopped.
     */
    private val MODEL_AT = listOf(
        "https://huggingface.co/SajjadMajdi/facet-files-search/resolve/main/gemma.facet",
        "https://raw.githubusercontent.com/Sajjad-Majdi/Facet-Files/models/gemma.facet",
    )
    private const val PIECE = 90_000_000L
    const val SIZE = SENSE_SIZE
    private const val SHA = SENSE_SHA
    private const val ASSET = "gemma.facet"
    private const val FORMAT = 4
    /** higher when kinds.bin or the rule of [SenseKinds] changes: all is sorted anew */
    private const val KINDS_FORMAT = 1

    private val fetched by lazy { File(Core.app.noBackupFilesDir, "gemma.facet") }
    private val index by lazy { File(Core.app.noBackupFilesDir, "sense.idx") }

    /** what the model saw: one picture of a photo, or several of a video with their times in ms */
    private class Seen(val modified: Long, val at: IntArray, val v: Array<ShortArray>)

    /** What [find] found; a video with the time in ms of the picture that answers. */
    class Answer(val photos: List<Pic> = emptyList(), val videos: List<Pair<Pic, Long>> = emptyList())

    private val seen = HashMap<Long, Seen>()
    private var loaded = false

    /** What a photo shows, for the albums of [Finds]: a kind of [SenseKinds], and the time of the photo it holds for. */
    class Kind(val modified: Long, val kind: Int)

    private val sorter by lazy { SenseKinds(Core.app.assets.open("kinds.bin").use { it.readBytes() }) }
    private val kindsFile by lazy { File(Core.app.noBackupFilesDir, "sense.kinds") }
    private val sorted = java.util.concurrent.ConcurrentHashMap<Long, Kind>()
    private val _kinds = MutableStateFlow<Map<Long, Kind>>(emptyMap())
    private var sortedLoaded = false

    /** What the model said of every photo it read; it stays when the model is taken away. */
    val kinds: Flow<Map<Long, Kind>> = flow { withContext(Io.disk) { loadKinds() }; emitAll(_kinds) }

    /** From its own small file. The first time from the numbers of the photos, one after the other, so they need no room in the memory. */
    private fun loadKinds() = synchronized(sorted) {
        if (sortedLoaded) return@synchronized
        sortedLoaded = true
        runCatching {
            if (kindsFile.exists()) DataInputStream(kindsFile.inputStream().buffered()).use { s ->
                if (s.readInt() == KINDS_FORMAT) repeat(s.readInt()) { sorted.putIfAbsent(s.readLong(), Kind(s.readLong(), s.readByte().toInt())) }
            }
            if (sorted.isEmpty() && index.exists()) {
                eachKept { id, m, _, v -> if (v.size == 1) sorted.putIfAbsent(id, Kind(m, sorter.of(v[0]))) }
                saveKinds()
            }
        }.onFailure { warn("photo kinds", it) }
        _kinds.value = HashMap(sorted)
    }

    private fun saveKinds() = runCatching {
        val new = File(kindsFile.path + ".new")
        val all = sorted.entries.map { it.key to it.value }
        DataOutputStream(new.outputStream().buffered()).use { s ->
            s.writeInt(KINDS_FORMAT)
            s.writeInt(all.size)
            for ((id, k) in all) { s.writeLong(id); s.writeLong(k.modified); s.writeByte(k.kind) }
        }
        check(new.renameTo(kindsFile))
    }.onFailure { warn("photo kinds", it) }

    private val quiet = Executors.newSingleThreadExecutor { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "sense") }.asCoroutineDispatcher()
    private val asking = Executors.newSingleThreadExecutor { r -> Thread(r, "sense-ask") }.asCoroutineDispatcher()
    private var job: Job? = null

    /** The model: the fetched file, or one that came inside the app. Null = there is none yet. */
    private class Source(val fd: ParcelFileDescriptor, val offset: Long, val length: Long)

    private fun source(): Source? {
        if (fetched.length() == SIZE) return Source(ParcelFileDescriptor.open(fetched, ParcelFileDescriptor.MODE_READ_ONLY), 0, SIZE)
        return runCatching { Core.app.assets.openFd(ASSET).let { Source(it.parcelFileDescriptor, it.startOffset, it.length) } }.getOrNull()
    }

    private val part get() = File(fetched.path + ".part")

    /** how much of the model is there from a fetch that was stopped */
    val kept get() = part.length()

    /** the model is being taken off the phone */
    @Volatile private var leaving: Job? = null

    /** takes the model off the phone again; what was read of the photos stays */
    fun remove() {
        on.value = false
        val running = synchronized(this) { job.also { job = null } }
        running?.cancel()
        _state.value = State()
        leaving = Core.scope.launch(asking) {
            running?.join()
            asker?.close()
            asker = null
            fetched.delete()
            part.delete()
        }
    }

    /** whether [remove] has something to take away */
    val fetchedModel get() = fetched.exists()

    /** whether there is nothing to fetch */
    val hasModel get() = fetched.length() == SIZE || runCatching { Core.app.assets.openFd(ASSET).close() }.isSuccess

    private class Net(val handle: Long, val words: SenseWords?) {
        fun close() = SenseNet.close(handle)
    }

    private fun net(threads: Int, withWords: Boolean): Net? {
        val s = source() ?: return null
        s.fd.use { fd ->
            val handle = SenseNet.open(fd.fd, s.offset, s.length, threads)
            if (handle == 0L) return null
            return Net(handle, if (withWords) words(fd, s.offset) else null)
        }
    }

    /** the word pieces stand at the end of the model file */
    private fun words(fd: ParcelFileDescriptor, offset: Long): SenseWords {
        val file = FileInputStream(fd.fileDescriptor).channel
        fun read(at: Long, n: Int): ByteBuffer {
            val b = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
            while (b.hasRemaining()) check(file.read(b, at + b.position()) > 0)
            b.flip()
            return b
        }
        val head = read(offset, 16)
        val count = head.getInt(4)
        val list = read(offset + head.getInt(8).toLong(), head.getInt(12))
        return SenseWords(List(count) { val n = list.get().toInt() and 255; String(list.array(), list.position(), n).also { list.position(list.position() + n) } })
    }

    /* ---- reading the photos ---- */

    /** The photos that are there now. */
    @Volatile private var wanted = emptyList<Pic>()

    /** Fetches the model when it is not there, then reads every photo that is new. Safe to call often. */
    @Synchronized
    fun wake(context: Context, pics: List<Pic>) {
        wanted = pics
        dropOld()
        if (!on.value || job?.isActive == true) return
        val app = context.applicationContext
        job = Core.scope.launch(quiet) {
            try {
                // keeps the reading alive when the app is left
                val awake = { runCatching { app.startForegroundService(Intent(app, SenseService::class.java)) }.onFailure { warn("photo search service", it) } }
                // asked for again right after it was taken away: first it has to be gone
                leaving?.join()
                if (!hasModel) { awake(); fetch() }
                do {
                    val now = wanted
                    read(now, awake)
                } while (wanted !== now && on.value)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                warn("photo search", e)
                _state.value = _state.value.copy(fetching = false, failed = e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /**
     * Takes away the model of an earlier version. Whoever had it is asked again before the new one is fetched, so the
     * search goes off; what that model said of the photos is read anew.
     */
    private fun dropOld() {
        val old = listOf("siglip2.facet", "siglip2.facet.part").map { File(Core.app.noBackupFilesDir, it) }.filter { it.exists() }
        if (old.isEmpty()) return
        if (!hasModel) on.value = false
        old.forEach { it.delete() }
    }

    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
        _state.value = State()
    }

    /** whether something is being fetched or read now */
    val busy get() = job?.isActive == true

    /** One line that says how far it is. */
    fun says(s: State): String? = when {
        s.failed != null -> tr("نشد: ", "Failed: ") + s.failed
        s.fetching -> tr("دانلود ", "Downloading ") + amount(s.bytes) + pace(s)?.let { " · $it" }.orEmpty()
        s.all == 0 -> null
        s.done < s.all -> Fmt.num(s.done) + tr(" از ", " of ") + Fmt.num(s.all) + tr(" عکس و ویدیو خونده شده", " photos and videos read") +
            took(s.each)
        else -> tr("آماده است", "Ready") + took(each.value)
    }

    /** "12 of 245 MB" */
    fun amount(bytes: Long) = Fmt.num((bytes / 1_000_000).toInt()) + tr(" از ", " of ") + Fmt.num((SIZE / 1_000_000).toInt()) + tr(" مگابایت", " MB")

    /** how fast the model comes and how long it will still take; null before it is known */
    fun pace(s: State): String? {
        if (s.speed <= 0) return null
        val fast = "\u2066" + if (s.speed >= 1_000_000) Fmt.num((s.speed / 1_000_000).toInt()) + tr("٫", ".") + Fmt.num((s.speed % 1_000_000 / 100_000).toInt()) + " MB/s\u2069"
        else Fmt.num((s.speed / 1000).toInt()) + " KB/s\u2069"
        val left = (SIZE - s.bytes).coerceAtLeast(0) / s.speed
        val time = if (left >= 90) Fmt.num(((left + 30) / 60).toInt()) + tr(" دقیقه", " min") else Fmt.num(left.toInt().coerceAtLeast(1)) + tr(" ثانیه", " s")
        return fast + tr(" · حدود ", " · about ") + time + tr(" مانده", " left")
    }

    private fun took(ms: Long) =
        if (ms > 0) tr(" · هر عکس ", " · each ") + Fmt.num((ms / 1000).toInt()) + tr("٫", ".") + Fmt.num((ms % 1000 / 100).toInt()) + tr(" ثانیه", " s") else ""

    private suspend fun fetch() {
        val part = part
        if (part.length() > SIZE) part.delete()
        var have = part.length()
        _state.value = State(fetching = true, bytes = have)
        if (have < SIZE) {
            check(fetched.parentFile!!.usableSpace > SIZE - have + 100_000_000) { "no room" }
            var told = SystemClock.elapsedRealtime()
            var then = have
            var speed = 0L
            var source = 0
            var failed = 0
            java.io.RandomAccessFile(part, "rw").use { to ->
                // one part after the other; what is there already is not asked for again
                while (have < SIZE) {
                    val number = have / PIECE
                    var from = have % PIECE
                    val before = have
                    try {
                        val c = URL(MODEL_AT[source] + "." + number.toString().padStart(2, '0')).openConnection() as HttpURLConnection
                        try {
                            c.connectTimeout = 12_000
                            c.readTimeout = 60_000
                            if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
                            val code = c.responseCode
                            check(code == 200 || code == 206) { "HTTP $code" }
                            if (code == 200) from = 0 // the whole part comes again
                            have = number * PIECE + from
                            to.seek(have)
                            c.inputStream.use { stream ->
                                val b = ByteArray(1 shl 16)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = stream.read(b)
                                    currentCoroutineContext().ensureActive() // stopped while it waited
                                    if (n < 0) break
                                    to.write(b, 0, n)
                                    have += n
                                    val now = SystemClock.elapsedRealtime()
                                    if (now - told >= 1000) {
                                        val last = (have - then).coerceAtLeast(0) * 1000 / (now - told)
                                        speed = if (speed == 0L) last else (speed * 7 + last * 3) / 10
                                        told = now
                                        then = have
                                        _state.value = State(fetching = true, bytes = have, speed = speed)
                                    }
                                }
                            }
                            to.setLength(have)
                        } finally { c.disconnect() }
                        check(have > before) { "not complete" }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // the other address is tried; the fetch ends when each of them gave nothing twice in a row
                        failed = if (have > before) 0 else failed + 1
                        if (failed >= 2 * MODEL_AT.size) throw e
                        warn("photo search model", e)
                        source = (source + 1) % MODEL_AT.size
                    }
                }
            }
        }
        check(part.length() == SIZE) { "not complete" }
        val sum = MessageDigest.getInstance("SHA-256")
        part.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; sum.update(b, 0, n) } }
        if (sum.digest().joinToString("") { "%02x".format(it) } != SHA) { part.delete(); error("damaged file") }
        check(part.renameTo(fetched))
        _state.value = State()
    }

    /** The app is looked at or the phone charges, and it is not warm: the strong cores may help. */
    private fun mayRun(): Boolean {
        if (Core.app.getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE) return false
        val me = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState)
        return me.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND || Core.app.getSystemService(BatteryManager::class.java).isCharging
    }

    /** The engine for the photos. Not [strong]: half of the processor, its small cores, so the phone stays usable and cool. */
    private fun reader(strong: Boolean): Net {
        Process.setThreadPriority(if (strong) Process.THREAD_PRIORITY_DEFAULT + 2 * Process.THREAD_PRIORITY_LESS_FAVORABLE else Process.THREAD_PRIORITY_BACKGROUND)
        val cores = Runtime.getRuntime().availableProcessors()
        return net(if (strong) (cores * 3 / 4).coerceIn(2, 6) else (cores / 2).coerceIn(2, 4), false) ?: error("model")
    }

    /** a phone that is hot is left to cool */
    private suspend fun cool() {
        val power = Core.app.getSystemService(PowerManager::class.java)
        while (power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) delay(30_000)
    }

    private suspend fun read(pics: List<Pic>, awake: () -> Any) {
        load()
        loadKinds()
        val l = pics.filter { it.id > 0 && it.dur <= SenseFrames.LONGEST }
        // photos first, then the videos
        val todo = l.filter { p -> synchronized(seen) { seen[p.id]?.modified != p.modified } }.sortedBy { it.isVideo }
        var done = l.size - todo.size
        _state.value = State(done = done, all = l.size)
        if (todo.isEmpty()) return
        awake()
        var strong = mayRun()
        var asked = SystemClock.elapsedRealtime()
        var net = reader(strong)
        try {
            val v = FloatArray(SenseNet.WIDE)
            var photos = 0
            var one = each.value
            var saved = SystemClock.elapsedRealtime()
            var told = saved
            val job = currentCoroutineContext()
            for (p in todo) {
                job.ensureActive()
                if (!on.value) return
                cool()
                if (SystemClock.elapsedRealtime() - asked > 15_000) {
                    asked = SystemClock.elapsedRealtime()
                    // (the engine's threads are as strong as the one that opens it)
                    if (mayRun() != strong) { val next = reader(!strong); net.close(); net = next; strong = !strong }
                }
                val from = SystemClock.elapsedRealtime()
                val at = ArrayList<Int>()
                val got = ArrayList<ShortArray>()
                // what cannot be read is noted too (without a picture): it is not tried again until it changes
                try {
                    if (p.isVideo) SenseFrames.each(p) { time, frame ->
                        job.ensureActive()
                        got.add(numbers(net, frame, v))
                        at.add(time)
                    } else {
                        got.add(look(net, p, v))
                        at.add(0)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    warn("photo search " + p.name, e)
                }
                // the last ones count most: what is shown is how fast it is now
                if (!p.isVideo) (SystemClock.elapsedRealtime() - from).let { one = if (photos++ == 0) it else (one * 9 + it) / 10 }
                synchronized(seen) { seen[p.id] = Seen(p.modified, at.toIntArray(), got.toTypedArray()) }
                if (!p.isVideo && got.size == 1) sorted[p.id] = Kind(p.modified, sorter.of(got[0]))
                if (SystemClock.elapsedRealtime() - told > 5_000) { _kinds.value = HashMap(sorted); told = SystemClock.elapsedRealtime() }
                done++
                _state.value = State(done = done, all = l.size, each = one)
                if (SystemClock.elapsedRealtime() - saved > 30_000) { save(); each.value = one; saved = SystemClock.elapsedRealtime() }
            }
            if (photos > 0) each.value = one
            _state.value = State(done = done, all = l.size)
        } finally {
            net.close()
            if (synchronized(seen) { seen.isNotEmpty() }) save()
            _kinds.value = HashMap(sorted)
        }
    }

    private fun look(net: Net, p: Pic, v: FloatArray): ShortArray {
        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, p.id)
        val got = Core.app.contentResolver.loadThumbnail(uri, Size(768, 768), null)
        return try { numbers(net, got, v) } finally { got.recycle() }
    }

    private fun numbers(net: Net, got: Bitmap, v: FloatArray): ShortArray {
        val b = if (got.config == Bitmap.Config.ARGB_8888) got else (got.copy(Bitmap.Config.ARGB_8888, false) ?: error("copy"))
        try {
            val px = IntArray(b.width * b.height)
            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            SenseNet.image(net.handle, px, b.width, b.height, v)
        } finally { if (b !== got) b.recycle() }
        return ShortArray(SenseNet.WIDE) { (v[it] * SCALE).roundToInt().coerceIn(-32767, 32767).toShort() }
    }

    private fun load() = synchronized(seen) {
        if (loaded) return@synchronized
        loaded = true
        runCatching { eachKept { id, m, at, v -> seen[id] = Seen(m, at, v) } }.onFailure { if (index.exists()) warn("photo search cache", it) }
    }

    private inline fun eachKept(one: (Long, Long, IntArray, Array<ShortArray>) -> Unit) = DataInputStream(index.inputStream().buffered()).use { s ->
        if (s.readInt() != FORMAT) return@use
        val bytes = ByteArray(SenseNet.WIDE * 2)
        repeat(s.readInt()) {
            val id = s.readLong()
            val m = s.readLong()
            val n = s.readInt()
            val at = IntArray(n)
            val v = Array(n) { i ->
                at[i] = s.readInt()
                s.readFully(bytes)
                ShortArray(SenseNet.WIDE).also { ByteBuffer.wrap(bytes).asShortBuffer().get(it) }
            }
            one(id, m, at, v)
        }
    }

    private fun save() = runCatching {
        val new = File(index.path + ".new")
        val all = synchronized(seen) { seen.entries.map { it.key to it.value } }
        DataOutputStream(new.outputStream().buffered()).use { s ->
            s.writeInt(FORMAT)
            s.writeInt(all.size)
            val bytes = ByteBuffer.allocate(SenseNet.WIDE * 2)
            for ((id, e) in all) {
                s.writeLong(id); s.writeLong(e.modified); s.writeInt(e.v.size)
                for (i in e.v.indices) { s.writeInt(e.at[i]); bytes.clear(); bytes.asShortBuffer().put(e.v[i]); s.write(bytes.array()) }
            }
        }
        check(new.renameTo(index))
        saveKinds()
    }.onFailure { warn("photo search cache", it) }

    /* ---- answering ---- */

    private var asker: Net? = null

    /** The photos and videos of [among] that show what [question] says, the best first; none when nothing comes near. */
    suspend fun find(question: String, among: List<Pic>, most: Int = 200): Answer = withContext(asking) {
        if (!on.value || question.trim().length < 2) return@withContext Answer()
        load()
        if (synchronized(seen) { seen.isEmpty() }) return@withContext Answer()
        val net = asker ?: net(4, true)?.also { asker = it } ?: return@withContext Answer()
        val v = FloatArray(SenseNet.WIDE)
        SenseNet.text(net.handle, net.words!!.ids(SenseWords.asked(question)), v)
        currentCoroutineContext().ensureActive()
        fun near(e: ShortArray): Float {
            var sum = 0f
            for (i in 0 until SenseNet.WIDE) sum += v[i] * e[i]
            return sum / SCALE
        }
        class Scored(val near: Float, val pic: Pic, val at: Long)
        val photos = ArrayList<Scored>()
        val videos = ArrayList<Scored>()
        val floor: Float
        synchronized(seen) {
            // the middle one of everything that was seen tells how near "not at all" is
            val all = FloatArray(seen.size)
            var n = 0
            for (e in seen.values) if (e.v.isNotEmpty()) all[n++] = near(e.v[0])
            all.sort(0, n)
            floor = if (n >= 50) all[n / 2] + SENSE_MARGIN else SENSE_FEW_LEAST
            for (p in among) {
                if (p.dur > SenseFrames.LONGEST) continue
                val e = seen[p.id] ?: continue
                var best = -1f
                var at = 0
                for (i in e.v.indices) near(e.v[i]).let { if (it > best) { best = it; at = e.at[i] } }
                // the key frame can stand a few seconds before the time that was asked for
                if (p.isVideo) videos.add(Scored(best, p, (at - 4000L).coerceAtLeast(0))) else photos.add(Scored(best, p, 0))
            }
        }
        fun answers(l: ArrayList<Scored>, least: Float): List<Scored> {
            l.sortByDescending { it.near }
            val best = l.firstOrNull()?.near ?: return emptyList()
            return l.asSequence().takeWhile { it.near >= maxOf(least, best - SENSE_SPREAD) }.take(most).toList()
        }
        // a video has many chances to come near: it has to come nearer
        Answer(answers(photos, floor).map { it.pic }, answers(videos, floor + SENSE_VIDEO_MORE).map { it.pic to it.at })
    }

    /** a vector of length one as 16-bit numbers */
    private const val SCALE = 32767f
}

/** Keeps the app alive while the model is fetched and the photos are read, and shows how far it is. */
class SenseService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("جستجوی هوشمند عکس", "Smart photo search"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        try {
            startForeground(ID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: RuntimeException) { // the app went to the background in this very moment, or the daily time is used up
            warn("photo search service", e)
            stopSelf()
            return
        }
        scope.launch {
            while (Sense.busy) {
                nm.notify(ID, build())
                delay(1000)
            }
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            if (Sense.state.value.fetching) Sense.on.value = false // a stopped download stays stopped until it is asked for again
            Sense.stop()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Android 15 gives this kind of service six hours a day; the rest is read the next time. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun build(): Notification {
        val s = Sense.state.value
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(if (icon != 0) Icon.createWithResource(this, icon) else Icon.createWithResource("android", android.R.drawable.stat_sys_download))
            .setContentTitle(tr("آماده کردن جستجوی عکس", "Preparing photo search"))
            .setContentText(Sense.says(s))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_PROGRESS)
        if (s.fetching) b.setProgress(1000, (s.bytes * 1000 / Sense.SIZE).toInt(), false) else b.setProgress(s.all, s.done, s.all == 0)
        packageManager.getLaunchIntentForPackage(packageName)?.let { b.setContentIntent(PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)) }
        val stop = PendingIntent.getService(this, 0, Intent(this, SenseService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        b.addAction(Notification.Action.Builder(null, tr("توقف", "Stop"), stop).build())
        return b.build()
    }

    companion object {
        private const val CHANNEL = "sense"
        private const val ID = 7102
        private const val STOP = "com.sm.ganjeh.STOP_SENSE"

        /** a white line icon, given by the app */
        var icon = 0
    }
}
