package com.sm.ganjeh.core

import java.io.File

/**
 * Does the system of this phone need our help with the covers of films with more than 8 bits? It is asked itself, once: one picture is a yes to
 * "it can" and ends all work for good; two failures say that it cannot. The answer is kept in [file] and holds for one build of the system ([print]).
 */
internal class CoverNeed(private val file: File, private val print: String) {
    /** What came out of asking for the picture of one film. */
    enum class Said {
        PICTURE, FAILED,

        /** nothing can be learned from it now: the file is gone, it took too long, we were stopped */
        NOTHING,

        /** and never from this film */
        USELESS,
    }

    private var answer = OPEN
    private var failures = 0

    /** Per film: how often it said nothing; [NO] = it failed, [NEVER] = not to be asked any more. */
    private val films = HashMap<Long, Int>()

    init {
        runCatching {
            val l = if (file.exists()) file.readLines() else emptyList()
            if (l.size >= 3 && l[0] == print) {
                l[1].singleOrNull()?.takeIf { it == HEALTHY || it == NEEDED }?.let { answer = it }
                failures = l[2].toInt()
                for (x in l.drop(3)) films[x.substringBefore(' ').toLong()] = x.substringAfter(' ').toInt()
            }
        }.onFailure { warn("cover need", it) }
    }

    val open get() = answer == OPEN

    /** The system makes these pictures itself. */
    val healthy get() = answer == HEALTHY
    val needed get() = answer == NEEDED

    /** Whom to ask, those that did not fail yet first. */
    fun order(ids: Collection<Long>) = ids.filter { films[it] != NEVER }.sortedBy { films[it] ?: 0 }

    fun failed(id: Long) = films[id] == NO

    /** Asking this film again soon makes sense; one that never says anything waits for the next occasion. */
    fun soon(id: Long) = (films[id] ?: 0).let { it == NO || it < 3 }

    fun hear(id: Long, s: Said) {
        when (s) {
            Said.PICTURE -> answer = HEALTHY
            Said.FAILED -> { films[id] = NO; if (++failures >= 2) answer = NEEDED }
            Said.NOTHING -> if (films[id] != NO) films[id] = ((films[id] ?: 0) + 1).coerceAtMost(3)
            Said.USELESS -> films[id] = NEVER
        }
        if (!open) films.clear()
        val tmp = File(file.path + ".new")
        tmp.writeText("$print\n$answer\n$failures\n" + films.entries.joinToString("") { "${it.key} ${it.value}\n" })
        if (!tmp.renameTo(file)) warn("cover need not kept")
    }

    private companion object {
        const val OPEN = '?'
        const val HEALTHY = 'h'
        const val NEEDED = 'n'
        const val NO = 8
        const val NEVER = 9
    }
}
