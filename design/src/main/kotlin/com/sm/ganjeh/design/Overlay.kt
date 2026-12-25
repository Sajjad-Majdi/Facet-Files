package com.sm.ganjeh.design

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Where sheets, menus and full pages over everything are drawn. The root of every window has one [OverlayHost]. */
class Overlays {
    internal class Item(var content: @Composable () -> Unit)

    internal val items = mutableStateListOf<Item>()
}

val LocalOverlays = compositionLocalOf<Overlays> { error("no OverlayHost") }

@Composable
fun OverlayHost(content: @Composable () -> Unit) {
    val o = remember { Overlays() }
    CompositionLocalProvider(LocalOverlays provides o) {
        Box(Modifier.fillMaxSize()) {
            content()
            for (i in o.items) key(i) { i.content() }
        }
    }
}

/** Draws [content] above everything of this window (dock too), with the colours of the caller; content runs in the direction of the language again, also when a button opened it. */
@Composable
fun Over(content: @Composable () -> Unit) {
    val host = LocalOverlays.current
    val locals = currentCompositionLocalContext
    val now by rememberUpdatedState(content)
    val here by rememberUpdatedState(locals)
    DisposableEffect(host) {
        val i = Overlays.Item { CompositionLocalProvider(here) { Reads { now() } } }
        host.items.add(i)
        onDispose { host.items.remove(i) }
    }
}

/** Lets content of a sheet or menu close it with its motion: `LocalClose.current()`. */
val LocalClose = compositionLocalOf<() -> Unit> { {} }

/**
 * A sheet that rises from the bottom and follows the finger down. Put it in the tree while it is wanted: `if (open) Sheet({ open = false }) { … }`;
 * [onClose] is called when it has left. The content scrolls by itself unless [scroll] is false (then give lists a weight).
 */
@Composable
fun Sheet(onClose: () -> Unit, title: String? = null, scroll: Boolean = true, actions: (@Composable () -> Unit)? = null, /** a word at the end of the title line */ tail: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = Over {
    val y = remember { Animatable(1f) }
    var h by remember { mutableFloatStateOf(1f) }
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(onClose)
    var leaving by remember { mutableStateOf(false) }
    fun leave(v: Float = 0f) {
        if (leaving) return
        leaving = true
        scope.launch { y.animateTo(1f, M.settle(), v / h); done() }
    }
    fun settle(v: Float) { if (leaving) return; if (v > 1200 || y.value > .35f && v > -400) leave(v) else scope.launch { y.animateTo(0f, M.move(), v / h) } }
    LaunchedEffect(Unit) { y.animateTo(0f, M.settle()) }
    BackHandler { leave() }
    val nested = remember {
        object : NestedScrollConnection {
            fun drag(d: Float): Float {
                // on its way out nothing may stop it: it would stay for ever
                if (leaving) return 0f
                val n = (y.value + d / h).coerceAtLeast(0f)
                val used = (n - y.value) * h
                if (used != 0f) scope.launch(start = CoroutineStart.UNDISPATCHED) { y.snapTo(n) }
                return used
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource) =
                if (available.y < 0 && y.value > 0f && !leaving) Offset(0f, drag(available.y)) else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
                if (available.y > 0 && source == NestedScrollSource.UserInput && !leaving) Offset(0f, drag(available.y)) else Offset.Zero

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (y.value <= 0f || leaving) return Velocity.Zero
                settle(available.y)
                return available
            }
        }
    }
    val p = C
    Sides(p.scrim.compositeOver(p.bg))
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind { drawRect(p.scrim, alpha = (1f - y.value).coerceIn(0f, 1f)) }
            .pointerInput(Unit) { detectTapGestures { leave() } }
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(8.dp),
        Alignment.BottomCenter,
    ) {
        CompositionLocalProvider(LocalClose provides { leave() }) {
            Column(
                Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .onSizeChanged { h = it.height + 60f }
                    .graphicsLayer { translationY = y.value * (h + 80) }
                    .shadow(24.dp, S.shapeSheet, ambientColor = p.scrim, spotColor = p.scrim)
                    .clip(S.shapeSheet)
                    .background(p.raised)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .nestedScroll(nested)
                    .draggable(rememberDraggableState { nested.drag(it) }, Orientation.Vertical, enabled = !leaving, onDragStopped = { settle(it) }),
            ) {
                Spacer(
                    Modifier.align(Alignment.CenterHorizontally).padding(top = 9.dp, bottom = 5.dp).size(34.dp, 4.dp).drawBehind {
                        drawRoundRect(p.line, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height))
                    },
                )
                if (title != null) HandRow(Modifier.padding(start = 20.dp, end = if (actions != null) 10.dp else 20.dp).heightIn(min = 40.dp), hand = actions?.let { a -> { a() } }) {
                    Txt(title, Modifier.weight(1f), T.head, lines = 2, align = if (fromRight) TextAlign.Right else TextAlign.Left)
                    tail?.invoke()
                }
                Column(
                    (if (scroll) Modifier.weight(1f, false).verticalScroll(rememberScrollState()) else Modifier.weight(1f, false)).padding(bottom = 12.dp),
                    content = content,
                )
            }
        }
    }
}

/** A question with one action on the right. Only for things that cannot be undone. */
@Composable
fun Ask(title: String, action: String, onClose: () -> Unit, danger: Boolean = true, text: String? = null, onYes: () -> Unit) = Sheet(onClose, title) {
    if (text != null) Txt(text, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), T.body, C.dim, lines = 6)
    Buttons {
        Btn(tr("انصراف", "Cancel"), LocalClose.current, Modifier.weight(1f), kind = BtnKind.SOFT)
        val close = LocalClose.current
        Btn(action, { onYes(); close() }, Modifier.weight(1f), kind = if (danger) BtnKind.DANGER else BtnKind.MAIN)
    }
}

/** The button row at the end of a sheet: the main one goes last (right). [field] = a text field stands right above: the handles of its selection need room. */
@Composable
fun Buttons(modifier: Modifier = Modifier, field: Boolean = false, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    Hands { Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = if (field) 30.dp else 14.dp, bottom = 4.dp), Arrangement.spacedBy(10.dp), content = content) }

/** One entry of a menu. */
class Entry(val text: String, val icon: Icon? = null, val checked: Boolean = false, val danger: Boolean = false, /** the filled one of a selection bar */ val main: Boolean = false, /** a line above it: not one of the harmless ones */ val apart: Boolean = false, /** it cannot be taken back: a bar of it and one safe answer shows them as [SafeOrWipe] */ val wipe: Boolean = false, val onClick: () -> Unit)

/** An icon button that opens a menu growing out of it. A second tap (or a tap anywhere) closes it. */
@Composable
fun MenuButton(icon: Icon, label: String, modifier: Modifier = Modifier, entries: () -> List<Entry>) {
    var open by remember { mutableStateOf(false) }
    var at by remember { mutableStateOf(Rect.Zero) }
    IconBtn(icon, label, modifier.onGloballyPositioned { at = it.boundsInRoot() }, active = open) { open = !open }
    if (open) Menu(at, { open = false }, entries)
}

/** A menu that grows from [from] (bounds in the root), below it or above it, whichever has room. */
@Composable
fun Menu(from: Rect, onClose: () -> Unit, entries: () -> List<Entry>) = Over {
    val t = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val list = remember { entries() }
    val done by rememberUpdatedState(onClose)
    var leaving by remember { mutableStateOf(false) }
    fun leave(then: (() -> Unit)? = null) { if (leaving) return; leaving = true; then?.invoke(); scope.launch { t.animateTo(0f, M.fade); done() } }
    LaunchedEffect(Unit) { t.animateTo(1f, M.move()) }
    BackHandler { leave() }
    val p = C
    val gap = with(LocalDensity.current) { 6.dp.toPx() }
    val side = with(LocalDensity.current) { 8.dp.toPx() }
    var origin by remember { mutableStateOf(TransformOrigin(1f, 0f)) }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { leave() } }) {
        Column(
            Modifier
                .layout { m, c ->
                    val pl = m.measure(c.copy(minWidth = 0, minHeight = 0, maxHeight = (c.maxHeight * .7f).toInt()))
                    val right = from.center.x > c.maxWidth / 2
                    val x = (if (right) from.right - pl.width else from.left).coerceIn(side, (c.maxWidth - pl.width - side).coerceAtLeast(side))
                    val below = from.bottom + gap + pl.height < c.maxHeight - side * 6
                    val y = if (below) from.bottom + gap else (from.top - gap - pl.height).coerceAtLeast(side)
                    origin = TransformOrigin(((from.center.x - x) / pl.width).coerceIn(0f, 1f), if (below) 0f else 1f)
                    layout(c.maxWidth, c.maxHeight) { pl.place(x.roundToInt(), y.roundToInt()) }
                }
                .graphicsLayer {
                    val v = t.value
                    alpha = (v * 1.6f).coerceIn(0f, 1f); scaleX = .7f + .3f * v; scaleY = .7f + .3f * v; transformOrigin = origin
                }
                .shadow(18.dp, S.shapeCard, ambientColor = p.scrim, spotColor = p.scrim)
                .clip(S.shapeCard)
                .background(p.raised)
                .widthIn(min = 180.dp, max = 290.dp)
                .width(IntrinsicSize.Max)
                .verticalScroll(rememberScrollState())
                .padding(6.dp),
        ) {
            for (e in list) { if (e.apart) Spacer(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp).height(1.dp).background(p.line)); Row(
                Modifier.fillMaxWidth().tap(S.small, .02f) { leave(e.onClick) }.padding(horizontal = 12.dp).height(44.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                val col = if (e.danger) p.danger else if (e.checked) p.accent else p.text
                if (e.icon != null) Glyph(e.icon, size = 20.dp, color = if (e.danger || e.checked) col else p.dim)
                Txt(e.text, Modifier.weight(1f), if (e.checked) T.strong else T.body, col)
                if (e.checked) Glyph(Ic.check, size = 18.dp, color = p.accent)
            } }
        }
    }
}
