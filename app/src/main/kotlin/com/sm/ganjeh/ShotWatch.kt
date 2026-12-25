package com.sm.ganjeh

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.provider.MediaStore
import android.util.Size
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Pref
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.tr
import com.sm.ganjeh.gallery.ViewActivity
import kotlin.concurrent.thread

/**
 * A notification for every new screenshot: one tap opens it in the editor of this app. Off until switched on in the settings.
 * The system wakes us when the pictures of the phone change; nothing stays in memory and there is no standing notification.
 */
object ShotWatch {
    val on = Pref("shots.offer", false)

    private const val WATCH_A = 720
    private const val WATCH_B = 721
    private const val CHANNEL = "shots"
    private const val NOTE = 7200

    /** the newest picture that was there already */
    private const val LAST = "shots.last"

    fun set(c: Context, want: Boolean) {
        on.value = want
        val js = c.getSystemService(JobScheduler::class.java)
        if (want) {
            Core.sp.edit().putLong(LAST, newest(c)).apply()
            channel(c)
            start(c)
        } else {
            js.cancel(WATCH_A)
            js.cancel(WATCH_B)
            c.getSystemService(NotificationManager::class.java).cancel(NOTE)
        }
    }

    /** Sets the watch again when it is wanted; called at every start of the app and of the phone. */
    fun start(c: Context) {
        if (!on.value) return
        val js = c.getSystemService(JobScheduler::class.java)
        if (js.getPendingJob(WATCH_A) == null && js.getPendingJob(WATCH_B) == null) watch(c, WATCH_A)
    }

    private fun watch(c: Context, id: Int) = runCatching {
        c.getSystemService(JobScheduler::class.java).schedule(
            JobInfo.Builder(id, ComponentName(c, ShotJob::class.java))
                .addTriggerContentUri(JobInfo.TriggerContentUri(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                .setTriggerContentUpdateDelay(300).setTriggerContentMaxDelay(1500).build(),
        )
    }.onFailure { warn("shot watch", it) }

    /** The next watch has another number: setting the running job again would stop it. */
    internal fun next(c: Context, id: Int) { if (on.value) watch(c, if (id == WATCH_A) WATCH_B else WATCH_A) }

    private fun newest(c: Context): Long = runCatching {
        c.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf("_id"), null, null, "_id DESC")?.use { if (it.moveToFirst()) it.getLong(0) else 0L }
    }.getOrNull() ?: 0L

    /** Looks at what came since the last time and offers the newest screenshot of it. */
    @Synchronized
    internal fun look(c: Context) {
        if (!on.value || !Core.hasAccess()) return
        var last = Core.sp.getLong(LAST, 0)
        var shot = 0L
        val now = System.currentTimeMillis() / 1000
        val cols = arrayOf("_id", MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
        c.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cols, "_id > ?", arrayOf(last.toString()), "_id ASC")?.use {
            while (it.moveToNext()) {
                last = it.getLong(0)
                val folder = it.getString(1).orEmpty().trimEnd('/').substringAfterLast('/')
                val name = it.getString(2).orEmpty()
                val like = folder.equals("Screenshots", true) || folder.equals("Screenshot", true) || name.startsWith("Screenshot", true)
                // a picture that was only moved keeps its old time, and our own edits are no news
                if (like && now - it.getLong(3) < 120 && it.getString(4) != c.packageName) shot = last
            }
        }
        Core.sp.edit().putLong(LAST, last).apply()
        if (shot != 0L) offer(c, shot)
    }

    private fun channel(c: Context) {
        c.getSystemService(NotificationManager::class.java).createNotificationChannel(
            // high, so that it shows at once; quiet, because the shot has made its own sound
            NotificationChannel(CHANNEL, tr("اسکرین‌شات تازه", "New screenshot"), NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); setShowBadge(false) },
        )
    }

    private fun offer(c: Context, id: Long) {
        channel(c)
        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
        val edit = Intent(c, ViewActivity::class.java).setAction(Intent.ACTION_EDIT).setDataAndType(uri, "image/*")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val b = Notification.Builder(c, CHANNEL)
            .setSmallIcon(Icon.createWithResource(c, R.drawable.ic_shot))
            .setContentTitle(tr("اسکرین‌شات گرفته شد", "Screenshot taken"))
            .setContentText(tr("برای ویرایش بزنید", "Tap to edit"))
            .setContentIntent(PendingIntent.getActivity(c, NOTE, edit, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .setShowWhen(false)
            .setTimeoutAfter(5 * 60_000)
        runCatching { c.contentResolver.loadThumbnail(uri, Size(720, 720), null) }.onFailure { warn("shot picture", it) }.getOrNull()?.let {
            b.setLargeIcon(it).setStyle(Notification.BigPictureStyle().bigPicture(it).bigLargeIcon(null as Icon?))
        }
        c.getSystemService(NotificationManager::class.java).notify(NOTE, b.build())
    }
}

/** Runs [ShotWatch] when the pictures of the phone have changed. */
class ShotJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        ShotWatch.next(this, p.jobId)
        thread(name = "shots") {
            try { ShotWatch.look(this) } catch (e: Exception) { warn("new shot", e) }
            jobFinished(p, false)
        }
        return true
    }

    override fun onStopJob(p: JobParameters) = false
}

/** After a restart of the phone or an update the watch has to be set again. */
class ShotBoot : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) ShotWatch.start(c)
    }
}
