package com.sm.ganjeh

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import java.io.File

/** Test builds only: does the system take a small picture that an app has put into its own place? */
class Proof : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getStringExtra("id")!!
        val d = File("/storage/emulated/0/Movies/.thumbnails")
        runCatching {
            val b = Bitmap.createBitmap(540, 304, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2040C0.toInt()) }
            val t = File(d, "$id.jpg.ganjeh")
            t.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            Log.w("proof", "uid ${android.os.Process.myUid()} access ${android.os.Environment.isExternalStorageManager()} written ${t.length()} renamed ${t.renameTo(File(d, "$id.jpg"))} there ${File(d, "$id.jpg").length()}")
        }.onFailure { Log.w("proof", "failed, dir readable ${d.canRead()} writable ${d.canWrite()} exists ${d.exists()}", it) }
    }
}
