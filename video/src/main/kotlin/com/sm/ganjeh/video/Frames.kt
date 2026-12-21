package com.sm.ganjeh.video

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sm.ganjeh.core.Io
import com.sm.ganjeh.core.warn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Small pictures of the film for the seek preview. The last wish wins; while the exact one is being read the nearest known one stays.
 * Nothing is opened before the first wish.
 */
class Frames(private val scope: CoroutineScope, private val dur: Long, private val open: (MediaMetadataRetriever) -> Unit) {
    var shown by mutableStateOf<Bitmap?>(null)
        private set
    private val step = (dur / 400).coerceIn(500, 8000)
    private val wish = MutableStateFlow(-1)
    private val cache = object : LruCache<Int, Bitmap>(12 shl 20) {
        override fun sizeOf(key: Int, value: Bitmap) = value.allocationByteCount
    }
    private var job: Job? = null

    fun want(ms: Long) {
        val i = (ms / step).toInt()
        near(i)?.let { shown = it }
        wish.value = i
        if (job == null) job = scope.launch(Io.disk) { work() }
    }

    fun close() { job?.cancel() }

    private fun near(i: Int): Bitmap? {
        cache.get(i)?.let { return it }
        for (d in 1..6) (cache.get(i - d) ?: cache.get(i + d))?.let { return it }
        return null
    }

    private suspend fun work() {
        val r = MediaMetadataRetriever()
        try {
            open(r)
            // long films jump between key frames (fast), short ones show the very frame
            val how = if (dur < 180_000) MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            wish.collect { i ->
                if (i < 0) return@collect
                val b = cache.get(i) ?: runCatching { r.getScaledFrameAtTime(i * step * 1000, how, 480, 480) }.getOrNull()?.also { cache.put(i, it) } ?: return@collect
                withContext(kotlinx.coroutines.Dispatchers.Main) { shown = b }
            }
        } catch (e: RuntimeException) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            warn("seek preview", e)
        } finally {
            withContext(NonCancellable) { runCatching { r.release() } }
        }
    }
}
