package com.sm.ganjeh.core.ops

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
import android.graphics.drawable.Icon
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The texts that the notification needs. [Percent] gets the plain number and gives back the finished text. */
enum class OpsText { Channel, Cancel, Question, Percent, Copy, Move, Trash, Restore, Delete, Rename, Zip, Unzip, Undo, Other }

/** Keeps the app alive while a long operation runs, and shows its progress. Nothing of it exists the rest of the time. */
class OpsService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?) = null

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, text(OpsText.Channel, ""), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        try {
            startForeground(ID, build(FileOps.current.value, null), FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: RuntimeException) { // the app went to the background in this very moment, or the daily time is used up
            Log.w("ganjeh", "ops service", e)
            stopSelf()
            return
        }
        scope.launch {
            FileOps.current.flatMapLatest { op -> op?.state?.map { op to it } ?: emptyFlow() }.conflate().collect { (op, state) ->
                if (state !is OpState.End) nm.notify(ID, build(op, state))
                delay(500)
            }
        }
        scope.launch {
            FileOps.current.collectLatest { if (it == null) { delay(300); stopSelf() } }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) FileOps.active.value.firstOrNull { it.id == intent.getIntExtra("id", 0) }?.cancel()
        return START_NOT_STICKY
    }

    /** Android 15 gives this kind of service six hours a day. The operation goes on as long as the app lives. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun build(op: Op?, state: OpState?): Notification {
        val run = state as? OpState.Running
        val percent = run?.part?.let { (it * 100).toInt() }
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(if (icon != 0) Icon.createWithResource(this, icon) else Icon.createWithResource("android", android.R.drawable.stat_sys_download))
            .setContentTitle(text(title(op?.kind), ""))
            .setContentText(if (state is OpState.Asking) text(OpsText.Question, "") else run?.name.orEmpty())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_PROGRESS)
        if (percent != null) b.setSubText(text(OpsText.Percent, percent.toString()))
        if (state !is OpState.Asking) b.setProgress(100, percent ?: 0, percent == null)
        packageManager.getLaunchIntentForPackage(packageName)?.let {
            b.setContentIntent(PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE))
        }
        if (op != null) {
            val i = Intent(this, OpsService::class.java).setAction(CANCEL).putExtra("id", op.id)
            val p = PendingIntent.getService(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            b.addAction(Notification.Action.Builder(null, text(OpsText.Cancel, ""), p).build())
        }
        return b.build()
    }

    private fun title(kind: OpKind?) = when (kind) {
        OpKind.Copy -> OpsText.Copy
        OpKind.Move -> OpsText.Move
        OpKind.Trash -> OpsText.Trash
        OpKind.Restore -> OpsText.Restore
        OpKind.Delete, OpKind.EmptyTrash -> OpsText.Delete
        OpKind.Rename -> OpsText.Rename
        OpKind.Zip -> OpsText.Zip
        OpKind.Unzip -> OpsText.Unzip
        OpKind.Undo -> OpsText.Undo
        else -> OpsText.Other
    }

    companion object {
        private const val CHANNEL = "ops"
        private const val ID = 7101
        private const val CANCEL = "com.sm.ganjeh.CANCEL_OP"

        private var text: (OpsText, String) -> String = { t, arg -> arg.ifEmpty { t.name } }
        private var icon = 0
        private var watching = false

        /**
         * Once, after [FileOps.start]. [text] is asked each time, so a change of the language shows at once.
         * [smallIcon] is a white line icon.
         */
        fun install(context: Context, smallIcon: Int, text: (OpsText, String) -> String) {
            this.text = text
            icon = smallIcon
            if (watching) return
            watching = true
            val app = context.applicationContext
            CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                FileOps.current.collectLatest { op ->
                    if (op == null) return@collectLatest
                    delay(1500)
                    try {
                        app.startForegroundService(Intent(app, OpsService::class.java))
                    } catch (e: IllegalStateException) { // not allowed from the background; the operation runs all the same
                        Log.w("ganjeh", "ops service", e)
                    }
                }
            }
        }
    }
}
