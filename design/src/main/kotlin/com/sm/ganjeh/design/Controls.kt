package com.sm.ganjeh.design

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

enum class BtnKind { MAIN, SOFT, PLAIN, DANGER }

/** A text button, 46 dp high. [busy] turns the icon into a running ring. */
@Composable
fun Btn(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: Icon? = null, kind: BtnKind = BtnKind.MAIN, enabled: Boolean = true, busy: Boolean = false) {
    val p = C
    Hands {
    val bg by flow(when (kind) { BtnKind.MAIN -> p.accent; BtnKind.SOFT -> p.soft; BtnKind.PLAIN -> p.soft.copy(alpha = 0f); BtnKind.DANGER -> p.danger })
    val fg = when (kind) { BtnKind.MAIN -> p.onAccent; BtnKind.SOFT -> p.onSoft; BtnKind.PLAIN -> p.accent; BtnKind.DANGER -> p.onDanger }
    Row(
        modifier.usable(enabled || busy).tap(S.pill, .04f, enabled && !busy, onClick = onClick).drawBehind { drawRoundRect(bg, cornerRadius = CornerRadius(size.height)) }
            .heightIn(min = 46.dp).padding(horizontal = 18.dp),
        Arrangement.Center, Alignment.CenterVertically,
    ) {
        AnimatedVisibility(icon != null || busy) {
            Row {
                if (busy) Ring(size = 20.dp, color = fg) else if (icon != null) Glyph(icon, size = 20.dp, color = fg)
                Spacer(Modifier.size(8.dp))
            }
        }
        FitTxt(text, style = T.strong, color = fg)
    }
    }
}

/** A round icon button, 44 dp touch area. */
@Composable
fun IconBtn(
    icon: Icon, label: String, modifier: Modifier = Modifier, size: Dp = S.rowIcon, active: Boolean = false, filled: Boolean = false, enabled: Boolean = true,
    color: Color? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit,
) {
    val p = C
    val bg by animateFloatAsState(if (active) 1f else 0f, M.slowFade, label = "")
    Box(
        modifier.usable(enabled).tap(S.pill, .1f, enabled, label, onLong = onLong, onClick = onClick).size(44.dp)
            .drawBehind { if (bg > 0f) drawCircle(p.soft, this.size.minDimension / 2 * (.7f + .3f * bg), alpha = bg) },
        Alignment.Center,
    ) { SwapIcon(icon, size, color ?: if (active) p.onSoft else p.dim, filled) }
}

/** The main action of a player or page: a filled round button. */
@Composable
fun BigBtn(icon: Icon, label: String, modifier: Modifier = Modifier, size: Dp = 60.dp, filled: Boolean = true, kind: BtnKind = BtnKind.MAIN, onClick: () -> Unit) {
    val p = C
    Box(
        modifier.tap(S.pill, .07f, label = label, onClick = onClick).size(size).background(if (kind == BtnKind.MAIN) p.accent else p.soft, S.shapePill),
        Alignment.Center,
    ) { SwapIcon(icon, size * .44f, if (kind == BtnKind.MAIN) p.onAccent else p.onSoft, filled) }
}

/** An icon that turns into another one with a small twist. */
@Composable
fun SwapIcon(icon: Icon, size: Dp = S.rowIcon, color: Color = C.dim, filled: Boolean = false, modifier: Modifier = Modifier) = AnimatedContent(
    icon, modifier, { (fadeIn(M.fade) + scaleIn(M.move(), .5f)).togetherWith(fadeOut(M.fade) + scaleOut(tween(100), .5f)).using(SizeTransform(false)) }, Alignment.Center, "",
) { Glyph(it, size = size, color = color, filled = filled) }

/** Text that gives way to a new one with a short upward move. */
@Composable
fun SwapText(text: String, modifier: Modifier = Modifier, style: TextStyle = T.body, color: Color = C.text, lines: Int = 1, ltr: Boolean = false) = AnimatedContent(
    text, modifier, { (fadeIn(M.slowFade) + slideInVertically(M.place) { it / 3 }).togetherWith(fadeOut(M.fade) + slideOutVertically(M.place) { -it / 3 }).using(SizeTransform(false)) }, contentAlignment = if (fromRight) androidx.compose.ui.AbsoluteAlignment.TopRight else Alignment.TopStart, label = "",
) { Txt(it, style = style, color = color, lines = lines, ltr = ltr) }

/** A number (or time) whose digits roll. Use it for digits and their signs only; words stand beside it as [Txt]. */
@Composable
fun Rolling(text: String, modifier: Modifier = Modifier, style: TextStyle = T.body, color: Color = C.text) = Hands { Row(modifier.clearAndSetSemantics { contentDescription = text }) {
    val n = text.length
    for (i in text.indices) key(n - i) {
        AnimatedContent(
            text[i], transitionSpec = {
                val up = targetState > initialState
                (slideInVertically(M.place) { if (up) it else -it } + fadeIn(M.fade)).togetherWith(slideOutVertically(M.place) { if (up) -it else it } + fadeOut(M.fade)).using(SizeTransform(true, { _, _ -> M.size }))
            }, label = "",
        ) { Txt(it.toString(), style = style, color = color) }
    }
} }

/** On / off. */
@Composable
fun Switch(on: Boolean, modifier: Modifier = Modifier, label: String? = null, onChange: ((Boolean) -> Unit)?) {
    val p = C
    val t by animateFloatAsState(if (on) 1f else 0f, M.move(), label = "")
    val track by flow(if (on) p.accent else p.line)
    val knob by flow(if (on) p.onAccent else if (p.dark) p.dim else p.raised)
    val m = if (onChange != null) modifier.tap(S.pill, .05f, label = label, role = Role.Switch) { onChange(!on) } else modifier
    Spacer(
        m.semantics { toggleableState = ToggleableState(on) }.size(46.dp, 28.dp).drawBehind {
            drawRoundRect(track, cornerRadius = CornerRadius(size.height))
            val r = size.height * (.32f + .07f * t.coerceIn(0f, 1f))
            // the knob is long while it travels
            val long = (1f - kotlin.math.abs(t * 2 - 1f)).coerceIn(0f, 1f) * r * .7f
            // "on" is where the reading goes to
            val x = size.height / 2 + (size.width - size.height) * if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) 1f - t else t
            drawRoundRect(knob, Offset(x - r - long / 2, size.height / 2 - r), Size(2 * r + long, 2 * r), CornerRadius(r))
        },
    )
}

/** The round selection mark of rows and tiles. */
@Composable
fun Check(on: Boolean, modifier: Modifier = Modifier, size: Dp = 24.dp, onPicture: Boolean = false) {
    val p = C
    val t by animateFloatAsState(if (on) 1f else 0f, M.move(), label = "")
    Spacer(modifier.size(size).semantics { toggleableState = ToggleableState(on) }.drawBehind { check(t, p, onPicture) })
}

/** The same mark for own drawings ([t] 0..1). */
fun androidx.compose.ui.graphics.drawscope.DrawScope.check(t: Float, p: Palette, onPicture: Boolean = true) {
    val r = size.minDimension / 2
    val a = t.coerceIn(0f, 1f)
    if (onPicture) drawCircle(Color.Black.copy(alpha = .28f * (1 - a)), r * .86f)
    drawCircle(if (onPicture) Color.White else p.faint, r * .86f, style = Stroke(r * .13f), alpha = (1 - a) * (if (onPicture) .9f else .5f))
    if (a > 0f) {
        drawCircle(p.accent, r * (.4f + .6f * t))
        val m = androidx.compose.ui.graphics.Path().apply {
            moveTo(r * .58f, r * 1.02f); lineTo(r * .9f, r * 1.32f); lineTo(r * 1.44f, r * .72f)
        }
        drawPath(m, p.onAccent, a, Stroke(r * .19f, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    }
}

/**
 * A slider. Drag anywhere on it; the bar grows under the finger. [onDone] when the finger leaves. [centre] = value the bar starts from
 * (0 for both-sided values such as light or contrast), it catches there lightly.
 */
@Composable
fun Slide(
    value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, range: ClosedFloatingPointRange<Float> = 0f..1f, centre: Float = range.start,
    label: String? = null, enabled: Boolean = true, onDone: () -> Unit = {},
) {
    val p = C
    var held by remember { mutableStateOf(false) }
    val grow by animateFloatAsState(if (held) 1f else 0f, M.touch(), label = "")
    val shown by animateFloatAsState(value, if (held) androidx.compose.animation.core.snap() else M.move(), label = "")
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val span = range.endInclusive - range.start
    Spacer(
        modifier.usable(enabled).fillMaxWidth().height(40.dp)
            .semantics {
                if (label != null) contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(value, range)
                setProgress { change(it.coerceIn(range)); done(); true }
            }
            .pointerInput(enabled, range) {
                if (!enabled) return@pointerInput
                val pad = 12.dp.toPx()
                fun at(x: Float): Float {
                    val v = range.start + ((x - pad) / (size.width - 2 * pad)).coerceIn(0f, 1f) * span
                    return if (centre != range.start && kotlin.math.abs(v - centre) < span * .02f) centre else v
                }
                awaitEachGesture {
                    val d = awaitFirstDown()
                    var s = awaitHorizontalTouchSlopOrCancellation(d.id) { c, _ -> c.consume() }
                    if (s != null) {
                        held = true
                        change(at(s.position.x))
                        horizontalDrag(s.id) { it.consume(); change(at(it.position.x)) }
                        held = false
                        done()
                    } else if (!currentEvent.changes.any { it.isConsumed }) { change(at(d.position.x)); done() }
                }
            }
            .drawBehind {
                val pad = 12.dp.toPx()
                val w = size.width - 2 * pad
                val y = size.height / 2
                val th = (5 + 5 * grow).dp.toPx()
                val x = pad + w * ((shown - range.start) / span).coerceIn(0f, 1f)
                val c = pad + w * ((centre - range.start) / span)
                drawLine(p.line, Offset(pad, y), Offset(pad + w, y), th, StrokeCap.Round)
                if (x != c) drawLine(p.accent, Offset(c, y), Offset(x, y), th, StrokeCap.Round)
                if (centre != range.start) drawCircle(p.faint, th * .3f, Offset(c, y))
                drawCircle(p.accent, (8 + 3 * grow).dp.toPx(), Offset(x, y))
                drawCircle(p.onAccent, (3 + 1.5f * grow).dp.toPx(), Offset(x, y))
            },
    )
}

/** Tabs or a choice of a few: a light slides under the chosen one. Scrolls sideways when it does not fit. */
@Composable
fun Tabs(items: List<String>, selected: Int, modifier: Modifier = Modifier, pad: PaddingValues = PaddingValues(horizontal = 12.dp), icons: List<Icon>? = null, onSelect: (Int) -> Unit) {
    val p = C
    val at = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val sc = rememberScrollState()
    val x = remember { Animatable(0f) }
    // 0 = no place known yet
    val w = remember { Animatable(0f) }
    // places are counted from where the reading starts, so a change of the language turns the light over together with the row
    val goal = at[selected]
    val rtl = fromRight
    val was = remember { booleanArrayOf(rtl) }
    LaunchedEffect(goal) {
        if (goal == null) return@LaunchedEffect
        val mid = goal.first + goal.second / 2
        val to = (mid - sc.viewportSize / 2).toInt().coerceIn(0, sc.maxValue.takeIf { it != Int.MAX_VALUE } ?: 0)
        // in another language the words are other words at once: the light stands under the right one with them
        if (w.value == 0f || was[0] != rtl) { was[0] = rtl; x.snapTo(goal.first); w.snapTo(goal.second); sc.scrollTo(to); return@LaunchedEffect }
        kotlinx.coroutines.coroutineScope {
            launch { x.animateTo(goal.first, M.settle()) }
            launch { w.animateTo(goal.second, M.settle()) }
            launch { sc.animateScrollTo(to, M.settle()) }
        }
    }
    Row(
        // what goes on at the sides fades out instead of being cut; avoid an offscreen pass when all tabs fit
        modifier.graphicsLayer {
            compositingStrategy = if (sc.maxValue > 0 && sc.maxValue != Int.MAX_VALUE) androidx.compose.ui.graphics.CompositingStrategy.Offscreen else androidx.compose.ui.graphics.CompositingStrategy.Auto
        }.drawWithContent {
            drawContent()
            val w = 28.dp.toPx()
            val a = (sc.value / w).coerceIn(0f, 1f)
            val z = ((sc.maxValue - sc.value) / w).coerceIn(0f, 1f)
            val l = if (rtl) z else a
            val r = if (rtl) a else z
            val mode = androidx.compose.ui.graphics.BlendMode.DstIn
            if (l > 0f && sc.maxValue != Int.MAX_VALUE) drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 1f - l), Color.Black), 0f, w), size = Size(w, size.height), blendMode = mode)
            if (r > 0f && sc.maxValue != Int.MAX_VALUE) drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Black.copy(alpha = 1f - r)), size.width - w, size.width), Offset(size.width - w, 0f), Size(w, size.height), blendMode = mode)
            // a small arrow says that there are more
            val g = 16.dp.toPx()
            if (sc.maxValue != Int.MAX_VALUE) for ((side, on) in arrayOf(-1 to l, 1 to r)) if (on > 0f) translate(if (side < 0) 0f else size.width - g, (size.height - g) / 2) {
                scale(g / 24f, Offset.Zero) { drawPath((if (side < 0) Ic.chevronLeft else Ic.chevronRight).path, p.dim, on, Stroke(2.4f, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)) }
            }
        }.horizontalScroll(sc).padding(pad).drawBehind {
            if (w.value > 0f) drawRoundRect(p.soft, Offset(if (rtl) size.width - x.value - w.value else x.value, size.height / 2 - 17.dp.toPx()), Size(w.value, 34.dp.toPx()), CornerRadius(17.dp.toPx()))
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { i, s ->
            val c by flow(if (i == selected) p.onSoft else p.dim)
            Row(
                Modifier.onGloballyPositioned { val a = it.positionInParent().x; val z = it.size.width.toFloat(); at[i] = (if (rtl) (it.parentLayoutCoordinates?.size?.width ?: 0) - a - z else a) to z }.tap(17.dp, .06f, role = Role.Tab, lit = false) { onSelect(i) }
                    .semantics { this.selected = i == selected }.height(44.dp).padding(horizontal = 14.dp),
                Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
            ) {
                icons?.getOrNull(i)?.let { Glyph(it, size = 18.dp, color = c) }
                Txt(s, style = T.strong, color = c)
            }
        }
    }
}

/** A chip that can be on or off, or just a small action. */
@Composable
fun Chip(text: String, modifier: Modifier = Modifier, on: Boolean = false, icon: Icon? = null, onClose: (() -> Unit)? = null, onClick: () -> Unit) {
    val p = C
    val bg by flow(if (on) p.soft else p.card)
    val ln by flow(if (on) p.soft else p.line)
    val fg by flow(if (on) p.onSoft else p.dim)
    Row(
        modifier.tap(S.small, .05f, onClick = onClick).clip(S.shapeSmall).drawBehind { drawRect(bg) }.border(1.dp, ln, S.shapeSmall).height(34.dp).padding(horizontal = 11.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        if (icon != null) Glyph(icon, size = 16.dp, color = fg)
        Txt(text, style = T.small.merge(fontWeight = T.strong.fontWeight), color = fg)
        if (onClose != null) Box(Modifier.tap(S.pill, label = tr("حذف", "Remove"), onClick = onClose)) { Glyph(Ic.close, size = 15.dp, color = fg) }
    }
}

/** A setting or action row: icon, name, second line, then a sign ([tail], [onward]) or a button ([end]) at the end of the reading. */
@Composable
fun Line(
    title: String, modifier: Modifier = Modifier, icon: Icon? = null, sub: String? = null, danger: Boolean = false, enabled: Boolean = true, pad: Dp = 20.dp, lines: Int = 1,
    end: (@Composable RowScope.() -> Unit)? = null, onLong: (() -> Unit)? = null,
    /** a file name or a path */
    ltr: Boolean = false,
    /** a picture in the place of the icon */
    lead: (@Composable () -> Unit)? = null, onward: Boolean = false, swapSub: Boolean = true, tail: (@Composable RowScope.() -> Unit)? = null, onClick: (() -> Unit)? = null,
) {
    val p = C
    HandRow(
        (if (onClick != null) modifier.usable(enabled).tap(0.dp, .012f, enabled, onLong = onLong, onClick = onClick) else modifier)
            .fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = pad, vertical = 5.dp),
        14.dp, hand = end,
    ) {
        if (lead != null) lead() else if (icon != null) Glyph(icon, color = if (danger) p.danger else p.dim)
        Column(Modifier.weight(1f)) {
            Txt(title, color = if (danger) p.danger else p.text, lines = lines, ltr = ltr)
            AnimatedVisibility(sub != null, enter = M.growIn, exit = M.growOut) {
                if (swapSub) SwapText(sub ?: "", style = T.small, color = p.dim) else Txt(sub ?: "", style = T.small, color = p.dim)
            }
        }
        tail?.invoke(this)
        if (onward) Onward()
    }
}

/** The head of a group inside a list. */
@Composable
fun Head(text: String, modifier: Modifier = Modifier, onward: Boolean = false, tail: (@Composable RowScope.() -> Unit)? = null, end: (@Composable RowScope.() -> Unit)? = null) = HandRow(
    modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = S.margin), 8.dp, hand = end,
) {
    Txt(text, Modifier.weight(1f), T.strong, C.dim)
    tail?.invoke(this)
    if (onward) Onward()
}

/** Progress as a thin bar; [value] < 0 = running without a known end. */
@Composable
fun Bar(value: Float, modifier: Modifier = Modifier, height: Dp = 4.dp, color: Color = C.accent, track: Color = C.line) {
    val v by animateFloatAsState(value.coerceIn(0f, 1f), M.settle(), label = "")
    val run = if (value < 0 && LocalOnScreen.current) rememberInfiniteTransition(label = "").animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing)), "") else null
    Spacer(
        modifier.fillMaxWidth().height(height).semantics { progressBarRangeInfo = if (value < 0) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(value, 0f..1f) }.drawBehind {
            val r = CornerRadius(size.height)
            drawRoundRect(track, cornerRadius = r)
            if (run != null) {
                val x = run.value * 1.4f - .4f
                val a = (x * size.width).coerceAtLeast(0f)
                drawRoundRect(color, Offset(a, 0f), Size((((x + .4f) * size.width).coerceAtMost(size.width) - a).coerceAtLeast(0f), size.height), r)
            } else if (v > 0f) drawRoundRect(color, size = Size((v * size.width).coerceAtLeast(size.height), size.height), cornerRadius = r)
        },
    )
}

/** Progress as a ring; [value] < 0 = running. */
@Composable
fun Ring(value: Float = -1f, modifier: Modifier = Modifier, size: Dp = 26.dp, color: Color = C.accent, track: Color = color.copy(alpha = .22f), width: Dp = 2.6.dp) {
    val v by animateFloatAsState(value.coerceIn(0f, 1f), M.settle(), label = "")
    val turn = if (value < 0 && LocalOnScreen.current) rememberInfiniteTransition(label = "").animateFloat(0f, 360f, infiniteRepeatable(tween(850, easing = LinearEasing)), "") else null
    Spacer(
        modifier.size(size).drawBehind {
            val s = Stroke(width.toPx(), cap = StrokeCap.Round)
            val i = s.width / 2
            val z = Size(this.size.width - s.width, this.size.height - s.width)
            drawArc(track, 0f, 360f, false, Offset(i, i), z, style = s)
            if (turn != null) drawArc(color, turn.value, 90f, false, Offset(i, i), z, style = s)
            else if (v > 0f) drawArc(color, -90f, 360f * v, false, Offset(i, i), z, style = s)
        },
    )
}

/** Three little bars that dance while [playing], and rest when not. Marks the playing song. */
@Composable
fun Dancing(playing: Boolean, modifier: Modifier = Modifier, color: Color = C.accent) {
    val on by animateFloatAsState(if (playing) 1f else 0f, M.slowFade, label = "")
    val t = if (playing && LocalOnScreen.current) rememberInfiniteTransition(label = "").animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), "") else null
    Spacer(
        modifier.size(16.dp).drawBehind {
            val w = size.width / 5
            for (i in 0..2) {
                val a = (t?.value ?: 0f) * 2 * Math.PI.toFloat()
                val h = size.height * (.25f + on * (.35f + .35f * kotlin.math.sin(a * (i + 1) + i * 2f)))
                drawRoundRect(color, Offset(w * 2 * i, size.height - h), Size(w, h), CornerRadius(w / 2))
            }
        },
    )
}

/** Loading: photo, film and song look out of the folder one after another. */
@Composable
fun Loading(modifier: Modifier = Modifier) {
    val t = if (LocalOnScreen.current) rememberInfiniteTransition(label = "").animateFloat(0f, 4f, infiniteRepeatable(tween(1300, easing = LinearEasing)), "") else null
    Box(modifier.fillMaxWidth().padding(40.dp), Alignment.Center) {
        Spacer(Modifier.size(44.dp).drawBehind { mark { i -> .3f + .7f * (.5f + .5f * kotlin.math.cos(((t?.value ?: 0f) - i * .8f) * (Math.PI.toFloat() / 2))) } })
    }
}

/** Nothing here: an icon in soft light, one short sentence, at most one action. */
@Composable
fun Empty(icon: Icon, text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    val p = C
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) { t.animateTo(1f, M.move()) }
    Column(
        modifier.fillMaxWidth().padding(32.dp).graphicsLayer { val v = t.value; alpha = v.coerceIn(0f, 1f); scaleX = .85f + .15f * v; scaleY = scaleX },
        Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(84.dp).drawBehind { drawRoundRect(p.soft, cornerRadius = CornerRadius(size.width * .3f)) }, Alignment.Center) { Glyph(icon, size = 36.dp, color = p.onSoft, stroke = 1.5f) }
        Txt(text, Modifier.widthIn(max = 300.dp), T.body, p.dim, 3, androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) Btn(action, onAction, kind = BtnKind.SOFT)
    }
}

/** Shimmer behind things that are being read. */
@Composable
fun Modifier.shimmer(shape: Dp = S.tile): Modifier {
    val p = C
    val t = if (LocalOnScreen.current) rememberInfiniteTransition(label = "").animateFloat(.35f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), "") else null
    return drawBehind { drawRoundRect(p.card, cornerRadius = CornerRadius(shape.toPx())); drawRoundRect(p.line, alpha = .5f * (t?.value ?: .6f), cornerRadius = CornerRadius(shape.toPx())) }
}
