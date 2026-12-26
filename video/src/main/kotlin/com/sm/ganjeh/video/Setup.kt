package com.sm.ganjeh.video

/** Very short clips leave no trace unless seen to the end or something was set; [kept] = a trace is there, and it stays right. */
internal fun tooShort(dur: Long, ended: Boolean, setup: Setup, kept: Boolean) = dur < 45_000 && !ended && setup == Setup() && !kept

/** How one film is set. It is kept as text next to its place ([com.sm.ganjeh.core.Watch.setup]): one "key value" per line. */
data class Setup(
    /** "" = the player chooses, else the id of a [Track] */
    val audio: String = "",
    /** "" = the player chooses, "off", a [Track] id, or "f:" + the path of a file */
    val sub: String = "",
    /** a second subtitle over the first, same ids */
    val sub2: String = "",
    /** ms, more = later */
    val subDelay: Int = 0,
    val audioDelay: Int = 0,
    val speed: Float = 1f,
    /** One of [Frame], or null to follow the player default without saving it on every film. */
    val mode: Int? = null,
    val zoom: Float = 1f,
    /** moved picture, in parts of the window */
    val x: Float = 0f,
    val y: Float = 0f,
) {
    fun text(): String = buildString {
        fun put(k: String, v: Any?, def: Any?) { if (v != def) append(k).append(' ').append(v).append('\n') }
        put("audio", audio, ""); put("sub", sub, ""); put("sub2", sub2, "")
        put("subDelay", subDelay, 0); put("audioDelay", audioDelay, 0); put("speed", speed, 1f)
        put("mode", mode, null); put("zoom", zoom, 1f); put("x", x, 0f); put("y", y, 0f)
    }.trimEnd('\n')

    /** Cycling back to the default clears the override. A panned fill still belongs to this film. */
    fun picture(mode: Int, zoom: Float, x: Float, y: Float, default: Int) =
        copy(mode = mode.takeUnless { it == default && x == 0f && y == 0f }, zoom = zoom, x = x, y = y)

    /** What the next episode takes over when it was never opened: choices of the viewer, not the repairs of one file. */
    fun carried() = Setup(audio = audio, sub = if (sub.startsWith("f:")) "" else sub, speed = speed, mode = mode, zoom = zoom, x = x, y = y)

    companion object {
        fun parse(s: String?): Setup {
            if (s.isNullOrEmpty()) return Setup()
            var r = Setup()
            for (l in s.split('\n')) {
                val v = l.substringAfter(' ', "")
                if (v.isEmpty()) continue
                r = when (l.substringBefore(' ')) {
                    "audio" -> r.copy(audio = v)
                    "sub" -> r.copy(sub = v)
                    "sub2" -> r.copy(sub2 = v)
                    "subDelay" -> r.copy(subDelay = v.toIntOrNull() ?: 0)
                    "audioDelay" -> r.copy(audioDelay = v.toIntOrNull() ?: 0)
                    "speed" -> r.copy(speed = (v.real() ?: 1f).coerceIn(.25f, 3f))
                    "mode" -> r.copy(mode = v.toIntOrNull()?.takeIf { it in Frame.FIT..Frame.REAL })
                    "zoom" -> r.copy(zoom = (v.real() ?: 1f).coerceIn(Frame.MIN, Frame.MAX))
                    "x" -> r.copy(x = v.real() ?: 0f)
                    "y" -> r.copy(y = v.real() ?: 0f)
                    else -> r
                }
            }
            return r
        }

        private fun String.real() = toFloatOrNull()?.takeIf { it.isFinite() }
    }
}
