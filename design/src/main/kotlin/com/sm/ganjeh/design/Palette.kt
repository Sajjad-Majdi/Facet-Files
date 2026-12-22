package com.sm.ganjeh.design

import android.graphics.Bitmap
import androidx.compose.animation.core.animate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.sm.ganjeh.core.Kind
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** The four coloured panes. */
object Pane {
    const val FILES = 0
    const val GALLERY = 1
    const val MUSIC = 2
    const val VIDEO = 3
    val hues = floatArrayOf(72f, 163f, 14f, 262f)
}

/** The one-colour choices of the settings page. */
val oneHues = floatArrayOf(72f, 163f, 14f, 262f, 305f, 205f)

private fun gamma(x: Double) = if (x <= .0031308) 12.92 * x else 1.055 * x.pow(1 / 2.4) - .055
private fun linear(x: Double) = if (x <= .04045) x / 12.92 else ((x + .055) / 1.055).pow(2.4)

/** A colour from lightness 0..1, chroma 0...3 and hue in degrees (OKLCH); chroma is lowered until it fits the screen. */
fun oklch(l: Float, c: Float, hue: Float, alpha: Float = 1f): Color {
    val h = Math.toRadians(hue.toDouble())
    var k = c.toDouble()
    while (true) {
        val a = k * cos(h)
        val b = k * sin(h)
        val l1 = (l + .3963377774 * a + .2158037573 * b).pow(3)
        val m1 = (l - .1055613458 * a - .0638541728 * b).pow(3)
        val s1 = (l - .0894841775 * a - 1.2914855480 * b).pow(3)
        val r = 4.0767416621 * l1 - 3.3077115913 * m1 + .2309699292 * s1
        val g = -1.2684380046 * l1 + 2.6097574011 * m1 - .3413193965 * s1
        val u = -.0041960863 * l1 - .7034186147 * m1 + 1.7076147010 * s1
        if (k <= .002 || r in -.001..1.001 && g in -.001..1.001 && u in -.001..1.001) {
            return Color(
                gamma(r.coerceIn(0.0, 1.0)).toFloat(), gamma(g.coerceIn(0.0, 1.0)).toFloat(), gamma(u.coerceIn(0.0, 1.0)).toFloat(), alpha,
            )
        }
        k *= .94
    }
}

/** Every colour of a screen, made from one hue. */
@Immutable
class Palette(
    val hue: Float,
    val dark: Boolean,
    /** page */
    val bg: Color,
    /** a group that stands apart */
    val card: Color,
    /** sheets, menus, fields, pressed cards */
    val raised: Color,
    val line: Color,
    val text: Color,
    /** second line, icons at rest */
    val dim: Color,
    /** third level: placeholders, disabled */
    val faint: Color,
    /** the lamp: primary buttons, active things, progress */
    val accent: Color,
    val onAccent: Color,
    /** selected backgrounds, secondary buttons */
    val soft: Color,
    val onSoft: Color,
    /** tint over the blurred content of glass bars */
    val glass: Color,
    val edge: Color,
    /** the light that falls through the pane behind titles */
    val glow: Color,
    val danger: Color,
    val onDanger: Color,
    val scrim: Color,
) {
    /** The colour of a file type, in the tone of this theme. */
    fun of(k: Kind): Color {
        val h = when (k) {
            Kind.FOLDER -> hue
            Kind.IMAGE -> 163f
            Kind.VIDEO -> 262f
            Kind.AUDIO -> 14f
            Kind.DOC -> 240f
            Kind.PDF -> 28f
            Kind.TEXT, Kind.SUBTITLE -> 205f
            Kind.ZIP -> 95f
            Kind.APK -> 140f
            Kind.OTHER -> return dim
        }
        return tone(h)
    }

    /** A clear mark in any hue that sits well on this theme. */
    fun tone(h: Float) = if (dark) oklch(.78f, .13f, h) else oklch(.55f, .14f, h)

    companion object {
        /** [strength] 0..1 scales the chroma (covers without colour give almost none). */
        fun of(hue: Float, dark: Boolean, strength: Float = 1f): Palette {
            val s = strength
            fun t(l: Float, c: Float) = oklch(l, c * s, hue)
            // yellow needs a lighter lamp than blue to look equally strong
            val warm = (cos(Math.toRadians((hue - 85).toDouble())).toFloat()).coerceAtLeast(0f)
            return if (dark) Palette(
                hue, true, bg = t(.195f, .032f), card = t(.245f, .038f), raised = t(.29f, .044f), line = t(.36f, .045f),
                text = t(.955f, .018f), dim = t(.76f, .04f), faint = t(.61f, .042f), accent = t(.79f + .05f * warm, .145f), onAccent = t(.2f, .06f),
                soft = t(.35f, .075f), onSoft = t(.92f, .055f), glass = t(.25f, .045f).copy(alpha = .78f), edge = t(.9f, .05f).copy(alpha = .16f),
                glow = t(.62f, .16f).copy(alpha = .34f), danger = oklch(.74f, .15f, 25f), onDanger = oklch(.2f, .06f, 25f), scrim = t(.1f, .02f).copy(alpha = .62f),
            ) else Palette(
                hue, false, bg = t(.955f, .02f), card = t(.978f, .012f), raised = t(.985f, .01f), line = t(.87f, .035f),
                text = t(.25f, .045f), dim = t(.46f, .05f), faint = t(.56f, .05f), accent = t(.51f + .01f * warm, .14f), onAccent = t(.985f, .012f),
                soft = t(.868f, .075f), onSoft = t(.31f, .085f), glass = t(.965f, .022f).copy(alpha = .8f), edge = t(1f, .0f).copy(alpha = .7f),
                glow = t(.8f, .15f).copy(alpha = .42f), danger = oklch(.54f, .19f, 25f), onDanger = oklch(.985f, .01f, 25f), scrim = t(.3f, .04f).copy(alpha = .42f),
            )
        }

        fun mix(a: Palette, b: Palette, t: Float): Palette {
            if (t <= 0f) return a
            if (t >= 1f) return b
            fun m(x: Color, y: Color) = lerp(x, y, t)
            return Palette(
                if (t < .5f) a.hue else b.hue, if (t < .5f) a.dark else b.dark, m(a.bg, b.bg), m(a.card, b.card), m(a.raised, b.raised), m(a.line, b.line),
                m(a.text, b.text), m(a.dim, b.dim), m(a.faint, b.faint), m(a.accent, b.accent), m(a.onAccent, b.onAccent), m(a.soft, b.soft), m(a.onSoft, b.onSoft),
                m(a.glass, b.glass), m(a.edge, b.edge), m(a.glow, b.glow), m(a.danger, b.danger), m(a.onDanger, b.onDanger), m(a.scrim, b.scrim),
            )
        }

        /** The palette of a cover picture: its strongest colour, or a calm neutral when it has none. Call off the main thread. */
        fun of(b: Bitmap, dark: Boolean): Palette {
            val small = Bitmap.createScaledBitmap(if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b, 24, 24, true)
            val px = IntArray(576)
            small.getPixels(px, 0, 24, 0, 0, 24, 24)
            val sumA = DoubleArray(18)
            val sumB = DoubleArray(18)
            val w = DoubleArray(18)
            var all = 0.0
            for (p in px) {
                val r = linear((p shr 16 and 255) / 255.0)
                val g = linear((p shr 8 and 255) / 255.0)
                val u = linear((p and 255) / 255.0)
                val l = cbrt(.4122214708 * r + .5363325363 * g + .0514459929 * u)
                val m = cbrt(.2119034982 * r + .6806995451 * g + .1073969566 * u)
                val s = cbrt(.0883024619 * r + .2817188376 * g + .6299787005 * u)
                val a = 1.9779984951 * l - 2.4285922050 * m + .4505937099 * s
                val o = .0259040371 * l + .7827717662 * m - .8086757660 * s
                val c = sqrt(a * a + o * o)
                all += c
                if (c < .02) continue
                val i = (((Math.toDegrees(atan2(o, a)) + 360) % 360) / 20).toInt().coerceIn(0, 17)
                sumA[i] += a * c
                sumB[i] += o * c
                w[i] += c * c
            }
            val i = w.indices.maxBy { w[it] + .5 * (w[(it + 1) % 18] + w[(it + 17) % 18]) }
            if (w[i] == 0.0) return of(262f, dark, .12f)
            val hue = ((Math.toDegrees(atan2(sumB[i], sumA[i])) + 360) % 360).toFloat()
            return of(hue, dark, (all / 576 / .06).toFloat().coerceIn(.3f, 1f))
        }
    }
}

val LocalPalette = compositionLocalOf { Palette.of(Pane.hues[0], true) }

/** The colours of the place this is drawn in. */
val C: Palette
    @Composable @ReadOnlyComposable get() = LocalPalette.current

/** [target] as it looks at this moment: a change (theme, cover) flows instead of jumping. */
@Composable
fun flowing(target: Palette): Palette {
    var shown by remember { mutableStateOf(target) }
    LaunchedEffect(target) {
        val from = shown
        if (from !== target) animate(0f, 1f, animationSpec = M.tone) { t, _ -> shown = Palette.mix(from, target, t) }
    }
    return shown
}

/** Gives [content] the colours of [target]; a change flows. */
@Composable
fun Tint(target: Palette, content: @Composable () -> Unit) = CompositionLocalProvider(LocalPalette provides flowing(target), content = content)

/**
 * The colour of a thing that changes by itself (chosen, pressed, on). While the whole palette moves (theme, cover, another pane) it goes along
 * at once: a second motion after the first one would leave it behind in the old colours.
 */
@Composable
fun flow(target: Color): State<Color> {
    val p = C
    val a = remember { androidx.compose.animation.Animatable(target) }
    val world = remember { arrayOf(p) }
    LaunchedEffect(target, p) {
        if (world[0] !== p) { world[0] = p; a.snapTo(target) } else if (a.targetValue != target) a.animateTo(target, M.color)
    }
    return a.asState()
}
