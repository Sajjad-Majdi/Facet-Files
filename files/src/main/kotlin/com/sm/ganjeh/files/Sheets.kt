package com.sm.ganjeh.files

import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.fileText
import com.sm.ganjeh.design.pathText
import com.sm.ganjeh.design.parts
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Out
import com.sm.ganjeh.core.ops.Checksum
import com.sm.ganjeh.core.ops.Checksums
import com.sm.ganjeh.core.ops.DiskMap
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.Names
import com.sm.ganjeh.core.ops.Reason
import com.sm.ganjeh.core.ops.Zips
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.Jalali
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Bar
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.Buttons
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Chip
import com.sm.ganjeh.design.Field
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Icon
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Sheet
import com.sm.ganjeh.design.SwapIcon
import com.sm.ganjeh.design.Switch
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Tabs
import com.sm.ganjeh.design.Thumb
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.say
import com.sm.ganjeh.design.shimmer
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tell
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job as Work
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.TimeZone
import com.sm.ganjeh.core.ops.Entry as Disk

/** Draws the sheet that [Desk.job] asks for. */
@Composable
fun JobSheets(desk: Desk) {
    val j = desk.job ?: return
    val close = { if (desk.job === j) desk.job = null }
    androidx.compose.runtime.key(j) {
        when (j) {
            is Job.New -> NameSheet(
                if (j.folder) tr("پوشه تازه", "New folder") else tr("فایل متنی تازه", "New text file"), j.dir, if (j.folder) tr("پوشه تازه", "New folder") else tr("متن تازه", "New text") + ".txt",
                j.folder, null, tr("ساختن", "Create"), if (j.folder) Ic.folder else Ic.letterText, close,
            ) { n ->
                if (j.folder) FileOps.newFolder(j.dir, n).tell { desk.made = it.results }
                else FileOps.newFile(j.dir, n).tell { s -> desk.made = s.results; s.results.firstOrNull()?.let { if (Kinds.of(n).let { k -> k == Kind.TEXT || k == Kind.SUBTITLE }) desk.edit(it) } }
            }

            is Job.Rename -> NameSheet(tr("تغییر نام", "Rename"), parentOf(j.e.path), j.e.name, j.e.isDir, j.e.name, tr("تغییر نام", "Rename"), Ic.edit, close) { n ->
                FileOps.rename(j.e.path, n).tell { desk.made = it.results }
            }

            is Job.Zip -> NameSheet(
                tr("فشرده‌سازی", "Zip"), j.dir, (j.l.singleOrNull()?.let { it.name.substring(0, Names.stemEnd(it.name, it.isDir)) } ?: if (j.dir == rootOf(j.dir)) tr("فشرده", "Archive") else nameOf(j.dir)) + ".zip",
                false, null, tr("ساختن", "Create"), Ic.zip, close,
            ) { n -> FileOps.zip(j.l.map { it.path }, "${j.dir}/" + if (n.endsWith(".zip", true)) n else "$n.zip").tell { desk.made = it.results } }

            is Job.Many -> ManySheet(j.l, close) { desk.made = it }
            is Job.Details -> DetailsSheet(j.l, close)
            is Job.Apk -> ApkSheet(j.path, close)
        }
    }
}

/** The names of a folder in small letters, and whether its storage limits the letters. */
private class Around(val names: Set<String>, val fat: Boolean)

@Composable
private fun rememberAround(dir: String) = produceState<Around?>(null, dir) {
    value = withContext(Io.disk) { Around(File(dir).list()?.mapTo(HashSet()) { it.lowercase() } ?: emptySet(), runCatching { FileOps.fs.volume(dir).fat }.getOrDefault(false)) }
}

/** One name, checked while it is written. [old] = the present name of a rename. The name is selected without its ending. */
@Composable
private fun NameSheet(title: String, dir: String, start: String, isDir: Boolean, old: String?, action: String, icon: Icon, onClose: () -> Unit, onName: (String) -> Unit) = Sheet(onClose, title) {
    val close = LocalClose.current
    val around by rememberAround(dir)
    Box(Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
        val a = around
        if (a == null) { Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().heightIn(min = 54.dp).shimmer(S.small)); return@Box }
        val state = rememberSaveable(saver = TextFieldState.Saver) {
            val s = if (old == null && start.lowercase() in a.names) Names.free(start, isDir) { it.lowercase() in a.names } else start
            TextFieldState(s, TextRange(0, Names.stemEnd(s, isDir)))
        }
        fun problem(name: String): Reason? = when {
            name.isEmpty() -> null
            else -> Names.problem(name, a.fat) ?: if (name.lowercase() in a.names && name.lowercase() != old?.lowercase()) Reason.NameTaken else null
        }
        val name = state.text.toString().trim()
        val wrong = problem(name)
        val ok = name.isNotEmpty() && wrong == null
        // reads the field itself: the keyboard may still hold this function from an earlier look of the sheet
        val go = remember(state, a) {
            {
                val n = state.text.toString().trim()
                if (n.isNotEmpty() && problem(n) == null) { if (n != old) onName(n); close() }
            }
        }
        Column {
            Field(state, tr("نام", "Name"), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), icon, error = wrong?.let { say(it) }, action = go, focus = true)
            Buttons(field = true) {
                Btn(tr("انصراف", "Cancel"), close, Modifier.weight(1f), kind = BtnKind.SOFT)
                Btn(action, go, Modifier.weight(1f), enabled = ok)
            }
        }
    }
}

private fun dateName(ms: Long): String {
    val d = Fmt.dateOf(Fmt.epochDay(ms, TimeZone.getDefault()))
    return "%04d-%02d-%02d".format(java.util.Locale.ROOT, Jalali.year(d), Jalali.month(d), Jalali.day(d))
}

/** New names for many things, with every result on screen before anything happens. */
@Composable
private fun ManySheet(items: List<Disk>, onClose: () -> Unit, onDone: (List<String>) -> Unit) = Sheet(onClose, tr("تغییر نام گروهی", "Rename all"), scroll = false) {
    val close = LocalClose.current
    val around by rememberAround(parentOf(items[0].path))
    var mode by rememberSaveable { mutableIntStateOf(0) }
    val pattern = rememberTextFieldState(if (com.sm.ganjeh.design.Lang.fa) "{نام} {۱}" else "{name} {1}")
    val find = rememberTextFieldState()
    val with = rememberTextFieldState()
    var names by remember { mutableStateOf(items.map { it.name }) }
    var wrong by remember { mutableStateOf<List<Reason?>>(List(items.size) { null }) }
    LaunchedEffect(mode, around) {
        val a = around ?: return@LaunchedEffect
        val rest = a.names - items.mapTo(HashSet()) { it.name.lowercase() }
        snapshotFlow { Triple(pattern.text.toString(), find.text.toString(), with.text.toString()) }.collectLatest { (p, f, w) ->
            val n = withContext(Dispatchers.Default) {
                val l = if (mode == 0) Batch.byPattern(p, items, ::dateName) else Batch.byReplace(f, w, items)
                l to Batch.problems(l, rest, a.fat)
            }
            names = n.first
            wrong = n.second
        }
    }
    Tabs(listOf(tr("الگو", "Pattern"), tr("جایگزینی", "Replace")), mode) { mode = it }
    AnimatedVisibility(mode == 0, enter = M.growIn, exit = M.growOut) {
        Column {
            Field(pattern, tr("الگوی نام", "Name pattern"), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), Ic.edit)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
                for ((t, text) in listOf(tr("{نام}", "{name}") to tr("نام", "Name"), tr("{۰۰۱}", "{001}") to tr("شماره", "Number"), tr("{تاریخ}", "{date}") to tr("تاریخ", "Date")))
                    Chip(text, icon = Ic.plus) { pattern.edit { val s = selection; replace(s.min, s.max, t); selection = TextRange(s.min + t.length) } }
            }
        }
    }
    AnimatedVisibility(mode == 1, enter = M.growIn, exit = M.growOut) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
            Field(find, tr("این", "Find"), Modifier.weight(1f))
            Field(with, tr("بشود", "Replace with"), Modifier.weight(1f))
        }
    }
    LazyColumn(Modifier.fillMaxWidth().weight(1f, false).padding(top = 6.dp)) {
        itemsIndexed(items, { _, e -> e.path }) { i, e ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 5.dp)) {
                Txt(e.name, style = T.small, color = C.dim, middle = true)
                val r = wrong.getOrNull(i)
                SwapText(fileText(names.getOrElse(i) { e.name }.ifEmpty { "…" }) + if (r != null) "   " + say(r) else "", color = if (r != null) C.danger else C.text)
            }
        }
    }
    val change = names.indices.any { names[it] != items[it].name }
    val ok = change && wrong.all { it == null } && around != null
    Buttons(field = true) {
        Btn(tr("انصراف", "Cancel"), close, Modifier.weight(1f), kind = BtnKind.SOFT)
        Btn(tr("تغییر نام", "Rename"), { FileOps.renameMany(items.mapIndexed { i, e -> e.path to names[i] }).tell { onDone(it.results) }; close() }, Modifier.weight(1f), enabled = ok)
    }
}

/** View and order of one folder. */
@Composable
fun WaySheet(way: Way, onWay: (Way) -> Unit, onClose: () -> Unit) = Sheet(onClose, tr("نمایش و ترتیب", "View and order")) {
    Tabs(listOf(tr("فهرست", "List"), tr("کاشی", "Tiles"), tr("کاشی ریز", "Small tiles")), way.level, icons = listOf(Ic.list, Ic.grid, Ic.grip)) { onWay(way.copy(level = it)) }
    for (b in By.entries) {
        val on = way.by == b
        val name = when (b) { By.NAME -> tr("نام", "Name"); By.DATE -> tr("تاریخ", "Date"); By.SIZE -> tr("اندازه", "Size"); By.TYPE -> tr("نوع", "Type") }
        val sub = when (b) {
            By.NAME, By.TYPE -> if (way.down) tr("از آخر الفبا", "Z to A") else tr("از اول الفبا", "A to Z")
            By.DATE -> if (way.down) tr("تازه‌ترین اول", "Newest first") else tr("قدیمی‌ترین اول", "Oldest first")
            By.SIZE -> if (way.down) tr("بزرگ‌ترین اول", "Largest first") else tr("کوچک‌ترین اول", "Smallest first")
        }
        Line(
            name, icon = when (b) { By.NAME -> Ic.type; By.DATE -> Ic.calendar; By.SIZE -> Ic.storage; By.TYPE -> Ic.tag }, sub = if (on) sub else null,
            tail = { AnimatedVisibility(on, enter = M.popIn, exit = M.popOut) { SwapIcon(if (way.down) Ic.arrowDown else Ic.arrowUp, color = C.accent) } },
        ) { onWay(if (on) way.copy(down = !way.down) else way.copy(by = b, down = b == By.DATE || b == By.SIZE)) }
    }
    var all by remember { mutableStateOf(FolderState.oneForAll) }
    fun set(on: Boolean) { all = on; FolderState.forAll(on, way) }
    Line(tr("همین ترتیب برای همه پوشه‌ها", "Same order for all folders"), icon = Ic.folder, lines = 2, end = { Switch(all, onChange = ::set) }) { set(!all) }
}

fun kindName(k: Kind): String = when (k) {
    Kind.FOLDER -> tr("پوشه", "Folder")
    Kind.IMAGE -> tr("عکس", "Photo")
    Kind.VIDEO -> tr("ویدیو", "Video")
    Kind.AUDIO -> tr("صدا", "Audio")
    Kind.DOC -> tr("سند", "Document")
    Kind.PDF -> "PDF"
    Kind.TEXT -> tr("متن", "Text")
    Kind.ZIP -> tr("فشرده", "Archive")
    Kind.APK -> tr("فایل نصب", "App installer")
    Kind.SUBTITLE -> tr("زیرنویس", "Subtitles")
    Kind.OTHER -> tr("فایل", "File")
}

@Composable
private fun Fact(label: String, value: String, copy: String? = null) {
    if (value.isEmpty()) return
    val m = if (copy != null) Modifier.tap(0.dp, .012f, label = tr("کپی", "Copy")) { copyText(copy) } else Modifier
    Row(m.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 20.dp, vertical = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Txt(label, Modifier.width(76.dp), T.small, C.dim)
        SwapText(value, Modifier.weight(1f), lines = if (copy != null) 5 else 1, ltr = copy != null)
        if (copy != null) Glyph(Ic.copy, size = 17.dp, color = C.faint)
    }
}

/** What is inside pictures, films and songs, in the order it is shown. */
private fun inside(path: String, kind: Kind): List<Pair<String, String>> = try {
    when (kind) {
        Kind.IMAGE -> BitmapFactory.Options().apply { inJustDecodeBounds = true; BitmapFactory.decodeFile(path, this) }.let {
            if (it.outWidth > 0) listOf(tr("ابعاد", "Pixels") to Fmt.digits("${it.outWidth} × ${it.outHeight}")) else emptyList()
        }
        Kind.VIDEO, Kind.AUDIO -> MediaMetadataRetriever().use { r ->
            r.setDataSource(path)
            fun g(k: Int) = r.extractMetadata(k)?.trim().orEmpty()
            buildList {
                g(MediaMetadataRetriever.METADATA_KEY_DURATION).toLongOrNull()?.let { add(tr("مدت", "Length") to Fmt.time(it)) }
                if (kind == Kind.VIDEO) {
                    val w = g(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    val h = g(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    val turned = (g(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).toIntOrNull() ?: 0) % 180 != 0
                    if (w.isNotEmpty()) add(tr("ابعاد", "Pixels") to Fmt.digits(if (turned) "$h × $w" else "$w × $h"))
                } else {
                    add(tr("نام آهنگ", "Title") to com.sm.ganjeh.core.text.Repair.tag(g(MediaMetadataRetriever.METADATA_KEY_TITLE)))
                    add(tr("هنرمند", "Artist") to com.sm.ganjeh.core.text.Repair.tag(g(MediaMetadataRetriever.METADATA_KEY_ARTIST)))
                    add(tr("آلبوم", "Album") to com.sm.ganjeh.core.text.Repair.tag(g(MediaMetadataRetriever.METADATA_KEY_ALBUM)))
                }
                g(MediaMetadataRetriever.METADATA_KEY_BITRATE).toLongOrNull()?.let { add(tr("نرخ داده", "Bit rate") to Fmt.digits("${it / 1000} kbps")) }
            }
        }
        Kind.PDF -> ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            android.graphics.pdf.PdfRenderer(fd).use { listOf(tr("صفحه‌ها", "Pages") to Fmt.num(it.pageCount)) }
        }
        else -> emptyList()
    }
} catch (e: Exception) {
    warn("details $path", e)
    emptyList()
}

@Composable
fun DetailsSheet(paths: List<String>, onClose: () -> Unit) = Sheet(onClose, if (paths.size > 1) tr("جزئیات", "Details") else null) {
    val one = paths.singleOrNull()
    var size by remember { mutableStateOf<Long?>(null) }
    var files by remember { mutableIntStateOf(0) }
    val self by produceState<Disk?>(null) { value = one?.let { withContext(Io.disk) { val f = File(it); Disk(it, f.name, f.isDirectory, f.length(), f.lastModified()) } } }
    val facts by produceState(emptyList<Pair<String, String>>()) {
        if (one != null) value = withContext(Dispatchers.IO) {
            val k = Kinds.of(nameOf(one))
            if (isZip(one)) runCatching { Zips.open(one) }.map { z -> listOf(tr("درون آن", "Inside") to parts(Fmt.count(z.files, "فایل", "file", "files"), Fmt.size(z.size))) }.getOrDefault(emptyList()) else inside(one, k)
        }
    }
    // one walk off the main thread; the numbers on screen move a few times a second, not once per file
    LaunchedEffect(Unit) {
        withContext(Io.disk) {
            var done = 0L
            var n = 0
            var told = 0L
            for (p in paths) {
                val f = File(p)
                if (f.isDirectory) {
                    var last: com.sm.ganjeh.core.ops.DiskNode? = null
                    DiskMap.scan(p).collect { last = it; size = done + it.size; files = n + it.files }
                    last?.let { done += it.size; n += it.files }
                } else { done += f.length(); n++; ensureActive() }
                val now = SystemClock.uptimeMillis()
                if (now - told >= 80) { told = now; size = done; files = n }
            }
            size = done
            files = n
        }
    }
    if (one != null) {
        val e = self
        val kind = if (e?.isDir == true) Kind.FOLDER else Kinds.of(nameOf(one))
        // the top folder of a storage is named after the storage, not "0"
        val title = if (one == rootOf(one)) Volumes.title(one) else nameOf(one)
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            // file or folder is not known before the first look: no icon of the wrong kind
            Swap(if (e == null) null else kind, Modifier.size(64.dp)) { k ->
                if (k == null) Box(Modifier.fillMaxSize().shimmer(S.small))
                else if (k == Kind.FOLDER) FolderArt(rememberPeek(one, e?.modified ?: 0), Modifier.fillMaxSize(), 64.dp)
                else Thumb(e?.let { Kinds.thumb(one, it.modified) }, Modifier.fillMaxSize(), 64.dp, S.shapeSmall, k)
            }
            Column(Modifier.weight(1f)) {
                Txt(title, style = T.head, lines = 3)
                val ext = Kinds.ext(nameOf(one))
                SwapText(if (e == null) " " else parts(kindName(kind), if (kind != Kind.FOLDER && kind != Kind.PDF) ext.uppercase() else null), style = T.small, color = C.dim)
            }
        }
        size?.let { s -> Fact(tr("اندازه", "Size"), parts(Fmt.size(s), if (kind == Kind.FOLDER || s < 1000) null else Fmt.count(s, "بایت", "byte", "bytes"))) }
        if (kind == Kind.FOLDER) Fact(tr("درون آن", "Inside"), Fmt.count(files, "فایل", "file", "files"))
        for ((a, b) in facts) Fact(a, b)
        e?.let { Fact(tr("تغییر", "Changed"), Fmt.dateTime(it.modified)) }
        Fact(tr("نشانی", "Path"), pathText(one), one)
        AnimatedVisibility(e != null && !e.isDir, enter = M.growIn, exit = M.growOut) { Column { Sum("MD5", one); Sum("SHA-256", one) } }
    } else {
        Fact(tr("تعداد", "Selected"), Fmt.count(paths.size, "مورد", "item", "items"))
        Fact(tr("فایل‌ها", "Files"), Fmt.count(files, "فایل", "file", "files"))
        size?.let { Fact(tr("اندازه", "Size"), Fmt.size(it)) }
    }
}

/** A checksum that is worked out when it is asked for. */
@Composable
private fun Sum(name: String, path: String) {
    var now by remember { mutableStateOf<Checksum?>(null) }
    var bad by remember { mutableStateOf(false) }
    var work by remember { mutableStateOf<Work?>(null) }
    val scope = rememberCoroutineScope()
    val v = now?.value
    Column(
        Modifier.tap(0.dp, .012f) {
            if (v != null) copyText(v) else if (work?.isActive != true) {
                bad = false
                work = scope.launch {
                    try { (if (name == "MD5") Checksums.md5(path) else Checksums.sha256(path)).collect { now = it } } catch (e: java.io.IOException) { warn("sum", e); bad = true }
                }
            }
        }.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 20.dp, vertical = 4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(name, Modifier.width(76.dp), T.small, C.dim)
            Box(Modifier.weight(1f).heightIn(min = 26.dp), Alignment.CenterStart) {
                val n = now
                when {
                    v != null -> SwapText(v, style = T.small, lines = 3, ltr = true)
                    bad -> SwapText(say(Reason.ReadError), style = T.small, color = C.danger)
                    n != null -> Bar(if (n.total > 0) n.bytes.toFloat() / n.total else 0f)
                    else -> SwapText(tr("محاسبه", "Work out"), style = T.small, color = C.accent)
                }
            }
            AnimatedVisibility(v != null, enter = M.popIn, exit = M.popOut) { Glyph(Ic.copy, size = 17.dp, color = C.faint) }
        }
    }
}

/** [installed] and [has] = name and number of the version on the phone; [launch] opens it. */
private class Apk(val label: String, val code: Long, val version: String, val installed: String?, val has: Long?, val launch: Intent?, val minSdk: Int)

/** What an app installer brings, and the button that hands it to the system. */
@Composable
private fun ApkSheet(path: String, onClose: () -> Unit) = Sheet(onClose) {
    val close = LocalClose.current
    val c = androidx.compose.ui.platform.LocalContext.current
    val desk = LocalDesk.current
    var read by remember { mutableStateOf(false) }
    val a by produceState<Apk?>(null) {
        value = withContext(Dispatchers.IO) {
            try {
                val pm = Core.app.packageManager
                pm.getPackageArchiveInfo(path, 0)?.let { i ->
                    val ai = i.applicationInfo ?: return@let null
                    ai.sourceDir = path
                    ai.publicSourceDir = path
                    val old = runCatching { pm.getPackageInfo(i.packageName, 0) }.getOrNull()
                    Apk(ai.loadLabel(pm).toString(), i.longVersionCode, i.versionName.orEmpty(), old?.versionName, old?.longVersionCode, old?.let { pm.getLaunchIntentForPackage(i.packageName) }, ai.minSdkVersion)
                }
            } catch (e: Exception) { warn("apk", e); null }
        }
        read = true
    }
    val f = remember { File(path) }
    val size by produceState(0L) { value = withContext(Io.disk) { f.length() } }
    val time by produceState(0L) { value = withContext(Io.disk) { f.lastModified() } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (time > 0) Thumb(Kinds.thumb(path, time), Modifier.size(64.dp), 64.dp, S.shapeCard, Kind.APK) else Box(Modifier.size(64.dp).shimmer(S.card))
        SwapText(a?.label ?: fileText(nameOf(path)), Modifier.weight(1f), T.head)
    }
    Fact(tr("نسخه", "Version"), a?.version.orEmpty())
    a?.installed?.let { Fact(tr("نصب‌شده", "Installed"), it) }
    if (size > 0) Fact(tr("اندازه", "Size"), Fmt.size(size))
    val old = a?.let { it.minSdk > Build.VERSION.SDK_INT } == true
    AnimatedVisibility(read && a == null || old, enter = M.growIn, exit = M.growOut) {
        Txt(if (old) tr("این برنامه اندروید تازه‌تری می‌خواهد", "This app needs a newer Android") else tr("این فایل نصب خراب است", "This installer is damaged"), Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = C.danger, lines = 2)
    }
    val has = a?.has
    AnimatedVisibility(has != null && has > a!!.code, enter = M.growIn, exit = M.growOut) {
        Txt(tr("نسخه تازه‌تری از این برنامه نصب است", "A newer version of this app is installed"), Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = C.dim, lines = 2)
    }
    Line(tr("دیدن محتوا", "See the contents"), icon = Ic.zip, onward = true) { close(); desk.stack.push(Place.Zip(path)) }
    fun install() {
        if (!Out.install(c, path)) Toaster.show(tr("نصب‌کننده‌ای پیدا نشد", "No installer was found"), danger = true)
        close()
    }
    // an older or the same one is on the phone, a newer one, or none
    val state = a?.let { x -> x.has?.let { if (it < x.code) 1 else if (it == x.code) 2 else 3 } ?: 0 } ?: -1
    AnimatedContent(state, transitionSpec = { fadeIn(M.slowFade).togetherWith(fadeOut(M.fade)) }, label = "") { st ->
        Buttons {
            val open = if (st >= 2) a?.launch else null
            if (st == 2) Btn(tr("نصب دوباره", "Install again"), ::install, Modifier.weight(1f), kind = if (open != null) BtnKind.SOFT else BtnKind.MAIN, enabled = !old)
            if (open != null) Btn(tr("باز کردن", "Open"), {
                runCatching { c.startActivity(Intent(open).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { warn("open app", it); Toaster.show(tr("برنامه باز نشد", "The app did not open"), danger = true) }
                close()
            }, Modifier.weight(1f))
            if (st < 2) Btn(if (st == 1) tr("به‌روزرسانی", "Update") else tr("نصب", "Install"), ::install, Modifier.weight(1f), enabled = st >= 0 && !old)
        }
    }
}
