package com.sm.ganjeh

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.Ask
import com.sm.ganjeh.design.Bar
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.FullPage
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.Switch
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.tr
import com.sm.ganjeh.gallery.Sense

/**
 * The page of [Sense]: what it is and how big, then the user fetches the model with a button, watches it come
 * (amount, speed, time left), and may stop it, go on with it later or take the model off the phone again.
 */
@Composable
fun SensePage(onClose: () -> Unit) = FullPage(onClose) {
    Page(tr("جستجوی هوشمند عکس", "Smart photo search"), onBack = LocalClose.current) { pad ->
        val c = LocalContext.current
        val on by Sense.on.flow.collectAsStateWithLifecycle()
        val state by Sense.state.collectAsStateWithLifecycle()
        // the work goes on without the notification too, so the answer does not matter
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
        var removing by remember { mutableStateOf(false) }
        var removed by remember { mutableStateOf(false) }
        fun start() {
            if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            removed = false
            Sense.on.value = true
            Sense.wake(c, Index.pics.value.orEmpty())
        }
        val here = !removed && Sense.hasModel
        val size = Fmt.num((Sense.SIZE / 1_000_000).toInt())
        val side = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pad).navigationBarsPadding()) {
            Txt(
                tr("عکس‌ها و ویدیوها را از روی چیزی که در آن‌هاست پیدا می‌کند، مثلاً «گربه» یا «غذا روی میز». همه‌ی کار روی گوشی انجام می‌شود و چیزی جایی فرستاده نمی‌شود. فیلم‌های بلندتر از ۱۰ دقیقه جزو این جستجو نیستند.",
                    "Finds photos and videos by what is in them, such as \"cat\" or \"food on a table\". All of it happens on the phone; nothing is sent anywhere. Videos over 10 minutes are not part of this search."),
                side, T.body, lines = 8,
            )
            when {
                state.fetching -> {
                    Bar(state.bytes.toFloat() / Sense.SIZE, Modifier.padding(horizontal = 20.dp, vertical = 12.dp), height = 6.dp)
                    Txt(Sense.amount(state.bytes), side, T.strong)
                    Txt(Sense.pace(state) ?: tr("در حال وصل شدن…", "Connecting…"), side, T.small, C.dim)
                    Txt(tr("می‌توانی از این صفحه بیرون بروی؛ دانلود در پس‌زمینه ادامه پیدا می‌کند.", "You may leave this page; the download goes on in the background."), side, T.small, C.dim, lines = 4)
                    Btn(tr("توقف", "Stop"), { Sense.on.value = false; Sense.stop() }, side, kind = BtnKind.SOFT)
                }
                !here -> {
                    val kept = if (removed) 0L else Sense.kept
                    Txt(
                        tr("برای این کار یک مدل $size مگابایتی لازم است که یک بار دانلود می‌شود. بهتر است با وای‌فای باشد.",
                            "It needs a model of $size MB, fetched once. Wi-Fi is best."),
                        side, T.body, C.dim, lines = 4,
                    )
                    state.failed?.let { Txt(tr("دانلود نشد: ", "The download failed: ") + it, side, T.small, C.danger, lines = 4) }
                    if (kept > 0) Txt(tr("دانلودشده: ", "Fetched: ") + Sense.amount(kept), side, T.small, C.dim)
                    Btn(if (kept > 0) tr("ادامه‌ی دانلود", "Go on with the download") else tr("دانلود ($size مگابایت)", "Download ($size MB)"), ::start, side, Ic.download)
                }
                else -> {
                    Line(tr("روشن", "On"), icon = Ic.search, end = { Switch(on, onChange = null) }) {
                        if (on) { Sense.on.value = false; Sense.stop() } else start()
                    }
                    if (on) {
                        if (state.done < state.all) Bar(state.done.toFloat() / state.all, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), height = 6.dp)
                        Sense.says(state)?.let { Txt(it, side, T.small, C.dim, lines = 4) }
                        if (state.failed != null) Btn(tr("دوباره", "Try again"), ::start, side, kind = BtnKind.SOFT)
                    }
                    if (Sense.fetchedModel) Line(tr("حذف مدل", "Remove the model"), icon = Ic.trash, sub = tr("$size مگابایت", "$size MB"), danger = true) { removing = true }
                }
            }
        }
        if (removing) Ask(tr("مدل حذف شود؟", "Remove the model?"), tr("حذف", "Remove"), { removing = false }) { removed = true; Sense.remove() }
    }
}
