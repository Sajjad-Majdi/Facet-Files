package com.sm.ganjeh

import android.Manifest
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import com.sm.ganjeh.design.Toaster
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.WindowInsets
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.drawable.Icon as SysIcon
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.gallery.Sense
import com.sm.ganjeh.core.Prefs
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.FullPage
import com.sm.ganjeh.design.Head
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.Pane
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Switch
import com.sm.ganjeh.design.Tabs
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.oklch
import com.sm.ganjeh.design.oneHues
import com.sm.ganjeh.design.paneIcon
import com.sm.ganjeh.design.paneName
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr

/** The settings of the whole app. Things of one pane are set in that pane. */
@Composable
fun SettingsPage(show: (Int) -> Unit, onClose: () -> Unit) = FullPage(onClose) {
    Page(tr("تنظیمات", "Settings"), onBack = LocalClose.current) { pad ->
        val lang by Prefs.lang.flow.collectAsStateWithLifecycle()
        val theme by Prefs.theme.flow.collectAsStateWithLifecycle()
        val colour by Prefs.colour.flow.collectAsStateWithLifecycle()
        val start by Prefs.startPane.flow.collectAsStateWithLifecycle()
        val days by Prefs.trashDays.flow.collectAsStateWithLifecycle()
        val hidden by Prefs.showHidden.flow.collectAsStateWithLifecycle()
        val ground = C.bg
        val under = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toFloat() }
        Column(Modifier.fillMaxSize().drawWithContent {
            drawContent()
            // the list goes out above the system buttons
            if (under > 0f) drawRect(Brush.verticalGradient(0f to ground.copy(alpha = 0f), .35f to ground, 1f to ground, startY = size.height - under * 1.4f, endY = size.height), Offset(0f, size.height - under * 1.4f))
        }.verticalScroll(rememberScrollState()).padding(pad).navigationBarsPadding()) {
            Head(tr("زبان", "Language"))
            Tabs(listOf(tr("مثل گوشی", "Same as phone"), "فارسی", "English"), listOf("", "fa", "en").indexOf(lang).coerceAtLeast(0)) { Prefs.lang.value = listOf("", "fa", "en")[it]; GanjehApp.language() }
            Head(tr("پوسته", "Theme"))
            Tabs(listOf(tr("مثل گوشی", "Same as phone"), tr("روشن", "Light"), tr("تیره", "Dark")), theme, icons = listOf(Ic.phone, Ic.sun, Ic.moon)) { Prefs.theme.value = it }
            Head(tr("رنگ", "Colour"))
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), Arrangement.SpaceBetween) {
                Swatch(-1, colour, tr("چهار رنگ", "Four colours"))
                for (i in oneHues.indices) Swatch(i, colour, tr("یک رنگ", "One colour"))
            }
            Head(tr("بخش آغاز", "Start with"), Modifier.padding(top = 6.dp))
            Tabs(listOf(tr("آخرین بخش", "Last used")) + (0..3).map { paneName(it) }, start + 1) { Prefs.startPane.value = it - 1 }
            Head(tr("نگه‌داری در سطل زباله", "Keep in the trash"))
            val keep = listOf(7, 30, 90, 0)
            Tabs(keep.map { if (it == 0) tr("همیشه", "Always") else Fmt.count(it, "روز", "day", "days") }, keep.indexOf(days).coerceAtLeast(0)) { Prefs.trashDays.value = keep[it] }
            Line(tr("فایل‌های پنهان", "Hidden files"), Modifier.padding(top = 8.dp), Ic.eye, end = { Switch(hidden, onChange = null) }) { Prefs.showHidden.value = !hidden }
            ShotOffer()
            SenseOffer()
            Head(tr("آیکون جدا روی صفحه اصلی", "Own icon on the home screen"))
            for (i in 0..3) Line(paneName(i), icon = paneIcon(i), end = { com.sm.ganjeh.design.Glyph(Ic.plus, color = C.accent) }) { pin(i) }
            Txt(tr("فایل‌نما", "Facet Files") + " " + Fmt.digits(BuildConfig.VERSION_NAME), Modifier.padding(20.dp), T.small, C.faint)
        }
    }
}

/** The switch of [Sense]: search of the photos by what is in them. */
@Composable
private fun SenseOffer() {
    val c = LocalContext.current
    val on by Sense.on.flow.collectAsStateWithLifecycle()
    val state by Sense.state.collectAsStateWithLifecycle()
    // the reading goes on without the notification too
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val size = Fmt.num((Sense.SIZE / 1_000_000).toInt())
    Head(tr("جستجو", "Search"))
    Line(
        tr("جستجوی هوشمند عکس", "Smart photo search"), icon = Ic.search, lines = 2,
        sub = (if (on) Sense.says(state) else null) ?: if (Sense.hasModel) tr("عکس را از روی محتوایش پیدا می‌کند", "Finds photos by what is in them")
        else tr("یک بار $size مگابایت دانلود می‌شود", "Downloads $size MB once"),
        end = { Switch(on, onChange = null) },
    ) {
        if (on && state.failed != null) Sense.wake(c, Index.pics.value.orEmpty())
        else {
            Sense.on.value = !on
            if (on) Sense.stop() else {
                if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                Sense.wake(c, Index.pics.value.orEmpty())
            }
        }
    }
}

/** The switch of [ShotWatch]; it asks for the notification permission when it needs it. */
@Composable
private fun ShotOffer() {
    val c = LocalContext.current
    val on by ShotWatch.on.flow.collectAsStateWithLifecycle()
    fun refused() = Toaster.show(tr("اجازه‌ی اعلان داده نشده", "Notifications are not allowed"), tr("تنظیمات", "Settings"), danger = true) {
        c.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, c.packageName))
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) ShotWatch.set(c, true) else refused() }
    Head(tr("اسکرین‌شات", "Screenshots"))
    Line(tr("اعلان برای ویرایش اسکرین‌شات", "Offer to edit new screenshots"), icon = Ic.edit, end = { Switch(on, onChange = null) }) {
        when {
            on -> ShotWatch.set(c, false)
            c.getSystemService(NotificationManager::class.java).areNotificationsEnabled() -> ShotWatch.set(c, true)
            Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED -> ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            else -> refused()
        }
    }
}

@Composable
private fun Swatch(i: Int, now: Int, label: String) {
    val p = C
    val on by animateFloatAsState(if (i == now) 1f else 0f, M.move(), label = "")
    Spacer(
        Modifier.tap(S.card, .08f, label = label) { Prefs.colour.value = i }.semantics { selected = i == now }.size(48.dp).drawBehind {
            val g = 6.dp.toPx() - 1.dp.toPx() * on
            val w = size.width - 2 * g
            val r = CornerRadius(w * .32f)
            fun tone(h: Float) = if (p.dark) oklch(.78f, .14f, h) else oklch(.6f, .15f, h)
            if (i >= 0) drawRoundRect(tone(oneHues[i]), Offset(g, g), Size(w, w), r) else for (k in 0..3) {
                val h = w / 2 - 1.dp.toPx()
                drawRoundRect(tone(Pane.hues[k]), Offset(g + (k % 2) * (w - h), g + (k / 2) * (w - h)), Size(h, h), CornerRadius(h * .3f))
            }
            if (on > 0f) drawRoundRect(p.text, Offset(1.dp.toPx(), 1.dp.toPx()), Size(size.width - 2.dp.toPx(), size.height - 2.dp.toPx()), CornerRadius(size.width * .34f), Stroke(2.dp.toPx()), alpha = on.coerceIn(0f, 1f))
        },
    )
}

fun paneIntent(i: Int): Intent = Intent("com.sm.ganjeh.PANE").setClass(Core.app, MainActivity::class.java).putExtra("pane", i).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

/** One pane as its own icon: its colour with its line icon. */
fun paneShortcut(i: Int): ShortcutInfo {
    val px = 324
    val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    c.drawColor(oklch(.3f, .075f, Pane.hues[i]).toArgb())
    val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = android.graphics.RadialGradient(px * .4f, px * .3f, px * .6f, oklch(.62f, .16f, Pane.hues[i], .8f).toArgb(), 0, android.graphics.Shader.TileMode.CLAMP)
    }
    c.drawPaint(glow)
    val side = px * .36f
    val path = android.graphics.Path(paneIcon(i).path.asAndroidPath()).apply { transform(Matrix().apply { setScale(side / 24, side / 24); postTranslate((px - side) / 2, (px - side) / 2) }) }
    c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = side / 24 * 2f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = oklch(.93f, .07f, Pane.hues[i]).toArgb() })
    return ShortcutInfo.Builder(Core.app, "pane$i").setShortLabel(paneName(i)).setIcon(SysIcon.createWithAdaptiveBitmap(b)).setIntent(paneIntent(i)).build()
}

private fun pin(i: Int) {
    val m = Core.app.getSystemService(ShortcutManager::class.java)
    if (m.isRequestPinShortcutSupported) m.requestPinShortcut(paneShortcut(i), null)
    else com.sm.ganjeh.design.Toaster.show(tr("لانچر گوشی این را نمی‌پذیرد", "The launcher does not allow it"), danger = true)
}

/** Long press on the app icon offers the four panes. */
fun offerShortcuts() {
    runCatching { Core.app.getSystemService(ShortcutManager::class.java).dynamicShortcuts = (0..3).map(::paneShortcut) }
}
