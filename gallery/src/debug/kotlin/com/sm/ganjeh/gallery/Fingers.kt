package com.sm.ganjeh.gallery

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import java.lang.ref.WeakReference

/** Debug only: knows the activity in front, for [Pinch]. */
class Fingers : ContentProvider() {
    override fun onCreate(): Boolean {
        (context!!.applicationContext as Application).registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) { front = WeakReference(a) }
            override fun onActivityCreated(a: Activity, b: Bundle?) = Unit
            override fun onActivityStarted(a: Activity) = Unit
            override fun onActivityPaused(a: Activity) = Unit
            override fun onActivityStopped(a: Activity) = Unit
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = Unit
            override fun onActivityDestroyed(a: Activity) = Unit
        })
        return true
    }

    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(u: Uri) = null
    override fun insert(u: Uri, v: ContentValues?) = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object { var front = WeakReference<Activity>(null) }
}

/** adb: am broadcast -n …/com.sm.ganjeh.gallery.Pinch --ei x 540 --ei y 1300 --ei a 300 --ei b 800 --ei ms 900 --ei hold 800 */
class Pinch : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val act = Fingers.front.get() ?: return
        fun g(k: String, d: Int) = i.getIntExtra(k, d).toFloat()
        val x = g("x", 540); val y = g("y", 1300); val a = g("a", 300); val b = g("b", 800); val ms = g("ms", 900); val hold = g("hold", 0)
        val t0 = SystemClock.uptimeMillis()
        val h = Handler(Looper.getMainLooper())
        val props = Array(2) { k -> MotionEvent.PointerProperties().apply { id = k; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        fun send(action: Int, d: Float, n: Int) {
            val p = Array(2) { k -> MotionEvent.PointerCoords().apply { this.x = x; this.y = if (k == 0) y - d / 2 else y + d / 2; pressure = 1f; size = 1f } }
            val e = MotionEvent.obtain(t0, SystemClock.uptimeMillis(), action, n, props, p, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            act.dispatchTouchEvent(e)
            e.recycle()
        }
        send(MotionEvent.ACTION_DOWN, a, 1)
        send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), a, 2)
        h.post(object : Runnable {
            override fun run() {
                val t = (SystemClock.uptimeMillis() - t0) / ms
                send(MotionEvent.ACTION_MOVE, a + (b - a) * t.coerceAtMost(1f), 2)
                if (t < 1f + hold / ms) h.postDelayed(this, 12) else {
                    send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), b, 2)
                    send(MotionEvent.ACTION_UP, b, 1)
                }
            }
        })
    }
}
