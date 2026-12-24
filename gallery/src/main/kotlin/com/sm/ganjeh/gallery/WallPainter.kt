package com.sm.ganjeh.gallery

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.animation.AnimationUtils
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import com.sm.ganjeh.core.Thumbs
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Palette
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Selection
import com.sm.ganjeh.design.T
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min

private var face: Typeface? = null

/** A paint for text of the app's own font, for drawings that must not make objects. */
internal fun ink(ctx: Context, d: Density, style: TextStyle): Paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
    typeface = face ?: ctx.resources.getFont(com.sm.ganjeh.design.R.font.estedad).also { face = it }
    textSize = with(d) { style.fontSize.toPx() }
    fontVariationSettings = "'wght' ${style.fontWeight?.weight ?: 500}, 'KSHD' 100"
}

/** Draws the wall: only what is on screen, and nothing is allocated while the cells stay the same. */
internal class WallPainter(private val s: WallState, ctx: Context, density: Density) {
    var sel: Selection<Long>? = null
    lateinit var p: Palette

    private val dp = density.density
    private val dayInk = ink(ctx, density, T.strong)
    private val bigInk = ink(ctx, density, T.head)
    private val tinyInk = ink(ctx, density, T.tiny)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val heart = Ic.heart.path.asAndroidPath()
    private val broken = Ic.image.path.asAndroidPath()
    private val play = Ic.play.path.asAndroidPath()
    private val tick = Path().apply { moveTo(7f, 12.3f); lineTo(10.8f, 15.8f); lineTo(17.2f, 8.7f) }

    private var now = 0L
    private var ease = 1f
    private var busy = false
    private var looping = false
    private var select = 0f

    /** dates, marks and signs start at the right */
    private var rtl = false

    // the date lines that are held under the title, for taps; several when days share a line
    private var pins = 0
    private val pinGroup = IntArray(8)
    private val pinY = FloatArray(8)
    private val pinLeft = FloatArray(8)
    private val pinRight = FloatArray(8)

    /** Marks of the date lines while selecting, a few at a time. */
    private class GroupMark { var g = -1; var level = -1; var rev = -1; var plan: Plan? = null; var on = false; var v = 0f }

    private val marks = Array(32) { GroupMark() }

    private fun toward(v: Float, goal: Float): Float {
        if (v == goal) return v
        val n = v + (goal - v) * ease
        if (kotlin.math.abs(n - goal) < .01f) return goal
        busy = true
        return n
    }

    fun DrawScope.paint() {
        s.tick
        val plan = s.plan ?: return
        if (plan.items.isEmpty() && s.morph == null) return
        rtl = plan.fa
        val c = drawContext.canvas.nativeCanvas
        val t = AnimationUtils.currentAnimationTimeMillis()
        ease = 1f - exp(-(t - now).coerceIn(4, 40) / 55f)
        now = t
        busy = false
        select = toward(select, if ((sel?.count ?: 0) > 0) 1f else 0f)
        val give = s.stretch
        if (give != 1f) { c.save(); c.scale(give, give, s.grabX, s.grabY) }
        if (s.grabbed) {
            if (s.blend(1f - (1f - ease) * kotlin.math.sqrt(1f - ease))) busy = true
            pinched(c, plan)
        } else {
            val y = floor(s.y).toInt()
            cells(c, plan, s.level, y)
            dates(c, plan, s.level, y, 1f)
        }
        if (give != 1f) c.restore()
        if (busy && !looping) {
            looping = true
            s.scope.launch {
                try { while (true) { withFrameNanos { }; if (!busy) break; s.tick++ } } finally { looping = false }
            }
        }
    }

    // ---- one level at rest or scrolling ----

    private fun cells(c: Canvas, plan: Plan, level: Int, y: Int) {
        val l = plan.level(level)
        val h = s.viewH
        val m = s.morph
        val v = s.morphed
        if (m != null && v < 1f) {
            shift(c, plan, level, y, m, v)
        } else {
            var r = l.rowAt(y)
            while (r < l.rowCount && l.top[r] < y + h) {
                val ty = (l.top[r] - y).toFloat()
                val hh = l.high[r].toFloat()
                for (i in l.rows[r] until l.rows[r + 1]) cell(c, plan, i, l.x(i).toFloat(), ty, l.w(i).toFloat(), hh, 1f)
                r++
            }
        }
        if (l.count > 0) ask(plan, l, y)
    }

    /** Asks for the thumbs of a resting or moving level: what is seen first, then a screen before and after it. */
    private fun ask(plan: Plan, l: WallLayout, y: Int) {
        val h = s.viewH
        val a = l.rows[l.rowAt(y)]
        val b = l.rows[l.rowAt(y + h) + 1] - 1
        val near = l.rows[l.rowAt(y - h)]
        val far = l.rows[l.rowAt(y + 2 * h) + 1] - 1
        s.shots.keep(near, far)
        val size = thumb(l)
        // in a fast fling only the tiny ones come in time
        val fast = s.speed > 1.3f * dp && s.moving
        val want = if (fast) Thumbs.S else size
        var all = true
        // the newest wish is served first, so the last one asked for is the top left one
        for (i in b downTo a) {
            val q = s.shots.at(i, plan.items)
            q.want(want, s.shots)
            if (q.size < want && !q.none) all = false
        }
        if (fast || !all) return
        val less = min(size, Thumbs.M)
        for (i in far downTo b + 1) s.shots.at(i, plan.items).want(less, s.shots)
        for (i in near until a) s.shots.at(i, plan.items).want(less, s.shots)
    }

    /** After a change of the list: cells go from their old places to the new ones, gone ones shrink away. */
    private fun shift(c: Canvas, plan: Plan, level: Int, y: Int, m: WallState.Morph, v: Float) {
        val l = plan.level(level)
        val o = m.from.level(m.level)
        val h = s.viewH
        val oy = floor(m.scroll).toInt()
        for (q in m.gone) {
            val r = o.rowOf(q.i)
            val w = o.w(q.i) * (1f - v)
            val hh = o.high[r] * (1f - v)
            draw(c, q, o.x(q.i) + (o.w(q.i) - w) / 2, o.top[r] - oy + (o.high[r] - hh) / 2, w, hh, (1f - v).coerceIn(0f, 1f))
        }
        if (l.count == 0) return
        for (i in l.rows[l.rowAt(y - h)] until l.rows[l.rowAt(y + 2 * h) + 1]) {
            val r = l.rowOf(i)
            val x1 = l.x(i).toFloat()
            val y1 = (l.top[r] - y).toFloat()
            val w1 = l.w(i).toFloat()
            val h1 = l.high[r].toFloat()
            val k = plan.was!![i]
            if (k < 0) {
                val g = .55f + .45f * v
                cell(c, plan, i, x1 + w1 * (1 - g) / 2, y1 + h1 * (1 - g) / 2, w1 * g, h1 * g, v.coerceIn(0f, 1f))
            } else {
                val or = o.rowOf(k)
                val x0 = o.x(k).toFloat()
                val y0 = (o.top[or] - oy).toFloat()
                cell(c, plan, i, x0 + (x1 - x0) * v, y0 + (y1 - y0) * v, o.w(k) + (w1 - o.w(k)) * v, o.high[or] + (h1 - o.high[or]) * v, 1f)
            }
        }
    }

    // ---- while two fingers hold it ----

    /**
     * One sheet that grows and shrinks around the fingers. It is always the level with more cells that is seen, enlarged, so the sheet
     * fills the screen at any size; close to a level the other one takes over in a short fade, wherever the fingers stand by then.
     */
    private fun pinched(c: Canvas, plan: Plan) {
        val m = s.mix
        if (m == 0f || m == 1f) {
            val k = s.seen
            val l = plan.level(k)
            val y = floor(s.scrollOf(l)).toInt()
            val g = s.grown(k)
            if (kotlin.math.abs(g - 1f) < .0003f) cells(c, plan, k, y) else {
                keep(l, l, y, y, g, g)
                layer(c, plan, l, y, g, 1f)
                wish(plan, l, y, g)
            }
            dates(c, plan, k, y, 1f, g)
            return
        }
        val la = plan.level(s.wide)
        val lb = plan.level(s.dense)
        val ya = floor(s.scrollOf(la)).toInt()
        val yb = floor(s.scrollOf(lb)).toInt()
        val sa = s.grown(s.wide)
        val sb = s.grown(s.dense)
        keep(la, lb, ya, yb, sa, sb)
        // at no moment are both of them whole: two full walls over each other are a mess
        val gone = 1f - smooth(m)
        layer(c, plan, lb, yb, sb, 1f - gone * gone)
        layer(c, plan, la, ya, sa, gone)
        if (m > .5f) wish(plan, lb, yb, sb) else wish(plan, la, ya, sa)
        // the same days stay readable, other words wait until the old ones have gone; days that share a line stand elsewhere in each level
        val same = Level.kind(s.wide) == Level.kind(s.dense) && !la.shares && !lb.shares
        dates(c, plan, s.wide, ya, if (same) 1f - m else 1f - smooth(m * 2), sa)
        dates(c, plan, s.dense, yb, if (same) m else smooth(m * 2 - 1), sb)
    }

    /** Lets go of thumbs that are more than half a screen away from both levels. */
    private fun keep(a: WallLayout, b: WallLayout, ya: Int, yb: Int, ga: Float, gb: Float) {
        val up = -s.viewH * .5f
        val down = s.viewH * 1.5f
        s.shots.keep(
            min(a.rows[a.rowAt(seen(up, ga) + ya)], b.rows[b.rowAt(seen(up, gb) + yb)]),
            maxOf(a.rows[a.rowAt(seen(down, ga) + ya) + 1], b.rows[b.rowAt(seen(down, gb) + yb) + 1]) - 1,
        )
    }

    /** Asks for the thumbs that are seen: tiny ones while the fingers move, the right ones when the wall flies on by itself. */
    private fun wish(plan: Plan, l: WallLayout, y: Int, g: Float) {
        val a = l.rows[l.rowAt(seen(0f, g) + y)]
        val b = l.rows[l.rowAt(seen(s.viewH.toFloat(), g) + y) + 1] - 1
        val size = if (s.freeing) thumb(l) else Thumbs.S
        for (i in b downTo a) s.shots.at(i, plan.items).want(size, s.shots)
    }

    private fun thumb(l: WallLayout) = Thumbs.sizeFor((if (l.spec.cols == 0) l.spec.target * .8f else l.high[0].toFloat()).toInt())

    /** The place in an unscaled level that is seen at [y] of the screen. */
    private fun seen(y: Float, scale: Float) = (s.grabY + (y - s.grabY) / scale).toInt()

    private fun smooth(t: Float): Float { val v = t.coerceIn(0f, 1f); return v * v * (3 - 2 * v) }

    private fun layer(c: Canvas, plan: Plan, l: WallLayout, y: Int, scale: Float, alpha: Float) {
        if (alpha <= .004f) return
        var r = l.rowAt(seen(0f, scale) + y)
        val end = seen(s.viewH.toFloat(), scale) + y
        while (r < l.rowCount && l.top[r] < end) {
            val ty = s.grabY + (l.top[r] - y - s.grabY) * scale
            val hh = l.high[r] * scale
            for (i in l.rows[r] until l.rows[r + 1]) {
                val x = s.grabX + (l.x(i) - s.grabX) * scale
                val w = l.w(i) * scale
                if (x < s.viewW && x + w > 0) cell(c, plan, i, x, ty, w, hh, alpha)
            }
            r++
        }
    }

    // ---- one cell ----

    private fun cell(c: Canvas, plan: Plan, i: Int, x: Float, y: Float, w: Float, h: Float, alpha: Float) {
        if (y > s.viewH || y + h < 0) return
        draw(c, s.shots.at(i, plan.items), x, y, w, h, alpha)
    }

    private fun draw(c: Canvas, q: Shot, x: Float, y: Float, w: Float, h: Float, alpha: Float) {
        q.look(now)
        if (q.pic.id == s.hole) return
        val se = sel
        q.mark = toward(q.mark, if (se != null && se.count > 0 && q.box!! in se) 1f else 0f)
        q.heart = toward(q.heart, if (q.pic.fav) 1f else 0f)
        val side = min(w, h)
        val inset = q.mark * side * .09f
        val iw = w - 2 * inset
        val ih = h - 2 * inset
        if (iw <= 1f || ih <= 1f) return
        val r = min(S.tile.value * dp * (1f + q.mark), side * (.07f + .06f * q.mark))
        c.save()
        c.translate(x + inset, y + inset)
        val skin = q.skin
        val fade = if (skin == null) 0f else ((now - q.born) / 140f).coerceIn(0f, 1f)
        if (fade < 1f) {
            if (skin != null) busy = true
            val under = q.below
            if (under != null) under.draw(c, iw, ih, r, alpha) else {
                val tone = q.tone()
                fill.color = if (tone != 0) tone else p.card.toArgb()
                fill.alpha = (alpha * 255).toInt()
                if (r < 1f) c.drawRect(0f, 0f, iw, ih, fill) else c.drawRoundRect(0f, 0f, iw, ih, r, r, fill)
                if (q.none && !q.pic.isVideo) icon(c, broken, iw / 2, ih / 2, side * .34f, p.faint, alpha)
            }
        } else q.below = null
        skin?.draw(c, iw, ih, r, alpha * fade)
        // a film is known at the first look, however small it is
        if (q.pic.isVideo && side > 16 * dp) {
            // the round sign grows with the tile; on the small ones only a tiny mark in the corner stays, one fading into the other
            val round = ((side - 50 * dp) / (8 * dp)).coerceIn(0f, 1f)
            if (round > 0f) {
                val z = (side * .27f).coerceIn(15 * dp, 36 * dp)
                fill.color = p.scrim.toArgb()
                fill.alpha = (140 * alpha * round).toInt()
                c.drawCircle(iw / 2, ih / 2, z / 2, fill)
                line.color = WHITE
                line.alpha = (235 * alpha * round).toInt()
                line.strokeWidth = (z * .045f).coerceAtLeast(.8f * dp)
                c.drawCircle(iw / 2, ih / 2, z / 2, line)
                icon(c, play, iw / 2 + z * .03f, ih / 2, z * .5f, Color.White, alpha * round, true)
            }
            if (round < 1f) icon(c, play, if (rtl) iw - 7 * dp else 7 * dp, 7 * dp, 8 * dp, Color.White, alpha * (1f - round), true)
        }
        if (side > 48 * dp) {
            val e = 6 * dp
            val long = q.length
            if (long != null) {
                if (q.lengthW < 0) q.lengthW = tinyInk.measureText(long)
                val bh = 18 * dp
                fill.color = p.scrim.toArgb()
                fill.alpha = (150 * alpha).toInt()
                val bx = if (rtl) iw - e - q.lengthW - 12 * dp else e
                c.drawRoundRect(bx, ih - e - bh, bx + q.lengthW + 12 * dp, ih - e, bh / 2, bh / 2, fill)
                tinyInk.color = WHITE
                tinyInk.alpha = (255 * alpha).toInt()
                c.drawText(long, bx + 6 * dp, ih - e - bh / 2 - (tinyInk.ascent() + tinyInk.descent()) / 2, tinyInk)
            }
            if (q.heart > 0f) {
                val z = 15 * dp * (.5f + .5f * q.heart)
                icon(c, heart, if (rtl) e + 7 * dp else iw - e - 7 * dp, ih - e - 8 * dp, z, Color.White, alpha * q.heart, true)
            }
        }
        val pick = select * alpha
        if (pick > 0f && (q.mark > 0f || side > 48 * dp)) {
            val big = (side * .22f).coerceIn(11 * dp, 22 * dp)
            val from = big * .71f
            check(c, if (rtl) from else iw - from, from, big, q.mark, pick, true)
        }
        c.restore()
    }

    private fun icon(c: Canvas, path: Path, cx: Float, cy: Float, size: Float, color: Color, alpha: Float, filled: Boolean = false) {
        c.save()
        c.translate(cx - size / 2, cy - size / 2)
        c.scale(size / 24, size / 24)
        if (filled) {
            // a soft edge keeps it readable on white pictures
            line.color = p.scrim.toArgb()
            line.alpha = (110 * alpha).toInt()
            line.strokeWidth = 4f
            c.drawPath(path, line)
            fill.color = color.toArgb()
            fill.alpha = (255 * alpha).toInt()
            c.drawPath(path, fill)
        } else {
            line.color = color.toArgb()
            line.alpha = (255 * alpha).toInt()
            line.strokeWidth = 1.6f
            c.drawPath(path, line)
        }
        c.restore()
    }

    private fun check(c: Canvas, cx: Float, cy: Float, size: Float, on: Float, alpha: Float, onPicture: Boolean) {
        val r = size * .43f
        if (on < 1f) {
            if (onPicture) {
                fill.color = p.scrim.toArgb()
                fill.alpha = (90 * alpha * (1 - on)).toInt()
                c.drawCircle(cx, cy, r, fill)
            }
            line.color = if (onPicture) WHITE else p.faint.toArgb()
            line.alpha = (230 * alpha * (1 - on)).toInt()
            line.strokeWidth = min(1.7f * dp, size * .09f)
            c.drawCircle(cx, cy, r, line)
        }
        if (on > 0f) {
            fill.color = p.accent.toArgb()
            fill.alpha = (255 * alpha * on).toInt()
            c.drawCircle(cx, cy, r * (.5f + .55f * on), fill)
            c.save()
            c.translate(cx - size / 2, cy - size / 2)
            c.scale(size / 24, size / 24)
            line.color = p.onAccent.toArgb()
            line.alpha = (255 * alpha * on).toInt()
            line.strokeWidth = 2.3f
            c.drawPath(tick, line)
            c.restore()
        }
    }

    // ---- date lines ----

    /** [scale] = growth around the fingers during a pinch; the lines move with it, their letters keep their size. */
    private fun dates(c: Canvas, plan: Plan, level: Int, y: Int, alpha: Float, scale: Float = 1f) {
        val l = plan.level(level)
        pins = 0
        if (l.spec.head == 0 || l.groupCount == 0 || alpha <= .004f) return
        val m = s.morph
        val v = s.morphed
        val moving = m != null && v < 1f
        val held = s.topPad + 19 * dp
        val ink = if (level >= Level.MONTH) bigInk else dayInk
        var g = if (moving) l.groupAt(y - s.viewH) else l.groupAt((y + (if (scale == 1f) s.topPad else seen(s.topPad.toFloat(), scale))).coerceAtLeast(0))
        while (g < l.groupCount) {
            var a = alpha
            var at = l.headTop(g) - y + l.spec.head * .56f
            var next = l.nextHead(g) - y + l.spec.head * .56f
            if (scale != 1f) { at = s.grabY + (at - s.grabY) * scale; next = s.grabY + (next - s.grabY) * scale }
            // the part of the line that belongs to this group: from where the reading starts, to its end
            val shared = l.shared(g)
            var start = l.lineStart(g).toFloat()
            var end = l.lineEnd(g).toFloat()
            if (shared && scale != 1f) { start = s.grabX + (start - s.grabX) * scale; end = s.grabX + (end - s.grabX) * scale }
            if (moving) {
                val o = m!!.from.level(m.level)
                val oy = floor(m.scroll).toInt()
                val k = plan.was!![l.groups[g]]
                if (k < 0) a *= v.coerceIn(0f, 1f) else {
                    val og = o.groupOf(k)
                    val a0 = o.headTop(og) - oy + l.spec.head * .56f
                    val n0 = o.nextHead(og) - oy + l.spec.head * .56f
                    at = a0 + (at - a0) * v
                    next = n0 + (next - n0) * v
                    val s0 = o.lineStart(og)
                    val e0 = o.lineEnd(og)
                    start = s0 + (start - s0) * v
                    end = e0 + (end - e0) * v
                }
            }
            if (at > s.viewH + l.spec.head) { if (moving && at < 2 * s.viewH) { g++; continue }; break }
            if (next < 0) { g++; continue }
            var text = plan.title(level, g)
            // the line of the group that is being looked at stays under the title until the next one pushes it away
            val pin = at < held
            val cy = if (pin) min(held, next - l.spec.head * .8f) else at
            val lift = ((held - at) / (10 * dp)).coerceIn(0f, 1f)
            var w = if (rtl || lift > 0f || shared) ink.measureText(text) else 0f
            if (shared) {
                // a narrow part: the shorter words, and what is still too long is pressed together, also while the mark comes in
                val part = abs(end - start)
                if (w * .78f > part - 13 * dp) { text = plan.shortTitle(g); w = ink.measureText(text) }
                val room = part - 13 * dp - if (pin) 0f else 22 * dp * select
                if (w > room && room > 0f) { ink.textScaleX = room / w; w = room }
            }
            val x = if (rtl) start - 9 * dp - w else start + 9 * dp
            // the pill grows towards the middle, its text steps in from the edge
            val step = if (rtl) -4 * dp * lift else 4 * dp * lift
            if (lift > 0f) {
                val wideSide = if (shared) 7 * dp else 13 * dp
                val from = if (rtl) x - wideSide else x - 5 * dp
                val to = if (rtl) x + w + 5 * dp else x + w + wideSide
                val hh = 15 * dp + (if (ink === bigInk) 2 * dp else 0f)
                fill.color = p.raised.toArgb()
                fill.alpha = (235 * lift * a).toInt()
                c.drawRoundRect(from, cy - hh, to, cy + hh, hh, hh, fill)
                if (cy > s.topPad - 20 * dp && pins < pinGroup.size) { pinGroup[pins] = g; pinY[pins] = cy; pinLeft[pins] = from; pinRight[pins] = to; pins++ }
            }
            ink.color = p.text.toArgb()
            ink.alpha = (255 * a).toInt()
            c.drawText(text, x + step, cy - (ink.ascent() + ink.descent()) / 2, ink)
            ink.textScaleX = 1f
            if (select > 0f && !pin) check(c, if (rtl) end + 16 * dp else end - 16 * dp, cy, 24 * dp, mark(plan, l, level, g), select * a, false)
            g++
        }
    }

    /** 0..1: is the whole group selected? Counted again only after the selection changed. */
    private fun mark(plan: Plan, l: WallLayout, level: Int, g: Int): Float {
        val se = sel ?: return 0f
        val m = marks[g and 31]
        val n = se.count
        val rev = se.rev
        if (m.g != g || m.level != level) { m.g = g; m.level = level; m.rev = -1; m.v = -1f }
        if (m.rev != rev || m.plan !== plan) {
            m.rev = rev
            m.plan = plan
            m.on = n > 0
            if (n < l.groups[g + 1] - l.groups[g]) m.on = false
            var i = l.groups[g]
            while (m.on && i < l.groups[g + 1]) { if (plan.items[i].id !in se) m.on = false; i++ }
        }
        val goal = if (m.on) 1f else 0f
        m.v = if (m.v < 0) goal else toward(m.v, goal)
        return m.v
    }

    /** The group whose date line is under a point, -1 = none. */
    fun dateAt(x: Float, y: Float): Int {
        val plan = s.plan ?: return -1
        val l = plan.level(s.level)
        if (s.grabbed || l.spec.head == 0 || l.groupCount == 0) return -1
        for (i in 0 until pins) if (abs(y - pinY[i]) < 18 * dp && x > pinLeft[i] - 8 * dp && x < pinRight[i] + 6 * dp) return pinGroup[i]
        val cy = (y + s.y).toInt()
        if (cy < 0 || y < s.topPad) return -1
        val g = l.groupAt(cy)
        return if (cy < l.headTop(g) + l.spec.head) l.partAt(g, x) else -1
    }

    private companion object { const val WHITE = -1 }
}
