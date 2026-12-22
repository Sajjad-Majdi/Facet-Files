package com.sm.ganjeh.core.ops

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.util.Collections
import java.util.Random

/** Two "volumes" in a temp folder, with every kind of trouble on demand. */
internal class TestFs(private val base: String) : NioFs() {
    /** Volumes that are pulled out. */
    val gone: MutableSet<String> = Collections.synchronizedSet(HashSet())
    val free = HashMap<String, Long>()
    /** Everything written so far; [limit] is where the disk is full. */
    @Volatile var written = 0L
    @Volatile var limit = Long.MAX_VALUE
    /** Called before each change (and each write and read) with its name and path. May throw. */
    @Volatile var hook: (String, String) -> Unit = { _, _ -> }
    /** Files with this in their name get one wrong byte. */
    @Volatile var flip: String? = null
    val links = HashSet<String>()
    val vols = HashMap<String, Vol>()

    override fun rootOf(path: String) = path.split('/').take(base.count { it == '/' } + 2).joinToString("/")
    override fun volume(path: String) = vols[rootOf(path)] ?: super.volume(path)

    private fun gate(path: String) { if (rootOf(path) in gone) throw NoSuchFileException(path) }
    private fun act(what: String, path: String) { gate(path); hook(what, path); gate(path) }

    override fun stat(path: String): Entry? = if (rootOf(path) in gone) null else super.stat(path)?.let(::link)
    private fun link(e: Entry) = if (e.path in links) e.copy(isDir = false, special = true) else e
    override fun list(dir: String): List<Entry> {
        gate(dir)
        hook("list", dir)
        check(dir !in links) { "followed a link" }
        return super.list(dir).map(::link)
    }

    override fun read(path: String): SeekableByteChannel {
        act("open", path)
        val ch = super.read(path)
        return object : SeekableByteChannel by ch {
            override fun read(dst: ByteBuffer): Int { act("read", path); return ch.read(dst) }
        }
    }

    override fun create(path: String): Sink {
        act("create", path)
        val s = super.create(path)
        return object : Sink by s {
            var bad = flip?.let { it in nameOf(path) } == true
            override fun write(data: ByteBuffer) {
                act("write", path)
                if (written + data.remaining() > limit) throw IOException("write failed: ENOSPC (No space left on device)")
                written += data.remaining()
                if (bad && data.remaining() > 5) {
                    bad = false
                    val copy = ByteBuffer.allocate(data.remaining()).put(data)
                    copy.put(3, (copy.get(3) + 1).toByte()).flip()
                    s.write(copy)
                } else s.write(data)
            }
            override fun sync() { act("sync", path); s.sync() }
        }
    }

    override fun mkdir(path: String) { act("mkdir", path); super.mkdir(path) }
    override fun rename(from: String, to: String) {
        act("rename", from)
        gate(to)
        if (rootOf(from) != rootOf(to)) throw CrossVolume(from, to)
        // Windows refuses to move a folder that somebody lists at this moment; Android does not. That is no matter of these tests.
        for (i in 1..200) try { return super.rename(from, to) } catch (e: java.nio.file.AccessDeniedException) { if (i == 200) throw e; Thread.sleep(2) }
    }
    override fun delete(path: String) { act("delete", path); super.delete(path) }
    override fun space(path: String): Space { gate(path); return free[rootOf(path)]?.let { Space(it) } ?: super.space(path) }
}

internal class Rig : AutoCloseable {
    private val dir: File = Files.createTempDirectory("gnj").toRealPath().toFile()
    val base = dir.path.replace('\\', '/')
    val a = "$base/volA"
    val b = "$base/volB"
    val fs = TestFs(base)
    val scanned: MutableList<String> = Collections.synchronizedList(ArrayList())
    /** What each operation told about moved things. */
    val moves: MutableList<Set<Pair<String, String>>> = Collections.synchronizedList(ArrayList())
    val journalFile = File(dir, "journal")
    var ops = newOps()
    var last: Op? = null
    private val random = Random(7)
    /** Every file that a test made, by its content. */
    val originals = LinkedHashMap<String, ByteArray>()

    init {
        File(a).mkdir()
        File(b).mkdir()
    }

    fun newOps(with: Fs = fs) = Ops().also {
        it.fs = with
        it.roots = { listOf(a, b) }
        it.media = { p -> scanned += p }
        it.moved = { p -> moves += p.map { (x, y) -> x.removePrefix(base) to y.removePrefix(base) }.toSet() }
        it.journal = Journal(journalFile)
    }

    fun file(path: String, size: Int = 100): String {
        val f = File(path)
        f.parentFile!!.mkdirs()
        val bytes = ByteArray(size).also(random::nextBytes)
        f.writeBytes(bytes)
        f.setLastModified(1_600_000_000_000 + originals.size * 10_000)
        originals[path] = bytes
        return path
    }

    fun has(path: String) = File(path).exists()
    fun same(path: String, original: String) = assertTrue("$path = $original", File(path).readBytes().contentEquals(originals.getValue(original)))
    fun names(path: String): List<String> = File(path).list()!!.filter { it != Trash.DIR }.sorted()

    fun wait(op: Op): OpState.End = runBlocking { withTimeout(60_000) { op.await() } }
    fun done(op: Op): OpState.Done = wait(op).let { it as? OpState.Done ?: throw AssertionError("not done: ${(it as? OpState.Failed)?.detail ?: it}") }
    fun failed(op: Op, reason: Reason): OpState.Failed = (wait(op) as OpState.Failed).also { assertEquals(it.detail, reason, it.reason) }
    fun ask(op: Op): Clash = runBlocking { withTimeout(60_000) { (op.state.first { it is OpState.Asking && !it.clash.answer.isDone || it is OpState.End } as OpState.Asking).clash } }
    /** Waits for the question and answers it. */
    fun answer(op: Op, c: Choice, all: Boolean = false): Clash = ask(op).also { assertTrue(op.answer(it, c, all)) }
    fun until(what: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!what()) { check(System.nanoTime() < end) { "waited too long" }; Thread.sleep(2) }
    }
    fun trash(): List<TrashItem> = runBlocking { ops.trashItems() }

    fun all(): List<File> = listOf(a, b).flatMap { File(it).walkTopDown().filter { f -> f.isFile } }

    /** Every original file is there byte for byte, [times] times, under a normal name, and no half file lies around. */
    fun intact(times: IntRange = 1..1, label: String = "") {
        val files = all()
        assertEquals("$label half files", emptyList<File>(), files.filter { Names.isPart(it.name) || it.name.startsWith(".rename-") })
        val bodies = files.filter { !it.name.startsWith(Trash.INFO) && it.name != ".nomedia" }.map { it to it.readBytes() }
        for ((path, body) in originals) {
            val places = bodies.filter { it.second.contentEquals(body) }.map { it.first.path.substring(base.length) }
            assertTrue("$label ${path.removePrefix(base)} is at $places", places.size in times)
        }
        for ((f, body) in bodies) assertTrue("$label broken file $f", originals.values.any { it.contentEquals(body) })
    }

    override fun close() { dir.deleteRecursively() }
}
