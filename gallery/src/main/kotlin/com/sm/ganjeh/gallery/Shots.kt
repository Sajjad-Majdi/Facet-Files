package com.sm.ganjeh.gallery

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.ThumbKey
import com.sm.ganjeh.core.Thumbs
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.thumb
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/** A bitmap ready to be drawn with round corners, again and again, without making a single object. */
internal class Skin(val size: Int, private val b: Bitmap) {
    private val shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).also { it.shader = shader }
    private val m = Matrix()
    private var lw = 0f
    private var lh = 0f

    /** Fills 0,0 … [w],[h] of the canvas, centre cut. */
    fun draw(c: Canvas, w: Float, h: Float, r: Float, alpha: Float) {
        if (w != lw || h != lh) {
            val k = max(w / b.width, h / b.height)
            m.setScale(k, k)
            m.postTranslate((w - b.width * k) / 2, (h - b.height * k) / 2)
            shader.setLocalMatrix(m)
            lw = w
            lh = h
        }
        paint.alpha = (alpha * 255).toInt()
        if (r < 1f) c.drawRect(0f, 0f, w, h, paint) else c.drawRoundRect(0f, 0f, w, h, r, r, paint)
    }
}

/** One wish for a thumb. A late answer of an old wish is simply never looked at. */
internal class Wish(val key: ThumbKey, val size: Int, private val owner: Shots) : (Bitmap?) -> Unit {
    @Volatile var skin: Skin? = null
    @Volatile var done = false
    override fun invoke(b: Bitmap?) {
        if (b != null) skin = Skin(size, b)
        done = true
        owner.arrived()
    }
}

/** What the wall remembers about one cell while it is on screen or near it. */
internal class Shot(@JvmField val pic: Pic) {
    @JvmField var i = -1
    @JvmField val key: ThumbKey = pic.thumb()

    /** the same id as an object, so that asking the selection makes none */
    @JvmField val box: Long? = pic.id
    @JvmField var skin: Skin? = null

    /** what was here before [skin] and is still seen while it fades in */
    @JvmField var below: Skin? = null
    @JvmField var born = 0L
    @JvmField var wish: Wish? = null
    @JvmField var none = false
    private var tone = 0

    /** 0..1: selected, favourite */
    @JvmField var mark = 0f
    @JvmField var heart = if (pic.fav) 1f else 0f
    private var said: String? = null
    private var saidFa = false

    /** In the digits of the language of this moment: it can change while the wall lives. */
    val length: String? get() {
        if (pic.dur <= 0) return null
        if (said == null || saidFa != Fmt.fa) { saidFa = Fmt.fa; said = Fmt.time(pic.dur.toLong()); lengthW = -1f }
        return said
    }
    @JvmField var lengthW = -1f

    init {
        for (s in Thumbs.L downTo Thumbs.S) Thumbs.peek(key, s)?.let { if (skin == null) skin = Skin(s, it) }
        if (skin == null) none = Thumbs.hasNone(key)
    }

    val size get() = skin?.size ?: -1

    fun tone(): Int { if (tone == 0) tone = Thumbs.colour(key); return tone }

    /** Takes in an answer. True when there is something new to see. */
    fun look(now: Long): Boolean {
        val w = wish ?: return false
        if (!w.done) return false
        wish = null
        val s = w.skin
        if (s == null) { none = skin == null; return none }
        below = skin
        skin = s
        born = now
        return true
    }

    fun want(size: Int, owner: Shots) {
        // a failure can be a passing one: asked again when its time has come
        if (none && !Thumbs.hasNone(key)) none = false
        if (none || this.size >= size) return
        val w = wish
        if (w != null) { if (w.size == size) return; if (!w.done) Thumbs.cancel(key, w.size, w) }
        val n = Wish(key, size, owner)
        wish = n
        Thumbs.want(key, size, n)
    }

    fun drop() {
        wish?.let { if (!it.done) Thumbs.cancel(key, it.size, it) }
        wish = null
    }
}

/** The shots of a contiguous range of a list, in a ring: finding one costs nothing. [onNews] is called on the main thread. */
internal class Shots(private val onNews: () -> Unit) {
    private val ring = arrayOfNulls<Shot>(SIZE)
    private val posted = AtomicBoolean()
    private val tell = Runnable { posted.set(false); onNews() }
    var from = 0
        private set
    var to = -1
        private set

    /** From any thread; many answers become one call. */
    fun arrived() { if (posted.compareAndSet(false, true)) Core.main.post(tell) }

    fun at(i: Int, items: List<Pic>): Shot {
        val s = ring[i and SIZE - 1]
        if (s != null && s.i == i) return s
        s?.drop()
        return Shot(items[i]).also { it.i = i; ring[i and SIZE - 1] = it }
    }

    /** Keeps only [a]..[b]; wishes and bitmaps of the rest are let go. */
    fun keep(a: Int, b: Int) {
        val hi = if (b - a >= SIZE) a + SIZE - 1 else b
        if (a == from && hi == to) return
        for (i in from..to) if (i < a || i > hi) {
            val s = ring[i and SIZE - 1]
            if (s != null && s.i == i) { s.drop(); ring[i and SIZE - 1] = null }
        }
        from = a
        to = hi
    }

    /**
     * The list changed. [to] tells the new place of every old index, -1 = gone. Returns the shots that are gone.
     */
    fun remap(new: IntArray, items: List<Pic>): List<Shot> {
        val all = ring.filterNotNull()
        val lost = ArrayList<Shot>()
        ring.fill(null)
        var a = Int.MAX_VALUE
        var b = -1
        for (s in all) {
            val n = new.getOrElse(s.i) { -1 }
            if (n < 0) { s.drop(); lost.add(s); continue }
            val p = items[n]
            // the same object keeps everything; a changed one takes over the look and asks again when the file is another
            val t = if (p == s.pic) s else Shot(p).also {
                if (p.modified == s.pic.modified) it.skin = s.skin ?: it.skin else it.below = s.skin
                it.mark = s.mark
                it.heart = s.heart
                s.drop()
            }
            t.i = n
            ring[n and SIZE - 1] = t
            a = minOf(a, n)
            b = maxOf(b, n)
        }
        from = if (b < 0) 0 else a
        to = b
        return lost
    }

    fun clear() {
        for (i in ring.indices) { ring[i]?.drop(); ring[i] = null }
        from = 0
        to = -1
    }

    private companion object { const val SIZE = 2048 }
}
