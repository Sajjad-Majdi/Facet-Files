package com.sm.ganjeh.core.ops

import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class ZipAndScanTest {
    private val r = Rig()
    private val a = r.a
    private val b = r.b
    private val ops get() = r.ops

    @After fun close() { r.close(); FileOps.fs = NioFs() }

    private fun zip(path: String, set: Charset, vararg names: String, body: (String) -> ByteArray = { it.toByteArray() }): String {
        ZipOutputStream(File(path).outputStream(), set).use { z ->
            for (n in names) { z.putNextEntry(ZipEntry(n)); if (!n.endsWith("/")) z.write(body(n)); z.closeEntry() }
        }
        return path
    }

    private fun patch(path: String, from: ByteArray, to: ByteArray) {
        val x = File(path).readBytes()
        var hits = 0
        for (i in 0..x.size - from.size) if (from.indices.all { x[i + it] == from[it] }) { to.copyInto(x, i); hits++ }
        assertTrue(hits > 0)
        File(path).writeBytes(x)
    }

    private fun open(path: String) = Zips.open(r.fs, path)
    private fun reason(block: () -> Unit) = try { block(); null } catch (e: OpError) { e.reason }

    @Test fun roundTrip() {
        r.file("$a/d/متن.txt", 100_000); r.file("$a/d/pic.jpg", 1_200_000); r.file("$a/d/in/none", 0); r.file("$a/other.bin", 10)
        File("$a/d/in/leer").mkdirs()
        File("$a/d/متن.txt").let { it.writeText("گنجه ".repeat(20_000)); r.originals["$a/d/متن.txt"] = it.readBytes() }
        val op = ops.zip(listOf("$a/d", "$a/other.bin"), "$b/بایگانی.zip")
        r.done(op)
        val size = File("$b/بایگانی.zip").length()
        assertTrue("$size", size in 1_200_000..1_210_000)
        // Java's own reader agrees
        ZipFile("$b/بایگانی.zip").use { z ->
            assertEquals(setOf("d/", "d/متن.txt", "d/pic.jpg", "d/in/", "d/in/none", "d/in/leer/", "other.bin"), z.entries().toList().map { it.name }.toSet())
            assertEquals(ZipEntry.STORED, z.getEntry("d/pic.jpg").method)
            assertArrayEquals(r.originals["$a/d/متن.txt"], z.getInputStream(z.getEntry("d/متن.txt")).readBytes())
            assertArrayEquals(r.originals["$a/d/pic.jpg"], z.getInputStream(z.getEntry("d/pic.jpg")).readBytes())
        }
        val un = ops.unzip("$b/بایگانی.zip", null, "$b/new/out")
        r.done(un)
        for (n in listOf("d/متن.txt", "d/pic.jpg", "d/in/none", "other.bin")) r.same("$b/new/out/$n", "$a/$n")
        assertTrue(File("$b/new/out/d/in/leer").isDirectory)
        assertEquals(File("$a/other.bin").lastModified() / 1000, File("$b/new/out/other.bin").lastModified() / 1000)
        r.done(un.undo()!!)
        assertFalse(r.has("$b/new"))
        r.done(op.undo()!!)
        assertEquals(emptyList<String>(), r.names(b))
    }

    @Test fun browseAndExtractPart() = runBlocking {
        val z = zip("$a/z.zip", Charsets.UTF_8, "x/y/1.txt", "x/y/2.txt", "x/3.txt", "top.txt")
        val t = open(z)
        assertEquals(listOf("x", "top.txt"), t.list().map { it.name })
        assertEquals(listOf("x/y", "x/3.txt"), t.list("x").map { it.path })
        assertTrue(t.list("x")[0].isDir)
        assertEquals(4, t.files)
        r.done(ops.unzip(z, listOf("x/y", "top.txt"), b))
        assertEquals(listOf("top.txt", "y"), r.names(b))
        assertEquals("x/y/2.txt", File("$b/y/2.txt").readText())
        // clash while unpacking
        File("$b/top.txt").writeText("mine")
        val op = ops.unzip(z, listOf("top.txt"), b)
        r.answer(op, Choice.KeepBoth)
        r.done(op)
        assertEquals("mine", File("$b/top.txt").readText())
        assertEquals("top.txt", File("$b/top (2).txt").readText())
        FileOps.fs = r.fs
        val one = Zips.extract(t, "x/3.txt", File("$b/cache"))
        assertEquals("x/3.txt", one.readText())
        assertEquals(one, Zips.extract(t, "x/3.txt", File("$b/cache")))
    }

    @Test fun zipSlip() {
        val z = zip("$a/z.zip", Charsets.UTF_8, "../evil.txt", "ok/../../evil2.txt", "/abs.txt", "good.txt", "..\\evil3.txt")
        val s = r.done(ops.unzip(z, null, "$b/out")).summary
        assertEquals(3, s.failedCount)
        assertEquals(listOf("out"), r.names(b))
        assertFalse(r.has("$a/evil.txt") || r.has("${r.base}/evil.txt") || r.has("$b/evil2.txt"))
        assertTrue(r.has("$b/out/abs.txt") && r.has("$b/out/good.txt"))
        val w = zip("$a/w.zip", Charsets.UTF_8, "..\\evil.txt", "dir\\ok.txt")
        assertEquals(1, r.done(ops.unzip(w, null, "$b/w")).summary.failedCount)
        assertTrue(r.has("$b/w/dir/ok.txt"))
    }

    @Test fun brokenNames() {
        val fa = listOf("پوشه/عکس تابستان.jpg", "پوشه/آهنگ قديمي.mp3")
        assertEquals(fa, open(zip("$a/1.zip", Charset.forName("windows-1256"), *fa.map { it.replace('ی', 'ي') }.toTypedArray())).list("پوشه").map { it.path })
        val de = listOf("Übersicht für Jörg.txt", "naïve café.txt")
        assertEquals(de, open(zip("$a/2.zip", Charset.forName("IBM437"), *de.toTypedArray())).list().map { it.name })
        // UTF-8 without the flag that says so
        val z = zip("$a/3.zip", Charsets.UTF_8, "سلام.txt")
        val x = File(z).readBytes()
        for (i in 0..x.size - 4) {
            if (x[i] == 0x50.toByte() && x[i + 1] == 0x4B.toByte() && x[i + 2].toInt() == 3 && x[i + 3].toInt() == 4) x[i + 7] = 0
            if (x[i] == 0x50.toByte() && x[i + 1] == 0x4B.toByte() && x[i + 2].toInt() == 1 && x[i + 3].toInt() == 2) x[i + 9] = 0
        }
        File(z).writeBytes(x)
        assertEquals("سلام.txt", open(z).list().single().name)
    }

    @Test fun twinsAndCase() {
        val z = zip("$a/z.zip", Charsets.UTF_8, "q1.txt", "q2.txt", "Q1.TXT")
        patch(z, "q2.txt".toByteArray(), "q1.txt".toByteArray())
        assertEquals(listOf("q1.txt", "q1 (2).txt", "Q1.TXT"), open(z).list().map { it.name })
        r.done(ops.unzip(z, null, "$b/o"))
        assertEquals(3, r.names("$b/o").size)
    }

    @Test fun bombs() {
        val z = zip("$a/z.zip", Charsets.UTF_8, "a.bin") { ByteArray(3_000_000) }
        r.fs.free[b] = 1_000_000
        r.failed(ops.unzip(z, null, "$b/out"), Reason.NoSpace)
        assertEquals(emptyList<String>(), r.names(b))
        r.fs.free.clear()
        // the table says 100 bytes, the data gives three million
        val x = File(z).readBytes()
        val p = (0 until x.size - 4).first { x[it] == 0x50.toByte() && x[it + 1] == 0x4B.toByte() && x[it + 2].toInt() == 1 && x[it + 3].toInt() == 2 }
        x[p + 24] = 100; x[p + 25] = 0; x[p + 26] = 0
        File(z).writeBytes(x)
        r.failed(ops.unzip(z, null, "$b/out"), Reason.BadZip)
        assertEquals(emptyList<String>(), r.names(b))
        assertTrue(r.fs.written < 1_000_000)
    }

    @Test fun lockedAndBroken() {
        val z = zip("$a/z.zip", Charsets.UTF_8, "a.txt", "b.txt")
        val x = File(z).readBytes()
        val p = (0 until x.size - 4).first { x[it] == 0x50.toByte() && x[it + 1] == 0x4B.toByte() && x[it + 2].toInt() == 1 && x[it + 3].toInt() == 2 }
        File("$a/half.zip").writeBytes(x.clone().also { it[p + 8] = (it[p + 8].toInt() or 1).toByte() })
        assertTrue(open("$a/half.zip").encrypted)
        assertEquals(Reason.Encrypted, r.done(ops.unzip("$a/half.zip", null, "$b/o")).summary.failed.single().reason)
        r.failed(ops.unzip("$a/half.zip", listOf("a.txt"), "$b/o2"), Reason.Encrypted)
        assertFalse(r.has("$b/o2"))
        // a wrong byte in the data
        File("$a/bad.zip").writeBytes(x.clone().also { it[36] = (it[36] + 1).toByte() })
        val s = r.wait(ops.unzip("$a/bad.zip", null, "$b/o3")).summary
        assertEquals(Reason.BadZip, s.failed.single().reason)
        assertEquals(listOf("b.txt"), r.names("$b/o3"))
        File("$a/no.zip").writeText("this is no archive at all, only text")
        assertEquals(Reason.BadZip, reason { open("$a/no.zip") })
        File("$a/cut.zip").writeBytes(x.copyOf(x.size - 30))
        assertEquals(Reason.BadZip, reason { open("$a/cut.zip") })
        File("$a/nil.zip").writeText("")
        assertEquals(Reason.BadZip, reason { open("$a/nil.zip") })
        // data in front, like a self-extracting program
        File("$a/sfx.zip").writeBytes(ByteArray(500) { 7 } + x)
        r.done(ops.unzip("$a/sfx.zip", null, "$b/sfx"))
        assertEquals("a.txt", File("$b/sfx/a.txt").readText())
    }

    @Test fun manyEntriesNeedZip64() {
        File("$a/many").mkdirs()
        val out = r.fs.create("$a/big.zip")
        val w = ZipWriter(out)
        for (i in 0 until 70_000) w.add("d/$i", 0, 0, true, null, {}, {})
        w.finish(); w.end(); out.close()
        ZipFile("$a/big.zip").use { assertEquals(70_000, it.size()) }
        assertEquals(70_000, open("$a/big.zip").files)
    }

    @Test fun zipLeavesOutWhatCannotBeRead() {
        r.file("$a/d/1.txt", 700_000); r.file("$a/d/2.txt", 700_000); r.file("$a/d/3.txt", 700_000)
        var n = 0
        r.fs.hook = { what, p -> if (what == "read" && p == "$a/d/2.txt" && ++n == 8) throw java.io.IOException("EIO") }
        val s = r.done(ops.zip(listOf("$a/d"), "$b/z.zip")).summary
        assertEquals("$a/d/2.txt", s.failed.single().path)
        ZipFile("$b/z.zip").use { z ->
            assertEquals(3, z.size())
            assertArrayEquals(r.originals["$a/d/3.txt"], z.getInputStream(z.getEntry("d/3.txt")).readBytes())
        }
        r.fs.hook = { _, _ -> }
        r.fs.limit = r.fs.written + 900_000
        r.failed(ops.zip(listOf("$a/d"), "$b/y.zip"), Reason.NoSpace)
        assertEquals(listOf("z.zip"), r.names(b))
        r.fs.limit = Long.MAX_VALUE
        val op = ops.zip(listOf("$a/d"), "$b/z.zip")
        r.answer(op, Choice.Replace)
        r.done(op)
        assertEquals(listOf("z.zip"), r.names(b))
        assertEquals(1, r.trash().size)
    }

    // ---- names ----

    @Test fun naturalOrder() {
        fun sorted(vararg s: String) = assertEquals(s.toList(), s.toList().shuffled(java.util.Random(3)).sortedWith(NameOrder))
        sorted("a1", "a2", "a10", "a100", "b")
        sorted("1.jpg", "۲.jpg", "٣.jpg", "10.jpg", "۱۱.jpg")
        sorted("File.txt", "file (2).txt", "FILE (10).txt", "file2.txt")
        sorted("آب", "ابر", "بابا", "پدر", "تاب", "ثنا", "جان", "چای", "گل", "لب", "نان", "وان", "هات", "یاس")
        sorted("Zebra", "سیب")
        assertTrue(NameOrder.compare("علي", "علیا") < 0)
        assertTrue(NameOrder.compare("كتاب2", "کتاب10") < 0)
        assertTrue(NameOrder.compare("می‌روم 2", "میروم 10") < 0)
        assertTrue(NameOrder.compare("é", "f") < 0)
        assertEquals(0, NameOrder.compare("x", "x"))
        assertTrue(NameOrder.compare("a01", "a1") != 0)
        // It must be a real order, or sorting throws.
        val rnd = java.util.Random(1)
        val abc = "aAbB019۰۱.- (يیكکآا\u200Cé漢".toList()
        val l = List(400) { String(CharArray(rnd.nextInt(6)) { abc[rnd.nextInt(abc.size)] }) }
        for (x in l) for (y in l.take(60)) {
            assertEquals(Integer.signum(NameOrder.compare(x, y)), -Integer.signum(NameOrder.compare(y, x)))
            for (z in l.take(30)) if (NameOrder.compare(x, y) <= 0 && NameOrder.compare(y, z) <= 0) assertTrue("$x|$y|$z", NameOrder.compare(x, z) <= 0)
        }
        val many = List(10_000) { "IMG_${rnd.nextInt()} تصویر ${rnd.nextInt(99)}.jpg" }
        repeat(20) { many.sortedWith(NameOrder) }
        val t = System.nanoTime()
        many.sortedWith(NameOrder)
        println("SPEED sort 10000 names: ${(System.nanoTime() - t) / 1000} us")
    }

    @Test fun namesHelpers() {
        assertEquals("a (2).txt", Names.free("a.txt", false) { false })
        // the cut of a long name must not end with something a card refuses
        val cut = Names.fit("a".repeat(254) + " " + "b".repeat(40), Vol("/", fat = true))
        assertEquals("a".repeat(254), cut)
        assertEquals("a (4).txt", Names.free("a (2).txt", false) { it == "a (3).txt" })
        assertEquals("v1.2 (2)", Names.free("v1.2", true) { false })
        assertEquals(".hidden (2)", Names.free(".hidden", false) { false })
        val long = "😀".repeat(63) + ".txt"
        assertEquals(256, Names.utf8Length(long))
        assertEquals(Reason.NameTooLong, Names.problem(long))
        assertTrue(Names.utf8Length(Names.free(long, false) { false }) <= 255)
        assertTrue(Names.isPart(Names.part(long, "1z")) && Names.utf8Length(Names.part(long, "1z")) <= 255)
        for (bad in listOf("", " ", ".", "..", "a/b")) assertEquals(Reason.BadName, Names.problem(bad))
        assertEquals(null, Names.problem("a:b"))
        assertEquals(Reason.BadName, Names.problem("a:b", fat = true))
    }

    // ---- scans ----

    @Test fun list() {
        FileOps.fs = r.fs
        r.file("$a/x.txt", 7); r.file("$a/.h"); File("$a/${Trash.DIR}").mkdir(); File("$a/d").mkdir(); File("$a/.y.part-1a").createNewFile()
        assertEquals(setOf("x.txt", "d"), Dirs.list(a, false).map { it.name }.toSet())
        assertEquals(setOf("x.txt", "d", ".h"), Dirs.list(a, true).map { it.name }.toSet())
        assertEquals(2, Dirs.count(a))
        assertEquals(3, Dirs.count(a, true))
        assertEquals(Reason.Missing, reason { Dirs.list("$a/no", true) })
        assertEquals(7L, Dirs.list(a, false).single { !it.isDir }.size)
    }

    @Test fun diskMap() = runBlocking {
        FileOps.fs = r.fs
        for (i in 1..100) r.file("$a/many/$i", 100 + i)
        r.file("$a/big/deep/huge.bin", 900_000); r.file("$a/small", 5)
        val m = DiskMap.scan(a).last()
        assertTrue(m.complete)
        assertEquals(r.originals.values.sumOf { it.size.toLong() }, m.size)
        assertEquals(102, m.files)
        assertEquals("big", m.children[0].name)
        assertEquals("$a/big/deep/huge.bin", m.children[0].children[0].children[0].path)
        val many = m.children.single { it.name == "many" }
        assertEquals(200L, many.children[0].size)
        assertEquals(many.size, many.restSize + many.children.sumOf { it.size })
        assertEquals(100, many.restFiles + many.children.size)
    }

    @Test fun cleaner() = runBlocking {
        FileOps.fs = r.fs
        val one = r.file("$a/one.bin", 100_000)
        File("$a/x").mkdir()
        File(one).copyTo(File("$a/x/copy.bin"))
        val near = File(one).readBytes().also { it[50_000] = (it[50_000] + 1).toByte() } // same ends, other middle
        File("$a/near.bin").writeBytes(near)
        r.file("$a/s1", 10); File("$a/s1").copyTo(File("$a/s2")); r.file("$a/s3", 10)
        File("$a/e/e1/e2").mkdirs(); File("$a/e/e3").mkdirs(); File("$a/DCIM").mkdir(); File("$a/zero").createNewFile(); File("$a/zero2").createNewFile()
        val c = Cleaner.scan(a).last()
        assertTrue(c.done)
        assertEquals(listOf(setOf("one.bin", "copy.bin"), setOf("s1", "s2")), c.duplicates.map { g -> g.map { it.name }.toSet() })
        assertEquals(listOf("e"), c.empty.map { it.name })
        assertEquals(100_000L, c.largest[0].size)
        assertEquals(8, c.files)
    }

    @Test fun checksums() = runBlocking {
        FileOps.fs = r.fs
        File("$a/abc").writeText("abc")
        assertEquals("900150983cd24fb0d6963f7d28e17f72", Checksums.md5("$a/abc").last().value)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Checksums.sha256("$a/abc").toList().last().value)
    }
}
