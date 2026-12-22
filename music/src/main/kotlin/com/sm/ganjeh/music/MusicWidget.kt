package com.sm.ganjeh.music

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Music
import com.sm.ganjeh.core.Prefs
import com.sm.ganjeh.core.Song
import com.sm.ganjeh.core.Store
import com.sm.ganjeh.core.Thumbs
import com.sm.ganjeh.core.thumb
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Pane
import com.sm.ganjeh.design.Palette
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.min

/**
 * The home-screen widget: cover, title, artist, favourite, previous, play, next, in the colours of the cover. It is drawn only when one of
 * these changes; there is no progress and no timer.
 */
class MusicWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = later { Music.wake(); draw() }

    // before Android 12 the size decides here, later the launcher chooses by itself
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle) { if (Build.VERSION.SDK_INT < 31) later { draw() } }

    override fun onReceive(c: Context, i: Intent) {
        val a = i.action
        if (a == null || !a.startsWith(DO)) return super.onReceive(c, i)
        later {
            if (!Music.wake()) return@later
            withContext(Dispatchers.Main) {
                when (a.removePrefix(DO)) {
                    "play" -> Music.toggle()
                    "next" -> { Music.next(); if (Music.now.value?.playing != true) Music.resume() }
                    "prev" -> { Music.prev(); if (Music.now.value?.playing != true) Music.resume() }
                    "heart" -> Music.now.value?.song?.path?.let { Store.setHeart(it, it !in Store.hearts.value) }
                }
            }
        }
    }

    private fun later(f: suspend () -> Unit) {
        val r = goAsync()
        Core.scope.launch { try { f() } catch (e: Exception) { warn("widget", e) } finally { r?.finish() } }
    }

    /** What the widget shows; it is drawn again only when this changes. */
    private data class Look(val song: Song?, val playing: Boolean, val heart: Boolean, val theme: Int, val lang: String, val colour: Int)

    companion object {
        private const val DO = "com.sm.ganjeh.music."
        private var side = 0
        private var last: Song? = null
        private val one = Mutex()

        /** Keeps the widget true as long as the process lives. Call once at the start of the app. */
        fun watch() {
            Core.scope.launch {
                combine(Music.now, Store.hearts, Prefs.theme.flow, Prefs.lang.flow, Prefs.colour.flow) { n, h, t, l, c -> Look(n?.song, n?.playing == true, n != null && n.song.path in h, t, l, c) }
                    .distinctUntilChanged().collectLatest { l ->
                        delay(150)
                        if (ids(Core.app).isEmpty()) return@collectLatest
                        // a new process knows its queue only after asking for it
                        if (l.song != null || !Music.wake()) draw()
                    }
            }
        }

        private fun ids(c: Context) = AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c, MusicWidget::class.java))

        private suspend fun draw() = one.withLock {
            val c = Core.app
            val m = AppWidgetManager.getInstance(c)
            val ids = ids(c)
            if (ids.isEmpty()) return@withLock
            val n = Music.now.value
            val s = n?.song
            val pic = if (s == null) null else withContext(Io.disk) { runCatching { Thumbs.load(s.thumb(), Thumbs.L)?.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: windowOf(s) }
            val hue = com.sm.ganjeh.design.oneHues.getOrNull(Prefs.colour.value) ?: Pane.hues[Pane.MUSIC]
            fun palette(dark: Boolean) = if (pic != null) Palette.of(pic, dark) else Palette.of(hue, dark)
            val theme = Prefs.theme.value
            val day = palette(theme == 2)
            val night = palette(theme != 1)
            if (s != last) { side = 1 - side; last = s }
            val cover = pic?.let(::rounded)

            fun view(big: Boolean, texts: Boolean, all: Boolean) = RemoteViews(c.packageName, if (big) R.layout.w_big else R.layout.w_row).apply {
                fun tint(id: Int, f: (Palette) -> Color, method: String = "setColorFilter") {
                    if (Build.VERSION.SDK_INT >= 31) setColorInt(id, method, f(day).toArgb(), f(night).toArgb())
                    else setInt(id, method, f(if (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) night else day).toArgb())
                }
                val title = if (side == 0) R.id.title_a else R.id.title_b
                val artist = if (side == 0) R.id.artist_a else R.id.artist_b
                val picture = if (side == 0) R.id.cover_a else R.id.cover_b
                tint(R.id.bg, { it.card })
                tint(title, { it.text }, "setTextColor")
                tint(artist, { it.dim }, "setTextColor")
                tint(R.id.dot, { it.accent })
                for (i in intArrayOf(R.id.play_icon, R.id.pause_icon)) tint(i, { it.onAccent })
                for (i in intArrayOf(R.id.prev_icon, R.id.next_icon)) tint(i, { it.text })
                tint(R.id.heart_off, { it.dim })
                tint(R.id.heart_on, { it.accent })
                setTextViewText(title, s?.title ?: tr("موسیقی", "Music"))
                setTextViewText(artist, s?.let(::artistText) ?: "")
                setViewVisibility(artist, if (s == null) View.GONE else View.VISIBLE)
                if (cover != null) { setImageViewBitmap(picture, cover); setInt(picture, "setColorFilter", 0) } else { setImageViewResource(picture, R.drawable.w_music); tint(picture, { it.accent }) }
                setDisplayedChild(R.id.cover, side)
                setDisplayedChild(R.id.texts, side)
                setDisplayedChild(R.id.play_flip, if (n?.playing == true) 1 else 0)
                setDisplayedChild(R.id.heart_flip, if (s != null && s.path in Store.hearts.value) 1 else 0)
                setViewVisibility(R.id.texts, if (texts) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.heart, if (all && s != null) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.prev, if (all) View.VISIBLE else View.GONE)
                val open = PendingIntent.getActivity(
                    c, 1, c.packageManager.getLaunchIntentForPackage(c.packageName)!!.setAction(if (s == null) "com.sm.ganjeh.PANE" else "com.sm.ganjeh.NOW").putExtra("pane", Pane.MUSIC),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                setOnClickPendingIntent(android.R.id.background, open)
                for ((id, what) in listOf(R.id.play to "play", R.id.next to "next", R.id.prev to "prev", R.id.heart to "heart")) setOnClickPendingIntent(
                    id, if (s == null) open else PendingIntent.getBroadcast(c, 0, Intent(DO + what).setClass(c, MusicWidget::class.java).addFlags(Intent.FLAG_RECEIVER_FOREGROUND), PendingIntent.FLAG_IMMUTABLE),
                )
            }
            if (Build.VERSION.SDK_INT >= 31) m.updateAppWidget(
                ids,
                RemoteViews(mapOf(SizeF(100f, 40f) to view(false, false, false), SizeF(200f, 40f) to view(false, true, false), SizeF(290f, 40f) to view(false, true, true), SizeF(180f, 110f) to view(true, true, true))),
            ) else for (id in ids) {
                val o = m.getAppWidgetOptions(id)
                val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
                val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
                m.updateAppWidget(id, if (h >= 110 && w >= 180) view(true, true, true) else view(false, w >= 200, w >= 290))
            }
        }

        /** The cover as a small square with round corners (the widget cannot cut it itself on every Android). */
        private fun rounded(b: Bitmap): Bitmap {
            val n = 320
            val out = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
            val s = min(b.width, b.height).toFloat()
            val k = n / s
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            p.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(k, k); postTranslate((n - b.width * k) / 2, (n - b.height * k) / 2) }) }
            Canvas(out).drawRoundRect(0f, 0f, n.toFloat(), n.toFloat(), n * .17f, n * .17f, p)
            return out
        }
    }
}
