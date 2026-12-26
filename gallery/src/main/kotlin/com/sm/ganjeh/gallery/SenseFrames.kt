package com.sm.ganjeh.gallery

import android.content.ContentUris
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.provider.MediaStore
import androidx.core.graphics.scale
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Pic
import kotlin.math.abs

/**
 * Which pictures of a video the model looks at. The video is not played through: it is cut into equal slots, and each
 * slot offers two key frames (encoders set them where the scene changes, and they are cheap to reach). The one that
 * differs more from what was taken before is read; a slot with nothing new (black, or a picture like one already
 * taken) gives none. Long films are not searched at all.
 */
internal object SenseFrames {
    /** a longer video is a film: nobody looks for it by one of its pictures, and it is left alone */
    const val LONGEST = 10 * 60_000

    /**
     * How many pictures at most: one for every 6 seconds of the first minute, then one for every 27 seconds more.
     * 30 seconds give 5, a minute 10, ten minutes 30.
     */
    fun most(dur: Int) = (dur / 6000).coerceIn(1, 10) + (dur - 60_000).coerceAtLeast(0) / 27_000

    /** below these a picture is blank, or one that was seen (mean distance of 0..255 values) */
    private const val BLANK = 6
    private const val SAME = 9

    /** Hands every chosen frame of [p] to [take] with its time in ms. The bitmap is gone when [take] returns. */
    fun each(p: Pic, take: (Int, Bitmap) -> Unit) {
        MediaMetadataRetriever().use { m ->
            m.setDataSource(Core.app, ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, p.id))
            val dur = p.dur.takeIf { it > 0 }
                ?: m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toIntOrNull() ?: 0
            if (dur > LONGEST) return
            val slots = most(dur)
            val taken = ArrayList<IntArray>()
            for (slot in 0 until slots) {
                var best: Bitmap? = null
                var bestLook = IntArray(0)
                var bestNew = -1
                var bestAt = 0
                for (half in 0..1) {
                    val at = (dur.toLong() * (4 * slot + 1 + 2 * half) / (4 * slots)).toInt()
                    val b = m.getScaledFrameAtTime(at * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 768, 768) ?: continue
                    val look = look(b)
                    val new = if (spread(look) < BLANK) -1 else taken.minOfOrNull { apart(it, look) } ?: 255
                    if (best == null || new > bestNew) {
                        best?.recycle()
                        best = b; bestLook = look; bestNew = new; bestAt = at
                    } else b.recycle()
                }
                val b = best ?: continue
                if (bestNew >= SAME) {
                    taken.add(bestLook)
                    take(bestAt, b)
                }
                b.recycle()
            }
        }
    }

    /** a picture as 8 x 8 colours */
    private fun look(b: Bitmap): IntArray {
        val small = b.scale(8, 8, true)
        val px = IntArray(64)
        small.getPixels(px, 0, 8, 0, 0, 8, 8)
        if (small !== b) small.recycle()
        return IntArray(192) { px[it / 3] shr (16 - 8 * (it % 3)) and 255 }
    }

    /** how far the cells of one picture are from their mean colour */
    private fun spread(l: IntArray): Int {
        var all = 0
        for (c in 0..2) {
            var sum = 0
            for (i in c until l.size step 3) sum += l[i]
            val mean = sum / 64
            for (i in c until l.size step 3) all += abs(l[i] - mean)
        }
        return all / l.size
    }

    private fun apart(a: IntArray, b: IntArray): Int {
        var sum = 0
        for (i in a.indices) sum += abs(a[i] - b[i])
        return sum / a.size
    }
}
