package com.sm.ganjeh.core

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/** Set by the app from the UI language; numbers follow it. */
@Volatile
var persianDigits = true

/** A small whole number for the UI. */
fun digits(n: Int): String {
    val s = n.toString()
    return if (persianDigits) String(CharArray(s.length) { val c = s[it]; if (c in '0'..'9') c + ('\u06F0' - '0') else c }) else s
}

/** Handing files to other apps. */
object Out {
    fun uri(path: String): Uri = FileProvider.getUriForFile(Core.app, Core.app.packageName + ".out", File(path))

    private fun send(c: Context, i: Intent): Boolean = try {
        c.startActivity(i); true
    } catch (e: ActivityNotFoundException) {
        false
    }

    /** False = no app takes it. Folders are left out. */
    fun share(c: Context, paths: List<String>): Boolean {
        val files = paths.filter { File(it).isFile }
        if (files.isEmpty()) return false
        val uris = ArrayList(files.map(::uri))
        val mimes = files.map { Kinds.mime(it.substringAfterLast('/')) }
        val type = when {
            mimes.distinct().size == 1 -> mimes[0]
            mimes.map { it.substringBefore('/') }.distinct().size == 1 -> mimes[0].substringBefore('/') + "/*"
            else -> "*/*"
        }
        val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        i.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri(null, uris[0]).apply { for (n in 1 until uris.size) addItem(ClipData.Item(uris[n])) }
        return send(c, Intent.createChooser(i, null))
    }

    fun openWith(c: Context, path: String, mime: String = Kinds.mime(path.substringAfterLast('/'))): Boolean {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri(path), mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        return send(c, Intent.createChooser(i, null))
    }

    /** Installs an apk through the system installer. */
    fun install(c: Context, path: String) =
        send(c, Intent(Intent.ACTION_VIEW).setDataAndType(uri(path), "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}
