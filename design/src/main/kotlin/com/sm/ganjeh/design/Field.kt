package com.sm.ganjeh.design

import androidx.compose.foundation.layout.Spacer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * The only text field of the app. The platform field inside gives caret, handles, magnifier, edit menu, undo, IME and RTL; this adds the
 * floating label, the ring, the clear button, the eye for secrets, the error line with a shake, and the disabled look.
 *
 * [lines] 1 = single line that scrolls sideways. [action] = the key at the corner of the keyboard and what it does. [focus] = take the
 * keyboard at once. [end] = more buttons at the right end (the main one).
 */
@Composable
fun Field(
    state: TextFieldState, label: String, modifier: Modifier = Modifier, icon: Icon? = null, lines: Int = 1, secret: Boolean = false, error: String? = null,
    enabled: Boolean = true, max: Int = Int.MAX_VALUE, type: KeyboardType = KeyboardType.Text, imeAction: ImeAction = ImeAction.Done, action: (() -> Unit)? = null,
    focus: Boolean = false, end: (@Composable RowScope.() -> Unit)? = null,
) {
    val p = C
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val has by remember(state) { derivedStateOf { state.text.isNotEmpty() } }
    val up by animateFloatAsState(if (focused || has) 1f else 0f, M.move(), label = "")
    val ring by animateFloatAsState(if (focused || error != null) 1f else 0f, M.move(), label = "")
    val ringColor by animateColorAsState(if (error != null) p.danger else if (focused) p.accent else p.line, M.color, label = "")
    val labelColor by animateColorAsState(if (error != null) p.danger else if (focused) p.accent else p.dim, M.color, label = "")
    val shake = remember { Animatable(0f) }
    LaunchedEffect(error) { if (error != null) { shake.snapTo(1f); shake.animateTo(0f, androidx.compose.animation.core.spring(.18f, 900f)) } }
    val req = remember { FocusRequester() }
    if (focus) LaunchedEffect(Unit) {
        // the handles of a selection stay where they were first drawn: a sheet must have arrived before
        if (state.selection.collapsed) androidx.compose.runtime.withFrameNanos { } else kotlinx.coroutines.delay(380)
        runCatching { req.requestFocus() }
    }
    var open by remember { mutableStateOf(false) }

    val deco: @Composable (@Composable () -> Unit) -> Unit = { inner ->
        // the caret and the text start at the right in Persian, the buttons keep their place there
        val tail = secret && has || has && enabled && (focused || lines == 1) || end != null
        val edge by androidx.compose.animation.core.animateDpAsState(if (tail) 0.dp else 10.dp, androidx.compose.animation.core.tween(180), label = "")
        HandRow(
            Modifier.drawBehind {
                val r = CornerRadius(S.small.toPx() * 1.3f)
                drawRoundRect(p.card, cornerRadius = r)
                val w = (1f + ring).dp.toPx()
                drawRoundRect(ringColor, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), r, Stroke(w))
            }.heightIn(min = 54.dp).padding(start = 14.dp, end = 4.dp),
            align = if (lines == 1) Alignment.CenterVertically else Alignment.Top,
            hand = {
                AnimatedVisibility(secret && has, enter = M.popIn, exit = M.popOut) {
                    IconBtn(if (open) Ic.eyeOff else Ic.eye, if (open) tr("پنهان کردن", "Hide") else tr("نمایش", "Show"), size = 19.dp) { open = !open }
                }
                AnimatedVisibility(has && enabled && (focused || lines == 1), enter = M.popIn, exit = M.popOut) {
                    IconBtn(Ic.close, tr("پاک کردن", "Clear"), size = 18.dp) { state.clearText(); runCatching { req.requestFocus() } }
                }
                end?.invoke(this)
            },
        ) {
            val rtl = fromRight
            if (rtl) Spacer(Modifier.width(edge))
            if (icon != null) Glyph(icon, Modifier.padding(end = 10.dp, top = if (lines == 1) 0.dp else 16.dp), 20.dp, labelColor)
            Box(Modifier.weight(1f).padding(vertical = 7.dp), if (lines == 1) Alignment.CenterStart else Alignment.TopStart) {
                Txt(
                    label,
                    Modifier.graphicsLayer {
                        transformOrigin = TransformOrigin(if (rtl) 1f else 0f, .5f)
                        scaleX = 1f - .24f * up; scaleY = scaleX
                        translationY = if (lines == 1) -12.dp.toPx() * up else 8.dp.toPx() * (1 - up) - 3.dp.toPx() * up
                    },
                    color = labelColor,
                )
                Box(Modifier.fillMaxWidth().padding(top = 16.dp), propagateMinConstraints = lines > 1) { inner() }
            }
        }
    }
    val m = Modifier.fillMaxWidth().focusRequester(req).semantics { contentDescription = label; if (error != null) error(error) }
    val style = T.body.merge(color = p.text, textAlign = if (fromRight) androidx.compose.ui.text.style.TextAlign.Right else androidx.compose.ui.text.style.TextAlign.Unspecified)
    val cut = if (max < Int.MAX_VALUE) InputTransformation.maxLength(max) else null
    val keys = KeyboardOptions(keyboardType = type, imeAction = if (lines == 1) imeAction else ImeAction.Default)
    val run = action?.let { f -> KeyboardActionHandler { _ -> f() } }
    Column(modifier.usable(enabled).offset { IntOffset((shake.value * 9.dp.toPx()).roundToInt(), 0) }) {
        CompositionLocalProvider(LocalTextSelectionColors provides TextSelectionColors(p.accent, p.accent.copy(alpha = .32f))) {
            if (secret) BasicSecureTextField(
                state, m, enabled, textStyle = style, inputTransformation = cut, keyboardOptions = keys.copy(keyboardType = KeyboardType.Password), onKeyboardAction = run,
                interactionSource = src, cursorBrush = SolidColor(p.accent), decorator = { deco(it) },
                textObfuscationMode = if (open) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
            ) else BasicTextField(
                state, m, enabled, inputTransformation = cut, textStyle = style, keyboardOptions = keys, onKeyboardAction = run,
                lineLimits = if (lines == 1) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(1, lines),
                interactionSource = src, cursorBrush = SolidColor(p.accent), decorator = { deco(it) },
            )
        }
        AnimatedVisibility(error != null, enter = M.growIn, exit = M.growOut) {
            var last by remember { mutableStateOf("") }
            if (error != null) last = error
            Txt(last, Modifier.padding(start = 14.dp, top = 4.dp), T.small, p.danger, 2)
        }
    }
}
