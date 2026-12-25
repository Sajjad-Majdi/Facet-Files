package com.sm.ganjeh.gallery

import androidx.exifinterface.media.ExifInterface
import com.sm.ganjeh.design.Hands
import com.sm.ganjeh.design.pathText
import com.sm.ganjeh.design.parts
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.Jalali
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.Buttons
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Glyph
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Line
import com.sm.ganjeh.design.LocalClose
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.S
import com.sm.ganjeh.design.Sheet
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.Txt
import com.sm.ganjeh.design.tap
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the file says about how the photo was made. "" = unknown. */
internal class Facts(val w: Int, val h: Int, val camera: String, val lens: String, val exposure: String, val place: FloatArray?, val datable: Boolean) {
    companion object {
        /** Types the system can write facts into. */
        fun writable(name: String) = name.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "webp")

        fun read(pic: Pic): Facts {
            var w = pic.w
            var h = pic.h
            if (pic.isVideo) return Facts(w, h, "", "", "", null, false)
            if (w <= 0) try {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                pic.open().use { BitmapFactory.decodeFileDescriptor(it.fileDescriptor, null, o) }
                w = o.outWidth
                h = o.outHeight
            } catch (e: Exception) { warn("size", e) }
            val x = try { pic.open().use { ExifInterface(it.fileDescriptor) } } catch (e: Exception) { return Facts(w, h, "", "", "", null, false) }
            fun s(t: String) = x.getAttribute(t)?.trim().orEmpty()
            fun n(v: Double) = if (v == v.roundToInt().toDouble()) v.roundToInt().toString() else String.format(Locale.US, "%.1f", v)
            val make = s(ExifInterface.TAG_MAKE)
            val model = s(ExifInterface.TAG_MODEL)
            val f = x.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
            val t = x.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
            val iso = x.getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, 0)
            val mm = x.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)
            val eq = x.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)
            val at = FloatArray(2)
            @Suppress("DEPRECATION") val has = x.getLatLong(at) && (at[0] != 0f || at[1] != 0f)
            return Facts(
                w, h, if (model.startsWith(make, true)) model else "$make $model".trim(), s("LensModel"),
                listOfNotNull(
                    if (t > 0) if (t < .5) "1/${(1 / t).roundToInt()} s" else "${n(t)} s" else null, if (f > 0) "f/${n(f)}" else null, if (iso > 0) "ISO $iso" else null,
                    if (eq > 0) "$eq mm" else if (mm > 0) "${n(mm)} mm" else null,
                ).toTypedArray().let { parts(*it) },
                if (has) at else null, !pic.isLink && !pic.isBinned && writable(pic.name),
            )
        }
    }
}

@Composable
internal fun Details(pic: Pic, onClose: () -> Unit, onChange: (Pic) -> Unit) {
    val ctx = LocalContext.current
    val facts by produceState<Facts?>(null, pic) { value = withContext(Io.disk) { Facts.read(pic) } }
    var dating by remember { mutableStateOf(false) }
    // the sheet opens with all its rows, so that none is pushed in under a moment later; a slow file does not hold it back
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(400); late = true }
    if (facts == null && !late) return
    Sheet(onClose) {
        val f = facts
        val w = f?.w ?: pic.w
        val h = f?.h ?: pic.h
        val date = if (pic.time > 0) Fmt.dateTime(pic.time) else tr("تاریخ نامعلوم", "Unknown date")
        if (f?.datable == true) Line(date, icon = Ic.calendar, tail = { Glyph(Ic.edit, size = 18.dp) }) { dating = true } else Line(date, icon = Ic.calendar)
        val mp = w.toLong() * h
        Line(
            pic.name, icon = if (pic.isVideo) Ic.video else Ic.image, lines = 2,
            sub = listOfNotNull(
                if (w > 0) Fmt.digits("$w × $h") else null,
                if (mp > 1_000_000 && !pic.isVideo) tr("${Fmt.num(mp / 1_000_000)} مگاپیکسل", "${Fmt.num(mp / 1_000_000)} MP") else null,
                if (pic.size > 0) Fmt.size(pic.size) else null, if (pic.isVideo && pic.dur > 0) Fmt.time(pic.dur.toLong()) else null,
            ).toTypedArray().let { parts(*it) },
        )
        AnimatedVisibility(f != null && (f.camera.isNotEmpty() || f.exposure.isNotEmpty()), enter = M.growIn, exit = M.growOut) {
            Line(f?.camera?.ifEmpty { f.exposure } ?: "", icon = Ic.camera, sub = if (f?.camera.isNullOrEmpty()) null else f?.exposure?.ifEmpty { null })
        }
        AnimatedVisibility(!f?.lens.isNullOrEmpty(), enter = M.growIn, exit = M.growOut) { Line(f?.lens ?: "", icon = Ic.aperture, lines = 2) }
        AnimatedVisibility(f?.place != null, enter = M.growIn, exit = M.growOut) {
            val at = f?.place ?: return@AnimatedVisibility
            Line(tr("نمایش روی نقشه", "Show on the map"), icon = Ic.mapPin, sub = Fmt.digits(String.format(Locale.US, "%.5f, %.5f", at[0], at[1]))) {
                val u = String.format(Locale.US, "geo:%f,%f?q=%f,%f", at[0], at[1], at[0], at[1])
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) }.onFailure { Toaster.show(tr("برنامه نقشه‌ای نصب نیست", "No map app is installed"), danger = true) }
            }
        }
        if (!pic.isLink && !pic.isBinned) Line(pathText(pic.dir.removePrefix("/storage/emulated/0/")), icon = Ic.folder, lines = 3, ltr = true)
    }
    if (dating) DateSheet(pic.time, { dating = false }) { t -> setDate(pic, t, onChange) }
}

private val stamp get() = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)

/** Puts the moment into the facts of a photo, in local time. */
internal fun ExifInterface.date(time: Long) {
    val s = stamp.format(Date(time))
    for (t in arrayOf(ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED)) setAttribute(t, s)
    zone(TimeZone.getDefault().getOffset(time) / 60_000)
}

private val ZONES = arrayOf(ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED)

/** Without a zone the system drops the date of a photo whose file is newer, and the photo lands on today. */
private fun ExifInterface.zone(min: Int) {
    val a = kotlin.math.abs(min)
    val s = String.format(Locale.US, "%s%02d:%02d", if (min < 0) "-" else "+", a / 60, a % 60)
    for (t in ZONES) setAttribute(t, s)
}

/** Gives a photo that knows its moment but not its zone the zone that fits to [time], the moment the library knows. */
internal fun ExifInterface.zoneFor(time: Long) {
    if (getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL) != null) return
    val local = getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let { d -> runCatching { stamp.apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(d)?.time }.getOrNull() } ?: return
    val min = if (time > 0) Math.round((local - time) / 900_000.0) * 15 else Long.MAX_VALUE
    zone(if (min in -840..840) min.toInt() else TimeZone.getDefault().getOffset(local) / 60_000)
}

/** Writes the day and time into the photo itself, so that every app sees it. */
private fun setDate(pic: Pic, time: Long, onChange: (Pic) -> Unit) {
    Core.scope.launch(Io.disk) {
        val ok = try {
            ExifInterface(pic.path).run { date(time); saveAttributes() }
            MediaScannerConnection.scanFile(Core.app, arrayOf(pic.path), null, null)
            true
        } catch (e: Exception) { warn("date", e); false }
        val at = File(pic.path).lastModified() / 1000 * 1000
        withContext(Dispatchers.Main) {
            if (ok) { onChange(pic.with(time = time, modified = at)); Toaster.show(tr("تاریخ تغییر کرد", "Date changed")) } else Toaster.show(tr("انجام نشد", "It did not work"), danger = true)
        }
    }
}

/** Day and time on wheels, in the calendar of the app. */
@Composable
private fun DateSheet(start: Long, onClose: () -> Unit, onDone: (Long) -> Unit) = Sheet(onClose, tr("تاریخ عکس", "Date of the photo"), scroll = false) {
    val fa = Fmt.fa
    val now = remember { Fmt.dateOf(Fmt.epochDay(System.currentTimeMillis(), TimeZone.getDefault())) }
    val cal = remember { Calendar.getInstance().apply { timeInMillis = if (start > 0) start else System.currentTimeMillis() } }
    val day0 = remember { Fmt.dateOf(Fmt.epochDay(cal.timeInMillis, cal.timeZone)) }
    var y by remember { mutableIntStateOf(Jalali.year(day0)) }
    var mo by remember { mutableIntStateOf(Jalali.month(day0)) }
    var d by remember { mutableIntStateOf(Jalali.day(day0)) }
    var hh by remember { mutableIntStateOf(cal.get(Calendar.HOUR_OF_DAY)) }
    var mi by remember { mutableIntStateOf(cal.get(Calendar.MINUTE)) }
    val days = if (fa) Jalali.monthLength(y, mo) else GregorianCalendar(y, mo - 1, 1).getActualMaximum(Calendar.DAY_OF_MONTH)
    LaunchedEffect(days) { if (d > days) d = days }
    // the names come from the shared formatter: a day in the middle of each month of this year
    val months = remember(fa) {
        List(12) { m -> Fmt.monthTitle(if (fa) Jalali.toEpochDay(Jalali.year(now), m + 1, 15) * 86_400_000L + 43_200_000L else GregorianCalendar(Jalali.year(now), m, 15, 12, 0).timeInMillis, System.currentTimeMillis()) }
    }
    val first = remember { minOf(if (fa) 1300 else 1921, y) }
    val p = C
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp).drawBehind {
            val h = 40.dp.toPx()
            drawRoundRect(p.soft, Offset(0f, (size.height - h) / 2), Size(size.width, h), CornerRadius(S.small.toPx()))
        },
        Arrangement.Center, Alignment.CenterVertically,
    ) {
        Wheel(days, d - 1, 44.dp, { Fmt.num(it + 1) }) { d = it + 1 }
        Wheel(12, mo - 1, 104.dp, { months[it] }) { mo = it + 1 }
        Wheel(Jalali.year(now) - first + 2, y - first, 62.dp, { Fmt.digits((first + it).toString()) }) { y = first + it }
        Box(Modifier.width(14.dp))
        // hours before minutes, as clocks show it
        Hands { Row(verticalAlignment = Alignment.CenterVertically) {
        Wheel(24, hh, 42.dp, { Fmt.digits(it.toString().padStart(2, '0')) }) { hh = it }
        Txt(":", style = T.head)
        Wheel(60, mi, 42.dp, { Fmt.digits(it.toString().padStart(2, '0')) }) { mi = it }
        } }
    }
    Buttons {
        val close = LocalClose.current
        Btn(tr("انصراف", "Cancel"), close, Modifier.weight(1f), kind = BtnKind.SOFT)
        Btn(tr("ذخیره", "Save"), {
            val g = GregorianCalendar(TimeZone.getTimeZone("UTC"))
            if (fa) g.timeInMillis = Jalali.toEpochDay(y, mo, minOf(d, days)) * 86_400_000L else g.set(y, mo - 1, minOf(d, days))
            val local = GregorianCalendar(g.get(Calendar.YEAR), g.get(Calendar.MONTH), g.get(Calendar.DAY_OF_MONTH), hh, mi, 0)
            onDone(local.timeInMillis)
            close()
        }, Modifier.weight(1f))
    }
}

/** A wheel of [n] values; the one in the middle is chosen. */
@Composable
private fun Wheel(n: Int, value: Int, width: Dp, name: (Int) -> String, onValue: (Int) -> Unit) {
    val row = 40.dp
    val s = rememberLazyListState(value.coerceIn(0, n - 1))
    val scope = rememberCoroutineScope()
    val buzz = LocalHapticFeedback.current
    val mid by remember { derivedStateOf { val i = s.layoutInfo; i.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - (i.viewportStartOffset + i.viewportEndOffset) / 2) }?.index ?: value } }
    LaunchedEffect(s) { snapshotFlow { mid }.drop(1).collect { buzz.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick); onValue(it) } }
    LaunchedEffect(value) { if (value != mid && !s.isScrollInProgress) s.animateScrollToItem(value.coerceIn(0, n - 1)) }
    LazyColumn(Modifier.width(width).height(row * 5), s, PaddingValues(vertical = row * 2), flingBehavior = rememberSnapFlingBehavior(s)) {
        items(n, { it }) { i ->
            Box(
                Modifier.fillMaxWidth().height(row).tap(S.small) { scope.launch { s.animateScrollToItem(i) } }.graphicsLayer {
                    val info = s.layoutInfo
                    val it = info.visibleItemsInfo.find { v -> v.index == i } ?: return@graphicsLayer
                    val far = abs(it.offset + it.size / 2 - (info.viewportStartOffset + info.viewportEndOffset) / 2) / (row.toPx() * 2.4f)
                    alpha = (1f - far * .8f).coerceIn(.12f, 1f)
                    scaleX = 1f - .16f * far.coerceAtMost(1f)
                    scaleY = scaleX
                },
                Alignment.Center,
            ) { Txt(name(i), style = T.strong) }
        }
    }
}
