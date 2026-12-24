package com.sm.ganjeh.gallery

import com.sm.ganjeh.design.FILM_AT
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.system.Os
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.lifecycle.lifecycleScope
import com.sm.ganjeh.core.Carried
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Out
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.Song
import com.sm.ganjeh.core.Tray
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.warn
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Clashes
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Go
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.LocalBackdrop
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.design.LocalShell
import com.sm.ganjeh.design.Look
import com.sm.ganjeh.design.OverlayHost
import com.sm.ganjeh.design.Pane
import com.sm.ganjeh.design.Shell
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.backdrop
import com.sm.ganjeh.design.rememberBackdrop
import com.sm.ganjeh.design.tell
import com.sm.ganjeh.design.tr
import com.sm.ganjeh.design.wideWindow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** A picture of a folder that the library does not know. */
private fun loose(f: File) = Pic(-(f.path.hashCode().toLong() and 0xFFFFFFFFL) - 2, f.parent ?: "", f.name, f.lastModified(), f.lastModified() / 1000 * 1000, f.length(), 0, 0, if (Kinds.of(f.name) == Kind.VIDEO) 0 else -1, false)

/** Shows (or edits) one picture that another app hands over; when its folder can be read, the others in it are a swipe away. */
class ViewActivity : ComponentActivity() {
    private class Asked(val list: List<Pic>, val index: Int)

    private var asked by mutableStateOf<Asked?>(null)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        wideWindow()
        val u = intent.data ?: @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
        if (u == null) { finish(); return }
        val s = u.toString()
        // at first only this one, so that it is on screen at once
        asked = Asked(listOf(u.path?.takeIf { u.scheme == "file" }?.let { loose(File(it)) } ?: Pic(0, s.substringBeforeLast('/'), s.substringAfterLast('/'), 0, 0, 0, 0, 0, -1, false)), 0)
        lifecycleScope.launch { around(u)?.let { asked = it } }
        val go = Away(this)
        val edit = intent.action == Intent.ACTION_EDIT
        setContent {
            Look(Pane.GALLERY) {
                OverlayHost { CompositionLocalProvider(LocalGo provides go) { asked?.let { Viewer(it.list, it.index, null, edit) { finish(); overridePendingTransition(0, 0) } }; Clashes() } }
            }
        }
    }

    private suspend fun around(u: Uri): Asked? {
        if (!Core.hasAccess()) return null
        val path = withContext(Io.disk) { pathOf(u) } ?: return null
        Index.start()
        // the stored copy of the library is here in a moment; a hidden folder is read by itself
        withTimeoutOrNull(3000) { Index.pics.filterNotNull().first() }
        return withContext(Io.disk) {
            val dir = path.substringBeforeLast('/')
            var l = Index.byDir()[dir].orEmpty()
            var i = l.indexOfFirst { it.path == path }
            if (i < 0) {
                l = File(dir).listFiles().orEmpty().filter { it.isFile && Kinds.of(it.name) == Kind.IMAGE && !it.name.endsWith(".svg", true) }.sortedByDescending { it.lastModified() }.map(::loose)
                i = l.indexOfFirst { it.path == path }
            }
            if (i < 0) null else Asked(l, i)
        }
    }

    /** The file behind a link, when we can read it ourselves. */
    private fun pathOf(u: Uri): String? {
        if (u.scheme == "file") return u.path
        val p = runCatching { contentResolver.query(u, arrayOf("_data"), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
        if (p != null && File(p).canRead()) return p
        val q = runCatching { contentResolver.openFileDescriptor(u, "r")?.use { Os.readlink("/proc/self/fd/${it.fd}") } }.getOrNull()
        return q?.takeIf { it.startsWith("/storage/") && File(it).canRead() }
    }
}

/** The ways out of the light viewer: what needs the big app starts it. */
private class Away(private val a: ComponentActivity) : Go {
    private fun main(path: String) = a.startActivity(Intent(Intent.ACTION_VIEW, Uri.fromFile(File(path))).setClassName(a, "com.sm.ganjeh.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    override fun open(path: String, among: List<String>, from: Rect?) = main(path)
    override fun folder(path: String, mark: String?) = main(path)
    override fun album(dir: String) = main(dir)
    override fun songs(dir: String) = main(dir)
    override fun films(dir: String) = main(dir)
    override fun photos(list: List<Pic>, index: Int, from: Rect?) = Unit
    override fun play(songs: List<Song>, index: Int) = Unit
    override fun nowPlaying(from: Rect?) = Unit
    override fun film(uri: String, next: List<String>, from: Rect?, at: Long) {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(if (uri.startsWith("/")) Out.uri(uri) else Uri.parse(uri), "video/*").setPackage(a.packageName).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(FILM_AT, at)
        runCatching { a.startActivity(i) }.onFailure { warn("film", it) }
    }

    override fun share(paths: List<String>) { if (!Out.share(a, paths)) Toaster.show(tr("چیزی برای فرستادن نیست", "Nothing to share"), danger = true) }
    override fun openWith(path: String) { if (!Out.openWith(a, path)) Toaster.show(tr("برنامه‌ای برای باز کردن آن نیست", "No app can open it"), danger = true) }
    override fun carry(paths: List<String>, move: Boolean?) { Core.scope.launch(Io.disk) { Tray.add(paths.map { val f = File(it); Carried(it, f.isDirectory, f.length(), f.lastModified()) }, move) } }
    override fun trash(paths: List<String>, done: () -> Unit) = com.sm.ganjeh.design.Deleting.files(paths, done)
    override fun search(inside: String?) = Unit
    override fun settings() = Unit
}

/** Another app wants one or more pictures. */
class PickActivity : ComponentActivity() {
    private var access by mutableStateOf(false)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        wideWindow()
        // the search field stays right above the keyboard
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val types = (intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList() ?: listOfNotNull(intent.type, intent.data?.let { contentResolver.getType(it) })).map { it.lowercase() }
        val photos = types.any { "image" in it }
        val videos = types.any { "video" in it }
        val only = if (photos == videos) Only.ANY else if (photos) Only.PHOTOS else Only.VIDEOS
        val many = intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
        val title = when { !many && only == Only.VIDEOS -> tr("انتخاب ویدیو", "Choose a video"); !many -> tr("انتخاب عکس", "Choose a photo"); else -> tr("انتخاب", "Choose") }
        setContent {
            Look(Pane.GALLERY) {
                val back = rememberBackdrop()
                val p = C
                CompositionLocalProvider(LocalShell provides remember { Shell() }, LocalBackdrop provides back) {
                    OverlayHost {
                        Box(Modifier.fillMaxSize().drawBehind { drawRect(p.bg) }, Alignment.Center) {
                            if (access) Chooser(title, only, many, ::finish, { give(listOf(it)) }, Modifier.backdrop(back, p.bg)) { l -> Btn(tr("انتخاب", "Choose"), { give(l()) }) }
                            else Empty(Ic.lock, tr("فایل‌نما هنوز به عکس‌ها دسترسی ندارد", "Facet Files has no access to your photos yet"), action = tr("باز کردن فایل‌نما", "Open Facet Files")) {
                                packageManager.getLaunchIntentForPackage(packageName)?.let(::startActivity)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        access = Core.hasAccess()
        if (access) Index.start()
    }

    private fun give(l: List<Pic>) {
        if (l.isEmpty()) return
        val uris = l.map { if (it.id > 0) it.uri else Out.uri(it.path) }
        val r = Intent().addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        r.setDataAndType(uris[0], Kinds.mime(l[0].name))
        if (uris.size > 1 || intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)) r.clipData = ClipData.newRawUri(null, uris[0]).apply { for (i in 1 until uris.size) addItem(ClipData.Item(uris[i])) }
        setResult(RESULT_OK, r)
        finish()
    }
}
