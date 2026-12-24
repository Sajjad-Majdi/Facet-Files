package com.sm.ganjeh.files

import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.HandRow
import android.graphics.Paint
import android.text.TextPaint
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.rememberCoroutineScope
import com.sm.ganjeh.design.Ask
import com.sm.ganjeh.design.LocalGo
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.ops.CleanResult
import com.sm.ganjeh.core.ops.Cleaner
import com.sm.ganjeh.core.ops.DiskMap
import com.sm.ganjeh.core.ops.DiskNode
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.design.tell
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.Bar
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Loading
import com.sm.ganjeh.design.LocalOnScreen
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.Palette
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Selection
import com.sm.ganjeh.design.SelectionBar
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Tabs
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.dragSelect
import com.sm.ganjeh.design.pinchSteps
import com.sm.ganjeh.design.rememberScroller
import com.sm.ganjeh.design.parts
import com.sm.ganjeh.design.tr
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.sm.ganjeh.core.ops.Entry as Disk

/** One pane of glass of the map. [l]..[b] is its place when nothing moves. */
private class Block(
    val path: String, val name: String, val isDir: Boolean, val size: Long,
    /** the part of the storage that gives the colour, null = the many small rest */
    val group: Group?, val level: Int, val l: Float, val t: Float, val r: Float, val b: Float,
    /** what fits on it, null = nothing */
    val title: String?, val sub: String?,
)

/** A folder as blocks: its children, and the children of those that are large enough. Parents come before what lies on them. */
private class Scene(val node: DiskNode?, val blocks: List<Block>, val w: Float, val h: Float) {
    val at = HashMap<String, Int>(blocks.size * 2).apply { blocks.forEachIndexed { i, b -> put(b.path, i) } }
    /** one bit for every [Group] that has a colour on the map */
    val groups = blocks.fold(0) { all, b -> if (b.group != null) all or (1 shl b.group.ordinal) else all }

    companion object { val none = Scene(null, emptyList(), 0f, 0f) }
}

private class Pens(face: android.graphics.Typeface, val title: TextPaint, val sub: TextPaint, val dp: Float) {
    init { for (p in arrayOf(title, sub)) { p.typeface = face; p.fontVariationSettings = "'wght' 600, 'KSHD' 100" } }

    private fun h(p: Paint) = p.fontMetrics.let { it.descent - it.ascent }
    val head = h(title) + 4 * dp
    val both = head + h(sub)

    fun fit(s: String, isDir: Boolean, p: TextPaint, w: Float): String? =
        if (w < 30 * dp) null else mapLabel(s, isDir, { p.measureText(it) <= w - 12 * dp }, 2)
}

/** The type that fills most of a folder; it gives the folder its colour. */
private fun kindOf(n: DiskNode, sums: LongArray = LongArray(Kind.entries.size)): Kind {
    if (!n.isDir) return Kinds.of(n.name)
    fun add(x: DiskNode) { for (c in x.children) if (c.isDir) add(c) else sums[Kinds.of(c.name).ordinal] += c.size }
    add(n)
    val i = sums.indices.maxBy { sums[it] }
    return if (sums[i] == 0L) Kind.OTHER else Kind.entries[i]
}

/** [rtl] = the largest part stands at the right. */
private fun build(node: DiskNode, w: Float, h: Float, pens: Pens, rtl: Boolean): Scene {
    val out = ArrayList<Block>(200)
    val gap = 1.5f * pens.dp
    fun lay(n: DiskNode, x: Float, y: Float, ww: Float, hh: Float, level: Int) {
        val kids = n.children.filter { it.size > 0 }
        val sizes = LongArray(kids.size + 1) { if (it < kids.size) kids[it].size else n.restSize.coerceAtLeast(0) }
        val r = squarify(sizes, x, y, ww, hh)
        for (i in sizes.indices) {
            val l = r[i * 4] + gap; val t = r[i * 4 + 1] + gap; val rr = r[i * 4 + 2] - gap; val b = r[i * 4 + 3] - gap
            if (rr - l < 2 * pens.dp || b - t < 2 * pens.dp) continue
            val k = kids.getOrNull(i)
            val bw = rr - l
            val bh = b - t
            val trash = k != null && k.name == ".ganjeh-trash"
            val name = when { k == null -> Fmt.count(n.restFiles, "فایل دیگر", "more file", "more files"); trash -> tr("سطل زباله", "Trash"); else -> k.name }
            // a count of files cut short means nothing: whole or not at all
            val title = if (bh <= pens.head + 3 * pens.dp) null else if (k != null) pens.fit(name, k.isDir, pens.title, bw)
                else listOf(name, "+" + Fmt.num(n.restFiles)).firstOrNull { pens.title.measureText(it) <= bw - 12 * pens.dp }
            val open = k != null && k.isDir && !trash && level == 0 && k.children.isNotEmpty() && bw > 54 * pens.dp && bh > pens.head + 34 * pens.dp && title != null
            val sub = if (!open && title != null && bh > pens.both + 4 * pens.dp) Fmt.size(k?.size ?: n.restSize).takeIf { pens.sub.measureText(it) <= bw - 12 * pens.dp } else null
            val path = if (k == null) n.path + "/\u0000" else k.path
            out += Block(path, name, k?.isDir == true, k?.size ?: n.restSize, k?.let { Group.entries[Group.of[kindOf(it).ordinal]] }, level, if (rtl) w - rr else l, t, if (rtl) w - l else rr, b, title, sub)
            if (open) lay(k, l + 2 * pens.dp, t + pens.head, bw - 4 * pens.dp, bh - pens.head - 2 * pens.dp, 1)
        }
    }
    if (w > 0 && h > 0) lay(node, 0f, 0f, w, h, 0)
    return Scene(node, out, w, h)
}

/** Moves the blocks of one scene into the next. A block that is in both flies; the rest follows the folder that opens or closes. */
@Stable
private class Stage {
    var now by mutableStateOf(Scene.none)
        private set
    private var old = Scene.none
    private var from = FloatArray(0)
    private var away = FloatArray(0)
    private var start = FloatArray(0)
    private val t = Animatable(1f)
    val pathOf get() = now.node?.path

    /** Where block [i] of the present scene is now. */
    private fun x(i: Int, k: Float, goal: Float) = from[i] + (goal - from[i]) * k

    suspend fun show(s: Scene) {
        val p = now
        val k = t.value
        // the places of this very moment, so that a change in the middle of a flight does not jump
        val cur = FloatArray(p.blocks.size * 4)
        p.blocks.forEachIndexed { i, b -> cur[i * 4] = x(i * 4, k, b.l); cur[i * 4 + 1] = x(i * 4 + 1, k, b.t); cur[i * 4 + 2] = x(i * 4 + 2, k, b.r); cur[i * 4 + 3] = x(i * 4 + 3, k, b.b) }
        // the window that grows to the whole (diving in) or the whole that shrinks to a window (coming out)
        val a = floatArrayOf(0f, 0f, p.w, p.h)
        val z = floatArrayOf(0f, 0f, s.w, s.h)
        val into = s.node?.path?.let { p.at[it] }
        val outOf = p.node?.path?.let { s.at[it] }
        if (into != null) for (n in 0..3) a[n] = cur[into * 4 + n] else if (outOf != null) { val b = s.blocks[outOf]; z[0] = b.l; z[1] = b.t; z[2] = b.r; z[3] = b.b }
        fun map(f: FloatArray, g: FloatArray, r: FloatArray, i: Int, o: FloatArray, j: Int) {
            val sx = (g[2] - g[0]) / (f[2] - f[0]).coerceAtLeast(1f)
            val sy = (g[3] - g[1]) / (f[3] - f[1]).coerceAtLeast(1f)
            o[j] = g[0] + (r[i] - f[0]) * sx; o[j + 1] = g[1] + (r[i + 1] - f[1]) * sy; o[j + 2] = g[0] + (r[i + 2] - f[0]) * sx; o[j + 3] = g[1] + (r[i + 3] - f[1]) * sy
        }
        val f = FloatArray(s.blocks.size * 4)
        val r = FloatArray(4)
        s.blocks.forEachIndexed { i, b ->
            val o = p.at[b.path]
            if (o != null) cur.copyInto(f, i * 4, o * 4, o * 4 + 4) else {
                r[0] = b.l; r[1] = b.t; r[2] = b.r; r[3] = b.b
                if (into == null && outOf == null) { val cx = (b.l + b.r) / 2; val cy = (b.t + b.b) / 2; f[i * 4] = cx; f[i * 4 + 1] = cy; f[i * 4 + 2] = cx; f[i * 4 + 3] = cy } else map(z, a, r, 0, f, i * 4)
            }
        }
        val w = FloatArray(cur.size)
        for (i in p.blocks.indices) map(a, z, cur, i * 4, w, i * 4)
        old = p; start = cur; away = w; from = f
        t.snapTo(0f)
        now = s
        t.animateTo(1f, M.settle())
        old = Scene.none
    }

    /** The topmost block of the first level under the finger. */
    fun hit(o: Offset, deep: Boolean): Block? = now.blocks.lastOrNull { (deep || it.level == 0) && o.x >= it.l && o.x < it.r && o.y >= it.t && o.y < it.b }

    fun DrawScope.draw(p: Palette, pens: Pens, sel: Selection<String>) {
        val k = t.value
        val text = p.text.toArgb()
        val dim = p.dim.toArgb()
        fun block(b: Block, l: Float, t: Float, r: Float, bb: Float, a: Float, label: Float) {
            if (a <= 0f || r <= l || bb <= t || r < 0 || bb < 0 || l > size.width || t > size.height) return
            val c = if (b.group == null) p.faint else p.part(b.group)
            val rad = CornerRadius((if (b.level == 0) S.small else S.tile).toPx())
            val o = Offset(l, t)
            val z = Size(r - l, bb - t)
            drawRoundRect(lerp(p.card, c, if (b.level == 0) (if (p.dark) .22f else .2f) else (if (p.dark) .56f else .52f)), o, z, rad, alpha = a)
            if (b.path in sel) { drawRoundRect(p.accent, o, z, rad, alpha = a * .35f); drawRoundRect(p.accent, o, z, rad, Stroke(2 * pens.dp), a) }
            if (label > 0f && b.title != null) drawIntoCanvas {
                val y = t + 2 * pens.dp - pens.title.fontMetrics.ascent
                pens.title.color = text; pens.title.alpha = (255 * label * a).toInt()
                val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
                fun x(s: String, q: TextPaint) = if (rtl) r - 6 * pens.dp - q.measureText(s) else l + 6 * pens.dp
                it.nativeCanvas.drawText(b.title, x(b.title, pens.title), y, pens.title)
                if (b.sub != null) {
                    pens.sub.color = dim; pens.sub.alpha = (255 * label * a).toInt()
                    it.nativeCanvas.drawText(b.sub, x(b.sub, pens.sub), y + pens.title.fontMetrics.descent - pens.sub.fontMetrics.ascent, pens.sub)
                }
            }
        }
        val prev = old
        val next = now
        if (k < 1f) for (i in prev.blocks.indices) {
            val b = prev.blocks[i]
            if (b.path in next.at) continue
            val j = i * 4
            block(b, start[j] + (away[j] - start[j]) * k, start[j + 1] + (away[j + 1] - start[j + 1]) * k, start[j + 2] + (away[j + 2] - start[j + 2]) * k, start[j + 3] + (away[j + 3] - start[j + 3]) * k, (1f - k * 1.6f).coerceIn(0f, 1f), (1f - k * 4).coerceIn(0f, 1f))
        }
        for (i in next.blocks.indices) {
            val b = next.blocks[i]
            if (k >= 1f) { block(b, b.l, b.t, b.r, b.b, 1f, 1f); continue }
            val j = i * 4
            val o = prev.at[b.path]
            val same = o != null && prev.blocks[o].title == b.title
            block(b, x(j, k, b.l), x(j + 1, k, b.t), x(j + 2, k, b.r), x(j + 3, k, b.b), if (o != null) 1f else (k * 1.6f).coerceIn(0f, 1f), if (same) 1f else ((k - .35f) / .65f).coerceIn(0f, 1f))
        }
    }
}

private fun DiskNode.find(path: String): DiskNode? {
    if (this.path == path) return this
    if (!path.startsWith(this.path + "/")) return null
    for (c in children) if (c.isDir) c.find(path)?.let { return it }
    return null
}

/** Where the space of a storage or folder went, and what can go. */
@Composable
fun MapPage(root: String) {
    val desk = LocalDesk.current
    val seen = LocalOnScreen.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var top by remember { mutableStateOf<DiskNode?>(null) }
    var at by rememberSaveable { mutableStateOf(root) }
    var clean by remember { mutableStateOf<CleanResult?>(null) }
    var rows by remember { mutableStateOf<Sweep?>(null) }
    val items = rows?.items ?: none
    val fixed = Volumes.flow.collectAsStateWithLifecycle().value?.find { it.path == rootOf(root) }?.readOnly == true
    // goes up when files were changed: everything is measured again, the old picture stays until the new one is whole
    var round by remember { mutableIntStateOf(0) }
    val sel = rememberSelection()
    LaunchedEffect(seen) {
        if (seen) FileOps.active.drop(1).collect { a ->
            if (a.isNotEmpty()) return@collect
            // what is gone leaves the lists at once: the new search takes its time
            clean = clean?.let { c -> withContext(Io.disk) { c.only { File(it).exists() } } }
            round++
        }
    }
    LaunchedEffect(root, round) {
        val first = top == null
        DiskMap.scan(root).collect { if (first || it.complete) top = it }
    }
    LaunchedEffect(root, round, tab > 0) {
        if (tab == 0) return@LaunchedEffect
        val first = clean == null
        Cleaner.scan(root).collect { if (first || it.done) clean = it }
    }
    LaunchedEffect(clean) {
        val c = clean ?: return@LaunchedEffect
        rows = withContext(Dispatchers.Default) {
            // hidden and cache folders are no business of the clean-up
            val tidy = CleanResult(c.files, c.largest, c.duplicates.mapNotNull { g -> g.filter { !isJunk(it.path, root) }.takeIf { it.size > 1 } }, c.empty.filter { !isJunk(it.path, root) && !kept(it.path) }, c.progress)
            Sweep(tidy, rows(tidy))
        }
    }
    val node = top?.let { t -> t.find(at) ?: t }
    LaunchedEffect(tab) { sel.clear() }
    val chosen: () -> List<Disk> = {
        if (tab == 0) sel.toSet().map { p -> File(p).let { f -> Disk(p, f.name, f.isDirectory, f.length(), f.lastModified()) } }
        else {
            // of equal files one always stays, also when the groups changed under the selection
            val stay = if (tab != 2) emptySet() else rows?.clean?.duplicates.orEmpty().filter { g -> g.all { it.path in sel } }.mapTo(HashSet()) { keeper(it).path }
            items[tab - 1].orEmpty().filter { it.path in sel && it.path !in stay }.map { it.e }
        }
    }
    val keys = { if (tab == 0) emptyList() else if (tab == 2) spare(rows?.clean).toList() else items[tab - 1].orEmpty().map { it.path } }
    val scope = rememberCoroutineScope()
    val go = LocalGo.current
    // the empty folders can only be deleted, and only those that are still empty: another app may have put something in since
    fun drop() {
        val l = chosen().map { it.path }
        scope.launch {
            val sure = withContext(Io.disk) { l.filter { !kept(it) && stillEmpty(File(it)) } }
            if (sure.isNotEmpty()) go.trash(sure) { sel.clear() } else { sel.clear(); round++ }
        }
    }
    if (seen) SelectionBar(
        sel, { if (tab != 3) desk.main(sel, chosen, fixed) else if (fixed) emptyList() else listOf(Entry(tr("حذف", "Delete"), Ic.trash, danger = true) { drop() }) }, { if (tab == 3) desk.moreEmpty(sel, chosen, keys) else desk.more(sel, chosen, keys, null, fixed) },
        if (tab == 0) null else keys,
    )
    // the folders that are asked about, to be deleted all together
    var sweep by remember { mutableStateOf<List<String>?>(null) }
    BackHandler(seen && tab == 0 && node != null && node.path != root && !sel.active) { at = parentOf(at) }
    val name = if (root == rootOf(root)) Volumes.title(root) else nameOf(root)
    Page(
        if (tab == 0 && node != null && node.path != root) node.name else name, onBack = { if (tab == 0 && node != null && node.path != root) at = parentOf(at) else desk.stack.pop() },
        under = {
            Tabs(listOf(tr("نقشه", "Map"), tr("بزرگ‌ترین‌ها", "Largest"), tr("تکراری‌ها", "Duplicates"), tr("پوشه‌های خالی", "Empty folders")), tab) { tab = it }
        },
    ) { pad ->
        Swap(tab) { i ->
            when (i) {
                0 -> { BackHome { desk.stack.root() }; Treemap(node, root, pad, sel, { at = it }) { desk.show(parentOf(it), it) } }
                // the scan and its rows of the same moment: a row without its data would be an empty gap
                2 -> Doubles(rows?.clean, items[1].orEmpty(), sel, pad)
                else -> {
                    val l = items[i - 1]
                    Swap(l?.isEmpty()) { none ->
                        if (none != false) BackHome { desk.stack.root() }
                        when (none) {
                            null -> Box(Modifier.padding(pad)) { Loading() }
                            true -> Box(Modifier.padding(pad).fillMaxSize(), Alignment.Center) { if (i == 1) Empty(Ic.file, tr("فایلی نیست", "No files")) else Empty(Ic.check, tr("پوشه خالی نیست", "No empty folders")) }
                            else -> FileRows(
                                l.orEmpty(), sel, pad, { parts(if (i == 1) Fmt.size(it.e.size) else null, placeOf(it.path)) }, { if (i == 1) Fmt.size(it.e.size) else it.name.take(1) },
                                head = if (i != 3 || fixed) null else ({
                                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                                        Btn(tr("حذف همه پوشه‌های خالی", "Delete all empty folders"), { sweep = l.orEmpty().map { it.path } }, Modifier.fillMaxWidth(), Ic.trash, BtnKind.SOFT, enabled = !sel.active)
                                    }
                                }),
                            ) { x, r ->
                                if (i == 1) desk.open(x.path, false, l.orEmpty().map { it.path }, r) else sel.toggle(x.path)
                            }
                        }
                    }
                }
            }
        }
    }
    sweep?.let { l ->
        val n = Fmt.count(l.size, "پوشه خالی", "empty folder", "empty folders")
        Ask(tr("$n حذف شود؟", "Delete $n?"), tr("حذف", "Delete"), { sweep = null }, text = tr("به سطل زباله می‌رود", "They go to the trash")) {
            // looked at once more: nothing with a file in it goes
            scope.launch {
                val sure = withContext(Io.disk) { l.filter { stillEmpty(File(it)) } }
                if (sure.isNotEmpty()) FileOps.trash(sure).tell()
            }
        }
    }
}

/** Without a single file below it, as far as can be seen: a folder that cannot be read is not called empty. */
private fun stillEmpty(dir: File): Boolean = dir.listFiles()?.all { it.isDirectory && stillEmpty(it) } == true

private fun CleanResult.only(there: (String) -> Boolean) = CleanResult(
    files, largest.filter { there(it.path) }, duplicates.mapNotNull { g -> g.filter { there(it.path) }.takeIf { it.size > 1 } }, empty.filter { there(it.path) }, progress,
)

/** A scan and its rows, per tab: largest, duplicates, empty folders. */
private class Sweep(val clean: CleanResult, val items: Array<List<Item>?>)

private val none = arrayOfNulls<List<Item>>(3)

/** Off the main thread. */
private fun rows(c: CleanResult): Array<List<Item>?> {
    val ids = HashMap<String, Long>()
    Index.pics.value?.forEach { ids[it.path] = it.id }
    fun item(e: Disk) = Item(e, ids[e.path] ?: 0)
    return arrayOf(c.largest.map(::item), c.duplicates.flatten().map(::item), c.empty.map { Item(it) })
}

@Composable
private fun Treemap(node: DiskNode?, root: String, pad: PaddingValues, sel: Selection<String>, onDive: (String) -> Unit, onFile: (String) -> Unit) {
    val p = C
    val desk = LocalDesk.current
    val density = LocalDensity.current
    val res = LocalContext.current.resources
    val fa = com.sm.ganjeh.design.Lang.fa
    val pens = remember(density) {
        with(density) { Pens(res.getFont(com.sm.ganjeh.design.R.font.estedad), TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12.sp.toPx() }, TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11.sp.toPx() }, 1.dp.toPx()) }
    }
    val stage = remember { Stage() }
    var area by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(node, area, pens, fa) {
        val n = node ?: return@LaunchedEffect
        if (area.width == 0) return@LaunchedEffect
        stage.show(withContext(Dispatchers.Default) { build(n, area.width.toFloat(), area.height.toFloat(), pens, fa) })
    }
    val buzz = LocalHapticFeedback.current
    val dive by rememberUpdatedState(onDive)
    val file by rememberUpdatedState(onFile)
    val home by rememberUpdatedState(node)
    fun real(b: Block) = !b.path.endsWith("\u0000")
    Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 10.dp)) {
        HandRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), 8.dp, hand = {
            AnimatedVisibility(node != null && node.complete && node.path != root, enter = M.popIn, exit = M.popOut) {
                Btn(tr("باز کردن پوشه", "Open folder"), { home?.let { desk.show(it.path) } }, kind = BtnKind.SOFT, icon = Ic.folder)
            }
        }) {
            Column(Modifier.weight(1f)) {
                SwapText(node?.let { Fmt.size(it.size) } ?: " ", style = T.head)
                SwapText(node?.let { Fmt.count(it.files, "فایل", "file", "files") } ?: " ", style = T.small, color = p.dim)
            }
        }
        AnimatedVisibility(node == null || !node.complete, enter = M.growIn, exit = M.growOut) { Bar(-1f, Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) }
        val label = tr("نقشه حافظه", "Storage map")
        Spacer(
            Modifier.fillMaxWidth().weight(1f).padding(bottom = 6.dp).clip(S.shapeSmall).onSizeChanged { area = it }.semantics { contentDescription = label }
                .pinchSteps { d ->
                    val n = home
                    if (d > 0) stage.hit(Offset(area.width / 2f, area.height / 2f), false)?.let { if (it.isDir && real(it)) dive(it.path) }
                    else if (n != null && n.path != root) dive(parentOf(n.path))
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onLongPress = { o -> stage.hit(o, true)?.let { if (real(it)) { buzz.performHapticFeedback(HapticFeedbackType.LongPress); sel.toggle(it.path) } } },
                    ) { o ->
                        if (sel.active) { stage.hit(o, true)?.let { if (real(it)) sel.toggle(it.path) }; return@detectTapGestures }
                        val b = stage.hit(o, false) ?: return@detectTapGestures
                        when {
                            !real(b) -> home?.let { desk.show(it.path) }
                            b.path.endsWith("/.ganjeh-trash") -> desk.stack.push(Place.Trash)
                            b.isDir -> dive(b.path)
                            else -> file(b.path)
                        }
                    }
                }
                .drawBehind { with(stage) { draw(p, pens, sel) } },
        )
        // what the colours say; its height stays, so that the map does not change its size
        Row(Modifier.fillMaxWidth().height(28.dp).padding(bottom = 6.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            for (g in Group.entries) AnimatedVisibility(stage.now.groups and (1 shl g.ordinal) != 0, enter = fadeIn(M.slowFade) + expandHorizontally(M.size), exit = fadeOut(M.fade) + shrinkHorizontally(M.size)) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.size(9.dp).drawBehind { drawCircle(p.part(g)) })
                    Txt(g.title, style = T.tiny, color = p.dim)
                }
            }
        }
    }
}

/** Every copy of a group but the one that stays: the oldest with the shortest path. */
private fun spare(c: CleanResult?): Set<String> = c?.duplicates.orEmpty().flatMapTo(HashSet()) { g -> val k = keeper(g); g.filter { it !== k }.map { it.path } }

/** Groups of equal files. The one that stays is marked; a tap chooses the others, and at least one of each group always stays. */
@Composable
private fun Doubles(c: CleanResult?, items: List<Item>, sel: Selection<String>, pad: PaddingValues) {
    val p = C
    val groups = c?.duplicates
    val byPath = remember(items) { items.associateBy { it.path } }
    val extra = remember(groups) { spare(c) }
    val order = remember(groups) { copiesInOrder(groups.orEmpty()) }
    val gain = remember(groups) { groups.orEmpty().sumOf { g -> g[0].size * (g.size - 1) } }
    val state = rememberLazyListState()
    val scroller = rememberScroller(state)
    // selecting a whole group is taken back in the same moment: one copy stays
    LaunchedEffect(sel.count, groups) {
        for (g in groups.orEmpty()) if (g.all { it.path in sel }) sel.set(keeper(g).path, false)
    }
    val desk = LocalDesk.current
    TopTap(scroller, desk) { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0 }
    Column(Modifier.fillMaxSize()) {
        Swap(if (groups == null || groups.isEmpty() && !c.done) 0 else if (groups.isEmpty()) 1 else 2) { ph ->
            when (ph) {
                0 -> Column(Modifier.padding(pad)) { Loading(); Bar(c?.progress ?: -1f, Modifier.padding(horizontal = 40.dp)) }
                1 -> Box(Modifier.padding(pad).fillMaxSize(), Alignment.Center) { Empty(Ic.check, tr("فایل تکراری نیست", "No duplicate files")) }
                else -> LazyColumn(Modifier.fillMaxSize().dragSelect(scroller, sel, order), state, pad) {
                    item("head") {
                        HandRow(
                            Modifier.animateItem().fillMaxWidth().padding(start = 18.dp, end = 12.dp, bottom = 4.dp), 8.dp,
                            hand = { Btn(tr("انتخاب اضافه‌ها", "Select copies"), { sel.setAll(extra) }, kind = BtnKind.SOFT) },
                        ) {
                            Column(Modifier.weight(1f)) {
                                SwapText(Fmt.size(gain), style = T.head)
                                Txt(tr("با حذف نسخه‌های اضافه آزاد می‌شود", "can be freed by removing the copies"), style = T.small, color = p.dim)
                            }
                        }
                        AnimatedVisibility(c?.done != true, enter = M.growIn, exit = M.growOut) { Bar(c?.progress ?: -1f, Modifier.padding(horizontal = 18.dp, vertical = 4.dp)) }
                    }
                    for (g in groups.orEmpty()) {
                        val keep = keeper(g)
                        items(g.sortedByDescending { it === keep }, { it.path }) { e ->
                            val x = byPath[e.path] ?: return@items
                            Cell(
                                x, Modifier.animateItem(), picking = sel.active, on = e.path in sel,
                                note = parts(Fmt.size(e.size), placeOf(e.path), if (e === keep) tr("می‌ماند", "stays") else null),
                            ) { r -> if (sel.active) sel.toggle(e.path) else desk.open(e.path, false, g.map { it.path }, r) }
                        }
                        item("line" + keep.path) { Spacer(Modifier.animateItem().fillMaxWidth().padding(horizontal = 18.dp, vertical = 5.dp).height(1.dp).drawBehind { drawRect(p.line) }) }
                    }
                }
            }
        }
    }
}
