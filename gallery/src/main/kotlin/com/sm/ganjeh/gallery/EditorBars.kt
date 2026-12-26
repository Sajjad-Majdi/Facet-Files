package com.sm.ganjeh.gallery

import android.graphics.Bitmap
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.FitTxt
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.HandRow
import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Icon
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Reads
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Slide
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.flow
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import kotlin.math.max
import kotlin.math.roundToInt

// What the photo editor and the video editor share: head, foot, light and looks.

/** Height of the tools between picture and foot. */
internal val TOOLS = 160.dp

/** The way out, and at the other end one step back or forward, each only while there is such a step. */
@Composable
internal fun EditHead(back: Boolean, forth: Boolean, onBack: () -> Unit, onForth: () -> Unit, onClose: () -> Unit) = HandRow(
    Modifier.fillMaxWidth().height(56.dp).padding(start = 4.dp, end = 10.dp),
    left = { IconBtn(Ic.close, tr("بستن", "Close"), onClick = onClose) },
    // time runs from left to right
    hand = { Hands { Row {
        AnimatedVisibility(back, enter = M.sideIn, exit = M.sideOut) { IconBtn(Ic.undo, tr("برگرداندن", "Undo"), onClick = onBack) }
        AnimatedVisibility(forth, enter = M.sideIn, exit = M.sideOut) { IconBtn(Ic.redo, tr("دوباره", "Redo"), onClick = onForth) }
    } } },
) {}

/** One tool in the foot. [changed] puts a small light on it; one that is not [here] gives its place to the others. */
internal class EditTool(val icon: Icon, val name: String, val changed: Boolean, val here: Boolean = true)

/** The tools, and at the right the button that saves. It comes when there is something to save. */
@Composable
internal fun EditFoot(tools: List<EditTool>, at: Int, save: Boolean, busy: Boolean, onSave: (Rect) -> Unit, onTool: (Int) -> Unit) = Hands {
    val p = C
    val spot = remember { arrayOf(Rect.Zero) }
    val place by animateFloatAsState((0 until at).count { tools[it].here }.toFloat(), M.settle(), label = "")
    val many by animateFloatAsState(tools.count { it.here }.toFloat(), M.settle(), label = "")
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Reads { Row(
            Modifier.weight(1f).drawBehind {
                val w = size.width / many
                val x = w * place
                drawRoundRect(p.soft, Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - x - w else x, 0f), Size(w, size.height), CornerRadius(S.card.toPx()))
            },
        ) {
            tools.forEachIndexed { i, x ->
                val room by animateFloatAsState(if (x.here) 1f else 0f, M.settle(), label = "")
                if (room > .01f) {
                    val ink by flow(if (i == at) p.onSoft else p.dim)
                    val dot by animateFloatAsState(if (x.changed) 1f else 0f, M.move(), label = "")
                    Column(
                        Modifier.weight(room).graphicsLayer { alpha = room.coerceIn(0f, 1f) }.tap(S.card, .06f, x.here, x.name, Role.Tab, lit = false) { onTool(i) }
                            .semantics { selected = i == at }.height(52.dp).padding(horizontal = 1.dp),
                        Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
                    ) {
                        Glyph(x.icon, Modifier.drawBehind { if (dot > 0f) drawCircle(p.accent, 3.dp.toPx() * dot, Offset(size.width + 4.dp.toPx(), 2.dp.toPx())) }, color = ink)
                        FitTxt(x.name, style = T.tiny, color = ink)
                    }
                }
            }
        } }
        AnimatedVisibility(save || busy, enter = M.sideIn, exit = M.sideOut) {
            Btn(tr("ذخیره", "Save"), { onSave(spot[0]) }, Modifier.padding(start = 8.dp, end = 4.dp).onGloballyPositioned { spot[0] = it.boundsInRoot() }, busy = busy)
        }
    }
}

/** Something whose light and look can be changed. [begin] and [end] stand around the way of one finger: together one step back. */
internal interface Toned {
    val tone: Edits
    fun begin()
    fun tint(e: Edits)
    fun end()
    /** A tap: it flows there and is one step back. */
    fun toned(e: Edits)
}

internal class Knob(val icon: Icon, val fa: String, val en: String, val from: Float, val get: (Edits) -> Float, val put: (Edits, Float) -> Edits)

/** What one colour matrix can do; the video editor has just these. */
internal val LIGHTS = listOf(
    Knob(Ic.sun, "روشنایی", "Light", -1f, { it.light }) { e, v -> e.copy(light = v) },
    Knob(Ic.contrast, "کنتراست", "Contrast", -1f, { it.contrast }) { e, v -> e.copy(contrast = v) },
    Knob(Ic.droplet, "رنگ", "Colour", -1f, { it.saturation }) { e, v -> e.copy(saturation = v) },
    Knob(Ic.thermometer, "گرما", "Warmth", -1f, { it.warmth }) { e, v -> e.copy(warmth = v) },
)

/** Some values, one slider. The ring of each shows how far it is turned; a double tap sets it back. */
@Composable
internal fun LightTool(w: Toned, knobs: List<Knob>) = Column(Modifier.fillMaxSize(), Arrangement.SpaceEvenly) {
    val p = C
    var at by remember { mutableIntStateOf(0) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), Arrangement.SpaceBetween) {
        knobs.forEachIndexed { i, k ->
            val v by animateFloatAsState(k.get(w.tone), M.move(), label = "")
            val on by animateFloatAsState(if (i == at) 1f else 0f, M.slowFade, label = "")
            val ink by flow(if (i == at) p.text else p.dim)
            Column(
                Modifier.weight(1f).tap(S.card, .05f, label = tr(k.fa, k.en), onDouble = { w.toned(k.put(w.tone, 0f)) }) { at = i }.padding(vertical = 4.dp),
                Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(42.dp).drawBehind {
                        drawCircle(p.soft, size.minDimension / 2 * (.8f + .2f * on), alpha = on)
                        val z = 1.dp.toPx()
                        val box = Size(size.width - 2 * z, size.height - 2 * z)
                        drawArc(p.line, 0f, 360f, false, Offset(z, z), box, style = Stroke(1.5.dp.toPx()))
                        if (v != 0f) drawArc(p.accent, -90f, 360f * v * if (k.from < 0) .5f else 1f, false, Offset(z, z), box, style = Stroke(2.6.dp.toPx(), cap = StrokeCap.Round))
                    },
                    Alignment.Center,
                ) { Glyph(k.icon, size = 20.dp, color = if (i == at) p.onSoft else p.dim) }
                FitTxt(tr(k.fa, k.en), style = T.tiny, color = ink)
            }
        }
    }
    val k = knobs[at]
    Hands { Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Slide(k.get(w.tone), { w.begin(); w.tint(k.put(w.tone, it)) }, Modifier.weight(1f), k.from..1f, 0f, tr(k.fa, k.en), onDone = w::end)
        Box(Modifier.width(44.dp), Alignment.CenterEnd) { Rolling(Fmt.num((k.get(w.tone) * 100).roundToInt()), style = T.strong, color = p.dim) }
    } }
}

/** The looks, each shown on this very picture. */
@Composable
internal fun LookTool(w: Toned, small: Bitmap?) = Column(Modifier.fillMaxSize(), Arrangement.SpaceEvenly) {
    val p = C
    val there by animateFloatAsState(if (small != null) 1f else 0f, M.slowFade, label = "")
    LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(Looks.all) { i, x ->
            val on by animateFloatAsState(if (w.tone.look == i) 1f else 0f, M.move(), label = "")
            val ink by flow(if (w.tone.look == i) p.accent else p.dim)
            val skin = remember { Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(x.matrix) } }
            Column(Modifier.tap(S.small, .05f, label = tr(x.fa, x.en)) { w.toned(w.tone.copy(look = i, strength = 1f)) }, Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) {
                Spacer(
                    Modifier.size(58.dp, 64.dp).drawBehind {
                        if (on > 0f) drawRoundRect(p.accent, cornerRadius = CornerRadius(S.small.toPx() * 1.2f), style = Stroke(2.4.dp.toPx() * on))
                    }.padding((4 * on).coerceAtLeast(0f).dp).clip(S.shapeSmall).drawBehind {
                        drawRect(p.card)
                        val b = small ?: return@drawBehind
                        val k = max(size.width / b.width, size.height / b.height)
                        val c = drawContext.canvas.nativeCanvas
                        c.save()
                        c.translate((size.width - b.width * k) / 2, (size.height - b.height * k) / 2)
                        c.scale(k, k)
                        skin.alpha = (255 * there).toInt()
                        c.drawBitmap(b, 0f, 0f, skin)
                        c.restore()
                    },
                )
                FitTxt(tr(x.fa, x.en), style = T.tiny, color = ink)
            }
        }
    }
    AnimatedVisibility(w.tone.look > 0, enter = M.growIn, exit = M.growOut) {
        // the slider keeps its value while it leaves
        var v by remember { mutableStateOf(w.tone.strength) }
        if (w.tone.look > 0) v = w.tone.strength
        Slide(v, { w.begin(); w.tint(w.tone.copy(strength = it)) }, Modifier.padding(horizontal = 14.dp), label = tr("شدت", "Strength"), onDone = w::end)
    }
}
