package com.sm.ganjeh.core

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import android.view.Display
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Timer
import kotlin.concurrent.schedule
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * What is known of every video of the phone, and what is to be done with it. A film with more than 8 bits gets a small picture where the system
 * keeps its own, when [need] says so; all others are never touched. One line per video in [file].
 */
internal class CoverBook(private val file: File, private val need: CoverNeed) {
    /** The world around the book. */
    interface Disk {
        /** changed at (ms) and size, null = gone */
        fun stat(path: String): Pair<Long, Long>?
        fun deep(path: String): Boolean
        fun has(path: String, id: Long): Boolean
        fun drop(path: String, id: Long)

        /** The system is asked for its own picture. */
        fun ask(path: String, id: Long, stamp: Long): CoverNeed.Said

        /** False = no picture can be had. */
        fun make(path: String, id: Long, stamp: Long): Boolean
    }

    /** [stamp], [size] = of the file (of the database for plain ones), [gen] = number of the last change in the database, [since] = when that was seen. */
    class Page(val stamp: Long, val size: Long, val state: Char, val tries: Int, val gen: Long, val since: Long, val path: String)

    private class Film(val path: String, val stamp: Long)

    private val pages = HashMap<Long, Page>()

    /** Films that could have a picture now, but nobody knows yet whether the system needs one from us. */
    private val waiting = HashMap<Long, Film>()

    /** Films that will be ready to be asked soon. */
    private var coming = 0
    private var dirty = false

    init {
        runCatching {
            if (file.exists()) file.forEachLine { l ->
                val p = l.split('\t', limit = 8)
                val n = p.take(7).map { it.toLongOrNull() }
                // a line that cannot be read costs one more look at that video, nothing else
                if (p.size == 8 && p[3].length == 1 && listOf(0, 1, 2, 4, 5, 6).all { n[it] != null }) pages[n[0]!!] = Page(n[1]!!, n[2]!!, p[3][0], n[4]!!.toInt(), n[5]!!, n[6]!!, p[7])
            }
        }.onFailure { warn("cover book", it) }
    }

    operator fun get(id: Long) = pages[id]
    private fun set(id: Long, p: Page) { pages[id] = p; dirty = true }

    /**
     * Looks at one video; [modified], [size] and [gen] are what the database of the phone says. True = it has to be looked at again later.
     * The system throws away the small picture of a video for some seconds after every change of its entry, also one that came in the meantime:
     * so nothing is written before the entry has been quiet for a while, and after a change ours is written anew.
     */
    fun visit(id: Long, path: String, modified: Long, size: Long, gen: Long, now: Long, disk: Disk): Boolean {
        val p = pages[id]
        // nearly all videos end here
        if (p != null && p.state == PLAIN && p.stamp == modified && p.size == size) return false
        val (at, long) = disk.stat(path) ?: return false
        val same = p != null && p.state != PLAIN && p.stamp == at && p.size == long
        if (same && (p!!.state == FAILED || p.state == THERE || p.state == OURS && p.gen == gen && disk.has(path, id))) return false
        // somebody is still writing it
        if (long == 0L || now - at in -DAY until STILL) return true
        if (!same || p!!.state == OURS || p.gen != gen) {
            if (p?.state == OURS) disk.drop(path, id)
            if (!same && !disk.deep(path)) set(id, Page(modified, size, PLAIN, 0, gen, now, path)).also { return false }
            set(id, Page(at, long, DEEP, if (same) p!!.tries else 0, gen, now, path))
            coming++
            return true
        }
        if (now - p.since in -DAY until STILL) { coming++; return true }
        if (disk.has(path, id)) { set(id, Page(at, long, THERE, 0, gen, now, path)); return false }
        if (!need.needed) { waiting[id] = Film(path, modified); return false }
        val ok = disk.make(path, id, modified)
        // it was not finished after all: what was made means nothing
        if (disk.stat(path) != at to long) { if (ok) disk.drop(path, id); return true }
        val tries = p.tries + 1
        set(id, Page(at, long, if (ok) OURS else if (tries >= 2) FAILED else DEEP, if (ok) 0 else tries, gen, p.since, path))
        return !ok && tries < 2
    }

    /** Asks the system, after all videos were visited. True = there is more to do soon. */
    fun ask(disk: Disk, alive: () -> Boolean): Boolean {
        if (!need.open) return false
        // a film that failed is asked a second time only when there is no other one
        val l = need.order(waiting.keys).filter { coming == 0 || !need.failed(it) }
        for (id in l.take(3)) {
            if (!alive()) return true
            val f = waiting[id]!!
            val before = disk.stat(f.path)
            val said = disk.ask(f.path, id, f.stamp)
            // stopped, or the file changed or went meanwhile: the failure has another reason
            need.hear(id, if (said == CoverNeed.Said.FAILED && (!alive() || before == null || disk.stat(f.path) != before)) CoverNeed.Said.NOTHING else said)
            if (!need.open) return need.needed
        }
        return l.any { need.soon(it) }
    }

    /** Videos that are not in the library any more: our pictures of them go. */
    fun keep(ids: Set<Long>, disk: Disk) {
        val it = pages.entries.iterator()
        while (it.hasNext()) { val (id, p) = it.next(); if (id !in ids) { if (p.state == OURS) disk.drop(p.path, id); it.remove(); dirty = true } }
    }

    fun save() {
        if (!dirty) return
        val tmp = File(file.path + ".new")
        tmp.bufferedWriter().use { w -> for ((id, p) in pages) w.append("$id\t${p.stamp}\t${p.size}\t${p.state}\t${p.tries}\t${p.gen}\t${p.since}\t${p.path.replace('\n', ' ')}\n") }
        if (tmp.renameTo(file)) dirty = false
    }

    companion object {
        /** 8 bits: the system does it well */
        const val PLAIN = 'p'

        /** more bits, no picture yet */
        const val DEEP = 'd'

        /** the picture is from us */
        const val OURS = 'o'

        /** it had one already */
        const val THERE = 't'
        const val FAILED = 'f'

        /** a file, or an entry of the database, that was left alone so long is finished */
        const val STILL = 20_000L
        private const val DAY = 86_400_000L
    }
}

/**
 * Gives the system the covers it cannot make itself, and only on phones where it really cannot ([CoverNeed]) (films with 10 bits on phones whose decoder gives no 8-bit pictures), so that other apps
 * stop trying: every try there costs two seconds and holds up all small pictures of the phone. Runs as a job when the videos of the phone
 * change; nothing stays in memory.
 */
object SystemCovers {
    private const val WATCH_A = 710
    private const val WATCH_B = 711
    private const val WORK = 712

    /** From now on and for what is already there. Cheap; called at every start of the app and of the phone. */
    fun start(c: Context) {
        if (need(c).healthy) { quit(c); return }
        val js = c.getSystemService(JobScheduler::class.java)
        if (js.getPendingJob(WATCH_A) == null && js.getPendingJob(WATCH_B) == null) watch(c, WATCH_A)
        later(c, 5000)
    }

    /** Wakes us once when a video comes, changes or goes. The next watch has another number: setting the running job again would stop it. */
    private fun watch(c: Context, id: Int) = runCatching {
        c.getSystemService(JobScheduler::class.java).schedule(
            JobInfo.Builder(id, ComponentName(c, CoverJob::class.java))
                .addTriggerContentUri(JobInfo.TriggerContentUri(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                .setTriggerContentUpdateDelay(4000).setTriggerContentMaxDelay(60_000).build(),
        )
    }.onFailure { warn("cover watch", it) }

    private fun later(c: Context, ms: Long) = runCatching {
        c.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(WORK, ComponentName(c, CoverJob::class.java)).setMinimumLatency(ms).setOverrideDeadline(ms + 5000).build())
    }.onFailure { warn("cover job", it) }

    internal fun next(c: Context, id: Int) { if (id == WATCH_A) watch(c, WATCH_B) else if (id == WATCH_B) watch(c, WATCH_A) }

    private fun need(c: Context) = CoverNeed(File(c.noBackupFilesDir, "covers-need.txt"), Build.FINGERPRINT)

    /** Nothing to do on this phone until its system is another one. [but] = the job that runs now: it ends by itself. */
    private fun quit(c: Context, but: Int = 0) {
        val js = c.getSystemService(JobScheduler::class.java)
        for (i in intArrayOf(WATCH_A, WATCH_B, WORK)) if (i != but && js.getPendingJob(i) != null) js.cancel(i)
    }

    /** Looks through all videos. [job] = the one it runs in. [alive] is asked between them. */
    @Synchronized
    internal fun run(c: Context, job: Int, alive: () -> Boolean) {
        val need = need(c)
        if (need.healthy) { quit(c, job); return }
        if (!Core.hasAccess()) return
        val book = CoverBook(File(c.noBackupFilesDir, "covers.txt"), need)
        var again = false
        val ids = HashSet<Long>()
        try {
            c.contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf("_id", "_data", "date_modified", "_size", MediaStore.MediaColumns.GENERATION_MODIFIED), null, null, "_id DESC")?.use { q ->
                while (q.moveToNext()) {
                    val id = q.getLong(0)
                    ids.add(id)
                    val path = q.getString(1) ?: continue
                    if (!alive()) { again = true; continue }
                    if (runCatching { book.visit(id, path, q.getLong(2) * 1000, q.getLong(3), q.getLong(4), System.currentTimeMillis(), Real) }.onFailure { warn("cover for the system", it) }.getOrDefault(false)) again = true
                }
                // right after a start of the phone the storage is not there yet, and everything looks gone
                if (ids.isNotEmpty() && MediaStore.VOLUME_EXTERNAL_PRIMARY in MediaStore.getExternalVolumeNames(c)) book.keep(ids, Real)
            }
            if (need.open) {
                if (book.ask(Real, alive)) again = true
                if (!need.open) Log.i("ganjeh", if (need.healthy) "covers: this system makes them itself" else "covers: this system needs ours")
            }
        } finally {
            book.save()
            if (need.healthy) quit(c, job) else if (again) later(c, 25_000)
        }
    }

    private object Real : CoverBook.Disk {
        override fun stat(path: String) = File(path).let { if (it.isFile) it.lastModified() to it.length() else null }
        override fun deep(path: String) = FilmFrame.isDeep(path)

        private fun place(path: String, id: Long): File {
            // /storage/emulated/0 or /storage/1234-ABCD: every volume keeps its own
            val p = path.split('/')
            val root = p.take(if (p.getOrNull(2) == "emulated") 4 else 3).joinToString("/")
            return File(root, "Movies/.thumbnails/$id.jpg")
        }

        override fun has(path: String, id: Long) = place(path, id).exists()
        override fun drop(path: String, id: Long) { place(path, id).delete() }

        override fun ask(path: String, id: Long, stamp: Long): CoverNeed.Said {
            // a cover inside of the file is shown without any decoder: that proves nothing
            val own = MediaMetadataRetriever().use { m -> runCatching { m.setDataSource(path); m.embeddedPicture != null }.getOrDefault(false) }
            if (own) return CoverNeed.Said.USELESS
            val stop = CancellationSignal()
            val clock = Timer(true).apply { schedule(20_000) { stop.cancel() } }
            return try {
                // test builds only: a system that cannot do it
                if ("asfailing" in path && Core.app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) throw IOException("test")
                Core.app.contentResolver.loadThumbnail(ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id), Size(320, 320), stop).recycle()
                CoverNeed.Said.PICTURE
            } catch (e: IOException) {
                Log.i("ganjeh", "covers: no picture from the system: ${e.message}")
                // a film that we cannot read either is broken, or the decoder is taken right now
                if (!stop.isCanceled && Thumbs.filmCover(path, stamp) != null) CoverNeed.Said.FAILED else CoverNeed.Said.NOTHING
            } catch (e: RuntimeException) { // stopped, or the provider of the system went down
                warn("cover question", e)
                CoverNeed.Said.NOTHING
            } finally { clock.cancel() }
        }

        override fun make(path: String, id: Long, stamp: Long): Boolean {
            val b = Thumbs.filmCover(path, stamp) ?: return false
            val to = place(path, id)
            val tmp = File(to.path + ".ganjeh")
            to.parentFile!!.mkdirs()
            try {
                val k = side / max(b.width, b.height).toFloat()
                val s = if (k < 1f) Bitmap.createScaledBitmap(b, max(1, (b.width * k).roundToInt()), max(1, (b.height * k).roundToInt()), true) else b
                tmp.outputStream().use { if (!s.compress(Bitmap.CompressFormat.JPEG, 90, it)) throw IOException("jpeg") }
                // fails when the system was quicker: its own picture stays
                Files.move(tmp.toPath(), to.toPath())
            } catch (e: java.nio.file.FileAlreadyExistsException) { tmp.delete() } catch (e: IOException) { tmp.delete(); throw e }
            return true
        }

        /** The long side of the system's own small pictures: half of the short side of the screen. */
        private val side by lazy {
            val m = Core.app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).mode
            (min(m.physicalWidth, m.physicalHeight) / 2).toFloat()
        }
    }
}

/** Runs [SystemCovers] when the videos of the phone have changed. */
class CoverJob : JobService() {
    @Volatile private var stopped = false

    override fun onStartJob(p: JobParameters): Boolean {
        stopped = false
        SystemCovers.next(this, p.jobId)
        thread(name = "covers", priority = Thread.MIN_PRIORITY) {
            try { SystemCovers.run(this, p.jobId) { !stopped } } catch (e: Exception) { warn("covers for the system", e) }
            jobFinished(p, false)
        }
        return true
    }

    /** What is left is taken up by the next run, which [SystemCovers.run] has set. */
    override fun onStopJob(p: JobParameters): Boolean { stopped = true; return false }
}

/** After a restart of the phone the watch has to be set again: the system forgets it. */
class CoverBoot : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) SystemCovers.start(c)
    }
}
