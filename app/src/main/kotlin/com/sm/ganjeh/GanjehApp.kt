package com.sm.ganjeh

import android.app.Application
import android.content.res.Configuration
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.Prefs
import com.sm.ganjeh.core.Store
import com.sm.ganjeh.core.Thumbs
import com.sm.ganjeh.core.Index
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.OpsService
import com.sm.ganjeh.core.ops.OpsText
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.core.text.Repair
import com.sm.ganjeh.design.Lang
import com.sm.ganjeh.design.tr
import com.sm.ganjeh.music.MusicWidget
import com.sm.ganjeh.music.windowOf

class GanjehApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Core.start(this)
        language(resources.configuration)
        Index.repair = Repair::tag
        Store.start()
        ShotWatch.start(this)
        com.sm.ganjeh.gallery.watchFinds(this)
        com.sm.ganjeh.gallery.SenseService.icon = R.drawable.ic_note
        com.sm.ganjeh.core.Music.picture = ::windowOf
        MusicWidget.watch()
        FileOps.start(this)
        FileOps.moved = Store::moved
        OpsService.install(this, R.drawable.ic_note) { t, arg ->
            when (t) {
                OpsText.Channel -> tr("کارهای فایل", "File work")
                OpsText.Cancel -> tr("توقف", "Stop")
                OpsText.Question -> tr("این نام تکراری است", "This name is taken")
                OpsText.Percent -> Fmt.percent(arg.toInt())
                OpsText.Copy -> tr("کپی", "Copying")
                OpsText.Move -> tr("انتقال", "Moving")
                OpsText.Trash, OpsText.Delete -> tr("حذف", "Deleting")
                OpsText.Restore, OpsText.Undo -> tr("برگرداندن", "Restoring")
                OpsText.Rename -> tr("تغییر نام", "Renaming")
                OpsText.Zip -> tr("فشرده‌سازی", "Compressing")
                OpsText.Unzip -> tr("باز کردن فایل فشرده", "Extracting")
                OpsText.Other -> tr("کار روی فایل‌ها", "Working on files")
            }
        }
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
