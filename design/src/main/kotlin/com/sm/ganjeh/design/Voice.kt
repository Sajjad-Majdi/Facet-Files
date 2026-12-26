package com.sm.ganjeh.design

/** One run of a speech recogniser. It answers to a [Heard], on the main thread. */
interface Ears {
    fun start()
    /** no more sound: hand over the last words */
    fun finish()
    fun close()
}

/** What a run tells. [level] is the loudness, 0..1. */
interface Heard {
    fun ready()
    fun level(v: Float)
    fun words(text: String, last: Boolean)
    fun ended()
    fun failed(why: Miss)
}

enum class Miss { NOTHING, NETWORK, BUSY, LANGUAGE, PERMISSION, OTHER }

enum class Hearing { IDLE, STARTING, LISTENING, ENDING }

/**
 * Listening from a tap to its end. Recognisers are not to be trusted: they may report twice, fail after their result or never call
 * back; so every run has its own listener, and every state has a time limit.
 *
 * [ears] makes a run (true = on the phone itself). [later] runs a task after a delay and returns the way to call it off.
 */
class Voice(
    private val ears: (Boolean, Heard) -> Ears,
    private val later: (Long, () -> Unit) -> () -> Unit,
    private val write: (String) -> Unit,
    private val changed: (Hearing) -> Unit,
    private val loud: (Float) -> Unit,
    private val tell: (Miss) -> Unit,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val heard = Transcript()
    private var spoke = 0L
    /** the person has said that this is all */
    private var enough = false

    var state = Hearing.IDLE
        private set
    private var run: Ears? = null
    private var turn = 0
    private var local = false
    private var spare = false
    private var any = false
    private var again = false
    private var off: () -> Unit = {}

    /** [onDevice] = try the phone itself first; [normal] = there is also the usual recogniser. */
    fun start(onDevice: Boolean, normal: Boolean) {
        if (state != Hearing.IDLE) return
        local = onDevice
        spare = onDevice && normal
        any = false
        again = false
        enough = false
        heard.clear()
        open()
    }

    /** The microphone closes; the last words that are still on their way come yet. */
    fun end() {
        if (state != Hearing.LISTENING) return stop()
        enough = true
        run?.finish()
        move(Hearing.ENDING)
        limit(LAST, ::stop)
    }

    /** At once; the words that came stay. */
    fun stop() {
        if (state == Hearing.IDLE) return
        off()
        drop()
        loud(0f)
        move(Hearing.IDLE)
    }

    private fun open() {
        drop()
        move(Hearing.STARTING)
        limit(START) { fail(Miss.OTHER) }
        ears(local, listener(turn)).also { run = it }.start()
    }

    private fun drop() {
        turn++
        run?.close()
        run = null
    }

    private fun move(s: Hearing) {
        if (state == s) return
        state = s
        changed(s)
    }

    private fun limit(ms: Long, task: () -> Unit) {
        off()
        off = later(ms, task)
    }

    private fun closing() {
        move(Hearing.ENDING)
        limit(END) {
            stop()
            if (!any) tell(Miss.NOTHING)
        }
    }

    private fun fail(why: Miss) {
        when {
            // the phone itself cannot do it: the usual recogniser takes over, nobody notices
            local && spare && !any && why != Miss.NOTHING && why != Miss.PERMISSION -> {
                local = false
                open()
            }
            why == Miss.BUSY && !again && !any -> {
                again = true
                drop()
                move(Hearing.STARTING)
                limit(RETRY) { open() }
            }
            else -> {
                stop()
                if (!enough && !(any && why == Miss.NOTHING)) tell(why)
            }
        }
    }

    private fun listener(id: Int) = object : Heard {
        private val live get() = id == turn && state != Hearing.IDLE

        override fun ready() {
            if (!live || state != Hearing.STARTING) return
            move(Hearing.LISTENING)
            limit(SILENT) { run?.finish(); closing() }
        }

        override fun level(v: Float) {
            if (live) loud(v)
        }

        override fun words(text: String, last: Boolean) {
            if (!live) return
            if (text.isNotBlank()) {
                any = true
                val now = clock()
                write(heard.hear(text, now - spoke > REST))
                spoke = now
            }
            if (last) {
                stop()
                if (!any && !enough) tell(Miss.NOTHING)
            } else if (text.isNotBlank() && state != Hearing.ENDING) {
                move(Hearing.LISTENING)
                limit(PAUSE) { run?.finish(); closing() }
            }
        }

        override fun ended() {
            if (live && !enough) closing()
        }

        override fun failed(why: Miss) {
            if (live) fail(why)
        }
    }

    companion object {
        const val START = 7_000L
        const val SILENT = 10_000L
        const val PAUSE = 6_000L
        const val END = 5_000L
        const val RETRY = 400L
        const val LAST = 2_000L
        /** a pause in speaking */
        const val REST = 1_200L
    }
}

/** The field after [words] were said between [before] and [after]; the number is where the caret stands. */
fun joined(before: String, words: String, after: String): Pair<String, Int> {
    // some recognisers write Persian with the Arabic ye and kaf
    val w = words.trim().replace('ي', 'ی').replace('ك', 'ک')
    val head = if (before.isEmpty() || before.last().isWhitespace()) before + w else "$before $w"
    val tail = if (after.isEmpty() || after.first().isWhitespace()) after else " $after"
    return head + tail to head.length
}

/** The language that is asked for: that of the app. */
fun voiceTag(fa: Boolean) = if (fa) "fa-IR" else "en-US"

fun sameLanguage(a: String, b: String) = a.substringBefore('-').equals(b.substringBefore('-'), true)
