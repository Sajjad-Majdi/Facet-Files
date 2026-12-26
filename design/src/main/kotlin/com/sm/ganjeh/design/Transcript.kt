package com.sm.ganjeh.design

import kotlin.math.abs

/**
 * What was heard, word for word. Recognisers send the whole text again and again and leave out words they had already heard, or begin
 * anew after a pause. Here a word that stood there once stays: a new version can only correct it or bring more.
 */
class Transcript {
    /** what came before the last pause, when the recogniser began anew */
    private var before = emptyList<String>()
    private var now = emptyList<String>()

    val text get() = (before + now).joinToString(" ")

    fun clear() {
        before = emptyList()
        now = emptyList()
    }

    /** [rested] = some time went by since the last words. */
    fun hear(words: String, rested: Boolean): String {
        val new = words.split(' ', '\n', '\t').filter { it.isNotEmpty() }
        if (new.isEmpty()) return text
        when {
            before.isNotEmpty() && covers(before, new) -> { now = kept(before + now, new); before = emptyList() }
            rested && now.isNotEmpty() && !covers(now, new) -> { before = before + now; now = new }
            else -> now = kept(now, new)
        }
        return text
    }

    private companion object {
        fun letters(w: String) = buildString { for (c in w) if (c.isLetterOrDigit()) append(when (c) { 'ي' -> 'ی'; 'ك' -> 'ک'; else -> c.lowercaseChar() }) }

        /** The same word, perhaps better understood. */
        fun near(a: String, b: String): Boolean {
            if (a == b) return true
            val short = minOf(a.length, b.length)
            if (short >= 2 && (a.startsWith(b) || b.startsWith(a))) return true
            if (short < 4 || abs(a.length - b.length) > 1) return false
            // one letter is another one, or one too many
            var i = 0
            while (i < short && a[i] == b[i]) i++
            val x = a.substring(i)
            val y = b.substring(i)
            return if (x.length == y.length) x.drop(1) == y.drop(1) else if (x.length > y.length) x.drop(1) == y else x == y.drop(1)
        }

        /** Pairs of places in both lists that hold the same word, in order, as many as there can be. */
        fun pairs(old: List<String>, new: List<String>): List<Pair<Int, Int>> {
            val a = old.map(::letters)
            val b = new.map(::letters)
            val best = Array(a.size + 1) { IntArray(b.size + 1) }
            for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
                val both = if (near(a[i], b[j])) best[i + 1][j + 1] + 1 else 0
                best[i][j] = maxOf(both, best[i + 1][j], best[i][j + 1])
            }
            val out = ArrayList<Pair<Int, Int>>()
            var i = 0
            var j = 0
            while (i < a.size && j < b.size) when {
                near(a[i], b[j]) && best[i][j] == best[i + 1][j + 1] + 1 -> out.add(i++ to j++)
                best[i + 1][j] >= best[i][j + 1] -> i++
                else -> j++
            }
            return out
        }

        /** Whether [new] still tells most of [old]. */
        fun covers(old: List<String>, new: List<String>) = pairs(old, new).size >= old.size * .6f

        /** The new version, with the words of the old one that it dropped. */
        fun kept(old: List<String>, new: List<String>): List<String> {
            val out = ArrayList<String>(old.size + new.size)
            var i = 0
            var j = 0
            // two words that became one: what the first one took of those after it
            var took = ""
            for ((x, y) in pairs(old, new) + (old.size to new.size)) {
                while (i < x && took.isNotEmpty() && took.startsWith(letters(old[i]))) took = took.removePrefix(letters(old[i++]))
                out += between(old.subList(i, x), new.subList(j, y))
                if (y < new.size) {
                    out += new[y]
                    took = letters(new[y]).let { n -> letters(old[x]).let { o -> if (n.startsWith(o)) n.removePrefix(o) else "" } }
                }
                i = x + 1
                j = y + 1
            }
            return out
        }

        /** Between two words that both versions know. */
        fun between(old: List<String>, new: List<String>): List<String> {
            if (old.isEmpty()) return new
            if (new.isEmpty()) return old
            val said = new.joinToString("") { letters(it) }
            // about as much as before: it was understood better
            if (said.length >= old.sumOf { letters(it).length } * .6f) return new
            fun again(w: String) = letters(w).let { it.length > 1 && it in said || w in new }
            val first = old.indexOfFirst(::again)
            if (first < 0) return old + new
            return old.take(first) + new + old.drop(first).filterNot(::again)
        }
    }
}
