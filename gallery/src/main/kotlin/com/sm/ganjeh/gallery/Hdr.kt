package com.sm.ganjeh.gallery

import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Gainmap
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The HDR of a photo (Android 14+) is a second, smaller picture that says how bright every spot may get.
 * A saved edit keeps it: it gets the same cut, turn and tilt as the picture itself. [w] x [h] is the size of the result.
 */
@TargetApi(34)
internal class Hdr(private val w: Int, private val h: Int) {
    private var map: Bitmap? = null
    private var canvas: Canvas? = null
    private var like: Gainmap? = null
    private var k = 1f
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.SRC }

    /** The map of [part], which is drawn at [at] and brought to the result by [m]. Nothing happens for a picture without HDR. */
    fun add(part: Bitmap, m: Matrix, at: RectF) {
        val g = part.gainmap ?: return
        val from = g.gainmapContents
        if (map == null) {
            // as fine as it was, against the picture
            k = (from.width.toFloat() / part.width).coerceIn(.125f, 1f)
            val kind = if (from.config == Bitmap.Config.ALPHA_8) Bitmap.Config.ALPHA_8 else Bitmap.Config.ARGB_8888
            val new = Bitmap.createBitmap(max(1, (w * k).roundToInt()), max(1, (h * k).roundToInt()), kind)
            map = new
            canvas = Canvas(new).apply { scale(new.width.toFloat() / w, new.height.toFloat() / h) }
            like = g
        }
        val c = canvas ?: return
        c.save()
        c.concat(m)
        c.drawBitmap(from, null, at, paint)
        c.restore()
    }

    /** What was drawn and written on the picture does not glow with what is under it. */
    fun cover(m: Matrix, marks: List<Mark>, flip: Boolean) {
        val c = canvas ?: return
        val g = like ?: return
        val over = Paint()
        if (map?.config == Bitmap.Config.ALPHA_8) over.blendMode = BlendMode.DST_OUT
        else {
            // the value in the map that means "as bright as it is"
            val v = FloatArray(3) {
                val lo = ln(g.ratioMin[it])
                val span = ln(g.ratioMax[it]) - lo
                if (span <= 0f) 0f else (-lo / span).coerceIn(0f, 1f).pow(1f / g.gamma[it]) * 255f
            }
            over.colorFilter = ColorMatrixColorFilter(floatArrayOf(0f, 0f, 0f, 0f, v[0], 0f, 0f, 0f, 0f, v[1], 0f, 0f, 0f, 0f, v[2], 0f, 0f, 0f, 1f, 0f))
        }
        c.save()
        c.concat(m)
        c.saveLayer(null, over)
        Painter().all(c, marks, flip)
        c.restore()
        c.restore()
    }

    fun into(result: Bitmap) {
        val new = Gainmap(map ?: return)
        val g = like ?: return
        g.ratioMin.let { new.setRatioMin(it[0], it[1], it[2]) }
        g.ratioMax.let { new.setRatioMax(it[0], it[1], it[2]) }
        g.gamma.let { new.setGamma(it[0], it[1], it[2]) }
        g.epsilonSdr.let { new.setEpsilonSdr(it[0], it[1], it[2]) }
        g.epsilonHdr.let { new.setEpsilonHdr(it[0], it[1], it[2]) }
        new.displayRatioForFullHdr = g.displayRatioForFullHdr
        new.minDisplayRatioForHdrTransition = g.minDisplayRatioForHdrTransition
        result.gainmap = new
    }
}
