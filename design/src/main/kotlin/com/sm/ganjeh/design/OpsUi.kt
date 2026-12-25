package com.sm.ganjeh.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.ops.Choice
import com.sm.ganjeh.core.ops.Clash
import com.sm.ganjeh.core.ops.Entry as DiskEntry
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.Op
import com.sm.ganjeh.core.ops.OpKind
import com.sm.ganjeh.core.ops.OpState
import com.sm.ganjeh.core.ops.Reason
import com.sm.ganjeh.core.ops.Summary
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.warn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Why something could not be done, for people. */
fun say(r: Reason): String = when (r) {
    Reason.NoSpace -> tr("فضای کافی نیست", "Not enough space")
    Reason.ReadOnly -> tr("اینجا قابل نوشتن نیست", "This place is read-only")
    Reason.VolumeGone -> tr("حافظه جدا شد", "The storage was removed")
    Reason.Missing -> tr("دیگر آنجا نیست", "It is no longer there")
    Reason.Denied -> tr("اندروید اجازه نمی‌دهد", "Android does not allow it")
    Reason.NameTaken -> tr("این نام تکراری است", "This name is taken")
    Reason.BadName -> tr("این نام پذیرفته نیست", "This name cannot be used")
    Reason.NameTooLong -> tr("نام خیلی بلند است", "The name is too long")
    Reason.TooBig -> tr("فایل برای این حافظه بزرگ است", "The file is too big for this storage")
    Reason.IntoItself -> tr("پوشه در خودش جا نمی‌شود", "A folder cannot go into itself")
    Reason.SamePlace -> tr("همین حالا آنجاست", "It is already there")
    Reason.Changed -> tr("فایل در میانه کار تغییر کرد", "The file changed meanwhile")
    Reason.Damaged, Reason.ReadError -> tr("فایل سالم خوانده نشد", "The file could not be read")
    Reason.NoTrash -> tr("سطل زباله ساخته نشد", "The trash could not be made")
    Reason.BadZip -> tr("فایل فشرده خراب است", "The archive is damaged")
    Reason.Encrypted -> tr("فایل فشرده رمز دارد", "The archive has a password")
    Reason.Unsupported, Reason.Unknown -> tr("انجام نشد", "It did not work")
}

fun say(k: OpKind): String = when (k) {
    OpKind.Copy -> tr("کپی", "Copying")
    OpKind.Move -> tr("انتقال", "Moving")
    OpKind.Trash, OpKind.Delete -> tr("حذف", "Deleting")
    OpKind.EmptyTrash -> tr("خالی کردن سطل زباله", "Emptying the trash")
    OpKind.Restore, OpKind.Undo -> tr("برگرداندن", "Restoring")
    OpKind.Rename -> tr("تغییر نام", "Renaming")
    OpKind.NewFolder, OpKind.NewFile -> tr("ساختن", "Creating")
    OpKind.Zip -> tr("فشرده‌سازی", "Compressing")
    OpKind.Unzip -> tr("باز کردن فایل فشرده", "Extracting")
    OpKind.Replace -> tr("ذخیره", "Saving")
}

private fun things(n: Int) = Fmt.count(n, "مورد", "item", "items")

/** The sentence after an operation, null = nothing to say. */
private fun done(k: OpKind, s: Summary): String? = when (k) {
    OpKind.Copy -> tr("${things(s.files)} کپی شد", "${things(s.files)} copied")
    OpKind.Move -> tr("${things(s.files)} منتقل شد", "${things(s.files)} moved")
    OpKind.Trash -> tr("${things(s.files)} به سطل زباله رفت", "${things(s.files)} moved to trash")
    OpKind.Delete -> tr("${things(s.files)} حذف شد", "${things(s.files)} deleted")
    OpKind.EmptyTrash -> tr("سطل زباله خالی شد", "The trash is empty")
    OpKind.Restore -> tr("${things(s.files)} برگشت", "${things(s.files)} restored")
    OpKind.Rename -> tr("نام تغییر کرد", "Renamed")
    OpKind.Zip -> tr("فایل فشرده ساخته شد", "Archive created")
    OpKind.Unzip -> tr("${things(s.files)} باز شد", "${things(s.files)} extracted")
    OpKind.NewFolder, OpKind.NewFile, OpKind.Replace, OpKind.Undo -> null
}

/**
 * Follows an operation to its end and tells the user in one short line, with undo where that works. Use it for every [FileOps] call of the UI:
 * `FileOps.trash(paths).tell()`. [then] gets the summary on the main thread when at least a part was done; [whole] is called
 * only when it came to its end without a failure and did something.
 */
fun Op.tell(quiet: Boolean = false, whole: () -> Unit = {}, then: (Summary) -> Unit = {}): Op {
    Core.scope.launch(Dispatchers.Main) {
        val end = await()
        val s = end.summary
        for (f in s.failed) warn("$kind ${f.path}: ${f.reason} ${f.detail}")
        val undo = { undo()?.tell(quiet = true); Unit }
        when {
            end is OpState.Failed -> { warn("$kind failed: ${end.reason} ${end.detail}"); Toaster.show(say(end.reason), if (canUndo) tr("برگرداندن", "Undo") else null, true, undo) }
            end is OpState.Cancelled -> if (canUndo) Toaster.undo(tr("متوقف شد", "Stopped"), undo)
            s.failedCount > 0 -> Toaster.show(
                tr("${things(s.failedCount)} انجام نشد", "${things(s.failedCount)} failed") + (s.failed.firstOrNull()?.let { ": " + say(it.reason) } ?: ""),
                if (canUndo) tr("برگرداندن", "Undo") else null, true, undo,
            )
            !quiet -> done(kind, s)?.takeIf { s.files > 0 }?.let { if (canUndo) Toaster.undo(it, undo) else Toaster.show(it) }
        }
        if (end is OpState.Done && s.failedCount == 0 && (s.files > 0 || s.results.isNotEmpty())) whole()
        if (end is OpState.Done || s.files > 0) then(s)
    }
    return this
}

/** Every delete button of the app asks here where the things go: to the trash, or away for good. The sheet itself is the question, nothing asks again. */
object Deleting {
    internal class Wish(val title: String, val trash: () -> Unit, val forever: () -> Unit)

    internal var now by mutableStateOf<Wish?>(null)

    fun ask(title: String, trash: () -> Unit, forever: () -> Unit) { now = Wish(title, trash, forever) }

    /** For plain files; [done] is called when one of the two was chosen, so that a selection stays when nothing was. */
    fun files(paths: List<String>, done: () -> Unit = {}) {
        if (paths.isEmpty()) return
        // "forever" takes all that lies in a folder: the question says so
        val dirs = if (paths.size > 300) 0 else paths.count { java.io.File(it).isDirectory }
        val what = when (dirs) {
            0 -> things(paths.size)
            paths.size -> tr("${Fmt.count(dirs, "پوشه", "folder", "folders")} با همه محتوا", "${Fmt.count(dirs, "پوشه", "folder", "folders")} with everything inside")
            else -> tr("${things(paths.size)} با همه محتوای پوشه‌ها", "${things(paths.size)} with everything inside the folders")
        }
        ask(tr("حذف $what", "Delete $what"), { FileOps.trash(paths).tell(); done() }, { FileOps.deleteForever(paths).tell(); done() })
    }
}

@Composable
private fun DeleteSheet() {
    val w = Deleting.now ?: return
    key(w) {
        // a question nobody answered goes with its window; it must not come up over another one
        androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { if (Deleting.now === w) Deleting.now = null }
        Sheet({ if (Deleting.now === w) Deleting.now = null }, w.title) {
            val close = LocalClose.current
            // two quick taps are one answer
            var said by remember { mutableStateOf(false) }
            fun say(f: () -> Unit) { if (said) return; said = true; f(); close() }
            SafeOrWipe(
                tr("سطل زباله", "To the trash"), Ic.trash, { say(w.trash) }, tr("حذف همیشگی", "Delete forever"), { say(w.forever) },
                Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp), hold = true,
            )
        }
    }
}

/** Opens the question of the running operation and the one of [Deleting], wherever the user is. Every window that starts operations has it once. */
@Composable
fun Clashes() {
    DeleteSheet()
    val op by FileOps.current.collectAsStateWithLifecycle()
    var held by remember { mutableStateOf<Pair<Op, Clash>?>(null) }
    op?.let { o ->
        val st by o.state.collectAsStateWithLifecycle()
        (st as? OpState.Asking)?.let { if (held?.second !== it.clash) held = o to it.clash }
    }
    held?.let { h -> key(h.second) { ClashSheet(h.first, h.second) { if (held === h) held = null } } }
}

/** The question when two things want the same name. */
@Composable
fun ClashSheet(op: Op, clash: Clash, onClose: () -> Unit) {
    var all by remember { mutableStateOf(true) }
    var answered by remember { mutableStateOf(false) }
    Sheet({ if (!answered) op.cancel(); onClose() }, tr("این نام تکراری است", "This name is taken")) {
        val close = LocalClose.current
        // answered somewhere else, or stopped from the notification: the question is over
        val st by op.state.collectAsStateWithLifecycle()
        LaunchedEffect(st) { if ((st as? OpState.Asking)?.clash !== clash) { answered = true; close() } }
        fun give(c: Choice) { answered = op.answer(clash, c, all); close() }
        Side(tr("تازه", "New"), clash.new)
        Side(tr("موجود", "Existing"), clash.old)
        Line(tr("برای همه موارد تکراری", "For all taken names"), end = { Switch(all) { all = it } }) { all = !all }
        if (Choice.Merge in clash.choices) Buttons {
            Btn(tr("رد شدن", "Skip"), { give(Choice.Skip) }, Modifier.weight(1f), kind = BtnKind.SOFT)
            Btn(tr("هر دو بماند", "Keep both"), { give(Choice.KeepBoth) }, Modifier.weight(1f), kind = BtnKind.SOFT)
            Btn(tr("ادغام", "Merge"), { give(Choice.Merge) }, Modifier.weight(1f))
        } else Buttons {
            Btn(tr("رد شدن", "Skip"), { give(Choice.Skip) }, Modifier.weight(1f), kind = BtnKind.SOFT)
            if (Choice.Replace in clash.choices) Btn(tr("جایگزین", "Replace"), { give(Choice.Replace) }, Modifier.weight(1f), kind = BtnKind.SOFT)
            Btn(tr("هر دو بماند", "Keep both"), { give(Choice.KeepBoth) }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Side(label: String, e: DiskEntry) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Thumb(if (e.isDir) null else Kinds.thumb(e.path, e.modified), Modifier.size(48.dp), 48.dp, kind = if (e.isDir) Kind.FOLDER else Kinds.of(e.name))
    Column(Modifier.weight(1f)) {
        Txt(e.name, middle = true)
        Txt(parts(label, if (e.isDir) null else Fmt.size(e.size), Fmt.dateTime(e.modified)), style = T.small, color = C.dim)
    }
}
