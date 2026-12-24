package com.sm.ganjeh.core

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign

/**
 * Seeking for every player of the app. While a finger drags, the film itself follows it: the player is in its scrubbing mode (never more than one
 * seek waits behind the running one) and takes the key frame nearest to the wanted place. A phone that shows them very quickly gets the place more and
 * more exactly. When the finger rests, the exact picture comes.
 */
@OptIn(UnstableApi::class)
class Seeker(private val player: ExoPlayer) {
    /** Where the film stood when the finger came. */
    var from = 0L
        private set
    var on = false
        private set

    /** the last wish, and whether the picture of exactly this place is asked for already */
    private var goal = 0L
    private var exact = false
    private var asked = 0L
    private var shown = 0L
    private var reach = Reach.START
    private val rest = Runnable { if (on && !exact) { exact = true; player.setSeekParameters(SeekParameters.EXACT); go() } }

    init {
        // the sound stays with it: turning its track off and on again at the end would read and decode the exact picture a second time
        player.scrubbingModeParameters = player.scrubbingModeParameters.buildUpon().setDisabledTrackTypes(emptySet()).build()
        player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                val now = SystemClock.uptimeMillis()
                if (on && !exact && asked > 0) reach = Reach.next(reach, now - maxOf(asked, shown))
                shown = now
                asked = 0
            }
        })
    }

    private fun go() { if (asked == 0L) asked = SystemClock.uptimeMillis(); player.seekTo(goal) }

    fun to(ms: Long) {
        if (!on) { on = true; from = player.currentPosition.coerceAtLeast(0); player.isScrubbingModeEnabled = true; asked = 0; shown = 0; goal = -1 }
        if (ms == goal) return
        goal = ms
        exact = false
        player.setSeekParameters(SeekParameters(reach * 1000, reach * 1000))
        go()
        Core.main.removeCallbacks(rest)
        Core.main.postDelayed(rest, REST)
    }

    /** The finger is gone: to the exact place, or back to where it all began. */
    fun end(keep: Boolean) {
        if (!on) return
        on = false
        Core.main.removeCallbacks(rest)
        // a finger that rested has its exact picture. One that let go on the run meant "about there": a key frame close by is there at once, the exact
        // place would have to be decoded from that same frame on, in many films for more than a second
        val r = if (keep && !exact) Reach.end(reach, goal - from) else 0
        player.setSeekParameters(SeekParameters(r * 1000, r * 1000))
        player.isScrubbingModeEnabled = false
        if (!keep) player.seekTo(from) else if (!exact) player.seekTo(goal)
        player.setSeekParameters(SeekParameters.EXACT)
    }

    private var hop = 0L
    private var hopAt = 0L

    /** Some seconds back or forward, at once: a key frame near enough counts. Quick taps add up from the place that was meant, not from the one that was found. */
    fun jump(by: Long, last: Long) {
        val now = SystemClock.uptimeMillis()
        val base = if (now - hopAt < 900) hop else player.currentPosition
        hop = (base + by).coerceIn(0, last)
        hopAt = now
        val r = Reach.hop(by)
        player.setSeekParameters(SeekParameters(r * 1000, r * 1000))
        player.seekTo(hop)
        player.setSeekParameters(SeekParameters.EXACT)
    }

    /** Nothing goes on: another film, or the end of the player. */
    fun drop() {
        Core.main.removeCallbacks(rest)
        hopAt = 0
        if (on) { on = false; player.setSeekParameters(SeekParameters.EXACT); player.isScrubbingModeEnabled = false }
    }

    private companion object { const val REST = 130L }
}

/** The sums of [Seeker]: how far from the wanted place (ms) a key frame may lie. */
object Reach {
    private const val LEAST = 120L
    private const val MOST = 12_000L
    const val START = MOST

    /** [took] = how long the last picture needed. Over a tenth of a second the hand feels it. */
    fun next(reach: Long, took: Long): Long = when {
        took > 90 -> (reach * 4).coerceAtMost(MOST)
        took < 45 -> (reach / 2).coerceAtLeast(LEAST)
        else -> reach
    }

    /** The end of a drag over [far]: never further off than a part of the way. */
    fun end(reach: Long, far: Long): Long = min(min(reach, 5_000), abs(far) * 2 / 5)

    /** A jump lands at least a little more than half of its way: it never seems to stand still or to go back. */
    fun hop(by: Long): Long = abs(by) * 2 / 5
}

/** What a finger on a film means, the same in every player. */
object Touch {
    /** -1 left, 0 middle, 1 right */
    fun side(x: Float): Int = if (x < .36f) -1 else if (x > .64f) 1 else 0

    /**
     * How far a sideways drag seeks. [part] = dragged part of the window, -1..1. Short moves are fine (a third of the window = 25 s),
     * long ones run through the film.
     */
    fun seekBy(part: Float, dur: Long): Long {
        val p = min(abs(part), 1f)
        val near = min(75_000f, dur * .8f)
        val far = min(dur * .9f, 20 * 60_000f)
        return (sign(part) * (near * p + maxOf(0f, far - near) * p * p * p)).toLong()
    }
}
