package com.sm.ganjeh.gallery

import android.content.ContentUris
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Size
import com.sm.ganjeh.core.Core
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
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/* the model file that tools/sense_model.py made */
private const val SENSE_SIZE = 245512347L
private const val SENSE_SHA = "d4139d04f8c2ca5d520b254b0a7186de1cf9abe5ef2bba172d966318830ff161"

/*
 * What is an answer: nearer to the question than the middle photo of the phone by MARGIN, and no further behind
 * the nearest one than SPREAD. On 2000 test photos about 9 of 10 such answers were right. A phone with few photos
 * has no telling middle: there FEW_LEAST is the measure.
 */
private const val SENSE_MARGIN = 0.065f
private const val SENSE_SPREAD = 0.035f
private const val SENSE_FEW_LEAST = 0.07f

/**
 * Search of the photos by what is in them. SigLIP 2 (B/16, Google) puts every photo and the question into the
 * same 768 numbers; the photos whose numbers lie nearest are the answer. The model is a file of its own that is
 * fetched once, when the user asks for this; nothing about the photos leaves the phone.
 */
object Sense {
    /** the user wants it */
    val on = Pref("gallery.sense", false)

    /** what one photo took on this phone the last time, in milliseconds */
    private val each = Pref("gallery.sense.each", 0L)

    /** How far the preparations are. [bytes] of [SIZE] fetched while [fetching], [speed] bytes a second; [done] of [all] photos read. */
    data class State(val fetching: Boolean = false, val bytes: Long = 0, val done: Int = 0, val all: Int = 0, val failed: String? = null, val each: Long = 0, val speed: Long = 0)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> get() = _state

    /* GitHub takes no file over 100 MB: the model lies in parts of PIECE bytes (.00, .01, ...) on the branch "models" */
    private const val URL_OF_MODEL = "https://raw.githubusercontent.com/Sajjad-Majdi/Facet-Files/models/siglip2.facet"
    private const val PIECE = 90_000_000L
    const val SIZE = SENSE_SIZE
    private const val SHA = SENSE_SHA
    private const val ASSET = "siglip2.facet"
    private const val FORMAT = 2

    private val fetched by lazy { File(Core.app.noBackupFilesDir, "siglip2.facet") }
    private val index by lazy { File(Core.app.noBackupFilesDir, "sense.idx") }

    private class Seen(val modified: Long, val v: ShortArray)

    private val seen = HashMap<Long, Seen>()
    private var loaded = false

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

    /** takes the model off the phone again; what was read of the photos stays */
    fun remove() {
        on.value = false
        val running = synchronized(this) { job.also { job = null } }
        running?.cancel()
        _state.value = State()
        Core.scope.launch(asking) {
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
        if (!on.value || job?.isActive == true) return
        val app = context.applicationContext
        job = Core.scope.launch(quiet) {
            try {
                // keeps the reading alive when the app is left
                val awake = { runCatching { app.startForegroundService(Intent(app, SenseService::class.java)) }.onFailure { warn("photo search service", it) } }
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
        s.done < s.all -> Fmt.num(s.done) + tr(" از ", " of ") + Fmt.num(s.all) + tr(" عکس خونده شده", " photos read") +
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
            java.io.RandomAccessFile(part, "rw").use { to ->
                // one part after the other; what is there already is not asked for again
                while (have < SIZE) {
                    val number = have / PIECE
                    var from = have % PIECE
                    val before = have
                    val c = URL(URL_OF_MODEL + "." + number.toString().padStart(2, '0')).openConnection() as HttpURLConnection
                    try {
                        c.connectTimeout = 30_000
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

    private suspend fun read(pics: List<Pic>, awake: () -> Any) {
        load()
        val l = pics.filter { !it.isVideo && it.id > 0 }
        val todo = l.filter { p -> synchronized(seen) { seen[p.id]?.modified != p.modified } }
        var done = l.size - todo.size
        _state.value = State(done = done, all = l.size)
        if (todo.isEmpty()) return
        awake()
        // half of the processor: the phone stays usable and cool
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        val net = net(threads, false) ?: error("model")
        try {
            val v = FloatArray(SenseNet.WIDE)
            var fresh = 0
            var spent = 0L
            for (p in todo) {
                currentCoroutineContext().ensureActive()
                if (!on.value) return
                val from = SystemClock.elapsedRealtime()
                // a picture that cannot be read is noted too (all zero, never an answer): it is not tried again until it changes
                val bytes = runCatching { look(net, p, v) }.onFailure { warn("photo search " + p.name, it) }.getOrNull() ?: ShortArray(SenseNet.WIDE)
                spent += SystemClock.elapsedRealtime() - from
                synchronized(seen) { seen[p.id] = Seen(p.modified, bytes) }
                done++
                fresh++
                _state.value = State(done = done, all = l.size, each = spent / fresh)
                if (fresh % 50 == 0 || done == l.size) { save(); each.value = spent / fresh }
            }
        } finally {
            net.close()
            if (synchronized(seen) { seen.isNotEmpty() }) save()
        }
    }

    private fun look(net: Net, p: Pic, v: FloatArray): ShortArray {
        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, p.id)
        val got = Core.app.contentResolver.loadThumbnail(uri, Size(448, 448), null)
        val b = if (got.config == Bitmap.Config.ARGB_8888) got else (got.copy(Bitmap.Config.ARGB_8888, false).also { got.recycle() } ?: error("copy"))
        try {
            val px = IntArray(b.width * b.height)
            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            SenseNet.image(net.handle, px, b.width, b.height, v)
        } finally { b.recycle() }
        return ShortArray(SenseNet.WIDE) { (v[it] * SCALE).roundToInt().coerceIn(-32767, 32767).toShort() }
    }

    private fun load() = synchronized(seen) {
        if (loaded) return@synchronized
        loaded = true
        runCatching {
            DataInputStream(index.inputStream().buffered()).use { s ->
                if (s.readInt() != FORMAT) return@use
                val bytes = ByteArray(SenseNet.WIDE * 2)
                repeat(s.readInt()) {
                    val id = s.readLong()
                    val m = s.readLong()
                    s.readFully(bytes)
                    seen[id] = Seen(m, ShortArray(SenseNet.WIDE).also { ByteBuffer.wrap(bytes).asShortBuffer().get(it) })
                }
            }
        }.onFailure { if (index.exists()) warn("photo search cache", it) }
    }

    private fun save() = runCatching {
        val new = File(index.path + ".new")
        val all = synchronized(seen) { seen.entries.map { it.key to it.value } }
        DataOutputStream(new.outputStream().buffered()).use { s ->
            s.writeInt(FORMAT)
            s.writeInt(all.size)
            val bytes = ByteBuffer.allocate(SenseNet.WIDE * 2)
            for ((id, e) in all) { s.writeLong(id); s.writeLong(e.modified); bytes.clear(); bytes.asShortBuffer().put(e.v); s.write(bytes.array()) }
        }
        check(new.renameTo(index))
    }.onFailure { warn("photo search cache", it) }

    /* ---- answering ---- */

    private var asker: Net? = null

    /** The photos of [among] that show what [question] says, the best first; none when nothing comes near. */
    suspend fun find(question: String, among: List<Pic>, most: Int = 200): List<Pic> = withContext(asking) {
        if (!on.value || question.trim().length < 2) return@withContext emptyList()
        load()
        if (synchronized(seen) { seen.isEmpty() }) return@withContext emptyList()
        val net = asker ?: net(4, true)?.also { asker = it } ?: return@withContext emptyList()
        val v = FloatArray(SenseNet.WIDE)
        SenseNet.text(net.handle, net.words!!.ids(SenseWords.asked(question)), v)
        currentCoroutineContext().ensureActive()
        fun near(e: Seen): Float {
            var sum = 0f
            for (i in 0 until SenseNet.WIDE) sum += v[i] * e.v[i]
            return sum / SCALE
        }
        val scored = ArrayList<Pair<Float, Pic>>()
        val floor: Float
        synchronized(seen) {
            val all = FloatArray(seen.size)
            var n = 0
            for (e in seen.values) all[n++] = near(e)
            all.sort()
            floor = if (all.size >= 50) all[all.size / 2] + SENSE_MARGIN else SENSE_FEW_LEAST
            for (p in among) scored.add(near(seen[p.id] ?: continue) to p)
        }
        scored.sortByDescending { it.first }
        val best = scored.firstOrNull()?.first ?: return@withContext emptyList()
        val least = maxOf(floor, best - SENSE_SPREAD)
        scored.asSequence().takeWhile { it.first >= least }.take(most).map { it.second }.toList()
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
