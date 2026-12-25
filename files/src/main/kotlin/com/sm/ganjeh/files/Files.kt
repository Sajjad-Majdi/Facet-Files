package com.sm.ganjeh.files

import android.os.Environment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.design.LocalShell
import com.sm.ganjeh.design.StackHost
import com.sm.ganjeh.design.Toaster
import com.sm.ganjeh.design.rememberStack
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.launch
import java.io.File

/** How the rest of the app sends the user into this pane. The pane takes the request and sets it back to null. */
object FilesDoor {
    class Ask(val path: String, val mark: String? = null, val kind: Kind = Kind.FOLDER) { enum class Kind { FOLDER, ZIP, TEXT, TRASH, PDF, APK } }

    var ask by mutableStateOf<Ask?>(null)
}

/** Where files out of archives lie while they are looked at. */
internal val unpacked by lazy { File(Core.app.cacheDir, "zip") }

/** The Files pane. [active] = it is the pane on screen (only then back presses are its own). */
@Composable
fun FilesPane(active: Boolean) {
    val go = LocalGo.current
    val shell = LocalShell.current
    val stack = rememberStack<Place>(Place.Home, { Place.save(it) }, { Place.load(it) })
    // the text or PDF over the pane: "r" + path, or "e" + path to write at once
    var reading by rememberSaveable { mutableStateOf("") }
    val desk = remember(stack, go) { Desk(go, stack) { p, edit -> reading = (if (edit) "e" else "r") + p } }
    LaunchedEffect(Unit) {
        Volumes.start()
        Core.scope.launch(Io.disk) { unpacked.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 86_400_000L) it.deleteRecursively() } }
    }

    LaunchedEffect(FilesDoor.ask) {
        val a = FilesDoor.ask ?: return@LaunchedEffect
        FilesDoor.ask = null
        when (a.kind) {
            FilesDoor.Ask.Kind.FOLDER -> { reading = ""; desk.show(a.path, a.mark) }
            FilesDoor.Ask.Kind.ZIP -> { reading = ""; if (stack.top.page.let { it !is Place.Zip || it.path != a.path }) stack.push(Place.Zip(a.path)) }
            FilesDoor.Ask.Kind.TRASH -> { reading = ""; if (stack.top.page != Place.Trash) stack.push(Place.Trash) }
            FilesDoor.Ask.Kind.TEXT, FilesDoor.Ask.Kind.PDF -> reading = "r" + a.path
            FilesDoor.Ask.Kind.APK -> desk.job = Job.Apk(a.path)
        }
    }

    val volumes by Volumes.flow.collectAsStateWithLifecycle()
    LaunchedEffect(volumes) {
        val v = volumes ?: return@LaunchedEffect
        val gone = { b: String? -> b != null && b.startsWith("/storage/") && v.none { it.path == rootOf(b) } }
        if (stack.list.none { gone(it.page.base) }) return@LaunchedEffect
        if (gone(stack.top.page.base)) Toaster.show(tr("حافظه جدا شد", "The storage was removed"))
        stack.list.removeAll { gone(it.page.base) }
    }
    val here = if (stack.top.page == Place.Home) Environment.getExternalStorageDirectory().path else (stack.top.page as? Place.Folder)?.path?.takeIf { p -> !isClosed(p, rootOf(p)) && volumes?.find { it.path == rootOf(p) }?.readOnly != true }
    LaunchedEffect(here, active) { if (active) shell.folder = here }

    CompositionLocalProvider(LocalDesk provides desk) {
        StackHost(stack, active, { it == Place.Space }) { p ->
            when (p) {
                Place.Home -> HomePage()
                is Place.Folder -> FolderPage(p.path, p.mark)
                is Place.Zip -> ZipPage(p.path, p.inner)
                is Place.Type -> TypePage(p.root, p.group)
                is Place.Map -> MapPage(p.root)
                Place.Trash -> TrashPage({ stack.pop() }, { stack.root() }, desk::show)
                Place.Space -> SpacePage()
            }
        }
        JobSheets(desk)
        if (reading.isNotEmpty()) key(reading) {
            val r = reading
            val path = r.substring(1)
            val close = { if (reading == r) reading = "" }
            if (path.endsWith(".pdf", true)) PdfPage(path, close) else TextPage(path, r[0] == 'e', close)
        }
    }
}
