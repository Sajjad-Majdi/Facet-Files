package com.sm.ganjeh.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Content runs from the right in this place. */
val fromRight: Boolean @Composable get() = LocalLayoutDirection.current == LayoutDirection.Rtl

/** Names over several lines start where the content starts, whatever letters they have. */
val nameAlign: TextAlign @Composable get() = if (fromRight) TextAlign.Right else TextAlign.Left

/** Content runs in the direction of the language: Persian from the right, English from the left. This is the normal state of every window. */
@Composable
fun Reads(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLayoutDirection provides if (Lang.fa) LayoutDirection.Rtl else LayoutDirection.Ltr, content = content)

/** What a thumb works with at the bottom (dock, strips, selection bar, sheet buttons), players and everything that shows time: the same places in every language. */
@Composable
fun Hands(content: @Composable () -> Unit) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

/**
 * A row that ends with icons: [left] stands before the content, [hand] after it, all in the direction of the language. In Persian the icons
 * of headers and rows are therefore at the left; nothing stands between the right edge and a title or a picture.
 * [fixed] = a bar at the bottom: [left] stays at the left edge and [hand] at the right one in every language, the [modifier] sees left and right as they are.
 */
@Composable
fun HandRow(
    modifier: Modifier = Modifier, gap: Dp = 0.dp, align: Alignment.Vertical = Alignment.CenterVertically, left: (@Composable RowScope.() -> Unit)? = null,
    hand: (@Composable RowScope.() -> Unit)? = null, fixed: Boolean = false, content: @Composable RowScope.() -> Unit,
) {
    val row = @Composable {
        Row(modifier, Arrangement.spacedBy(gap), align) {
            left?.invoke(this)
            val outer = this
            Reads { with(outer) { Row(Modifier.weight(1f), Arrangement.spacedBy(gap), align, content) } }
            hand?.invoke(this)
        }
    }
    if (fixed) Hands(row) else Reads(row)
}

/** The way back: it stands before the title and points to where the page came from. */
@Composable
fun BackBtn(onClick: () -> Unit) = IconBtn(if (fromRight) Ic.arrowRight else Ic.arrowLeft, tr("بازگشت", "Back"), onClick = onClick)

/** The small arrow that says "this opens something". A sign, not a button: it stands at the end of the line and points onward. */
@Composable
fun Onward(modifier: Modifier = Modifier, size: Dp = 18.dp, color: Color = C.faint) = Glyph(if (fromRight) Ic.chevronLeft else Ic.chevronRight, modifier, size, color)
