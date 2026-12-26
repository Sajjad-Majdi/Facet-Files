package com.sm.ganjeh.gallery

import android.app.ActivityManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.ops.Names
import com.sm.ganjeh.core.warn
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A cut, in pixels of the full picture. 0,0 is the middle of the picture after quarter turns; the picture itself may be tilted under the cut.
 */
internal data class Cut(val cx: Float, val cy: Float, val w: Float, val h: Float) {
    /** Do all corners lie on the picture of [pw] x [ph] tilted by [angle] degrees? */
    fun inside(angle: Float, pw: Float, ph: Float): Boolean {
        val a = Math.toRadians(-angle.toDouble())
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        for (i in 0..3) {
            val x = cx + if (i and 1 == 0) -w / 2 else w / 2
            val y = cy + if (i and 2 == 0) -h / 2 else h / 2
            if (abs(x * c - y * s) > pw / 2 + .01f || abs(x * s + y * c) > ph / 2 + .01f) return false
        }
        return true
    }

    /** The largest cut of the same shape around (nearly) the same middle that lies on the tilted picture, never larger than this one. */
    fun fit(angle: Float, pw: Float, ph: Float): Cut {
        if (inside(angle, pw, ph)) return this
        val a = Math.toRadians(-angle.toDouble())
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        var x = cx
        var y = cy
        // the middle itself must stay well inside
        val far = max(abs(x * c - y * s) / (pw * .45f), abs(x * s + y * c) / (ph * .45f))
        if (far > 1f) { x /= far; y /= far }
        var k = 1f
        for (i in 0..3) {
            val ox = if (i and 1 == 0) -w / 2 else w / 2
            val oy = if (i and 2 == 0) -h / 2 else h / 2
            k = min(k, room(x * c - y * s, ox * c - oy * s, pw / 2))
            k = min(k, room(x * s + y * c, ox * s + oy * c, ph / 2))
        }
        return Cut(x, y, w * k, h * k)
    }

    /** the largest k with |at + k * step| <= limit */
    private fun room(at: Float, step: Float, limit: Float): Float = if (step > 0) (limit - at) / step else if (step < 0) (-limit - at) / step else Float.MAX_VALUE

    /** From this cut towards [to], as far as it stays on the picture. */
    fun towards(to: Cut, angle: Float, pw: Float, ph: Float): Cut {
        if (to.inside(angle, pw, ph)) return to
        var lo = 0f
        var hi = 1f
        repeat(12) { val m = (lo + hi) / 2; if (mix(to, m).inside(angle, pw, ph)) lo = m else hi = m }
        return mix(to, lo)
    }

    fun mix(o: Cut, t: Float) = Cut(cx + (o.cx - cx) * t, cy + (o.cy - cy) * t, w + (o.w - w) * t, h + (o.h - h) * t)

    /** The same cut after a quarter turn to the right. */
    fun turned() = Cut(-cy, cx, h, w)
    fun mirrored() = copy(cx = -cx)

    /** The whole picture is no cut. */
    fun orNull(pw: Float, ph: Float) = if (w > pw - .5f && h > ph - .5f) null else this
}

/** Everything that was done to a photo. [cut] null = the whole picture. Values go from -1 to 1. */
internal data class Edits(
    /** quarter turns to the right */
    val turns: Int = 0,
    /** mirrored left to right, after the turns */
    val flip: Boolean = false,
    /** tilt in degrees, -45..45 */
    val angle: Float = 0f,
    val cut: Cut? = null,
    /** width / height that the cut keeps, 0 = free */
    val ratio: Float = 0f,
    val light: Float = 0f, val contrast: Float = 0f, val saturation: Float = 0f, val warmth: Float = 0f, val vignette: Float = 0f,
    /** index in [Looks], 0 = none */
    val look: Int = 0, val strength: Float = 1f,
    /** what was drawn and written on it, in pixels of the upright picture */
    val marks: List<Mark> = emptyList(),
) {
    val plain get() = this == Edits(ratio = ratio, strength = strength)

    /** Size after the quarter turns. */
    fun pw(w: Int, h: Int) = (if (turns % 2 == 0) w else h).toFloat()
    fun ph(w: Int, h: Int) = (if (turns % 2 == 0) h else w).toFloat()
    fun whole(w: Int, h: Int) = Cut(0f, 0f, pw(w, h), ph(w, h))

    /** What is really cut out: the wished cut, made smaller where the tilt leaves empty corners. */
    fun real(w: Int, h: Int): Cut = (cut ?: whole(w, h)).fit(angle, pw(w, h), ph(w, h))

    /** A quarter turn to the right of what is seen; a mirrored picture turns the other way inside. */
    fun turn(): Edits = copy(turns = (turns + if (flip) 3 else 1) % 4, cut = cut?.turned(), ratio = if (ratio > 0) 1 / ratio else 0f)
    fun mirror(): Edits = copy(flip = !flip, cut = cut?.mirrored(), angle = -angle)

    /** From the pixels of the upright picture to the space of the cut. */
    fun place(m: Matrix, w: Int, h: Int, tilt: Float = angle) {
        m.setTranslate(-w / 2f, -h / 2f)
        m.postRotate(90f * turns)
        if (flip) m.postScale(-1f, 1f)
        m.postRotate(tilt)
    }

    /** All colour work as one 4x5 matrix. */
    fun colours(): FloatArray {
        var m = Colours.ONE
        if (light != 0f) { val g = 2f.pow(light * .75f); val o = light * 10f; m = Colours.then(m, floatArrayOf(g, 0f, 0f, 0f, o, 0f, g, 0f, 0f, o, 0f, 0f, g, 0f, o, 0f, 0f, 0f, 1f, 0f)) }
        if (contrast != 0f) { val s = 1f + contrast * if (contrast > 0) .8f else .6f; m = Colours.then(m, Colours.contrast(s)) }
        if (warmth != 0f) m = Colours.then(m, Colours.scale(1f + .17f * warmth, 1f + .02f * warmth, 1f - .22f * warmth))
        if (saturation != 0f) m = Colours.then(m, Colours.saturation(1f + saturation * if (saturation > 0) .9f else 1f))
        if (look > 0) m = Colours.then(m, Colours.mix(Colours.ONE, Looks.all[look].matrix, strength))
        return m
    }
}

/** 4x5 colour matrices as plain arrays. */
internal object Colours {
    val ONE = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)

    /** First [a], then [b]. */
    fun then(a: FloatArray, b: FloatArray): FloatArray = FloatArray(20) { i ->
        val r = i / 5 * 5
        val c = i % 5
        var v = if (c == 4) b[r + 4] else 0f
        for (k in 0..3) v += b[r + k] * a[k * 5 + c]
        v
    }

    fun mix(a: FloatArray, b: FloatArray, t: Float) = FloatArray(20) { a[it] + (b[it] - a[it]) * t }
    fun scale(r: Float, g: Float, b: Float, o: Float = 0f) = floatArrayOf(r, 0f, 0f, 0f, o, 0f, g, 0f, 0f, o, 0f, 0f, b, 0f, o, 0f, 0f, 0f, 1f, 0f)
    fun contrast(s: Float) = scale(s, s, s, 128f * (1 - s))
    fun saturation(s: Float): FloatArray {
        val r = .213f * (1 - s)
        val g = .715f * (1 - s)
        val b = .072f * (1 - s)
        return floatArrayOf(r + s, g, b, 0f, 0f, r, g + s, b, 0f, 0f, r, g, b + s, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
    }

    /** black becomes [lo], white becomes [hi], per channel */
    fun levels(lr: Float, lg: Float, lb: Float, hr: Float, hg: Float, hb: Float) =
        floatArrayOf((hr - lr) / 255, 0f, 0f, 0f, lr, 0f, (hg - lg) / 255, 0f, 0f, lg, 0f, 0f, (hb - lb) / 255, 0f, lb, 0f, 0f, 0f, 1f, 0f)
}

internal class Look(val fa: String, val en: String, val matrix: FloatArray)

internal object Looks {
    private fun of(vararg m: FloatArray) = m.reduce(Colours::then)
    val all = listOf(
        Look("اصلی", "Original", Colours.ONE),
        Look("زنده", "Vivid", of(Colours.saturation(1.38f), Colours.contrast(1.1f))),
        Look("زرین", "Golden", of(Colours.scale(1.1f, 1.02f, .84f), Colours.saturation(1.12f), Colours.contrast(1.05f))),
        Look("سپیده", "Dawn", of(Colours.scale(.93f, 1.0f, 1.12f), Colours.saturation(.94f), Colours.contrast(1.04f))),
        Look("نرم", "Soft", of(Colours.saturation(.86f), Colours.levels(34f, 32f, 38f, 250f, 246f, 240f))),
        Look("خاطره", "Memory", of(Colours.saturation(.7f), Colours.scale(1.07f, 1f, .86f), Colours.levels(28f, 20f, 16f, 250f, 240f, 214f))),
        Look("فیلم", "Film", of(Colours.contrast(1.12f), Colours.saturation(.9f), Colours.levels(8f, 18f, 30f, 255f, 246f, 226f))),
        Look("نقره", "Silver", of(Colours.saturation(0f), Colours.levels(14f, 14f, 16f, 250f, 250f, 252f))),
        Look("شب", "Noir", of(Colours.saturation(0f), Colours.contrast(1.42f), Colours.scale(.94f, .94f, .96f))),
    )
}

/** A dark edge, for a picture area of [w] x [h] at 0,0. */
internal fun vignette(v: Float, w: Float, h: Float): Shader {
    fun dark(a: Float) = (a * v * 255).toInt() shl 24
    return RadialGradient(w / 2, h / 2, hypot(w, h) / 2, intArrayOf(0, 0, dark(.27f), dark(.82f)), floatArrayOf(0f, .42f, .72f, 1f), Shader.TileMode.CLAMP)
}

/** Makes the full-size result. Works through the original in pieces, so that a 50 MP photo needs one bitmap, not two. */
internal object Render {
    /** Writes the edited [pic] into a new file in our cache, named as it is to be called in its folder. */
    fun run(pic: Pic, e: Edits, name: String): File {
        val dir = File(Core.app.cacheDir, "edited").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, name)
        val b = draw(pic, e)
        try {
            out.outputStream().buffered(1 shl 16).use { s ->
                val ok = when (name.substringAfterLast('.').lowercase()) {
                    "png" -> b.compress(Bitmap.CompressFormat.PNG, 100, s)
                    "webp" -> b.compress(Bitmap.CompressFormat.WEBP_LOSSY, 95, s)
                    else -> b.compress(Bitmap.CompressFormat.JPEG, 95, s)
                }
                check(ok) { "not written" }
            }
        } finally { b.recycle() }
        facts(pic, out)
        return out
    }

    /** The name of the result: types that cannot be written become jpg. */
    fun name(pic: Pic): String {
        val n = pic.name.ifEmpty { "photo.jpg" }
        return if (Facts.writable(n)) n else n.substringBeforeLast('.') + ".jpg"
    }

    fun freeName(name: String, dir: String) = Names.free(name, false) { File(dir, it).exists() }

    private val REFUSED = Regex("[\u0000-\u001F\"*/:<>?\\|]")

    /** A name from outside without the signs that storage refuses. */
    fun safe(name: String) = name.replace(REFUSED, "_").trim().ifEmpty { "photo.jpg" }

    private fun draw(pic: Pic, e: Edits): Bitmap {
        val p = Pieces.open(pic)
        val soft: Bitmap?
        val w: Int
        val h: Int
        if (p == null) {
            var fw = 0
            var fh = 0
            soft = ImageDecoder.decodeBitmap(pic.source()) { d, info, _ ->
                fw = info.size.width; fh = info.size.height
                val k = min(1f, sqrt(24e6f / fw / fh))
                if (k < 1f) d.setTargetSize((fw * k).toInt(), (fh * k).toInt())
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            w = fw; h = fh
        } else {
            soft = null
            val side = RectF(0f, 0f, p.w.toFloat(), p.h.toFloat()).also(p.turn::mapRect)
            w = side.width().roundToInt(); h = side.height().roundToInt()
        }
        try {
            val cut = e.real(w, h)
            val mem = ActivityManager.MemoryInfo().also { Core.app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
            val most = min(64e6f, (mem.availMem * .4f) / 4)
            var k = min(1f, sqrt(most / (cut.w * cut.h)))
            if (soft != null) k = min(k, soft.width.toFloat() / w)
            val ow = max(1, (cut.w * k).roundToInt())
            val oh = max(1, (cut.h * k).roundToInt())
            val out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
            if (!Facts.writable(pic.name) || pic.name.endsWith("jpg", true) || pic.name.endsWith("jpeg", true)) out.setHasAlpha(false)
            val c = Canvas(out)
            val hdr = if (Build.VERSION.SDK_INT >= 34) Hdr(ow, oh) else null
            // from the upright picture to the result
            val m = Matrix()
            e.place(m, w, h)
            m.postTranslate(-(cut.cx - cut.w / 2), -(cut.cy - cut.h / 2))
            m.postScale(ow / cut.w, oh / cut.h)
            val drawn = Matrix(m)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            val col = e.colours()
            if (!col.contentEquals(Colours.ONE)) paint.colorFilter = ColorMatrixColorFilter(col)
            if (soft != null) {
                m.preScale(w.toFloat() / soft.width, h.toFloat() / soft.height)
                c.drawBitmap(soft, m, paint)
                hdr?.add(soft, m, RectF(0f, 0f, soft.width.toFloat(), soft.height.toFloat()))
            } else { c.save(); pieces(p!!, c, m, paint, ow, oh, k, hdr); c.restore() }
            if (e.vignette > 0f) c.drawRect(0f, 0f, ow.toFloat(), oh.toFloat(), Paint(Paint.DITHER_FLAG).apply { shader = vignette(e.vignette, ow.toFloat(), oh.toFloat()) })
            if (e.marks.isNotEmpty()) { c.concat(drawn); Painter().all(c, e.marks, e.flip); hdr?.cover(drawn, e.marks, e.flip) }
            hdr?.into(out)
            return out
        } finally {
            p?.close()
            soft?.recycle()
        }
    }

    private fun pieces(p: Pieces, c: Canvas, upright: Matrix, paint: Paint, ow: Int, oh: Int, k: Float, hdr: Hdr?) {
        val m = Matrix(p.turn).apply { postConcat(upright) }
        val sample = if (k <= .5f) 2 else 1
        val z = 1024
        val page = RectF(0f, 0f, ow.toFloat(), oh.toFloat())
        val at = RectF()
        c.concat(m)
        // the overlap replaces what is there: see-through pictures would get darker lines otherwise
        val over = Paint(paint).apply { blendMode = android.graphics.BlendMode.SRC }
        for (y in 0 until p.h step z) for (x in 0 until p.w step z) {
            at.set(x.toFloat(), y.toFloat(), min(p.w, x + z).toFloat(), min(p.h, y + z).toFloat())
            val seen = RectF(at).also(m::mapRect)
            if (!RectF.intersects(seen, page)) continue
            // a small overlap hides the seams of tilted pieces
            val r = Rect(max(0, x - 4), max(0, y - 4), min(p.w, x + z + 4), min(p.h, y + z + 4))
            val b = p.read(r, sample, true) ?: error("piece $r")
            c.drawBitmap(b, null, RectF(r), over)
            hdr?.add(b, m, RectF(r))
            b.recycle()
        }
    }

    /** Camera, place and time go over into the result. The picture is upright now. */
    private fun facts(pic: Pic, out: File) {
        try {
            val new = ExifInterface(out.path)
            val old = try { pic.open().use { ExifInterface(it.fileDescriptor) } } catch (e: Exception) { null }
            if (old != null) for (t in KEEP) old.getAttribute(t)?.let { new.setAttribute(t, it) }
            if (old?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) == null && pic.time > 0) new.date(pic.time) else new.zoneFor(pic.time)
            new.setAttribute(ExifInterface.TAG_ORIENTATION, "1")
            new.saveAttributes()
        } catch (e: Exception) { warn("facts", e) }
    }

    private val KEEP = arrayOf(
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_LENS_MAKE, ExifInterface.TAG_LENS_MODEL, ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
        ExifInterface.TAG_OFFSET_TIME_DIGITIZED, ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
        ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_APERTURE_VALUE, ExifInterface.TAG_SHUTTER_SPEED_VALUE, ExifInterface.TAG_BRIGHTNESS_VALUE,
        ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_EXPOSURE_PROGRAM, ExifInterface.TAG_EXPOSURE_MODE, ExifInterface.TAG_METERING_MODE,
        ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_SCENE_CAPTURE_TYPE, ExifInterface.TAG_DIGITAL_ZOOM_RATIO,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT, ExifInterface.TAG_IMAGE_DESCRIPTION, ExifInterface.TAG_USER_COMMENT,
    )
}
