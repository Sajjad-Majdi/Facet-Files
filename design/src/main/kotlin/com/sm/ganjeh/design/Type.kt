@file:OptIn(ExperimentalTextApi::class)

package com.sm.ganjeh.design

import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/** The language of the UI. Set by the app; every text on screen follows at once. */
object Lang {
    var fa by mutableStateOf(true)
}

/** The text in the language of the UI. */
fun tr(fa: String, en: String): String = if (Lang.fa) fa else en

private fun face(w: Int) = Font(
    R.font.estedad, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.Setting("KSHD", 100f)),
)

val Estedad = FontFamily(face(400), face(500), face(600), face(800))

private fun style(size: Float, line: Float, w: Int) = TextStyle(
    fontFamily = Estedad, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(w), textDirection = TextDirection.Content,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

/** The only text styles of the app. */
object T {
    /** page titles are drawn by [PaneTitle]; this is for the largest plain text */
    val big = style(26f, 38f, 800)

    /** section heads, sheet titles, song title on the player */
    val head = style(18f, 28f, 800)

    /** names in rows, buttons */
    val body = style(15f, 23f, 500)

    /** the same, standing out */
    val strong = style(15f, 23f, 600)

    /** second lines */
    val small = style(12.5f, 19f, 500)

    /** labels under icons, marks on thumbs */
    val tiny = style(11f, 16f, 600)

    /** long reading: text files, lyrics, details */
    val read = style(15.5f, 27f, 400)
}

/** Text of the app: one line with an ellipsis unless [lines] says more. */
@Composable
fun Txt(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = T.body,
    color: Color = C.text,
    lines: Int = 1,
    align: TextAlign = TextAlign.Unspecified,
    /** a file name: cut in the middle. It reads in the direction of its own first letter, so the ending always comes last */
    middle: Boolean = false,
    /** paths, addresses: left to right whatever letters they begin with */
    ltr: Boolean = false,
) {
    // several lines end at a whole word: the cut of the system leaves half of a Persian word
    var cut by remember(text, lines) { mutableStateOf<String?>(null) }
    BasicText(
    cut ?: text, modifier,
    // names of every script start where the content starts
    style.merge(
        color = color, textDirection = if (ltr) TextDirection.Ltr else TextDirection.Content,
        textAlign = if (align != TextAlign.Unspecified) align else if (fromRight) TextAlign.Right else if (lines == 1) TextAlign.Left else align,
    ),
    onTextLayout = if (lines == 1 || lines > 4 || cut != null) null else { r ->
        if (r.hasVisualOverflow && r.lineCount == lines) {
            val end = r.getLineEnd(lines - 1, true).coerceAtMost(text.length)
            val at = text.lastIndexOf(' ', (end - 2).coerceAtLeast(0))
            if (at > r.getLineStart(lines - 1)) cut = text.substring(0, at).trimEnd(' ', '،', ',', '-', ':') + "…"
        }
    },
    overflow = if (middle && lines == 1) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis, maxLines = lines,
    )
}

/** A path whose pieces keep their order also when some of them are Persian. Show it with `ltr = true`. */
fun pathText(path: String) = path.replace("/", "/\u200E")

/** A file name inside of a longer text: it keeps its own direction, whatever stands around it. */
fun fileText(name: String) = "\u2068$name\u2069"

/** The short name of a folder for second lines; the root of a storage has a real name instead of "0". */
fun placeName(path: String): String {
    val p = path.trimEnd('/')
    if (p == "/storage/emulated/0" || p == "/sdcard") return tr("حافظه داخلی", "Internal storage")
    if (p.startsWith("/storage/") && p.indexOf('/', 9) < 0) return tr("کارت حافظه", "Memory card")
    return p.substringAfterLast('/')
}

/** Joins the pieces of a second line, the same way everywhere. Empty ones are left out. */
fun parts(vararg p: String?): String {
    val l = p.filter { !it.isNullOrEmpty() }
    if (l.size < 2) return l.firstOrNull() ?: ""
    // the line reads in the direction of the app, each piece in its own
    return l.joinToString(if (Lang.fa) "، " else " · ", if (Lang.fa) "\u200F" else "\u200E") { "\u2068$it\u2069" }
}

/** One line that shrinks down to [min] before it is cut. For buttons and labels in tight places. */
@Composable
fun FitTxt(text: String, modifier: Modifier = Modifier, style: TextStyle = T.body, color: Color = C.text, min: TextUnit = 9.sp) =
    BasicText(text, modifier, style.merge(color = color), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(min, style.fontSize, .5.sp))

/**
 * The signature of the app: a title whose Persian letters stretch (kashida) and spring back. It stretches when it arrives and
 * while [pull] (0..1, read while drawing) is above zero. Latin titles change their weight instead.
 */
@Composable
fun PaneTitle(title: String, modifier: Modifier = Modifier, size: Float = 27f, color: Color = C.text, pull: () -> Float = { 0f }) {
    val text = title
    val fromRight = fromRight
    val res = LocalContext.current.resources
    val px = with(LocalDensity.current) { size.sp.toPx() }
    val paint = remember(px) {
        TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = titleFace ?: res.getFont(R.font.estedad).also { titleFace = it }
            textSize = px
        }
    }
    val arrive = remember(text) { Animatable(1f) }
    LaunchedEffect(text) { arrive.animateTo(0f, androidx.compose.animation.core.spring(.58f, 300f)) }
    val rtl = remember(text) { text.any { it in '\u0600'..'\u06FF' } }
    val restW = remember(text, px, rtl) {
        paint.fontVariationSettings = "'wght' 800, 'KSHD' 100"
        kotlin.math.ceil(paint.measureText(text)).toInt()
    }
    var lastStep = remember(text, px) { Int.MIN_VALUE }
    var lastBoxW = remember(text, px) { -1f }
    var lastShown: CharSequence = remember(text, px) { text }
    var lastTextW = remember(text, px) { restW.toFloat() }
    Spacer(
        modifier
            .semantics { contentDescription = title; heading() }
            .layout { m, c ->
                val w = restW.coerceIn(c.minWidth, c.maxWidth)
                val h = (px * 1.62f).toInt().coerceIn(c.minHeight, c.maxHeight)
                val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(w, h))
                layout(w, h) { p.place(0, 0) }
            }
            .drawBehind {
                // steps of 4 keep the number of font variants small; layout never invalidates during arrival
                val step = ((arrive.value * .75f + pull()).coerceIn(-.1f, 1f) * 25).toInt()
                if (step != lastStep || lastBoxW != this.size.width) {
                    val s = step / 25f
                    paint.fontVariationSettings = if (rtl) "'wght' 800, 'KSHD' ${100 + (s.coerceAtLeast(0f) * 100).toInt()}" else "'wght' ${800 - (s * 420).toInt().coerceAtLeast(0)}, 'KSHD' 100"
                    val full = paint.measureText(text)
                    lastShown = if (full > this.size.width + 1) TextUtils.ellipsize(text, paint, this.size.width, TextUtils.TruncateAt.END) else text
                    lastTextW = if (lastShown === text) full else paint.measureText(lastShown, 0, lastShown.length)
                    lastStep = step
                    lastBoxW = this.size.width
                }
                paint.color = color.toArgb()
                val f = paint.fontMetrics
                drawIntoCanvas { it.nativeCanvas.drawText(lastShown, 0, lastShown.length, if (fromRight) this.size.width - lastTextW else 0f, this.size.height / 2 - (f.ascent + f.descent) / 2, paint) }
            },
    )
}

private var titleFace: Typeface? = null
