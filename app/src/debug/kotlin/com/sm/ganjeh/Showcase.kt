package com.sm.ganjeh

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Now
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.looseSong
import com.sm.ganjeh.core.Prefs
import com.sm.ganjeh.design.*

/** Debug only: every shared component in every state. adb: am start -n …/.Showcase --ei pane 1 --ei theme 2 --es lang fa --ei sel 1 */
class Showcase : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        if (intent.hasExtra("theme")) Prefs.theme.value = intent.getIntExtra("theme", 0)
        if (intent.hasExtra("lang")) { Prefs.lang.value = intent.getStringExtra("lang")!!; GanjehApp.language() }
        setContent {
            var pane by remember { mutableIntStateOf(intent.getIntExtra("pane", 0)) }
            Look(pane) { OverlayHost { Parts(pane, { pane = it }, intent.getIntExtra("sel", 0), intent.getIntExtra("at", 0)) } }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Parts(pane: Int, onPane: (Int) -> Unit, sel: Int, at: Int) {
    val shell = remember { Shell() }
    val back = rememberBackdrop()
    val p = C
    val now = remember { mutableStateOf<Now?>(Now(looseSong("/x/a.mp3", "ای ایران", "غلامحسین بنان", 240_000), 0, true, false, 0, 1f)) }
    val picks = remember { Selection<String>().apply { repeat(sel) { toggle("ردیف $it") } } }
    var sheet by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    var on by remember { mutableStateOf(true) }
    var v by remember { mutableFloatStateOf(.4f) }
    var c by remember { mutableFloatStateOf(.3f) }
    var n by remember { mutableIntStateOf(128) }
    var err by remember { mutableStateOf(true) }
    CompositionLocalProvider(LocalShell provides shell, LocalBackdrop provides back) {
        Box(Modifier.fillMaxSize().drawBehind { drawRect(p.bg) }) {
            Box(Modifier.fillMaxSize().backdrop(back, p.bg)) { CompositionLocalProvider(LocalBackdrop provides null) {
                Page(
                    paneName(pane),
                    actions = {
                        IconBtn(Ic.moon, "theme") { Prefs.theme.value = if (p.dark) 1 else 2 }
                        MenuButton(Ic.more, "more") {
                            listOf(
                                Entry(tr("مرتب‌سازی بر اساس نام", "Sort by name"), Ic.sort, checked = true) {}, Entry(tr("نمایش پوشه‌های پنهان", "Show hidden folders"), Ic.eye) {},
                                Entry(tr("حذف", "Delete"), Ic.trash, danger = true) {},
                            )
                        }
                    },
                    under = { Tabs(listOf(tr("همه", "All"), tr("آلبوم‌ها", "Albums"), tr("هنرمندان", "Artists"), tr("پوشه‌ها", "Folders"), tr("فهرست‌های پخش", "Playlists")), tab) { tab = it } },
                ) { pad ->
                    val ls = rememberLazyListState(at)
                    val rows = remember { List(60) { "ردیف $it" } }
                    LazyColumn(Modifier.fillMaxSize().dragSelect(rememberScroller(ls), picks, rows), ls, pad) {
                        item {
                            Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Btn(tr("کپی", "Copy"), { sheet = true }, Modifier.weight(1f), kind = BtnKind.SOFT)
                                    Btn(tr("انتقال", "Move"), { Toaster.undo(tr("۳ فایل حذف شد", "3 files deleted")) {} }, Modifier.weight(1f), Ic.moveTo)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Btn(tr("حذف همیشگی", "Delete forever"), { ask = true }, Modifier.weight(1f), kind = BtnKind.DANGER)
                                    Btn(tr("در حال کار", "Working"), {}, Modifier.weight(1f), busy = true)
                                    Btn(tr("خاموش", "Off"), {}, enabled = false)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    BigBtn(if (on) Ic.pause else Ic.play, "play") { on = !on }
                                    IconBtn(Ic.heart, "heart", filled = on, color = if (on) p.accent else null) { on = !on }
                                    IconBtn(Ic.shuffle, "shuffle", active = on) { on = !on }
                                    IconBtn(Ic.repeat, "off", enabled = false) {}
                                    Switch(on) { on = it }
                                    Check(on, Modifier.padding(8.dp))
                                    Dancing(on)
                                    Ring(modifier = Modifier.padding(8.dp))
                                    Ring(v)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    IconBtn(Ic.minus, "-") { n -= 7 }
                                    Rolling(Fmt.num(n), style = T.big)
                                    IconBtn(Ic.plus, "+") { n += 7 }
                                    SwapText(if (on) tr("در حال پخش", "Playing") else tr("متوقف", "Paused"), color = p.dim)
                                }
                                Slide(v, { v = it })
                                Slide(c, { c = it }, range = -1f..1f, centre = 0f)
                                Bar(v)
                                Bar(-1f)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Chip(tr("عکس‌ها", "Photos"), on = on, icon = Ic.image) { on = !on }
                                    Chip(tr("بزرگ‌تر از ۱۰۰ مگابایت", "Over 100 MB"), on = !on) { on = !on }
                                    Chip("PDF", on = true, onClose = {}) {}
                                }
                                Field(rememberTextFieldState(), tr("نام پوشه", "Folder name"), icon = Ic.folder)
                                Field(rememberTextFieldState("گزارش نهایی ۱۴۰۵.pdf"), tr("نام تازه", "New name"), error = if (err) tr("این نام تکراری است", "This name is taken") else null, end = { IconBtn(Ic.check, "ok") { err = !err } })
                                Field(rememberTextFieldState("secret12"), tr("گذرواژه", "Password"), secret = true)
                                Field(rememberTextFieldState("Disabled"), tr("غیرفعال", "Disabled"), enabled = false)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (k in Kind.entries) Thumb(null, Modifier.size(56.dp), kind = k)
                                    Box(Modifier.size(56.dp).shimmer())
                                }
                                Txt("big ۱۲۳ بزرگ", style = T.big); Txt("head سرفصل نمونه", style = T.head); Txt("body متن اصلی برنامه با نیم‌فاصله‌ها", style = T.body)
                                Txt("small خط دوم · ۱٫۲ گیگابایت", style = T.small, color = p.dim); Txt("tiny برچسب", style = T.tiny, color = p.faint)
                            }
                        }
                        item { Loading() }
                        item { Empty(Ic.trash, tr("سطل زباله خالی است", "The trash is empty"), Modifier.fillMaxWidth()) }
                        item { Head(tr("ردیف‌ها", "Rows")) { IconBtn(Ic.sort, "sort") {} } }
                        items(rows, { it }) { r ->
                            Line(r, Modifier.animateItem(), icon = Ic.folder, sub = tr("۱۲ مورد", "12 items"), end = { androidx.compose.animation.AnimatedVisibility(picks.active, enter = M.popIn, exit = M.popOut) { Check(r in picks) } }) { if (picks.active) picks.toggle(r) }
                        }
                    }
                    FastScroll(rememberScroller(ls), pad.calculateTopPadding(), pad.calculateBottomPadding()) { Fmt.num(it) }
                }
            } }
            SelectionBar(picks, { listOf(Entry("tray", Ic.tray) {}, Entry("share", Ic.share) {}, Entry("trash", Ic.trash) {}) }, { listOf(Entry("rename", Ic.edit) {}) })
            Dock(shell, pane, onPane, now.value, {}, {}, Modifier.align(Alignment.BottomCenter)) { ToastStrip() }
        }
        if (sheet) Sheet({ sheet = false }, tr("جزئیات", "Details")) {
            Line(tr("اندازه", "Size"), icon = Ic.storage, sub = "۲٫۴ گیگابایت") {}
            Line(tr("پوشه‌های پنهان", "Hidden folders"), icon = Ic.eye, end = { Switch(on) { on = it } })
            Buttons { Btn(tr("انصراف", "Cancel"), LocalClose.current, Modifier.weight(1f), kind = BtnKind.SOFT); Btn(tr("ذخیره", "Save"), LocalClose.current, Modifier.weight(1f)) }
        }
        if (ask) Ask(tr("۳ فایل برای همیشه حذف شود؟", "Delete 3 files forever?"), tr("حذف", "Delete"), { ask = false }) {}
    }
}
