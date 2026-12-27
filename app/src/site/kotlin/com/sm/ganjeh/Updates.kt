package com.sm.ganjeh

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.Bar
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.Buttons
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Head
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.IconBtn
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Ring
import com.sm.ganjeh.design.Rolling
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Sheet
import com.sm.ganjeh.design.Strip
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.Switch
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import com.sm.update.Update
import java.io.File

/** Only in the copy of Sajjad Store; the copy for app stores has the empty file in src/store. */
const val UPDATES = true

private fun updates(c: Context): Update = Update.of(c, "facet-files").also { u ->
    // test builds only: another address in place of the store
    if (BuildConfig.DEBUG) File(c.filesDir, "update.to").takeIf { it.exists() }?.let { u.practice(it.readText().trim()) }
}

/** After the start, once a day at most. One message in the status bar per version, where messages are allowed anyway. */
fun lookForUpdate(a: Activity) {
    val u = updates(a)
    u.look(false) { r ->
        if (r == Update.NEWER && u.notice()) u.tell(
            R.drawable.ic_note, 0xFFE0A030.toInt(), tr("نسخه‌ی تازه", "New version"), tr("نسخه‌ی تازه‌ی فایل‌نما", "New version of Facet Files"),
            tr("نسخه‌ی ${Fmt.digits(u.found().version)} آماده است", "Version ${u.found().version} is ready"),
            Intent(a, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
        )
    }
}

/** Everything of the updater that is drawn, taken once per change, so that a strip can leave with its last words. */
private data class Shown(val state: Int, val fault: Int, val version: String, val bytes: Long, val news: String, val part: Float) {
    val busy get() = state == Update.LOADING
    val title: String
        get() = when (state) {
            Update.LOADING -> tr("در حال گرفتن نسخه‌ی $version", "Getting version $version")
            Update.READY -> tr("نسخه‌ی $version آماده‌ی نصب است", "Version $version is ready to install")
            Update.FAILED -> when (fault) {
                Update.WRONG -> tr("فایل گرفته‌شده درست نبود و پاک شد", "The file was not right and is deleted")
                Update.ROOM -> tr("جای خالی گوشی کافی نیست", "Not enough free space")
                else -> tr("دریافت کامل نشد", "The download did not finish")
            }

            else -> tr("نسخه‌ی $version آمده است", "Version $version is here")
        }
}

@Composable
private fun watch(u: Update): Shown? {
    var n by remember { mutableIntStateOf(0) }
    DisposableEffect(u) {
        val w = Update.Watcher { n++ }
        u.watch(w); n++
        onDispose { u.leave(w) }
    }
    return n.let { u.found()?.takeIf { u.state() != Update.NONE }?.let { Shown(u.state(), u.fault(), Fmt.digits(it.version), it.bytes, if (Fmt.fa) it.fa else it.en, u.part()) } }
}

private fun install(u: Update, a: Activity?) {
    if (a != null && !u.install(a)) Toaster.show(tr("نصب‌کننده‌ی گوشی باز نشد", "The phone's installer did not open"), danger = true)
}

/** Above the dock until it is put off; a tap opens the sheet with what is new. */
@Composable
fun UpdateStrip() {
    val c = LocalContext.current
    val a = LocalActivity.current
    val u = remember { updates(c) }
    val now = watch(u)?.takeIf { u.notice() }
    var last by remember { mutableStateOf(now) }
    if (now != null) last = now
    var open by remember { mutableStateOf(false) }
    Strip(now != null && Toaster.now == null, Modifier.tap(S.card, .015f) { open = true }, hand = {
        val x = last
        if (x?.busy == true) IconBtn(Ic.close, tr("توقف", "Stop"), size = 18.dp) { u.stop() } else IconBtn(Ic.close, tr("بعداً", "Later"), size = 18.dp) { u.later() }
        if (x != null && !x.busy) Btn(
            when (x.state) { Update.READY -> tr("نصب", "Install"); Update.FAILED -> tr("دوباره", "Again"); else -> tr("به‌روزرسانی", "Update") },
            { if (x.state == Update.READY) install(u, a) else u.load() }, Modifier.height(40.dp),
        )
    }) {
        val x = last ?: return@Strip
        AnimatedVisibility(x.busy, enter = M.popIn, exit = M.popOut) { Ring(x.part, size = 24.dp) }
        Column(Modifier.weight(1f)) {
            SwapText(if (x.busy) tr("نسخه‌ی ${x.version}", "Version ${x.version}") else if (x.state == Update.FAILED) x.title else tr("نسخه‌ی ${x.version}", "Version ${x.version}"), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, T.strong)
            if (x.state != Update.FAILED) Txt(Fmt.size(x.bytes), style = T.small, color = C.dim)
        }
        if (x.busy) Rolling(Fmt.percent((x.part * 100).toInt()), style = T.strong, color = C.accent)
    }
    if (open) UpdateSheet { open = false }
}

@Composable
private fun UpdateSheet(onClose: () -> Unit) {
    val c = LocalContext.current
    val a = LocalActivity.current
    val u = remember { updates(c) }
    val now = watch(u)
    var last by remember { mutableStateOf(now) }
    if (now != null) last = now
    val x = last ?: return
    Sheet(onClose, tr("نسخه‌ی تازه", "New version"), tail = { Txt(Fmt.size(x.bytes), style = T.small, color = C.dim) }) {
        val close = LocalClose.current
        SwapText(x.title, Modifier.fillMaxWidth().padding(horizontal = 20.dp), T.strong, if (x.state == Update.FAILED) C.danger else C.text)
        AnimatedVisibility(x.news.isNotEmpty() && x.state != Update.FAILED, enter = M.growIn, exit = M.growOut) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) { for (l in x.news.lines()) Txt(l, Modifier.fillMaxWidth().padding(top = 4.dp), T.body, C.dim, lines = 3) }
        }
        AnimatedVisibility(x.busy, enter = M.growIn, exit = M.growOut) { Box(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) { Bar(x.part) } }
        Buttons {
            if (x.busy) Btn(tr("توقف", "Stop"), { u.stop() }, Modifier.weight(1f), kind = BtnKind.SOFT)
            else {
                if (x.state == Update.FAILED) Btn(tr("صفحه‌ی برنامه", "App page"), {
                    a?.let { runCatching { it.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u.page(if (Fmt.fa) "fa" else "en")))) } }
                }, Modifier.weight(1f), kind = BtnKind.PLAIN) else Btn(tr("بعداً", "Later"), { u.later(); close() }, Modifier.weight(1f), kind = BtnKind.PLAIN)
                Btn(
                    when (x.state) { Update.READY -> tr("نصب", "Install"); Update.FAILED -> tr("دوباره", "Try again"); else -> tr("به‌روزرسانی", "Update") },
                    { if (x.state == Update.READY) install(u, a) else u.load() }, Modifier.weight(1.3f), icon = if (x.state == Update.READY) null else if (x.state == Update.FAILED) Ic.refresh else Ic.download,
                )
            }
        }
    }
}

/** In the settings: the version with a look by hand, and the switch. */
@Composable
fun UpdateSettings() {
    val c = LocalContext.current
    val u = remember { updates(c) }
    val now = watch(u)
    var auto by remember { mutableStateOf(u.auto()) }
    var asking by remember { mutableStateOf(false) }
    var answer by remember { mutableIntStateOf(9) }
    var open by remember { mutableStateOf(false) }
    Head(tr("نسخه‌ی تازه", "New versions"))
    Line(
        tr("فایل‌نما", "Facet Files") + " " + Fmt.digits(BuildConfig.VERSION_NAME), icon = Ic.refresh,
        sub = when {
            asking -> tr("در حال بررسی…", "Checking…")
            now != null -> now.title
            answer == Update.LATEST -> tr("آخرین نسخه نصب است", "This is the latest version")
            answer == Update.SILENT -> tr("پاسخی نیامد، دوباره امتحان کنید", "No answer, try again")
            else -> tr("بررسی نسخه‌ی تازه", "Check for a new version")
        },
        onward = now != null, enabled = !asking,
    ) { if (now != null) open = true else { asking = true; u.look(true) { asking = false; answer = it; if (it == Update.NEWER) open = true } } }
    Line(tr("خبر نسخه‌ی تازه", "News of new versions"), icon = Ic.bell, end = { Switch(auto, onChange = null) }) { auto = !auto; u.auto(auto) }
    if (open) UpdateSheet { open = false }
}
