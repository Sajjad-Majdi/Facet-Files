package com.sm.ganjeh.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.max

/** Corner radii: the only ones of the app. */
object S {
    val tile = 6.dp
    val small = 10.dp
    val card = 16.dp
    val sheet = 26.dp
    val pill = 100.dp
    val margin = 16.dp
    val rowIcon = 22.dp
    val shapeTile = RoundedCornerShape(tile)
    val shapeSmall = RoundedCornerShape(small)
    val shapeCard = RoundedCornerShape(card)
    val shapeSheet = RoundedCornerShape(sheet)
    val shapePill = RoundedCornerShape(50)
}

/** A 24-grid line icon; parsed on first use. */
class Icon(private val d: String) {
    val path: Path by lazy(LazyThreadSafetyMode.NONE) { PathParser().parsePathString(d).toPath() }
}

/** Draws an icon. [fill] 0..1 animates the inside (heart, play …). Colour changes flow. */
@Composable
fun Glyph(icon: Icon, modifier: Modifier = Modifier, size: Dp = S.rowIcon, color: Color = C.dim, filled: Boolean = false, stroke: Float = 1.8f) {
    val c by animateColorAsState(color, M.color, label = "")
    val f by animateFloatAsState(if (filled) 1f else 0f, M.slowFade, label = "")
    Spacer(modifier.size(size).drawBehind { glyph(icon, c, f, stroke) })
}

/** The same for own drawings: fills the draw area. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.glyph(icon: Icon, color: Color, fill: Float = 0f, stroke: Float = 1.8f) {
    scale(size.minDimension / 24f, Offset.Zero) {
        if (fill > 0f) drawPath(icon.path, color, alpha = fill, style = Fill)
        drawPath(icon.path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** The press answer of the app: the thing gives way a little and light gathers under the finger. */
private class LightFactory(val color: Color, val radius: Dp, val give: Float, val lit: Boolean) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = LightNode(interactionSource, color, radius, give, lit)
    override fun equals(other: Any?) = other is LightFactory && other.color == color && other.radius == radius && other.give == give && other.lit == lit
    override fun hashCode() = color.hashCode() * 31 + radius.hashCode()
}

private class LightNode(val source: InteractionSource, val color: Color, val radius: Dp, val give: Float, val lit: Boolean) : Modifier.Node(), DrawModifierNode {
    private val press = Animatable(0f)
    private val focus = Animatable(0f)
    private var at = Offset.Zero
    private var path: Path? = null
    private var pathSize = Size.Zero

    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collect { i ->
                when (i) {
                    is PressInteraction.Press -> { at = i.pressPosition; launch { press.animateTo(1f, M.touch()) } }
                    // a quick tap still shows its light
                    is PressInteraction.Release, is PressInteraction.Cancel -> launch { if (press.value < .6f) press.animateTo(.8f, M.fade); press.animateTo(0f, M.move()) }
                    is FocusInteraction.Focus -> launch { focus.animateTo(1f, M.fade) }
                    is FocusInteraction.Unfocus -> launch { focus.animateTo(0f, M.fade) }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val p = press.value
        val f = focus.value
        if (p == 0f && f == 0f) { drawContent(); return }
        scale(1f - give * p) {
            this@draw.drawContent()
            val r = radius.toPx().coerceAtMost(size.minDimension / 2)
            if (path == null || pathSize != size) {
                path = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, CornerRadius(r))) }
                pathSize = size
            }
            if (lit && p > 0f) clipPath(path!!) {
                val a = p.coerceIn(0f, 1f)
                drawRect(color.copy(alpha = .06f * a))
                val rad = max(size.minDimension, 72.dp.toPx()) * (.6f + .5f * a)
                drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .26f * a), Color.Transparent), at, rad), rad, at)
            }
            if (f > 0f) drawPath(path!!, color.copy(alpha = f), style = Stroke(2.dp.toPx()))
        }
    }
}

/**
 * Makes something tappable with the press answer of the app. [radius] = its corners (for the light), [give] = how much it yields
 * (.03 for buttons, .012 for wide rows). [lit] = false: it only yields, for things that answer with a light of their own (tabs). [label] is read by TalkBack for things without text. Long press gives a small tick.
 */
fun Modifier.tap(
    radius: Dp = S.small,
    give: Float = .03f,
    enabled: Boolean = true,
    label: String? = null,
    role: Role? = Role.Button,
    onLong: (() -> Unit)? = null,
    onDouble: (() -> Unit)? = null,
    lit: Boolean = true,
    onClick: () -> Unit,
): Modifier = composed {
    val color = C.accent
    val light = remember(color, radius, give, lit) { LightFactory(color, radius, give, lit) }
    val src = remember { MutableInteractionSource() }
    val buzz = LocalHapticFeedback.current
    (if (label != null) semantics { contentDescription = label } else this).combinedClickable(
        src, light, enabled, null, role, null,
        onLong?.let { f -> { buzz.performHapticFeedback(HapticFeedbackType.LongPress); f() } }, onDouble, false, onClick,
    )
}

/** Fades and yields a thing that cannot be used now. */
@Composable
fun Modifier.usable(on: Boolean): Modifier {
    val a by animateFloatAsState(if (on) 1f else .38f, M.slowFade, label = "")
    return graphicsLayer { alpha = a }
}
