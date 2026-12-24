package com.sm.ganjeh

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Music
import com.sm.ganjeh.core.Prefs
import com.sm.ganjeh.core.SystemCovers
import com.sm.ganjeh.core.Thumbs
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Look
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.OverlayHost
import com.sm.ganjeh.design.PaneTitle
import com.sm.ganjeh.design.lightPool
import com.sm.ganjeh.design.mark
import com.sm.ganjeh.design.tr
import com.sm.ganjeh.design.wideWindow
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var access by mutableStateOf(false)

    /** came back from the access page without it */
    private var refused by mutableStateOf(false)
    private var tried = false

    /** What another app or the launcher asked for; the shell takes it. */
    var asked by mutableStateOf<Intent?>(null)

    private val notify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        wideWindow()
        access = Core.hasAccess()
        if (access) begin()
        if (savedInstanceState == null) asked = intent
        val first = if (Prefs.startPane.value in 0..3) Prefs.startPane.value else Prefs.lastPane.value
        setContent {
            Look(first) {
                OverlayHost {
                    AnimatedContent(access, transitionSpec = { fadeIn(M.slowFade).togetherWith(fadeOut(M.fade)) }, label = "") { if (it) Main(this@MainActivity, first) else Welcome(refused, ::askAccess) }
                }
            }
        }
        // the notification question comes when it has a reason: music or a long copy
        lifecycleScope.launch {
            Music.now.filter { it?.playing == true }.first()
            delay(1200)
            askNotify()
        }
        // short work does not count: it waits for one that is still running after a moment
        lifecycleScope.launch { FileOps.current.drop(1).collectLatest { if (it != null) { delay(2500); askNotify(); cancel() } } }
    }

    private fun askNotify() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && !Core.sp.getBoolean("askedNotify", false) && !isFinishing) {
            Core.sp.edit().putBoolean("askedNotify", true).apply()
            notify.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // our own way back from the access page asks for nothing: what was asked before still waits
        if (intent.action == null) return
        setIntent(intent)
        asked = intent
    }

    override fun onStart() {
        super.onStart()
        val now = Core.hasAccess()
        if (now) begin()
        access = now
        refused = tried && !now
    }

    private var begun = false
    private fun begin() {
        Index.start()
        if (begun) return
        begun = true
        Core.scope.launch { Thumbs.warm(); SystemCovers.start(applicationContext); offerShortcuts(); FileOps.cleanTrash(Prefs.trashDays.value) }
        Music.restore()
    }

    @SuppressLint("InlinedApi")
    private fun askAccess() {
        tried = true
        val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
        try {
            startActivity(i)
        } catch (e: Exception) {
            warn("access page", e)
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        }
        // comes back by itself as soon as the switch is on
        lifecycleScope.launch {
            repeat(600) {
                delay(300)
                if (Core.hasAccess()) { startActivity(Intent(this@MainActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)); return@launch }
            }
        }
    }
}

/** The first run: the mark of the app and one button. */
@Composable
private fun Welcome(refused: Boolean, onAsk: () -> Unit) {
    val p = C
    val t = remember { List(3) { Animatable(0f) } }
    LaunchedEffect(Unit) { for (i in 0..2) launch { delay(180L * i); t[i].animateTo(1f, spring(.6f, 120f)) } }
    Column(Modifier.fillMaxSize().lightPool(p).navigationBarsPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.size(132.dp).drawBehind { mark { t[it].value } })
        Spacer(Modifier.size(22.dp))
        PaneTitle(tr("فایل‌نما", "Facet Files"), size = 44f)
        Spacer(Modifier.weight(1.2f))
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
            // why it is asked; arrives with the mark, and turns into the other line when it was refused
            AnimatedContent(refused, Modifier.graphicsLayer { alpha = t[2].value.coerceIn(0f, 1f) }, { fadeIn(M.slowFade).togetherWith(fadeOut(M.fade)) }, label = "") { no ->
                com.sm.ganjeh.design.Txt(
                    if (!no) tr("برای نمایش فایل‌ها این دسترسی لازم است. فایل‌ها روی همین گوشی می‌مانند.", "This access is needed to show your files. They stay on this phone.")
                    else tr("فایل‌نما بدون این اجازه نمی‌تواند فایل‌ها را نشان دهد", "Without this Facet Files cannot show your files"),
                    Modifier.fillMaxWidth(), com.sm.ganjeh.design.T.body, p.dim, 3, androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
            Btn(tr("اجازه دسترسی به فایل‌ها", "Allow access to files"), onAsk, Modifier.fillMaxWidth())
        }
    }
}
