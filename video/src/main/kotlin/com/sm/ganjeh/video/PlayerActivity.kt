package com.sm.ganjeh.video

import com.sm.ganjeh.design.FILM_AT
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.util.Rational
import android.view.KeyEvent
import android.view.PixelCopy
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Music
import com.sm.ganjeh.core.Out
import com.sm.ganjeh.core.looseSong
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import kotlin.math.roundToInt
import com.sm.ganjeh.design.Icon as LineIcon

private const val FILM = "film"
private const val NEXT = "next"
private const val PREV = "prev"

/** The player for a path or link; [next] = the films after it, in order; [at] = where it starts, -1 = where it was left. */
fun playerIntent(c: Context, uri: String, next: List<String> = emptyList(), at: Long = -1): Intent =
    Intent(c, PlayerActivity::class.java).putExtra(FILM, uri).putStringArrayListExtra(NEXT, ArrayList(next.take(200))).putExtra(FILM_AT, at)

/** Holds the picture: always the whole film in the middle; zoom and place are transforms on top, so nothing is laid out while fingers move. */
class Stage(c: Context) : FrameLayout(c) {
    val surface = SurfaceView(c)
    var aspect = 0f
        set(v) { if (field != v) { field = v; requestLayout() } }

    init { addView(surface) }

    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, h)
        val (a, b) = Frame.fit(measuredWidth.toFloat(), measuredHeight.toFloat(), aspect)
        surface.measure(MeasureSpec.makeMeasureSpec(a.roundToInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(b.roundToInt(), MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val x = (r - l - surface.measuredWidth) / 2
        val y = (b - t - surface.measuredHeight) / 2
        surface.layout(x, y, x + surface.measuredWidth, y + surface.measuredHeight)
    }

    fun place(sx: Float, sy: Float, x: Float, y: Float) {
        surface.scaleX = sx
        surface.scaleY = sy
        surface.translationX = x
        surface.translationY = y
    }
}

/** The player as headsets and watches see it: "next" and "previous" are the episodes. */
@OptIn(UnstableApi::class)
private class Remote(val cin: Cinema) : ForwardingPlayer(cin.player) {
    override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
        .addIf(Player.COMMAND_SEEK_TO_NEXT, cin.next != null).addIf(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, cin.next != null)
        .addIf(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, cin.prev != null).build()
    override fun isCommandAvailable(c: Int) = availableCommands.contains(c)
    override fun hasNextMediaItem() = cin.next != null
    override fun hasPreviousMediaItem() = cin.prev != null
    override fun seekToNext() = cin.next()
    override fun seekToNextMediaItem() = cin.next()
    override fun seekToPreviousMediaItem() = cin.prev()

    /** Back to the start first, as every player does. */
    override fun seekToPrevious() { if (cin.pos > 5000 || cin.prev == null) cin.seek(0) else cin.prev() }
}

/** The film window. Player and surface come first; the controls are built after the first picture (or when it takes too long). */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    lateinit var cinema: Cinema
        private set
    lateinit var stage: Stage
        private set
    private var session: MediaSession? = null

    /** the small window of the system */
    var small by mutableStateOf(false)
        private set
    var landscape by mutableStateOf(false)
        private set

    /** 0..1 */
    var light by mutableFloatStateOf(.5f)
        private set

    /** counts volume key presses, so that the level shows */
    var keyed by mutableIntStateOf(0)
        private set

    /** counts frame shots, for the flash */
    var shots by mutableIntStateOf(0)
        private set
    private var turned = false

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        live?.get()?.finish()
        live = WeakReference(this)
        // always light signs on no ground, whatever the theme of the phone is
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        window.isNavigationBarContrastEnforced = false
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        WindowCompat.getInsetsController(window, window.decorView).systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars(false)
        landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        stage = Stage(this)
        cinema = Cinema(this, lifecycleScope)
        cinema.onShape = ::shape
        cinema.onState = ::state
        cinema.onPicture = ::controls
        cinema.player.setVideoSurfaceView(stage.surface)
        lifecycleScope.launch {
            VideoPrefs.orientation.flow.collect { turned = false; orient() }
        }
        if (saved?.let(::again) != true && !take(intent)) { finish(); return }
        setContentView(stage)
        stage.surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) { h.removeCallback(this); stage.postDelayed(::controls, 450) }
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) = Unit
            override fun surfaceDestroyed(h: SurfaceHolder) = Unit
        })
        session = runCatching { MediaSession.Builder(this, Remote(cinema)).setId("film${System.nanoTime()}").build() }.onFailure { warn("film session", it) }.getOrNull()
        ContextCompat.registerReceiver(this, commands, IntentFilter(COMMAND), ContextCompat.RECEIVER_NOT_EXPORTED)
        val savedLight = VideoPrefs.brightness.value
        if (VideoPrefs.rememberBrightness.value && savedLight in 0f..1f) light(savedLight) else light = systemLight()
    }

    private fun controls() {
        if (isDestroyed || stage.childCount > 1) return
        stage.addView(ComposeView(this).apply { setContent { PlayerWindow(this@PlayerActivity) } })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        take(intent)
    }

    private fun take(i: Intent): Boolean {
        val d = i.data
        val u = i.getStringExtra(FILM) ?: if (d == null) return false else if (d.scheme == "file") d.path ?: return false else d.toString()
        cinema.open(u, i.getStringArrayListExtra(NEXT) ?: emptyList(), i.getLongExtra(FILM_AT, -1))
        return true
    }

    /** The system had thrown the app away: the film of that moment and its neighbours, from where it was left. A newer intent comes after this and wins. */
    private fun again(s: Bundle): Boolean {
        val u = s.getString(FILM)
        if (u.isNullOrEmpty()) return false
        cinema.open(u, s.getStringArrayList(NEXT) ?: emptyList(), prev = s.getStringArrayList(PREV) ?: emptyList())
        return true
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString(FILM, cinema.key)
        out.putStringArrayList(PREV, ArrayList(cinema.before.takeLast(200)))
        out.putStringArrayList(NEXT, ArrayList(cinema.after.take(200)))
    }

    override fun onStart() { super.onStart(); cinema.hearVolume(); bright(); cinema.wake() }

    override fun onPause() {
        super.onPause()
        // Save the final level, not every frame of a swipe. Never change the phone's own brightness.
        if (VideoPrefs.rememberBrightness.value && window.attributes.screenBrightness >= 0f) VideoPrefs.brightness.value = light
        // now, not in onStop: the system starts nothing for an app that is no longer seen
        if (!isFinishing && !getSystemService(PowerManager::class.java).isInteractive) dark()
        // "resumed at … / start over" means nothing any more in the window behind
        if (isFinishing) Toaster.clear(Toaster.now)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !cinema.dark) cinema.rest()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (live?.get() === this) live = null
        // not registered when there was no film to open
        runCatching { unregisterReceiver(commands) }
        lone?.cancel()
        FilmSound.stop(this)
        session?.release()
        cinema.close()
    }

    // ---- a dark screen ----

    private var lone: Job? = null

    /** The screen was turned off: a short video that plays goes on with its sound. */
    private fun dark() {
        if (cinema.fault != null || !Frame.soundGoesOn(cinema.dur, cinema.wanted, cinema.ended, VideoPrefs.backgroundAudio.value)) return
        val s = session ?: return
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(FilmSound.CHANNEL, tr("صدای ویدیو", "Sound of a video"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        if (FilmSound.start(this, card(s))) cinema.dark(true)
    }

    private fun bright() {
        lone?.cancel()
        if (!cinema.dark) return
        cinema.dark(false)
        FilmSound.stop(this)
    }

    private fun card(s: MediaSession): Notification = Notification.Builder(this, FilmSound.CHANNEL)
        .setSmallIcon(Icon.createWithBitmap(bitmap(Ic.play, true))).setContentTitle(title())
        .setContentIntent(PendingIntent.getActivity(this, 90, Intent(this, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE))
        .addAction(button(Ic.rewind, tr("۱۰ ثانیه عقب", "Back 10 seconds"), -10, false))
        .addAction(if (cinema.wanted) button(Ic.pause, tr("مکث", "Pause"), 0, true) else button(Ic.play, tr("پخش", "Play"), 0, true))
        .addAction(button(Ic.forward, tr("۱۰ ثانیه جلو", "Forward 10 seconds"), 10, false))
        .setStyle(Notification.MediaStyle().setMediaSession(s.platformToken).setShowActionsInCompactView(0, 1, 2))
        .setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true).build()

    /** What plays behind the dark screen has changed: the end, a pause, the next video. */
    private fun inDark() {
        lone?.cancel()
        if (!VideoPrefs.backgroundAudio.value || cinema.ended || cinema.fault != null) { rest(); return }
        // the next video of the row may be a whole film: that one waits for its viewer
        if (cinema.wanted && cinema.dur > 0 && !Frame.soundGoesOn(cinema.dur, true, false)) { rest(); return }
        session?.let { getSystemService(NotificationManager::class.java).notify(FilmSound.ID, card(it)) }
        if (!cinema.wanted) lone = lifecycleScope.launch { delay(10 * 60_000L); rest() }
    }

    private fun rest() { bright(); cinema.rest() }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        landscape = c.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> { cinema.hearVolume(); cinema.loudStep(code == KeyEvent.KEYCODE_VOLUME_UP); keyed++ }
            else -> return super.onKeyDown(code, e)
        }
        return true
    }

    /** The system must not show its own volume panel over the film. */
    override fun onKeyUp(code: Int, e: KeyEvent) = code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN || super.onKeyUp(code, e)

    // ---- the window ----

    private fun state() {
        if (cinema.dark) { inDark(); return }
        stage.keepScreenOn = cinema.playing || cinema.waiting && cinema.wanted
        pictureInPicture()
    }

    private fun shape(aspect: Float) {
        stage.aspect = aspect
        if (!turned) orient()
        pictureInPicture()
    }

    /** A manual turn lasts until the viewer chooses another orientation or leaves the player. */
    private fun orient() {
        requestedOrientation = when (VideoPrefs.orientation.value) {
            VideoPrefs.PHONE -> ActivityInfo.SCREEN_ORIENTATION_USER
            VideoPrefs.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> when {
                cinema.aspect <= 0f -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                cinema.aspect >= 1f -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }
    }

    fun turn() {
        turned = true
        requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    fun bars(show: Boolean) = WindowCompat.getInsetsController(window, window.decorView).run {
        if (show) show(WindowInsetsCompat.Type.navigationBars()) else hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun systemLight(): Float {
        val v = runCatching { Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) }.getOrDefault(128)
        // some phones count to 2047 or 4095; the eye sees the square root
        return kotlin.math.sqrt((v / (if (v > 2047) 4095f else if (v > 255) 2047f else 255f)).coerceIn(0f, 1f))
    }

    fun light(v: Float) {
        light = v.coerceIn(0f, 1f)
        window.attributes = window.attributes.apply { screenBrightness = (light * light).coerceAtLeast(.004f) }
    }

    // ---- the small window ----

    private val commands = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getIntExtra("do", 0)) { 0 -> cinema.toggle(); else -> cinema.jump(i.getIntExtra("do", 0) * 1000L) }
        }
    }

    private fun order(what: Int) = PendingIntent.getBroadcast(this, 100 + what, Intent(COMMAND).setPackage(packageName).putExtra("do", what), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun action(icon: LineIcon, title: String, what: Int, filled: Boolean) = RemoteAction(Icon.createWithBitmap(bitmap(icon, filled)), title, title, order(what))

    private fun button(icon: LineIcon, title: String, what: Int, filled: Boolean) = Notification.Action.Builder(Icon.createWithBitmap(bitmap(icon, filled)), title, order(what)).build()

    private fun bitmap(icon: LineIcon, filled: Boolean): Bitmap {
        val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = -1; style = if (filled) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE; strokeWidth = 1.8f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        Canvas(b).run { scale(4f, 4f); drawPath(icon.path.asAndroidPath(), paint) }
        return b
    }

    private fun smallWindow(): PictureInPictureParams {
        val r = (if (cinema.aspect > 0f) cinema.aspect else 16 / 9f).coerceIn(.42f, 2.38f)
        // the system lays these out in the direction of ITS language: turned round there, back stays left and forward right
        val turned = android.content.res.Resources.getSystem().configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
        val b = PictureInPictureParams.Builder().setAspectRatio(Rational((r * 1000).roundToInt(), 1000)).setActions(
            listOf(
                action(Ic.rewind, tr("۱۰ ثانیه عقب", "Back 10 seconds"), -10, false),
                if (cinema.wanted) action(Ic.pause, tr("مکث", "Pause"), 0, true) else action(Ic.play, tr("پخش", "Play"), 0, true),
                action(Ic.forward, tr("۱۰ ثانیه جلو", "Forward 10 seconds"), 10, false),
            ).let { if (turned) it.reversed() else it },
        )
        val v = Rect()
        if (stage.surface.getGlobalVisibleRect(v) && !v.isEmpty) b.setSourceRectHint(v)
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(cinema.wanted && !cinema.ended && cinema.fault == null).setSeamlessResizeEnabled(true)
        return b.build()
    }

    private fun pictureInPicture() { if (stage.isAttachedToWindow) runCatching { setPictureInPictureParams(smallWindow()) }.onFailure { warn("small window", it) } }

    fun shrink() {
        // the controls leave first, so that they do not shrink with the film
        small = true
        val ok = runCatching { enterPictureInPictureMode(smallWindow()) }.onFailure { warn("small window", it) }.getOrDefault(false)
        small = ok
        if (!ok) Toaster.show(tr("پنجره کوچک در این گوشی خاموش است", "The small window is turned off on this phone"), danger = true)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && cinema.playing) runCatching { enterPictureInPictureMode(smallWindow()) }
    }

    override fun onPictureInPictureModeChanged(on: Boolean, c: Configuration) {
        super.onPictureInPictureModeChanged(on, c)
        small = on
        // the small window was sent away
        if (!on && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) finish()
    }

    // ---- actions ----

    /** The film follows the finger down; null = back to its place. */
    fun sink(y: Float?) {
        val k = 1f - .22f * ((y ?: 0f) / stage.height.coerceAtLeast(1)).coerceIn(0f, 1f)
        if (y != null) { stage.animate().cancel(); stage.translationY = y; stage.scaleX = k; stage.scaleY = k }
        else stage.animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(190).setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
    }

    /** The sound goes on in the music disc, the window goes down to it. False = there is no sound. */
    fun listen(): Boolean {
        if (cinema.fault != null || cinema.audios.isEmpty()) return false
        val at = cinema.pos
        val src = cinema.path ?: cinema.key
        // another app lends its link to this window only: the music service reads it after the window has closed
        if (src.startsWith("content:")) runCatching { grantUriPermission(packageName, Uri.parse(src), Intent.FLAG_GRANT_READ_URI_PERMISSION) }.onFailure { warn("sound only", it) }
        val s = looseSong(src, title(), tr("صدای ویدیو", "Sound of a video"), dur = cinema.dur.toInt())
        cinema.player.pause()
        cinema.save()
        Music.playFilm(s, at, cinema.audios.indexOfFirst { it.on })
        if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, R.anim.film_down)
        finish()
        if (Build.VERSION.SDK_INT < 34) @Suppress("DEPRECATION") overridePendingTransition(0, R.anim.film_down)
        return true
    }

    fun title() = cinema.name.let { if (it.isEpisode) it.title + tr("، ", ", ") + partName(it) else it.title }

    fun shot() {
        val v = cinema.size
        if (v.width <= 0) return
        val b = Bitmap.createBitmap((v.width * v.pixelWidthHeightRatio).roundToInt(), v.height, Bitmap.Config.ARGB_8888)
        val name = (cinema.name.title.replace(Regex("[\\\\/:*?\"<>|\\n]"), " ").trim().take(80) + " " + cinema.pos / 1000).trim()
        try {
            PixelCopy.request(stage.surface, b, { r -> if (r == PixelCopy.SUCCESS) { shots++; keep(b, name) } else noShot(null) }, Core.main)
        } catch (e: IllegalArgumentException) {
            noShot(e)
        }
    }

    private fun noShot(e: Throwable?) { warn("frame shot", e); Toaster.show(tr("قاب ذخیره نشد", "The frame was not saved"), danger = true) }

    private fun keep(b: Bitmap, name: String) = lifecycleScope.launch {
        val path = withContext(Io.disk) {
            var u: Uri? = null
            runCatching {
                val v = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.jpg"); put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Facet Files"); put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val to = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!
                u = to
                contentResolver.openOutputStream(to)!!.use { check(b.compress(Bitmap.CompressFormat.JPEG, 94, it)) }
                contentResolver.update(to, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                contentResolver.query(to, arrayOf("_data"), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.onFailure { e ->
                warn("frame shot", e)
                // our own half-made entry must not stay behind
                u?.let { runCatching { contentResolver.delete(it, null, null) } }
            }.getOrNull()
        }
        if (path == null) noShot(null) else Toaster.show(tr("قاب در گالری ذخیره شد", "Frame saved to the gallery"), tr("فرستادن", "Share")) { Out.share(this@PlayerActivity, listOf(path)) }
    }

    fun share() { cinema.path?.let { if (!Out.share(this, listOf(it))) Toaster.show(tr("چیزی برای فرستادن نیست", "Nothing to share"), danger = true) } }

    fun elsewhere() {
        val k = cinema.path ?: cinema.key
        val file = k.startsWith("/")
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(if (file) Out.uri(k) else Uri.parse(k), if (file) Kinds.mime(k.substringAfterLast('/')) else "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        cinema.player.pause()
        runCatching { startActivity(Intent.createChooser(i, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(this, PlayerActivity::class.java)))) }
            .onFailure { warn("open with", it); Toaster.show(tr("برنامه‌ای برای باز کردن آن نیست", "No app can open it"), danger = true) }
    }

    private companion object {
        const val COMMAND = "com.sm.ganjeh.FILM"

        /** the window that plays now, maybe small: a new film takes its place */
        var live: WeakReference<PlayerActivity>? = null
    }
}
