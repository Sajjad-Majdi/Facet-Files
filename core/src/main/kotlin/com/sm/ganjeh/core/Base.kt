package com.sm.ganjeh.core

import android.app.Application
import android.content.SharedPreferences
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Process-wide basics. [start] runs once from Application.onCreate and does no slow work. */
object Core {
    lateinit var app: Application
        private set
    lateinit var sp: SharedPreferences
        private set
    val main by lazy { Handler(Looper.getMainLooper()) }

    /** Lives as long as the process; work here must handle its own errors. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun start(a: Application) {
        app = a
        sp = a.getSharedPreferences("ganjeh", 0)
    }

    /** All files access is what the whole app runs on. */
    fun hasAccess(): Boolean = Environment.isExternalStorageManager()
}

@OptIn(ExperimentalCoroutinesApi::class)
object Io {
    /** Short disk work. */
    val disk = Dispatchers.IO.limitedParallelism(4)

    /** One at a time, in order: index and database writes. */
    val serial = Dispatchers.IO.limitedParallelism(1)
}

fun warn(what: String, e: Throwable? = null) {
    Log.w("ganjeh", what, e)
}

/** A stored setting that is also a flow. Read [value] anywhere; writes are saved in the background. */
class Pref<T : Any>(private val key: String, private val def: T) {
    private val f by lazy { MutableStateFlow(load()) }
    val flow: StateFlow<T> get() = f
    var value: T
        get() = f.value
        set(v) {
            if (f.value == v) return
            f.value = v
            val e = Core.sp.edit()
            when (v) {
                is Boolean -> e.putBoolean(key, v)
                is Int -> e.putInt(key, v)
                is Long -> e.putLong(key, v)
                is Float -> e.putFloat(key, v)
                else -> e.putString(key, v as String)
            }
            e.apply()
        }

    @Suppress("UNCHECKED_CAST")
    private fun load(): T = try {
        when (def) {
            is Boolean -> Core.sp.getBoolean(key, def)
            is Int -> Core.sp.getInt(key, def)
            is Long -> Core.sp.getLong(key, def)
            is Float -> Core.sp.getFloat(key, def)
            else -> Core.sp.getString(key, def as String)!!
        } as T
    } catch (e: ClassCastException) {
        def
    }
}

/** Settings of the whole app. Settings of one pane live in that pane's module (prefix the key: "files.", "gallery." …). */
object Prefs {
    /** "" = follow the phone, "fa", "en" */
    val lang = Pref("lang", "")

    /** 0 = follow the phone, 1 = light, 2 = dark */
    val theme = Pref("theme", 0)

    /** -1 = every pane has its own colour, else index into the one-colour choices */
    val colour = Pref("colour", -1)

    /** -1 = the last pane, else pane index */
    val startPane = Pref("start", -1)
    val lastPane = Pref("last", 0)
    val showHidden = Pref("hidden", false)

    /** the folders on the first page of Files: false = by name, true = the last changed first */
    val foldersByDate = Pref("foldersByDate", false)

    /** days a deleted file stays, 0 = until emptied by hand */
    val trashDays = Pref("trashDays", 30)
}
