package com.sm.ganjeh.core

import android.media.MediaFormat
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Covers that cost a decoder, kept as files: one per film, large enough for every size the app shows. A film without a picture is kept too,
 * so nobody asks its decoder again. Both hold until the file changes ([stamp][get]) or is gone ([tidy]).
 */
internal class FilmStore(private val dir: File) {
    private class At(val stamp: Long, val ok: Boolean)

    private val map = ConcurrentHashMap<Long, At>()

    /** the names were read; before that nothing is known */
    @Volatile
    var ready = false
        private set

    fun open() {
        if (ready) return
        synchronized(this) {
            if (ready) return
            dir.mkdirs()
            for (n in dir.list() ?: emptyArray()) {
                val dot = n.indexOf('.')
                val dash = n.indexOf('-')
                val h = if (dash > 0) n.substring(0, dash).toULongOrNull(16) else null
                val s = if (dot > dash) n.substring(dash + 1, dot).toLongOrNull(16) else null
                if (h == null || s == null || !n.endsWith(OK) && !n.endsWith(NO)) { File(dir, n).delete(); continue }
                val old = map.put(h.toLong(), At(s, n.endsWith(OK)))
                // two of one film: the app was stopped between writing and deleting
                if (old != null) { val a = file(h.toLong(), old); if (a.name != n) a.delete() }
            }
            ready = true
        }
    }

    /** true = there is a picture, false = there is none to be had, null = not known, or the file has changed. */
    fun knows(path: String, stamp: Long): Boolean? = map[hash(path)]?.takeIf { fits(it, stamp) }?.ok

    fun get(path: String, stamp: Long): ByteArray? {
        open()
        val h = hash(path)
        val a = map[h]?.takeIf { it.ok && fits(it, stamp) } ?: return null
        return runCatching { file(h, a).readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: run { map.remove(h, a); null }
    }

    /** [picture] null = there is none. A full storage must not cost the picture itself: then it is only not kept. */
    fun put(path: String, stamp: Long, picture: ByteArray?) {
        open()
        val h = hash(path)
        val a = At(sec(stamp), picture != null)
        try {
            val tmp = File(dir, "%016x.new".format(h))
            tmp.writeBytes(picture ?: ByteArray(0))
            if (!tmp.renameTo(file(h, a))) return
            val old = map.put(h, a)
            if (old != null && (old.stamp != a.stamp || old.ok != a.ok)) file(h, old).delete()
        } catch (e: java.io.IOException) { warn("film cover not kept", e) }
    }

    /** Forgets the films that are not among [alive] any more. */
    fun tidy(alive: Collection<String>) {
        open()
        if (map.isEmpty()) return
        val live = alive.mapTo(HashSet(alive.size * 2)) { hash(it) }
        for ((h, a) in map) if (h !in live) { map.remove(h, a); file(h, a).delete() }
    }

    private fun file(h: Long, a: At) = File(dir, "%016x-%x".format(h, a.stamp) + if (a.ok) OK else NO)
    private fun fits(a: At, stamp: Long) = stamp == 0L || a.stamp == sec(stamp)

    /** The database of the phone counts in seconds, the file system finer: the same file must have one stamp. */
    private fun sec(ms: Long) = ms / 1000

    companion object {
        private const val OK = ".webp"
        private const val NO = ".none"

        /** 64 bits: two films never meet in it. */
        private fun hash(s: String): Long { var h = -3750763034362895579L; for (c in s) { h = (h xor c.code.toLong()) * 1099511628211L }; return h }

        /**
         * A film in more than 8 bits, told by its track: [profile] of its [mime], or the light of HDR. The system makes no small pictures of these
         * where the only decoder cannot turn them into 8 bits; every try costs two seconds and holds up all other apps.
         */
        fun isDeep(mime: String?, profile: Int, transfer: Int): Boolean = transfer == MediaFormat.COLOR_TRANSFER_ST2084 || transfer == MediaFormat.COLOR_TRANSFER_HLG || when (mime) {
            // the numbers of MediaCodecInfo.CodecProfileLevel: Main10, HDR10, HDR10+
            "video/hevc" -> profile == 2 || profile == 0x1000 || profile == 0x2000
            "video/av01" -> profile == 2 || profile == 0x1000 || profile == 0x2000
            "video/x-vnd.on2.vp9" -> profile == 4 || profile == 8 || profile >= 0x1000
            "video/avc" -> profile == 0x10
            "video/dolby-vision" -> true
            else -> false
        }

        /** In a folder that says "no media here": other apps, and the small pictures of the system, know nothing of it. */
        fun isHidden(path: String): Boolean {
            var d = File(path).parentFile
            repeat(12) { val x = d ?: return false; if (File(x, ".nomedia").exists()) return true; d = x.parentFile }
            return false
        }
    }
}

/** What of the phone's file list belongs in the library. */
internal object Listed {
    /** [type] = media_type of the phone's database: 1 photo, 3 video, 0 = a file it was told to leave alone. */
    fun shows(type: Int, mime: String?, path: String): Boolean = when (type) {
        1, 3 -> true
        // a film in a hidden folder is wanted, a photo there is not; the stores of apps never are
        0 -> mime?.startsWith("video/") == true && APPS.none { path.contains(it, true) } && "/." !in path
        else -> false
    }

    private val APPS = arrayOf("/Android/", "/cache/", "/caches/", "/tmp/", "/temp/")
}

/** Which wish is served next. */
internal object Queue {
    /** The place of the newest wish that may start: [heavy] ones (they need a decoder) only while none is running. -1 = none. */
    fun <T> next(wishes: List<T>, busy: Boolean, heavy: (T) -> Boolean): Int {
        for (i in wishes.indices.reversed()) if (!busy || !heavy(wishes[i])) return i
        return -1
    }
}
