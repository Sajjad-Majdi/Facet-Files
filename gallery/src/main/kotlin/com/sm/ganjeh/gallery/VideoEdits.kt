package com.sm.ganjeh.gallery

import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Shares of the upright picture, after rotation and mirroring. */
internal data class Window(val l: Float = 0f, val t: Float = 0f, val r: Float = 1f, val b: Float = 1f) {
    val whole get() = l <= .001f && t <= .001f && r >= .999f && b >= .999f
    val width get() = r - l
    val height get() = b - t

    fun turned() = Window(1f - b, l, 1f - t, r)
    fun mirrored() = Window(1f - r, t, 1f - l, b)

    /** Largest frame of the requested shape, as close as possible to the current centre. */
    fun fitted(ratio: Float, pictureAspect: Float): Window {
        if (ratio <= 0f || pictureAspect <= 0f) return this
        val q = ratio / pictureAspect
        val w = min(1f, q)
        val h = min(1f, 1f / q)
        val left = ((l + r - w) / 2).coerceIn(0f, 1f - w)
        val top = ((t + b - h) / 2).coerceIn(0f, 1f - h)
        return Window(left, top, left + w, top + h)
    }

    fun moved(dx: Float, dy: Float): Window {
        val x = dx.coerceIn(-l, 1f - r)
        val y = dy.coerceIn(-t, 1f - b)
        return Window(l + x, t + y, r + x, b + y)
    }

    /** -1 = left/top, +1 = right/bottom. [shape] is width/height in shares, not pixels. */
    fun pulled(x: Int, y: Int, dx: Float, dy: Float, shape: Float = 0f): Window {
        if (x == 0 && y == 0) return this
        if (shape <= 0f) return Window(
            if (x < 0) (l + dx).coerceIn(0f, max(0f, r - LEAST)) else l,
            if (y < 0) (t + dy).coerceIn(0f, max(0f, b - LEAST)) else t,
            if (x > 0) (r + dx).coerceIn(min(1f, l + LEAST), 1f) else r,
            if (y > 0) (b + dy).coerceIn(min(1f, t + LEAST), 1f) else b,
        )
        // Keep the opposite corner (or the middle of the opposite side) fixed.
        val ax = if (x < 0) r else if (x > 0) l else (l + r) / 2
        val ay = if (y < 0) b else if (y > 0) t else (t + b) / 2
        fun room(a: Float, side: Int) = if (side < 0) a else if (side > 0) 1f - a else 2 * min(a, 1f - a)
        val limit = min(room(ax, x), room(ay, y) * shape)
        val delta = if (abs(dx * x) > abs(dy * y * shape)) dx * x else dy * y * shape
        val w = (width + delta).coerceIn(min(limit, LEAST * max(1f, shape)), limit)
        val h = w / shape
        val left = ax - w * (1 - x) / 2
        val top = ay - h * (1 - y) / 2
        return Window(max(0f, left), max(0f, top), min(1f, left + w), min(1f, top + h))
    }

    companion object { const val LEAST = .15f }
}

internal enum class VideoLook(val fa: String, val en: String, val matrix: FloatArray) {
    ORIGINAL("اصلی", "Original", Colours.ONE),
    VIVID("زنده", "Vivid", Colours.then(Colours.saturation(1.38f), Colours.contrast(1.1f))),
    WARM("گرم", "Warm", Edits(warmth = .7f).colours()),
    COOL("سرد", "Cool", Edits(warmth = -.7f).colours()),
    MONO("سیاه‌وسفید", "B&W", Colours.saturation(0f)),
    FADE("محو", "Fade", Colours.then(Colours.saturation(.86f), Colours.levels(34f, 32f, 38f, 250f, 246f, 240f))),
}

/** Reuse the photo editor's adjustments. The preview and the GL shader use the same coefficients. */
internal data class VideoColour(
    val look: VideoLook = VideoLook.ORIGINAL,
    val brightness: Float = 0f, val contrast: Float = 0f, val saturation: Float = 0f,
) {
    fun matrix(): FloatArray {
        val adjustments = Edits(light = brightness, contrast = contrast, saturation = saturation).colours()
        return Colours.then(adjustments, look.matrix)
    }

    /** Android uses 4x5 rows with byte offsets. GL multiplies a column-major matrix by (r,g,b,1). */
    fun glMatrix(): FloatArray {
        val m = matrix()
        return floatArrayOf(
            m[0], m[5], m[10], 0f,
            m[1], m[6], m[11], 0f,
            m[2], m[7], m[12], 0f,
            m[4] / 255, m[9] / 255, m[14] / 255, 1f,
        )
    }
}

/** Trim times are always source milliseconds. The speed changes only the output clock. */
internal data class Take(
    val from: Long, val to: Long, val turns: Int = 0, val window: Window = Window(), val mute: Boolean = false,
    val flip: Boolean = false, val ratio: Float = 0f, val speed: Float = 1f, val volume: Float = 1f,
    val colour: VideoColour = VideoColour(), val cap: Int = 0,
) {
    val duration get() = ((to - from) / speed.toDouble()).roundToLong().coerceAtLeast(0)
    val gain get() = if (mute) 0f else volume.coerceIn(0f, 2f)
    val transformed get() = turns != 0 || flip || !window.whole

    fun changed(length: Long, source: IntSize? = null) = from != 0L || to != length || transformed || mute ||
        speed != 1f || gain != 1f || colour != VideoColour() || (cap > 0 && (source == null || cap < cropped(source).height))

    // Mirroring comes after the rotation, so a clockwise turn of a mirror uses the opposite source turn.
    fun turn() = copy(turns = (turns + if (flip) 3 else 1) % 4, window = window.turned(), ratio = if (ratio > 0f) 1f / ratio else 0f)
    fun mirror() = copy(flip = !flip, window = window.mirrored())
    fun resetTransform() = copy(turns = 0, flip = false, ratio = 0f, window = Window())
    fun aspect(source: IntSize) = if (turns % 2 == 0) source.width.toFloat() / source.height else source.height.toFloat() / source.width
    fun withRatio(q: Float, source: IntSize) = copy(ratio = q, window = window.fitted(q, aspect(source)))

    fun cropped(source: IntSize): IntSize {
        val side = turns % 2 != 0
        val w = if (side) source.height else source.width
        val h = if (side) source.width else source.height
        return if (window.whole) IntSize(w, h) else IntSize(max(1, (w * window.width).roundToInt()), max(1, (h * window.height).roundToInt()))
    }

    /** Cap the height after crop and rotation. Never upsample. */
    fun output(source: IntSize): IntSize {
        val size = cropped(source)
        if (cap <= 0 || cap >= size.height) return size
        return IntSize(max(1, (size.width.toDouble() * cap / size.height).roundToInt()), cap)
    }
}
