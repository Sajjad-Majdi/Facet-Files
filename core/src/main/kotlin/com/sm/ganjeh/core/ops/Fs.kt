package com.sm.ganjeh.core.ops

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.SeekableByteChannel
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.DirectoryIteratorException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.concurrent.ConcurrentHashMap

/** One row of a folder. */
data class Entry(
    val path: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
    /** A symbolic link, or neither a file nor a folder. Never followed by an operation and never copied. */
    val special: Boolean = false,
) {
    val hidden: Boolean get() = name.startsWith('.')
    val ext: String get() = extOf(name)
}

/** Why something did not work. The UI has one plain sentence for each. */
enum class Reason {
    NoSpace, ReadOnly, VolumeGone, Missing, Denied, NameTaken, BadName, NameTooLong, TooBig,
    IntoItself, SamePlace, Changed, Damaged, NoTrash, BadZip, Encrypted, Unsupported, ReadError, Unknown,
}

class OpError(val reason: Reason, val detail: String, cause: Throwable? = null) : IOException("$reason: $detail", cause)

/** A rename that would have to cross from one file system to another. */
class CrossVolume(from: String, to: String) : IOException("$from -> $to")

/** A storage volume as the engine needs it: [fat] limits the names, [maxFile] is the largest file it can hold. */
class Vol(val root: String, val fat: Boolean = false, val maxFile: Long = Long.MAX_VALUE)

class Space(val free: Long, val block: Long = 4096)

interface Sink : Closeable {
    /** Writes all of [data]. */
    fun write(data: ByteBuffer)
    fun seek(position: Long)
    fun truncate(size: Long)
    fun sync()
}

/** All file access of the engine. Paths are absolute and use '/'. Tests put failures in here. */
interface Fs {
    /** Null when there is nothing at [path]. Throws when that cannot be known. Does not follow links. */
    fun stat(path: String): Entry?
    fun list(dir: String): List<Entry>
    fun read(path: String): SeekableByteChannel
    /** Makes a new file. Fails when the name is taken. */
    fun create(path: String): Sink
    fun mkdir(path: String)
    /** Atomic. Fails when [to] exists. Throws [CrossVolume] when it is on another file system. */
    fun rename(from: String, to: String)
    /** One file, one link or one EMPTY folder. */
    fun delete(path: String)
    fun setModified(path: String, time: Long)
    fun syncDir(path: String)
    fun space(path: String): Space
    fun volume(path: String): Vol
    fun mounted(vol: Vol): Boolean = try { stat(vol.root)?.isDir == true } catch (_: IOException) { false }
    /** [path] with links and dots in its parent folders resolved. The last part itself is not followed. */
    fun real(path: String): String
    fun same(a: String, b: String): Boolean
}

open class NioFs : Fs {
    private val vols = ConcurrentHashMap<String, Vol>()

    protected fun p(path: String): Path = Paths.get(path)

    override fun stat(path: String): Entry? = try {
        entry(path, nameOf(path), Files.readAttributes(p(path), BasicFileAttributes::class.java, NOFOLLOW_LINKS))
    } catch (_: NoSuchFileException) {
        null
    } catch (e: FileSystemException) {
        if (e.reason?.contains("Not a directory") == true) null else throw e
    }

    private fun entry(path: String, name: String, a: BasicFileAttributes): Entry {
        val dir = a.isDirectory
        return Entry(path, name, dir, if (dir) 0 else a.size(), a.lastModifiedTime().toMillis(), !dir && !a.isRegularFile)
    }

    override fun list(dir: String): List<Entry> {
        val out = ArrayList<Entry>()
        val base = if (dir.endsWith('/')) dir else "$dir/"
        try {
            Files.newDirectoryStream(p(dir)).use { s ->
                for (c in s) {
                    val name = c.fileName.toString()
                    out += try {
                        entry(base + name, name, Files.readAttributes(c, BasicFileAttributes::class.java, NOFOLLOW_LINKS))
                    } catch (_: IOException) {
                        Entry(base + name, name, false, -1, 0, true) // it is there, but it cannot be read
                    }
                }
            }
        } catch (e: DirectoryIteratorException) {
            throw e.cause!!
        }
        return out
    }

    override fun read(path: String): SeekableByteChannel = FileChannel.open(p(path), READ)

    override fun create(path: String): Sink = object : Sink {
        private val ch = FileChannel.open(p(path), CREATE_NEW, WRITE)
        override fun write(data: ByteBuffer) { while (data.hasRemaining()) ch.write(data) }
        override fun seek(position: Long) { ch.position(position) }
        override fun truncate(size: Long) { ch.truncate(size); ch.position(size) }
        override fun sync() = ch.force(true)
        override fun close() = ch.close()
    }

    override fun mkdir(path: String) { Files.createDirectory(p(path)) }

    override fun rename(from: String, to: String) {
        // rename() replaces silently, so the look comes right before it.
        if (stat(to) != null) throw FileAlreadyExistsException(to)
        try {
            Files.move(p(from), p(to), ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            throw CrossVolume(from, to)
        }
    }

    override fun delete(path: String) = Files.delete(p(path))

    override fun setModified(path: String, time: Long) { Files.setLastModifiedTime(p(path), FileTime.fromMillis(time)) }

    override fun syncDir(path: String) {
        try { FileChannel.open(p(path), READ).use { it.force(true) } } catch (_: IOException) { } // not every file system can
    }

    override fun space(path: String): Space = File(path).let {
        if (!it.exists()) throw NoSuchFileException(path)
        Space(it.usableSpace)
    }

    override fun volume(path: String): Vol {
        val root = rootOf(path)
        return vols.getOrPut(root) {
            val type = Mounts.read()[root.substringAfterLast('/')]?.type
            val uuid = root.substringAfterLast('/')
            Vol(root, type in FAT || type == null && FAT_ID.matches(uuid), if (type == "vfat") 0xFFFFFFFFL else Long.MAX_VALUE)
        }
    }

    protected open fun rootOf(path: String): String {
        val s = path.split('/')
        val n = if (s.getOrNull(1) != "storage") 2 else if (s.getOrNull(2) == "emulated") 4 else 3
        return s.take(n).joinToString("/")
    }

    override fun real(path: String): String {
        val n = p(path).toAbsolutePath().normalize()
        val parent = n.parent ?: return clean(n)
        val up = try { parent.toRealPath() } catch (_: IOException) { parent }
        return clean(up.resolve(n.fileName))
    }

    private fun clean(x: Path) = x.toString().let { if (File.separatorChar == '/') it else it.replace('\\', '/') }

    override fun same(a: String, b: String): Boolean =
        a == b || try { Files.isSameFile(p(a), p(b)) } catch (_: IOException) { false }

    private companion object {
        val FAT = setOf("vfat", "exfat", "sdfat", "texfat", "ntfs", "ntfs3", "fuseblk")
        val FAT_ID = Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")
    }
}

/** The mounts of SD cards and USB sticks, by volume id. Apps see them only as FUSE; the real type is in the mount table. */
internal object Mounts {
    class Mount(val device: String, val type: String)

    fun read(): Map<String, Mount> = try {
        File("/proc/self/mounts").readLines().mapNotNull { line ->
            val f = line.split(' ')
            if (f.size > 2 && f[1].startsWith("/mnt/media_rw/")) f[1].substringAfterLast('/') to Mount(f[0], f[2]) else null
        }.toMap()
    } catch (_: IOException) {
        emptyMap()
    }
}

internal fun nameOf(path: String) = path.substringAfterLast('/')
internal fun parentOf(path: String) = path.substringBeforeLast('/').ifEmpty { "/" }

/** True when [path] is [dir] or lies inside it. */
internal fun within(dir: String, path: String) =
    path.startsWith(dir) && (path.length == dir.length || path[dir.length] == '/' || dir.endsWith('/'))

internal fun Throwable.asOpError(path: String): OpError {
    if (this is OpError) return this
    val chain = generateSequence(this) { it.cause }.take(4).toList()
    // The message of a FileSystemException starts with the path, so only its reason is searched.
    val text = chain.joinToString("|") { if (it is FileSystemException) it.reason.orEmpty() else it.message.orEmpty() }
    fun has(vararg s: String) = s.any { text.contains(it, ignoreCase = it.any(Char::isLowerCase)) }
    val reason = when {
        this is InvalidPathException -> Reason.BadName
        has("ENOSPC", "No space left", "EDQUOT", "quota exceeded", "not enough space") -> Reason.NoSpace
        has("EROFS", "Read-only file system", "write protected") -> Reason.ReadOnly
        has("EFBIG", "File too large") -> Reason.TooBig
        has("ENAMETOOLONG", "File name too long") -> Reason.NameTooLong
        has("ENOTCONN", "Transport endpoint", "ENODEV", "No such device") -> Reason.VolumeGone
        this is FileAlreadyExistsException -> Reason.NameTaken
        this is DirectoryNotEmptyException -> Reason.Changed
        this is NoSuchFileException || this is NotDirectoryException -> Reason.Missing
        this is AccessDeniedException || has("EACCES", "EPERM", "Permission denied", "Operation not permitted") -> Reason.Denied
        has("EINVAL", "Invalid argument", "EILSEQ") -> Reason.BadName
        has("EIO", "I/O error", "Input/output error") -> Reason.ReadError
        else -> Reason.Unknown
    }
    return OpError(reason, "$path: " + chain.joinToString(" | ") { "${it.javaClass.simpleName}: ${it.message}" }, this)
}
