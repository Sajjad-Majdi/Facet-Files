package com.sm.ganjeh.design

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.sin

/** A recogniser for devices that have none, set by [VoiceFakeReceiver]. */
internal var voiceFake by mutableStateOf<((Heard) -> Ears)?>(null)
    private set

/** `am broadcast -n <package>/com.sm.ganjeh.design.VoiceFakeReceiver --es mode listen|net|off`, with a search page open. */
class VoiceFakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val mode = intent.getStringExtra("mode")
        voiceFake = if (mode == "off") null else { to -> FakeEars(mode == "net", to) }
    }
}

private class FakeEars(private val offline: Boolean, private val to: Heard) : Ears {
    private val main = Handler(Looper.getMainLooper())
    private var n = 0
    private val tick = object : Runnable {
        override fun run() {
            n++
            if (n == 5) to.ready()
            if (offline) {
                if (n == 15) return to.failed(Miss.NETWORK)
            } else if (n > 5) {
                to.level(.5f + .45f * sin(n * .9f) * sin(n * .23f))
                if (n == 12) to.words("عکس", false)
                if (n > 20 && n % 10 == 0) to.words("عکس گربه", false)
            }
            main.postDelayed(this, 100)
        }
    }

    override fun start() {
        main.post(tick)
    }

    override fun finish() {}

    override fun close() {
        main.removeCallbacks(tick)
    }
}
