package com.sm.ganjeh.files

import com.sm.ganjeh.design.Hands
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.util.TypedValue
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ScrollView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Pref
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.OpState
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.TextFile
import com.sm.ganjeh.core.text.TextFiles
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.Buttons
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.FastScroll
import com.sm.ganjeh.design.Field
import com.sm.ganjeh.design.FullPage
import com.sm.ganjeh.design.Glass
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.Loading
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.MenuButton
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.Palette
import com.sm.ganjeh.design.Sheet
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.ToastStrip
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.pinchSteps
import com.sm.ganjeh.design.rememberScroller
import com.sm.ganjeh.design.tell
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Letter size of the reader and the editor, in sp. */
private val letters = Pref("files.textSize", 16)

/** Text that was written and not saved yet; it is kept here when the app goes away. */
private object Drafts {
    private fun file(path: String) = File(File(Core.app.filesDir, "drafts").apply { mkdirs() }, path.hashCode().toUInt().toString(36) + path.length)
    fun load(path: String): String? = runCatching { file(path).takeIf { it.exists() }?.readText()?.let { s -> s.substringAfter('\n').takeIf { s.substringBefore('\n') == path } } }.getOrNull()

    /** Written whole or not at all. */
    @Synchronized
    fun put(path: String, text: String) {
        val f = file(path)
        val t = File(f.path + ".new")
        try { t.writeText(path + "\n" + text); if (!t.renameTo(f)) warn("draft not kept") } catch (e: IOException) { warn("draft", e) }
    }

    @Synchronized
    fun drop(path: String) { file(path).delete() }
}

/** The platform editor: it lays out only the lines that change, so a long file stays quick to write in. */
@SuppressLint("ViewConstructor")
private class Pen(c: Context, text: String, plain: Boolean, private val changed: () -> Unit) : ScrollView(c) {
    var head = 0
    val edit = EditText(c)
    private var hit: BackgroundColorSpan? = null

    init {
        clipToPadding = false
        isVerticalScrollBarEnabled = false
        edit.background = null
        edit.typeface = c.resources.getFont(com.sm.ganjeh.design.R.font.estedad)
        edit.fontVariationSettings = "'wght' 400, 'KSHD' 100"
        edit.includeFontPadding = false
        edit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or if (plain) 0 else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        edit.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        edit.gravity = android.view.Gravity.TOP or android.view.Gravity.START
        edit.textDirection = TEXT_DIRECTION_FIRST_STRONG
        edit.breakStrategy = android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE
        edit.hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
        edit.setText(text)
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) = changed()
        })
        addView(edit, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun look(p: Palette, sp: Float, top: Int, bottom: Int, side: Int) {
        edit.setTextColor(p.text.toArgb())
        edit.highlightColor = p.accent.copy(alpha = .32f).toArgb()
        val d = resources.displayMetrics.density
        edit.textCursorDrawable = GradientDrawable().apply { setColor(p.accent.toArgb()); setSize((2 * d).toInt(), 0) }
        for (h in arrayOf(edit.textSelectHandle, edit.textSelectHandleLeft, edit.textSelectHandleRight)) h?.mutate()?.setTint(p.accent.toArgb())
        val px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)
        if (edit.textSize != px) { edit.setTextSize(TypedValue.COMPLEX_UNIT_PX, px); edit.lineHeight = (px * LEAD).toInt() }
        if (head != top || paddingBottom != bottom) { head = top; setPadding(0, top, 0, bottom) }
        if (edit.paddingLeft != side) edit.setPadding(side, 0, side, 0)
    }

    /** The caret must not hide under the title or the bar below. */
    override fun computeScrollDeltaToGetChildRectOnScreen(r: Rect): Int {
        if (childCount == 0) return 0
        val top = scrollY + head
        val end = scrollY + height - paddingBottom
        val d = if (r.bottom > end && r.top > top) minOf(r.bottom - end, r.top - top) else if (r.top < top) r.top - top else 0
        val max = (edit.height + paddingTop + paddingBottom - height).coerceAtLeast(0)
        return (scrollY + d).coerceIn(0, max) - scrollY
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (oh in (h + 1)..Int.MAX_VALUE && edit.isFocused) post { edit.bringPointIntoView(edit.selectionEnd) }
    }

    /** The letter at the top of the window. */
    fun first(): Int = edit.layout?.let { it.getLineStart(it.getLineForVertical(scrollY)) } ?: 0

    fun begin(at: Int) {
        edit.setSelection(at.coerceIn(0, edit.length()))
        val go = { edit.layout?.let { scrollTo(0, it.getLineTop(it.getLineForOffset(at.coerceIn(0, edit.length())))) } }
        post { go(); edit.requestFocus(); context.getSystemService(InputMethodManager::class.java).showSoftInput(edit, 0) }
    }

    fun mark(from: Int, to: Int, colour: Int) {
        val e = edit.text
        hit?.let { e.removeSpan(it) }
        hit = null
        if (from < 0 || to > e.length) return
        hit = BackgroundColorSpan(colour).also { e.setSpan(it, from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        edit.setSelection(to)
        edit.bringPointIntoView(to)
        edit.layout?.let { l -> smoothScrollTo(0, (l.getLineTop(l.getLineForOffset(from)) - height / 4).coerceAtLeast(0)) }
    }
}

/** Line height for one letter size, the same in the reader and in the editor. */
private const val LEAD = 1.65f

/** Everything about the open file. */
@Stable
private class Paper(val path: String) {
    var file by mutableStateOf<TextFile?>(null)
    var text by mutableStateOf("")
    var cuts by mutableStateOf(IntArray(0))
    var bad by mutableStateOf(false)

    /** Unsaved changes. */
    var dirty by mutableStateOf(false)
    var saving by mutableStateOf(false)
    var pen: Pen? = null

    /** Goes up with every change, for the draft. */
    var beat by mutableIntStateOf(0)

    /** Date and size of the file when it was read or last saved here. */
    private var stamp = 0L to 0L
    private var safe = false

    private fun look() = File(path).let { it.lastModified() to it.length() }

    /** True when an unsaved text came back. */
    suspend fun load(start: Int): Boolean = withContext(Dispatchers.IO) {
        try {
            stamp = look()
            val f = TextFiles.load(path)
            val draft = if (f.isCut || f.isBinary) null else Drafts.load(path)?.takeIf { it != f.text }
            val t = draft ?: f.text
            val c = pieces(t)
            withContext(Dispatchers.Main) { cuts = c; text = t; span = partOf(t, start); dirty = draft != null; file = f }
            draft != null
        } catch (e: IOException) { warn("read text", e); bad = true; false }
    }

    /** The part of [text] that is in the editor. The platform lays out all it gets at once, so a long file is written in parts. */
    var span by mutableStateOf(0 to 0)
        private set

    /** What to mark once the editor of a new part stands, in letters of the whole text. */
    var mark: Pair<Int, Int>? = null

    /** The text as it is now. Main thread. */
    fun now(): String {
        val t = pen?.edit?.text ?: return text
        val (a, b) = span
        return if (a == 0 && b == text.length) t.toString() else buildString(text.length + 64) { append(text, 0, a); append(t); append(text, b, text.length) }
    }

    /** Puts the part around [at] into the editor. */
    fun part(at: Int) {
        val t = now()
        pen = null
        text = t
        span = partOf(t, at.coerceIn(0, t.length))
    }

    /** The part before (-1) or after (+1). */
    fun turn(by: Int) {
        val end = span.first + (pen?.edit?.length() ?: (span.second - span.first))
        val t = now()
        pen = null
        text = t
        span = if (by > 0) end to lineEnd(t, end + PART) else lineEnd(t, (span.first - PART).coerceAtLeast(0)).let { if (span.first <= PART) 0 else it } to span.first
    }

    /** Takes the text out of the editor into the reader. */
    suspend fun lay() { val t = now(); val c = withContext(Dispatchers.Default) { pieces(t) }; cuts = c; text = t }

    /**
     * The first save puts the old file into the trash and goes through the file engine. Later saves of the same sitting only replace what was
     * written here a moment ago; when somebody else changed the file meanwhile, it goes to the trash again.
     */
    suspend fun save(): Boolean {
        val f = file ?: return false
        if (saving) return false
        saving = true
        val t = now()
        val beatThen = beat
        try {
            val used = withContext(Dispatchers.IO) {
                if (safe && look() == stamp) TextFiles.save(path, t, f).also { FileOps.media(listOf(path)) } else {
                    val dir = File(Core.app.cacheDir, "save").apply { mkdirs() }
                    val tmp = File(dir, nameOf(path))
                    val cs = TextFiles.save(tmp.path, t, f)
                    val op = FileOps.replace(path, tmp.path)
                    op.tell(quiet = true)
                    val end = op.await()
                    if (end !is OpState.Done || end.summary.failedCount > 0) { tmp.delete(); null } else cs
                }
            } ?: return false
            withContext(Dispatchers.IO) { stamp = look() }
            safe = true
            file = TextFile(t, used, f.hasBom && used == f.charset, f.eol, false, false)
            if (beat == beatThen) { dirty = false; withContext(Dispatchers.IO) { Drafts.drop(path) } }
            Toaster.show(tr("ذخیره شد", "Saved"))
            return true
        } catch (e: IOException) {
            warn("save text", e)
            Toaster.show(tr("ذخیره نشد", "It could not be saved"), danger = true)
            return false
        } finally { saving = false }
    }
}

private const val PART = 90_000

/** Up to here a file is written in one piece. */
private const val WHOLE = 150_000

/** The end of the line at [at], or [at] itself when the line is endless. */
private fun lineEnd(t: String, at: Int): Int {
    if (at <= 0) return 0
    if (at >= t.length) return t.length
    val i = t.indexOf('\n', at - 1)
    if (i >= 0 && i - at < 20_000) return i + 1
    return if (t[at].isLowSurrogate()) at + 1 else at
}

private fun partOf(t: String, at: Int): Pair<Int, Int> {
    if (t.length <= WHOLE) return 0 to t.length
    val from = if (at < PART / 3) 0 else lineEnd(t, at - PART / 3)
    return from to lineEnd(t, from + PART)
}

/** Reads and writes a text file. Only the pieces on screen are laid out while reading. */
@Composable
fun TextPage(path: String, edit: Boolean, onClose: () -> Unit) = FullPage(onClose) {
    val close = LocalClose.current
    val desk = LocalDesk.current
    val scope = rememberCoroutineScope()
    val p = C
    val paper = remember { Paper(path) }
    val f = paper.file
    var editing by rememberSaveable { mutableStateOf(edit) }
    var ask by remember { mutableStateOf(false) }
    var finding by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    val fixed = remember { path.startsWith(Core.app.cacheDir.path) || Volumes.readOnly(path) }
    val size by letters.flow.collectAsStateWithLifecycle()
    var start by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        if (paper.load(start)) { editing = true; Toaster.show(tr("نوشته ذخیره‌نشده برگشت", "Unsaved text is back")) }
    }

    // what was written survives a crash, a call, an empty battery
    LaunchedEffect(Unit) { snapshotFlow { paper.beat }.collectLatest { if (it > 0) { delay(1500); if (paper.dirty) { val t = paper.now(); withContext(Dispatchers.IO) { Drafts.put(path, t) } } } } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (paper.dirty) { val t = paper.now(); Core.scope.launch(Io.disk) { Drafts.put(path, t) } } }

    fun read() {
        val at = paper.span.first + (paper.pen?.first() ?: 0)
        scope.launch {
            paper.lay()
            paper.pen?.let { it.context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0) }
            paper.pen = null
            editing = false
            list.scrollToItem(pieceOf(paper.cuts, at))
        }
    }
    fun leave() { if (paper.dirty) ask = true else close() }
    fun write() { start = paper.cuts.getOrElse(list.firstVisibleItemIndex) { 0 }; paper.part(start); finding = false; editing = true }
    BackHandler(editing && !edit && !paper.dirty) { read() }
    BackHandler(paper.dirty) { leave() }

    // ---- find ----
    val query = rememberTextFieldState()
    var hits by remember { mutableStateOf(IntArray(0)) }
    var cur by remember { mutableIntStateOf(0) }
    fun jump(i: Int) {
        val n = hits.size / 2
        if (n == 0) return
        cur = (i + n) % n
        val pen = paper.pen
        if (editing && pen != null) {
            val a = hits[cur * 2]
            val b = hits[cur * 2 + 1]
            val from = paper.span.first
            if (a >= from && b <= from + pen.edit.length()) pen.mark(a - from, b - from, p.accent.copy(alpha = .45f).toArgb())
            else { paper.mark = a to b; paper.part(a) }
        }
        else scope.launch { list.toPiece(pieceOf(paper.cuts, hits[cur * 2])) }
    }
    LaunchedEffect(finding, paper.text, editing) {
        if (!finding) { hits = IntArray(0); paper.pen?.mark(-1, 0, 0); return@LaunchedEffect }
        val text = paper.now()
        val f1 = withContext(Dispatchers.Default) { Finding(text) }
        snapshotFlow { query.text.toString() }.collectLatest { q ->
            delay(120)
            hits = withContext(Dispatchers.Default) { f1.all(q) }
            // the first one from where the reader is
            val from = if (editing) paper.span.first + (paper.pen?.first() ?: 0) else paper.cuts.getOrElse(list.firstVisibleItemIndex) { 0 }
            var i = 0
            while (i * 2 < hits.size && hits[i * 2] < from) i++
            if (hits.isNotEmpty()) jump(if (i * 2 < hits.size) i else 0)
        }
    }
    BackHandler(finding) { finding = false }

    Box(Modifier.fillMaxSize()) {
        Page(
            nameOf(path), onBack = ::leave,
            actions = {
                MenuButton(Ic.more, tr("بیشتر", "More")) {
                    listOf(
                        Entry(tr("فرستادن", "Share"), Ic.share) { desk.go.share(listOf(path)) },
                        Entry(tr("باز کردن با", "Open with"), Ic.openWith) { desk.go.openWith(path) },
                        Entry(tr("حروف بزرگ‌تر", "Larger letters"), Ic.zoomIn) { letters.value = (letters.value + 2).coerceAtMost(30) },
                        Entry(tr("حروف کوچک‌تر", "Smaller letters"), Ic.zoomOut) { letters.value = (letters.value - 2).coerceAtLeast(10) },
                        Entry(tr("جزئیات", "Details"), Ic.info) { desk.job = Job.Details(listOf(path)) },
                    )
                }
            },
        ) { pad ->
            Swap(if (paper.bad || f?.isBinary == true) 0 else if (f == null) 1 else if (editing && !f.isCut && !fixed) 2 else 3) { ph ->
                when (ph) {
                    0 -> Box(Modifier.padding(pad).fillMaxSize(), Alignment.Center) {
                        Empty(Ic.file, if (paper.bad) tr("فایل خوانده نشد", "The file could not be read") else tr("این فایل متن نیست", "This file is not a text"), action = tr("باز کردن با", "Open with")) { desk.go.openWith(path) }
                    }
                    1 -> Box(Modifier.padding(pad)) { Loading() }
                    2 -> key(paper.span) { Editor(paper, size, pad, start) }
                    else -> Reader(paper, size, pad, list, hits, cur)
                }
            }
        }
        if (f != null && !f.isBinary && !paper.bad) Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .drawBehind { drawRect(Brush.verticalGradient(listOf(p.bg.copy(alpha = 0f), p.bg.copy(alpha = .9f), p.bg))) }
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)).padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 8.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
        ) {
            ToastStrip()
            AnimatedContent(finding, transitionSpec = { (fadeIn(M.slowFade) + scaleIn(M.move(), .92f)).togetherWith(fadeOut(M.fade)).using(SizeTransform(false) { _, _ -> M.size }) }, contentAlignment = Alignment.BottomCenter, label = "") { find ->
                if (find) Field(
                    query, tr("پیدا کردن در متن", "Find in the text"), icon = Ic.search, imeAction = ImeAction.Search, action = { jump(cur + 1) }, focus = true,
                    end = {
                        val n = hits.size / 2
                        AnimatedVisibility(query.text.isNotEmpty(), enter = M.popIn, exit = M.popOut) { Txt(if (n == 0) Fmt.num(0) else Fmt.num(cur + 1) + "/" + Fmt.num(n), style = T.small, color = if (n == 0) p.danger else p.dim) }
                        IconBtn(Ic.chevronUp, tr("قبلی", "Previous"), enabled = n > 0) { jump(cur - 1) }
                        IconBtn(Ic.chevronDown, tr("بعدی", "Next"), enabled = n > 0) { jump(cur + 1) }
                    },
                ) else Glass {
                    Hands { Row(Modifier.height(56.dp).padding(horizontal = 6.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                        IconBtn(Ic.search, tr("پیدا کردن در متن", "Find in the text")) { finding = true }
                        AnimatedVisibility(editing && !f.isCut && !fixed, enter = M.popIn, exit = M.popOut) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconBtn(Ic.undo, tr("برگشت", "Undo"), enabled = paper.beat > 0) { paper.pen?.edit?.onTextContextMenuItem(android.R.id.undo) }
                                IconBtn(Ic.redo, tr("دوباره", "Redo"), enabled = paper.beat > 0) { paper.pen?.edit?.onTextContextMenuItem(android.R.id.redo) }
                                if (paper.span.first > 0 || paper.span.second < paper.text.length) {
                                    IconBtn(Ic.chevronUp, tr("بخش قبلی", "Previous part"), enabled = paper.span.first > 0) { start = paper.span.first; paper.turn(-1) }
                                    IconBtn(Ic.chevronDown, tr("بخش بعدی", "Next part"), enabled = paper.span.second < paper.text.length) { paper.turn(1); start = paper.span.first }
                                }
                                Spacer(Modifier.padding(horizontal = 4.dp))
                                Btn(tr("ذخیره", "Save"), { scope.launch { paper.save() } }, icon = Ic.check, enabled = paper.dirty, busy = paper.saving)
                            }
                        }
                        AnimatedVisibility(!editing && !f.isCut && !fixed, enter = M.popIn, exit = M.popOut) { Btn(tr("ویرایش", "Edit"), ::write, icon = Ic.edit) }
                    } }
                }
            }
        }
    }
    if (ask) Sheet({ ask = false }, tr("تغییرها ذخیره شود؟", "Save the changes?")) {
        val shut = LocalClose.current
        Buttons {
            Btn(tr("دور ریختن", "Discard"), { paper.dirty = false; Core.scope.launch(Io.disk) { Drafts.drop(path) }; shut(); close() }, Modifier.weight(1f), kind = BtnKind.SOFT)
            Btn(tr("ذخیره", "Save"), { shut(); scope.launch { if (paper.save()) close() } }, Modifier.weight(1f))
        }
    }
}

/** Lines above and below stay in sight. */
private suspend fun LazyListState.toPiece(i: Int) {
    val v = layoutInfo.visibleItemsInfo.find { it.index == i }
    if (v != null && v.offset >= 0 && v.offset + v.size < layoutInfo.viewportEndOffset / 2) return
    val back = -layoutInfo.viewportSize.height / 6
    if (kotlin.math.abs(i - firstVisibleItemIndex) > 60) scrollToItem(i, back) else animateScrollToItem(i, back)
}

@Composable
private fun Reader(paper: Paper, size: Int, pad: PaddingValues, list: LazyListState, hits: IntArray, cur: Int) {
    val p = C
    val sp by animateFloatAsState(size.toFloat(), M.move(), label = "")
    val text = paper.text
    val cuts = paper.cuts
    val scroller = rememberScroller(list)
    // the end of the text must come up over the keyboard, and over the system buttons as the bar does
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)).pinchSteps { d -> letters.value = (letters.value + d * 2).coerceIn(10, 30) }) {
        CompositionLocalProvider(LocalTextSelectionColors provides TextSelectionColors(p.accent, p.accent.copy(alpha = .32f))) {
            SelectionContainer {
                LazyColumn(Modifier.fillMaxSize(), list, SidePad(PlusEnd(pad, 90.dp), 18.dp)) {
                    items((cuts.size - 1).coerceAtLeast(0), { it }) { i ->
                        val a = cuts[i]
                        val b = cuts[i + 1].let { e -> if (e > a && e <= text.length && text[e - 1] == '\n') e - 1 else e }.coerceAtMost(text.length)
                        val s = remember(text, a, b, hits, if (hits.isEmpty()) -1 else cur, p) {
                            buildAnnotatedString {
                                append(text, a, b)
                                var h = firstHit(hits, a)
                                while (h < hits.size && hits[h] < b) {
                                    addStyle(if (h == cur * 2) SpanStyle(p.onAccent, background = p.accent) else SpanStyle(background = p.accent.copy(alpha = .3f)), (hits[h] - a).coerceAtLeast(0), (hits[h + 1] - a).coerceAtMost(b - a))
                                    h += 2
                                }
                            }
                        }
                        BasicText(s, Modifier.fillMaxWidth(), T.read.merge(color = p.text, fontSize = sp.sp, lineHeight = (sp * LEAD).sp))
                    }
                    if (paper.file?.isCut == true) item("cut") { Txt(tr("فایل بزرگ است و فقط آغاز آن اینجاست", "The file is large; only its beginning is here"), Modifier.padding(vertical = 16.dp), T.small, p.dim, 2) }
                }
            }
        }
        FastScroll(scroller, pad.calculateTopPadding(), 90.dp) { Fmt.percent(if (cuts.size > 1) it * 100 / (cuts.size - 1) else 0) }
    }
}

/** Index of the first hit that ends after [at]. */
private fun firstHit(hits: IntArray, at: Int): Int {
    var lo = 0
    var hi = hits.size / 2
    while (lo < hi) { val m = (lo + hi) / 2; if (hits[m * 2 + 1] <= at) lo = m + 1 else hi = m }
    return lo * 2
}

private class PlusEnd(private val p: PaddingValues, private val more: androidx.compose.ui.unit.Dp) : PaddingValues by p {
    override fun calculateBottomPadding() = p.calculateBottomPadding() + more
}

@Composable
private fun Editor(paper: Paper, size: Int, pad: PaddingValues, start: Int) {
    val p = C
    val d = LocalDensity.current
    val sp by animateFloatAsState(size.toFloat(), M.move(), label = "")
    val top = with(d) { pad.calculateTopPadding().roundToPx() }
    val bottom = with(d) { 84.dp.roundToPx() }
    val side = with(d) { 18.dp.roundToPx() }
    AndroidView(
        { c ->
            val plain = paper.text.length < 100_000 && Kinds.ext(nameOf(paper.path)).let { it == "txt" || it == "md" || it.isEmpty() }
            val (a, b) = paper.span
            Pen(c, paper.text.substring(a, b), plain) { paper.dirty = true; paper.beat++ }.also { pen ->
                paper.pen = pen
                pen.look(p, sp, top, bottom, side)
                val m = paper.mark
                paper.mark = null
                if (m == null) pen.begin(start - a) else pen.post { pen.mark(m.first - a, m.second - a, p.accent.copy(alpha = .45f).toArgb()) }
            }
        },
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
        onRelease = { if (paper.pen === it) paper.pen = null },
    ) { it.look(p, sp, top, bottom, side) }
}
