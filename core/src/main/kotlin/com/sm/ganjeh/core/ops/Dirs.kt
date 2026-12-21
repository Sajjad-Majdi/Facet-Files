package com.sm.ganjeh.core.ops

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Environment
import android.os.FileObserver
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.transform
import java.io.File
import java.io.IOException
import java.nio.file.Files

enum class VolumeKind { Internal, Sd, Usb }

/** [label] is the name the system gives it. [state] is one of the `Environment.MEDIA_*` words. */
data class Volume(
    val path: String,
    val label: String,
    val kind: VolumeKind,
    val total: Long,
    val free: Long,
    val removable: Boolean,
    val state: String,
) {
    val mounted: Boolean get() = state == Environment.MEDIA_MOUNTED || readOnly
    val readOnly: Boolean get() = state == Environment.MEDIA_MOUNTED_READ_ONLY
}

/** Looking at folders. [list] and [count] block: call them on an IO thread. */
object Dirs {
    /**
     * The rows of a folder, in no special order. Throws [OpError] when it cannot be read, so that an empty
     * folder and a locked one are not mixed up. Our own trash and half written files are never in it.
     */
    fun list(path: String, showHidden: Boolean): List<Entry> {
        val all = try { FileOps.fs.list(path) } catch (e: IOException) { throw e.asOpError(path) }
        val out = ArrayList<Entry>(all.size)
        for (e in all) {
            if (e.hidden && (!showHidden || e.name == Trash.DIR || Names.isPart(e.name))) continue
            if (e.special && e.size < 0) continue
            // A link shows what it points to; operations still see the link.
            out += if (e.special) File(e.path).let { e.copy(isDir = it.isDirectory, size = if (it.isDirectory) 0 else it.length()) } else e
        }
        return out
    }

    /** How many rows [list] would give, without reading their sizes and dates. -1 = cannot be read. */
    fun count(path: String, showHidden: Boolean = false): Int = try {
        Files.newDirectoryStream(File(path).toPath()).use { s ->
            s.count { val n = it.fileName.toString(); !n.startsWith('.') || showHidden && n != Trash.DIR && !Names.isPart(n) }
        }
    } catch (_: IOException) { -1 }

    fun volumes(context: Context): List<Volume> {
        val sm = context.getSystemService(StorageManager::class.java)
        val mounts = Mounts.read()
        return sm.storageVolumes.mapNotNull { v ->
            val dir = v.directory ?: return@mapNotNull null
            val inside = v.isPrimary && !v.isRemovable
            val kind = when {
                inside -> VolumeKind.Internal
                // Block devices of SCSI disks have the major number 8: that is a USB stick, not an SD card.
                mounts[v.uuid]?.device?.substringAfterLast(':', "")?.startsWith("8,") == true -> VolumeKind.Usb
                else -> VolumeKind.Sd
            }
            val total = if (inside) wholeSize(context, dir) else dir.totalSpace
            Volume(dir.path, v.getDescription(context), kind, total, dir.usableSpace, v.isRemovable, v.state)
        }
    }

    /** The internal storage with the part that the system uses: the number on the box of the phone. */
    private fun wholeSize(context: Context, dir: File): Long = try {
        context.getSystemService(StorageStatsManager::class.java).getTotalBytes(StorageManager.UUID_DEFAULT)
    } catch (_: IOException) { dir.totalSpace }

    internal fun roots(context: Context): List<String> =
        context.getSystemService(StorageManager::class.java).storageVolumes.filter(::writable).mapNotNull { it.directory?.path }

    private fun writable(v: StorageVolume) = v.state == Environment.MEDIA_MOUNTED

    /** Gives a signal when something in the folder changed: at once after 150 ms of collecting, never more often. */
    fun watch(path: String): Flow<Unit> = callbackFlow {
        val observer = object : FileObserver(File(path), CREATE or DELETE or MOVED_FROM or MOVED_TO or CLOSE_WRITE or DELETE_SELF or MOVE_SELF) {
            override fun onEvent(event: Int, name: String?) {
                if (name == null || !Names.isPart(name)) trySend(Unit)
            }
        }
        observer.startWatching()
        awaitClose { observer.stopWatching() }
    }.conflate().transform { delay(150); emit(it) }
}
