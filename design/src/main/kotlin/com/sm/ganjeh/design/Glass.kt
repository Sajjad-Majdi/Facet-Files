package com.sm.ganjeh.design

import android.os.Build
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/** The page content that glass bars look through. One per window layer. */
class Backdrop(val layer: GraphicsLayer) {
    var at by mutableStateOf(Offset.Zero)
    var bg by mutableStateOf(Color.Black)
}

val LocalBackdrop = compositionLocalOf<Backdrop?> { null }

@Composable
fun rememberBackdrop(): Backdrop {
    val l = rememberGraphicsLayer()
    return remember(l) { Backdrop(l) }
}

/**
 * Marks what lies behind the glass. Glass INSIDE of this content must get `LocalBackdrop provides null`: a layer that shows itself
 * recurses for ever and kills the process.
 */
fun Modifier.backdrop(b: Backdrop, bg: Color): Modifier = backdrop(b) { bg }

/** The same with a ground that moves. */
fun Modifier.backdrop(b: Backdrop, bg: () -> Color): Modifier = this
    .onGloballyPositioned { b.at = it.positionInRoot() }
    .drawWithContent {
        b.bg = bg()
        b.layer.record { this@drawWithContent.drawContent() }
        drawLayer(b.layer)
    }

private const val DOWN = 5f

/** A frosted glass surface with a light edge: blurred content behind, tinted in the colour of the pane. */
@Composable
fun Glass(modifier: Modifier = Modifier, shape: Shape = S.shapePill, lift: Dp = 10.dp, content: @Composable BoxScope.() -> Unit) {
    val p = C
    val back = LocalBackdrop.current
    val blurs = Build.VERSION.SDK_INT >= 31 && back != null
    val blur = rememberGraphicsLayer()
    var at by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier
            .shadow(lift, shape, ambientColor = p.scrim.copy(alpha = .5f), spotColor = p.scrim.copy(alpha = .8f))
            .clip(shape)
            .onGloballyPositioned { at = it.positionInRoot() }
            .drawBehind {
                if (blurs) {
                    val b = back!!
                    val pad = 24f
                    blur.record(size = IntSize(((size.width + 2 * pad) / DOWN).toInt() + 1, ((size.height + 2 * pad) / DOWN).toInt() + 1)) {
                        drawRect(b.bg)
                        scale(1f / DOWN, Offset.Zero) { translate(b.at.x - at.x + pad, b.at.y - at.y + pad) { drawLayer(b.layer) } }
                    }
                    blur.renderEffect = Soft
                    translate(-pad, -pad) { scale(DOWN, Offset.Zero) { drawLayer(blur) } }
                    drawRect(p.glass)
                } else drawRect(p.raised.copy(alpha = .94f))
            }
            .border(1.dp, p.edge, shape),
        content = content,
    )
}

private val Soft by lazy { BlurEffect(22f / DOWN * 2.2f, 22f / DOWN * 2.2f, TileMode.Clamp) }
