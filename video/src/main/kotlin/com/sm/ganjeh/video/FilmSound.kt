package com.sm.ganjeh.video

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.sm.ganjeh.core.warn

/** Keeps the app alive while a short video plays on behind a dark screen. The player stays in the film window; this only holds its card. */
class FilmSound : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val n = card
        if (n == null) { stopSelf(); return START_NOT_STICKY }
        runCatching { startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) }.onFailure { warn("sound behind a dark screen", it); stopSelf() }
        return START_NOT_STICKY
    }

    companion object {
        const val ID = 41
        const val CHANNEL = "film"
        private var card: Notification? = null

        fun start(c: Context, n: Notification): Boolean {
            card = n
            return runCatching { ContextCompat.startForegroundService(c, Intent(c, FilmSound::class.java)) }.onFailure { warn("sound behind a dark screen", it) }.isSuccess
        }

        fun stop(c: Context) { if (card == null) return; card = null; c.stopService(Intent(c, FilmSound::class.java)) }
    }
}
