package com.sm.ganjeh.core.text

/** What a release name ("The.Matrix.1999.1080p.BluRay.x264-GRP") says about its version, to tell which subtitle was made for which file. */
class Release(name: String) {
    var season = -1
        private set
    var episode = -1
        private set
    private var height = ""
    private var source = ""
    private val words = name.split(*CUT).filter { it.isNotEmpty() }.map { it.lowercase() }

    init {
        for ((i, w) in words.withIndex()) {
            val next = words.getOrElse(i + 1) { "" }
            if (season < 0) {
                val m = TAG.matchEntire(w) ?: CROSS.matchEntire(w)
                if (m != null) { season = m.groupValues[1].toInt(); episode = m.groupValues[2].toIntOrNull() ?: -1; continue }
                if (w == "season" && next.toIntOrNull() in 0..99) { season = next.toInt(); continue }
            }
            if (w == "episode" && episode < 0 && next.toIntOrNull() in 0..1999) { episode = next.toInt(); continue }
            if (i == 0) continue
            if (height.isEmpty()) height = when (w) { "2160p", "4k", "uhd" -> "2160"; "1080p", "1080i" -> "1080"; "720p" -> "720"; "576p", "480p" -> "480"; else -> "" }
            // all sources of the web share one timing
            if (source.isEmpty()) source = when (w) {
                "webdl", "webrip", "hdrip", "webhd" -> "web"
                "web" -> if (next == "dl" || next == "rip" || height.isNotEmpty() || season >= 0 || next.startsWith("h26") || next.startsWith("x26") || next == "h") "web" else ""
                "bluray", "bdrip", "brrip", "bdremux", "remux" -> "disc"
                "blu" -> if (next == "ray") "disc" else ""
                "hdtv", "pdtv" -> "tv"
                "dvd", "dvdrip", "dvdscr" -> "dvd"
                "cam", "camrip", "hdcam", "hdts", "telesync" -> "cam"
                else -> ""
            }
        }
    }

    /** How a subtitle made for [name] fits: smaller [kind] first, then the larger [score]. */
    class Fit(val kind: Int, val score: Float, val name: String)

    /** The best of the names a subtitle was made for, null = it belongs to another episode. */
    fun fit(names: List<String>): Fit? {
        var best: Fit? = null
        var other = false
        for (n in names) {
            val c = Release(n)
            if (season >= 0 && c.season >= 0 && (c.season != season || c.episode >= 0 && c.episode != episode)) { other = true; continue }
            val dice = 2f * words.count { it in c.words } / (words.size + c.words.size).coerceAtLeast(1)
            val same = source.isNotEmpty() && source == c.source
            val group = words.size > 3 && words.last() == c.words.lastOrNull()
            val kind = if (dice >= .9f || same && group && dice >= .6f) EXACT else if (same) NEAR else TITLE
            val score = dice * .7f + (if (same) .2f else 0f) + if (height.isNotEmpty() && height == c.height) .1f else 0f
            val b = best
            if (b == null || kind < b.kind || kind == b.kind && score > b.score) best = Fit(kind, score, n)
        }
        return best ?: if (other) null else Fit(TITLE, 0f, names.firstOrNull() ?: "")
    }

    companion object {
        /** made for this very version */
        const val EXACT = 0

        /** the same source, so most likely the same times */
        const val NEAR = 1
        const val TITLE = 2
        private val CUT = charArrayOf(' ', '.', '_', '-', '[', ']', '(', ')', '{', '}', '+', '\t', '\u00A0')
        private val TAG = Regex("s([0-9]{1,2})(?:e([0-9]{1,4})(?:e[0-9]+)*)?")
        private val CROSS = Regex("([0-9]{1,2})x([0-9]{2,3})")
    }
}
