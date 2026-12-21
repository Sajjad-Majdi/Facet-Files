package com.sm.ganjeh

import android.app.Application
import android.content.res.Configuration
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Prefs
import com.sm.ganjeh.core.Store
import com.sm.ganjeh.core.Thumbs
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.Repair
import com.sm.ganjeh.design.Lang

class GanjehApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Core.start(this)
        language(resources.configuration)
        Index.repair = Repair::tag
        Store.start()
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        language(c)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) Thumbs.trim()
    }

    companion object {
        /** Sets the language of the UI from the setting, else from the phone. */
        fun language(c: Configuration = Core.app.resources.configuration) {
            val fa = when (Prefs.lang.value) { "fa" -> true; "en" -> false; else -> c.locales[0].language == "fa" }
            Fmt.fa = fa
            Lang.fa = fa
        }
    }
}
