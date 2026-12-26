package com.sm.ganjeh.design

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.AnimatedVisibility
import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What the running page tells the frame around it (dock, selection bar), and what the frame tells the page. */
@Stable
class Shell {
    /** 0 = full dock, 1 = slim. Moves with the scrolling of the page. */
    var slim by mutableFloatStateOf(0f)

    /** Room the floating bars take at the bottom (dock, tray, strips, system bar). Lists end above it. */
    var bottom by mutableStateOf(0.dp)

    /** While set, the dock is the selection bar. */
    var selection by mutableStateOf<SelectionUi?>(null)

    /** The folder on screen, where the tray can be put down; null = none. Set by the pane while it is the active one, emptied when the pane changes. */
    var folder by mutableStateOf<String?>(null)

    /** The active pane icon was tapped again: the page scrolls to its top. */
    var toTop by mutableIntStateOf(0)

    /** Pages that need the whole screen (viewer, now playing) hide the dock. */
    var hidden by mutableIntStateOf(0)
}

val LocalShell = compositionLocalOf { Shell() }

/** [main] = up to four icon actions, the most important LAST (right end) or the one with [Entry.main]; [more] = the rest in a menu. [whole] = everything is chosen; [onAll] = choose everything, or nothing again. */
@Stable
class SelectionUi(val count: Int, val onClose: () -> Unit, val main: List<Entry>, val whole: Boolean = false, val onAll: (() -> Unit)? = null, val more: () -> List<Entry>)

/** Hides the dock while this is on screen. */
@Composable
fun NoDock() {
    val s = LocalShell.current
    DisposableEffect(s) { s.hidden++; onDispose { s.hidden-- } }
}

/** What is selected on a page; keys are paths or ids. */
@Stable
class Selection<K : Any> {
    private val m = SnapshotStateMap<K, Unit>()

    /** Goes up with every change: the same count can be other things. */
    var rev by mutableIntStateOf(0)
        private set
    val count get() = m.size
    val active get() = m.size > 0
    operator fun contains(k: K) = m.containsKey(k)
    fun toggle(k: K) { rev++; if (m.remove(k) == null) m[k] = Unit }
    fun set(k: K, on: Boolean) { rev++; if (on) m[k] = Unit else m.remove(k) }
    fun setAll(l: Collection<K>) { rev++; m.clear(); m.putAll(l.map { it to Unit }) }
    fun addAll(l: Collection<K>) { rev++; m.putAll(l.map { it to Unit }) }
    fun removeAll(l: Collection<K>) { rev++; l.forEach { m.remove(it) } }
    fun clear() { rev++; m.clear() }
    fun toSet(): Set<K> = m.keys.toSet()

    /** Drops what no longer exists. */
    fun keep(alive: Collection<K>) { if (m.size > 0) { val s = alive as? Set<K> ?: alive.toHashSet(); m.keys.toList().forEach { if (it !in s) { rev++; m.remove(it) } } } }
}

/** Turns the dock into the selection bar, and the head of the [Page] into the count, while [sel] holds something. Back clears it. [all] = every key of the list: gives the head its "select all". */
@Composable
fun <K : Any> SelectionBar(sel: Selection<K>, main: () -> List<Entry>, more: () -> List<Entry> = { emptyList() }, all: (() -> Collection<K>)? = null) {
    val shell = LocalShell.current
    val n = sel.count
    BackHandler(n > 0) { sel.clear() }
    val m by rememberUpdatedState(main)
    val e by rememberUpdatedState(more)
    val a by rememberUpdatedState(all)
    val ui = remember { mutableStateOf<SelectionUi?>(null) }
    LaunchedEffect(n) {
        val new = if (n > 0) SelectionUi(n, sel::clear, m(), a?.invoke()?.size == n, if (a == null) null else ({ a?.invoke()?.let { l -> if (sel.count >= l.size) sel.clear() else sel.setAll(l) } })) { e() } else null
        if (new != null || shell.selection === ui.value) shell.selection = new
        ui.value = new
    }
    DisposableEffect(shell) { onDispose { if (shell.selection === ui.value) shell.selection = null } }
}

/** Short messages above the dock, with one action (usually undo). The newest replaces the one before. */
object Toaster {
    class Msg(val text: String, val action: String?, val danger: Boolean, val onAction: () -> Unit)

    var now by mutableStateOf<Msg?>(null)
        private set

    fun show(text: String, action: String? = null, danger: Boolean = false, onAction: () -> Unit = {}) { now = Msg(text, action, danger, onAction) }
    fun undo(text: String, onUndo: () -> Unit) = show(text, tr("برگرداندن", "Undo"), onAction = onUndo)
    fun clear(m: Msg?) { if (now === m) now = null }
}

/** Padding whose top is known only while the page is laid out. */
private class PagePadding(val top: MutableState<Dp>, val shell: Shell) : PaddingValues {
    override fun calculateTopPadding() = top.value
    override fun calculateBottomPadding() = shell.bottom + 12.dp
    override fun calculateLeftPadding(layoutDirection: LayoutDirection) = 0.dp
    override fun calculateRightPadding(layoutDirection: LayoutDirection) = 0.dp
}

/** The soft light that falls through the pane, behind titles. Drawn once. */
@Composable
fun Modifier.lightPool(p: Palette = C, strength: () -> Float = { 1f }): Modifier = drawWithCache {
    val r = 330.dp.toPx()
    val b = Brush.radialGradient(0f to p.glow, .45f to p.glow.copy(alpha = p.glow.alpha * .38f), 1f to p.glow.copy(alpha = 0f), center = Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - r * .28f else r * .28f, -r * .1f), radius = r)
    onDrawBehind { drawRect(p.bg); drawRect(b, alpha = strength()) }
}

/**
 * A page: light, a title row that stays, and content that scrolls under it. Give [content]'s padding to the list (contentPadding).
 * The page handles the title stretch on overscroll and the slim dock by itself, for any scrolling content.
 *
 * [under] = a second row in the header (tabs, path). [onBack] = shows the back button (system back is handled by [StackHost]).
 */
@Composable
fun Page(
    title: String, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, titleSize: Float = if (onBack == null) 27f else 21f,
    actions: @Composable RowScope.() -> Unit = {}, under: (@Composable () -> Unit)? = null, pool: Boolean = true,
    /** no title row: for moments with very little height */
    bare: Boolean = false, content: @Composable (PaddingValues) -> Unit,
) {
    val p = C
    val shell = LocalShell.current
    val density = LocalDensity.current
    val top = remember { mutableStateOf(96.dp) }
    val pad = remember(shell) { PagePadding(top, shell) }
    val scope = rememberCoroutineScope()
    val pull = remember { Animatable(0f) }
    // a lying phone has little height: title and tabs share one row
    val low = lying
    val nested = remember(shell) {
        val full = with(density) { 260.dp.toPx() }
        val step = with(density) { 90.dp.toPx() }
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (pull.value > 0f && available.y < 0) {
                    val n = (pull.value + available.y / full).coerceAtLeast(0f)
                    val used = (n - pull.value) * full
                    scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { pull.snapTo(n) }
                    return Offset(0f, used)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (consumed.y != 0f) shell.slim = (shell.slim - consumed.y / step).coerceIn(0f, 1f)
                if (available.y > 0 && source == NestedScrollSource.UserInput) {
                    scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { pull.snapTo((pull.value + available.y / full * (1f - pull.value)).coerceAtMost(1f)) }
                    return available
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull.value > 0f) { scope.launch { pull.animateTo(0f, androidx.compose.animation.core.spring(.5f, 260f)) }; return available }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                // half-way docks finish their way
                val goal = if (shell.slim > .5f) 1f else 0f
                if (shell.slim != goal) animate(shell.slim, goal, animationSpec = M.settle()) { v, _ -> shell.slim = v.coerceIn(0f, 1f) }
                if (available.y > 300) scope.launch { pull.animateTo(0f, androidx.compose.animation.core.spring(.42f, 260f), (available.y / 5000f).coerceAtMost(3f)) }
                return available
            }
        }
    }
    Layout(
        {
            Box(Modifier.fillMaxSize().nestedScroll(nested)) { content(pad) }
            Column(
                Modifier.fillMaxWidth().drawBehind {
                    // nothing shines through the head; the content fades out only below it
                    val solid = size.height - 10.dp.toPx()
                    drawRect(p.bg, size = Size(size.width, solid))
                    drawRect(Brush.verticalGradient(listOf(p.bg, p.bg.copy(alpha = 0f)), solid, size.height), Offset(0f, solid), Size(size.width, size.height - solid))
                }.then(if (pool && !low) Modifier.lightPoolOnly(p) { 1f + pull.value } else Modifier).statusBarsPadding().padding(bottom = 10.dp),
            ) {
                val sel = shell.selection
                AnimatedVisibility(!bare, enter = M.growIn, exit = M.growOut) { AnimatedContent(
                    sel != null, transitionSpec = { (fadeIn(M.slowFade) + slideInVertically(M.place) { if (targetState) -it / 3 else it / 3 }).togetherWith(fadeOut(M.fade)).using(SizeTransform(false)) }, label = "",
                ) { picking -> if (picking) Picked(shell) else HandRow(
                    Modifier.fillMaxWidth().padding(start = if (onBack == null) S.margin else 4.dp, end = 4.dp).heightIn(min = 52.dp),
                    left = if (onBack == null) null else ({ BackBtn(onBack); Spacer(Modifier.width(2.dp)) }),
                    // without buttons the title keeps the margin of the page
                    hand = { Row(Modifier.layout { m, c -> val r = m.measure(c); layout(if (r.width == 0) 12.dp.roundToPx() else r.width, r.height) { r.place(0, 0) } }, verticalAlignment = Alignment.CenterVertically, content = actions) },
                ) {
                    if (low && under != null) { Box(Modifier.widthIn(max = 240.dp)) { PaneTitle(title, size = 21f) { pull.value } }; Box(Modifier.weight(1f)) { under() } }
                    else Box(Modifier.weight(1f)) { PaneTitle(title, size = titleSize) { pull.value } }
                } } }
                if (under != null && (!low || sel != null || bare)) under()
            }
        },
        modifier.fillMaxSize(),
    ) { m, c ->
        val h = m[1].measure(Constraints(minWidth = c.maxWidth, maxWidth = c.maxWidth, maxHeight = c.maxHeight))
        val d = h.height.toDp()
        if (top.value != d) top.value = d
        val b = m[0].measure(c)
        layout(c.maxWidth, c.maxHeight) { b.place(0, 0); h.place(0, 0) }
    }
}

/** The head while things are chosen: the way out, how many, and all of them at once. */
@Composable
private fun Picked(shell: Shell) {
    var ui by remember { mutableStateOf(shell.selection) }
    shell.selection?.let { ui = it }
    val u = ui ?: return
    HandRow(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp).heightIn(min = 52.dp),
        left = { IconBtn(Ic.close, tr("لغو انتخاب", "Cancel selection"), color = C.text, onClick = u.onClose); Spacer(Modifier.width(4.dp)) },
        hand = u.onAll?.let { f -> { Chip(tr("انتخاب همه", "Select all"), on = u.whole, icon = Ic.selectAll, onClick = f) } },
    ) {
        Row(Modifier.weight(1f), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Rolling(com.sm.ganjeh.core.text.Fmt.num(u.count), style = T.head, color = C.accent)
            Txt(tr("مورد انتخاب شد", "selected"), style = T.strong)
        }
    }
}

private fun Modifier.lightPoolOnly(p: Palette, strength: () -> Float) = drawWithCache {
    val r = 330.dp.toPx()
    val b = Brush.radialGradient(0f to p.glow, .45f to p.glow.copy(alpha = p.glow.alpha * .38f), 1f to p.glow.copy(alpha = 0f), center = Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - r * .28f else r * .28f, -r * .1f), radius = r)
    val fade = Brush.verticalGradient(.35f to Color.Black, 1f to Color.Transparent)
    val layer = androidx.compose.ui.graphics.Paint()
    onDrawBehind {
        drawContext.canvas.saveLayer(Rect(0f, 0f, size.width, size.height), layer)
        drawRect(b, alpha = strength().coerceIn(0f, 1f))
        drawRect(fade, blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
        drawContext.canvas.restore()
    }
}

/** The pages of one pane, the last one is on screen. */
@Stable
class Stack<P : Any>(start: List<P>, ids: List<Int> = emptyList()) {
    class At<P>(val id: Int, val page: P)

    private var next = (ids.maxOrNull() ?: -1) + 1
    val list = mutableStateListOf<At<P>>().apply { start.forEachIndexed { i, p -> add(At(ids.getOrNull(i) ?: next++, p)) } }
    val top get() = list.last()
    val depth get() = list.size
    fun push(p: P) { list.add(At(next++, p)) }

    /** Replaces the page on top (the same place in another form). */
    fun swap(p: P) { list[list.lastIndex] = At(next++, p) }
    fun pop(): Boolean { if (list.size < 2) return false; list.removeAt(list.lastIndex); return true }
    fun root() { while (list.size > 1) list.removeAt(list.lastIndex) }
    fun reset(l: List<P>) { val n = l.map { At(next++, it) }; list.addAll(n); repeat(list.size - n.size) { list.removeAt(0) } }
}

/** A stack that survives rotation and process death; pages are saved as text, with their numbers: the scroll place of a page hangs on it. */
@Composable
fun <P : Any> rememberStack(start: P, save: (P) -> String, load: (String) -> P?): Stack<P> = rememberSaveable(
    saver = listSaver(
        { s -> s.list.map { "${it.id}:${save(it.page)}" } },
        { l ->
            val had = l.mapNotNull { x -> load(x.substringAfter(':'))?.let { p -> p to x.substringBefore(':').toInt() } }
            if (had.isEmpty()) Stack(listOf(start)) else Stack(had.map { it.first }, had.map { it.second })
        },
    ),
) { Stack(listOf(start)) }

/** Shows the top page. Going deeper slides in from where the reading goes to (right, in Persian left), going back follows the system back gesture. Each page keeps its scroll place. */
@Composable
fun <P : Any> StackHost(stack: Stack<P>, active: Boolean = true, grows: (P) -> Boolean = { false }, content: @Composable (P) -> Unit) {
    val holder = rememberSaveableStateHolder()
    val density = LocalDensity.current
    val shift = with(density) { 36.dp.roundToPx() } * if (fromRight) -1 else 1
    val back = remember { Animatable(0f) }
    var edge by remember { mutableIntStateOf(0) }
    // the page that was pulled away goes on from where the finger left it
    var gone by remember { mutableIntStateOf(-1) }
    var goneAt by remember { mutableFloatStateOf(0f) }
    PredictiveBackHandler(active && stack.depth > 1) { flow ->
        try {
            flow.collect { edge = it.swipeEdge; back.snapTo(it.progress) }
            gone = stack.top.id
            goneAt = back.value
            stack.pop()
            back.snapTo(0f)
        } catch (e: CancellationException) {
            back.animateTo(0f, M.move())
        }
    }
    // what a closed page had saved goes with it
    val had = remember { HashSet<Int>() }
    LaunchedEffect(stack) {
        snapshotFlow { stack.list.map { it.id } }.collect { l ->
            had.filter { it !in l }.forEach { holder.removeState(it); had.remove(it) }
            had.addAll(l)
        }
    }
    val shell = LocalShell.current
    AnimatedContent(
        stack.top to stack.depth, Modifier.fillMaxSize(),
        {
            shell.slim = 0f
            val deep = if (targetState.second > initialState.second) targetState else initialState
            // it covers the page below until it is small again: that one comes in beneath it
            if (targetState.second != initialState.second && grows(deep.first.page)) ContentTransform(
                fadeIn(tween(if (deep === targetState) 60 else 1)), fadeOut(tween(100, 240)), if (deep === targetState) 0f else -1f,
            ) else when {
                targetState.second > initialState.second -> (slideInHorizontally(M.place) { shift } + fadeIn(M.slowFade)).togetherWith(slideOutHorizontally(M.place) { -shift / 2 } + fadeOut(M.fade))
                targetState.second < initialState.second -> (slideInHorizontally(M.place) { -shift / 2 } + fadeIn(M.slowFade)).togetherWith(slideOutHorizontally(M.place) { shift } + fadeOut(M.fade))
                else -> (fadeIn(M.slowFade) + scaleIn(M.settle(), .97f)).togetherWith(fadeOut(M.fade) + scaleOut(M.settle(), 1.02f))
            }
        },
        label = "", contentKey = { it.first.id },
    ) { (at, _) ->
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val b = if (at.id == stack.top.id) back.value else if (at.id == gone) goneAt else 0f
                if (b > 0f) { translationX = (if (edge == BackEventCompat.EDGE_LEFT) 1 else -1) * 40.dp.toPx() * b; scaleX = 1f - .07f * b; scaleY = scaleX; alpha = 1f - .3f * b }
            },
        ) { holder.SaveableStateProvider(at.id) { content(at.page) } }
    }
}

/** Remembers where something is on screen, so that what it opens can grow out of it. */
class Origin { var rect: Rect = Rect.Zero }

fun Modifier.origin(o: Origin) = onGloballyPositioned { o.rect = it.boundsInRoot() }
