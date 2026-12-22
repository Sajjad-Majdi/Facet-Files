package com.sm.ganjeh.music

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.LocalOnScreen
import com.sm.ganjeh.design.S
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The part of the room that the round cover takes; the petals of light stand around it. */
private const val FACE = .8f

/** Degrees in a second: calm enough to look at the picture while it turns. */
private const val PACE = 18f
private const val PETALS = 8

/** How far the cover has turned, and how awake it is (0 = the music rests, 1 = it plays). */
internal class Spin {
    var angle by mutableFloatStateOf(0f)
    var life by mutableFloatStateOf(0f)

    /** slow breath of the light, -1..1 */
    var breath by mutableFloatStateOf(0f)
}

/** It gathers speed when the music starts and runs out when it stops. */
@Composable
internal fun rememberSpin(on: Boolean): Spin {
    val s = remember { Spin() }
    val seen = LocalOnScreen.current
    LaunchedEffect(on, seen) {
        if (!seen) return@LaunchedEffect
        val goal = if (on) 1f else 0f
        var t = withFrameNanos { it }
        while (on || s.life > .004f) {
            // about 60 pictures a second are enough, also on a faster screen
            delay(9)
            withFrameNanos {
                val d = ((it - t) / 1e9f).coerceAtMost(.1f)
                t = it
                s.life += (goal - s.life) * (d * 2.8f).coerceAtMost(1f)
                s.angle = (s.angle + PACE * s.life * d) % 360f
                s.breath = sin(it / 1e9 % 3.6 / 3.6 * 2 * PI).toFloat()
            }
        }
        s.life = 0f
    }
    return s
}

/**
 * The cover as a turning disc in petals of light, in the colours of the cover. [full] 1 = only the round cover (disc in the dock, small one
 * beside the words), 0 = the whole. The layers only turn and grow: nothing is drawn again while it plays.
 */
@Composable
internal fun Record(spin: Spin, full: () -> Float, cover: @Composable () -> Unit) {
    val p = C
    // the outer ones are the same light, only thinner: mixed with the page they would turn grey
    val near = if (p.dark) p.accent else lerp(p.accent, p.glow.copy(alpha = 1f), .25f)
    val mid = near.copy(alpha = .42f)
    val far = near.copy(alpha = .24f)
    Box(Modifier.fillMaxSize()) {
        // they turn against each other, so the pattern never stands still. Each turn is a whole number of petals when the angle starts again
        Petals(spin, full, .5f, .05f, far, -.5f, .035f)
        Petals(spin, full, .475f, .045f, mid, .75f, .025f)
        Petals(spin, full, .447f, .03f, near, -1f, .012f)
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val k = lerp(FACE, 1f, full())
                scaleX = k; scaleY = k
                rotationZ = spin.angle
                clip = true
                shape = S.shapePill
                shadowElevation = 10.dp.toPx() * (1f - full())
                ambientShadowColor = p.scrim; spotShadowColor = p.scrim
            },
        ) { cover() }
    }
}

/** One flower of light: [out] = how far its tips reach, [deep] = how deep the valleys are, both in parts of the room. */
@Composable
private fun Petals(spin: Spin, full: () -> Float, out: Float, deep: Float, color: Color, turn: Float, swell: Float) {
    Spacer(
        Modifier.fillMaxSize().graphicsLayer {
            val f = full()
            // at rest they draw back behind the cover, only their tips are left
            val k = lerp(.93f, 1f - swell + swell * spin.breath, spin.life) * lerp(1f, .8f, f)
            scaleX = k; scaleY = k
            rotationZ = spin.angle * turn
            alpha = lerp(.6f, 1f, spin.life) * (1f - f)
        }.drawWithCache {
            val c = Offset(size.width / 2, size.height / 2)
            val s = size.width
            val path = Path()
            val n = 240
            for (i in 0..n) {
                val a = i * 2 * PI / n
                val r = s * (out - deep / 2 + deep / 2 * cos(a * PETALS))
                val x = c.x + (r * cos(a)).toFloat()
                val y = c.y + (r * sin(a)).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            val light = Brush.linearGradient(listOf(lerp(color, Color.White.copy(alpha = color.alpha), .22f), color), Offset(s * .15f, s * .1f), Offset(s * .85f, s * .9f))
            onDrawBehind { drawPath(path, light) }
        },
    )
}
