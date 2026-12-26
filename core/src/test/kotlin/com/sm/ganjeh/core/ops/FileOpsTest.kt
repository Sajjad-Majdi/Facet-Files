package com.sm.ganjeh.core.ops

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

class FileOpsTest {
    private val r = Rig()
    private val a = r.a
    private val b = r.b
    private val ops get() = r.ops

    @After fun close() = r.close()

    private fun tree() {
        r.file("$a/t/one.txt", 5000)
        r.file("$a/t/sub/two.bin", 700_000)
        r.file("$a/t/sub/deep/سه.jpg", 1)
        r.file("$a/t/z.txt", 0)
        File("$a/t/empty").mkdirs()
    }

    // ---- plain way ----

    @Test fun copyTreeAndUndo() {
        tree()
        val time = File("$a/t/one.txt").lastModified()
        val op = ops.copy(listOf("$a/t"), b)
        val d = r.done(op)
        assertEquals(listOf("$b/t"), d.summary.results)
        assertEquals(5, d.summary.files) // four files and the empty folder
        for (n in listOf("one.txt", "sub/two.bin", "sub/deep/سه.jpg", "z.txt")) r.same("$b/t/$n", "$a/t/$n")
        assertTrue(r.has("$b/t/empty"))
        assertEquals(time, File("$b/t/one.txt").lastModified())
        assertTrue("$b/t" in r.scanned)
        r.done(op.undo()!!)
        assertNull(op.undo())
        assertEquals(emptyList<String>(), r.names(b))
        assertEquals(1, r.trash().size)
        r.intact(2..2)
    }

    @Test fun undoOfCopyLeavesWhatCameLater() {
        tree()
        val op = ops.copy(listOf("$a/t"), b)
        r.done(op)
        r.file("$b/t/sub/mine.txt")
        r.done(op.undo()!!)
        assertEquals(listOf("mine.txt"), r.names("$b/t/sub"))
        assertEquals(listOf("sub"), r.names("$b/t"))
        assertTrue(r.has("$a/t/sub/two.bin"))
    }

    @Test fun moveOnOneVolume() {
        tree()
        File("$a/to").mkdir()
        val op = ops.move(listOf("$a/t"), "$a/to")
        r.done(op)
        assertEquals(listOf("to"), r.names(a))
        r.intact()
        assertTrue("$a/t" in r.scanned && "$a/to/t" in r.scanned)
        r.done(op.undo()!!)
        assertEquals(listOf("t", "to"), r.names(a))
        r.intact()
    }

    @Test fun moveAcrossVolumesAndUndo() {
        tree()
        val op = ops.move(listOf("$a/t"), b)
        r.done(op)
        assertEquals(emptyList<String>(), r.names(a))
        assertTrue(r.has("$b/t/empty"))
        r.intact()
        r.done(op.undo()!!)
        assertEquals(emptyList<String>(), r.names(b))
        r.same("$a/t/sub/two.bin", "$a/t/sub/two.bin")
        r.intact()
    }

    @Test fun folderFuseMountInsideVolume() {
        // The rename says "other file system" though the volume looks the same.
        tree()
        File("$a/obb").mkdir()
        r.fs.hook = { what, p -> if (what == "rename" && p == "$a/t") throw CrossVolume(p, "") }
        r.done(ops.move(listOf("$a/t"), "$a/obb"))
        r.same("$a/obb/t/sub/two.bin", "$a/t/sub/two.bin")
        assertFalse(r.has("$a/t"))
        r.intact()
    }

    // ---- name clashes ----

    private fun clash(): Pair<String, String> = r.file("$a/x.txt", 10) to r.file("$b/x.txt", 20)

    @Test fun clashSkip() {
        val (new, old) = clash()
        val op = ops.copy(listOf(new), b)
        val c = r.ask(op)
        assertEquals(10L, c.new.size)
        assertEquals(20L, c.old.size)
        assertEquals(op, ops.current.value)
        assertFalse(op.answer(c, Choice.Merge))
        assertTrue(op.answer(c, Choice.Skip))
        assertFalse(op.answer(c, Choice.Replace))
        assertEquals(1, r.done(op).summary.skipped)
        r.same(old, old)
        r.intact()
    }

    @Test fun clashKeepBoth() {
        val (new, old) = clash()
        val op = ops.move(listOf(new), b)
        r.answer(op, Choice.KeepBoth)
        r.done(op)
        r.same("$b/x (2).txt", new)
        r.same(old, old)
        r.intact()
    }

    @Test fun clashReplaceGoesToTrashAndBack() {
        for (move in listOf(false, true)) {
            val (new, old) = clash()
            val op = if (move) ops.move(listOf(new), b) else ops.copy(listOf(new), b)
            r.answer(op, Choice.Replace)
            r.done(op)
            r.same("$b/x.txt", new)
            assertEquals(old, r.trash().first().original)
            r.done(op.undo()!!)
            r.same(old, old)
            r.same(new, new)
        }
    }

    @Test fun clashForAll() {
        for (i in 1..5) { r.file("$a/f$i", 10 + i); r.file("$b/f$i", 30 + i) }
        val op = ops.move((1..5).map { "$a/f$it" }, b)
        r.answer(op, Choice.Skip)
        r.until { (op.state.value as? OpState.Asking)?.clash?.old?.name == "f2" }
        r.answer(op, Choice.KeepBoth, all = true)
        r.done(op)
        assertEquals(listOf("f1"), r.names(a))
        assertEquals(9, r.names(b).size)
        r.intact()
    }

    @Test fun mergeFolders() {
        r.file("$a/d/new.txt"); r.file("$a/d/both.txt"); r.file("$a/d/in/x.txt")
        r.file("$b/d/both.txt"); r.file("$b/d/in/y.txt")
        for (from in listOf(a, b)) File("$from/d/in").setLastModified(1)
        val op = ops.move(listOf("$a/d"), b)
        assertEquals(listOf(Choice.Skip, Choice.KeepBoth, Choice.Replace, Choice.Merge), r.answer(op, Choice.Merge, all = true).choices)
        assertEquals("both.txt", r.answer(op, Choice.KeepBoth).new.name)
        r.done(op)
        assertEquals(listOf("both (2).txt", "both.txt", "in", "new.txt"), r.names("$b/d"))
        assertEquals(listOf("x.txt", "y.txt"), r.names("$b/d/in"))
        assertFalse(r.has("$a/d"))
        r.intact()
        r.done(op.undo()!!)
        assertEquals(listOf("both.txt", "in", "new.txt"), r.names("$a/d"))
        assertEquals(listOf("both.txt", "in"), r.names("$b/d"))
        assertEquals(listOf("y.txt"), r.names("$b/d/in"))
        r.intact()
    }

    @Test fun replaceFolder() {
        r.file("$a/d/new.txt"); r.file("$b/d/old.txt")
        val op = ops.copy(listOf("$a/d"), b)
        r.answer(op, Choice.Replace)
        r.done(op)
        assertEquals(listOf("new.txt"), r.names("$b/d"))
        r.done(op.undo()!!)
        assertEquals(listOf("old.txt"), r.names("$b/d"))
    }

    @Test fun twoSourcesWithOneName() {
        r.file("$a/1/x.txt"); r.file("$a/2/x.txt")
        r.done(ops.move(listOf("$a/1/x.txt", "$a/2/x.txt"), b)) // no question
        assertEquals(listOf("x (2).txt", "x.txt"), r.names(b))
        r.intact()
    }

    @Test fun replaceNeverHitsItsOwnSource() {
        r.file("$a/p/p/in.txt"); r.file("$a/p/out.txt")
        val op = ops.move(listOf("$a/p/p"), a)
        assertFalse(Choice.Replace in r.ask(op).choices)
        r.answer(op, Choice.Merge)
        r.done(op)
        assertEquals(listOf("in.txt", "out.txt"), r.names("$a/p"))
        r.intact()
    }

    // ---- guards ----

    @Test fun intoItself() {
        tree()
        r.failed(ops.copy(listOf("$a/t"), "$a/t"), Reason.IntoItself)
        r.failed(ops.move(listOf("$a/t"), "$a/t/sub"), Reason.IntoItself)
        r.failed(ops.move(listOf("$a/t"), a), Reason.SamePlace)
        r.failed(ops.move(listOf("$a/t/../t"), "$a/t/sub/deep/.."), Reason.IntoItself)
        r.intact()
        r.done(ops.copy(listOf("$a/t/one.txt"), "$a/t"))
        r.same("$a/t/one (2).txt", "$a/t/one.txt")
        // "t2" starts like "t" but is another folder
        File("$a/t2").mkdir()
        r.done(ops.move(listOf("$a/t"), "$a/t2"))
    }

    @Test fun protectedPlaces() {
        r.file("$a/Android/x")
        for (p in listOf(a, "$a/Android", "$a/../volA")) {
            r.failed(ops.trash(listOf(p)), Reason.Denied)
            r.failed(ops.deleteForever(listOf(p)), Reason.Denied)
            r.failed(ops.move(listOf(p), b), Reason.Denied)
        }
        r.failed(ops.trash(listOf("$a/nothing")), Reason.Missing)
        r.failed(ops.copy(listOf("$a/Android/x"), "$b/nowhere"), Reason.Missing)
        r.intact()
    }

    @Test fun namesAndSizesOfTheVolume() {
        r.fs.vols[b] = Vol(b, fat = true, maxFile = 1000)
        r.file("$a/d/ok.txt")
        r.file("$a/d/big.bin", 1001)
        val s = r.done(ops.move(listOf("$a/d"), b)).summary
        assertEquals(listOf(Reason.TooBig), s.failed.map { it.reason })
        assertEquals(listOf("big.bin"), r.names("$a/d"))
        r.intact()
        r.failed(ops.newFolder(b, "a:b"), Reason.BadName)
        r.failed(ops.newFolder(b, "dot."), Reason.BadName)
        r.failed(ops.newFolder(b, "ن".repeat(128)), Reason.NameTooLong)
        r.failed(ops.rename("$b/d", "a?b"), Reason.BadName)
    }

    @Test fun longPersianNames() {
        val name = "ن".repeat(125) + ".txt" // 254 bytes: no room for the ".part" ending or " (2)"
        r.file("$a/$name"); r.file("$b/$name")
        val op = ops.move(listOf("$a/$name"), b)
        r.answer(op, Choice.KeepBoth)
        r.done(op)
        val other = r.names(b).single { it != name }
        assertTrue(other, other.endsWith("ن (2).txt") && Names.utf8Length(other) <= 255)
        r.intact()
    }

    @Test fun linksAreNeverFollowed() {
        r.file("$a/real/keep.txt"); r.file("$a/d/x.txt"); r.file("$a/d/link/inside.txt")
        r.fs.links += "$a/d/link"
        val s = r.done(ops.copy(listOf("$a/d"), b)).summary
        assertEquals(Reason.Unsupported, s.failed.single().reason)
        val m = r.done(ops.move(listOf("$a/d"), "$a/real")) // a rename takes the link along
        assertEquals(0, m.summary.failedCount)
    }

    // ---- trouble ----

    @Test fun noSpaceBefore() {
        tree()
        r.fs.free[b] = 500_000
        r.failed(ops.copy(listOf("$a/t"), b), Reason.NoSpace)
        assertEquals(emptyList<String>(), r.names(b))
        r.intact()
    }

    @Test fun noSpaceInTheMiddle() {
        for (at in listOf(0L, 3000L, 300_000L, 705_000L)) {
            Rig().use { r ->
                r.file("${r.a}/t/1.txt", 5000); r.file("${r.a}/t/2.bin", 700_000); r.file("${r.a}/t/3.txt", 9000)
                r.fs.limit = at
                val op = r.ops.move(listOf("${r.a}/t"), r.b)
                r.failed(op, Reason.NoSpace)
                r.intact(label = "limit $at")
                r.fs.limit = Long.MAX_VALUE
                op.undo()?.let { r.done(it) }
                assertEquals(3, r.names("${r.a}/t").size)
                r.intact(label = "undo $at")
            }
        }
    }

    @Test fun cancelInABigFile() {
        r.file("$a/big.bin", 20_000_000)
        val op = ops.move(listOf("$a/big.bin"), b)
        r.fs.hook = { what, p -> if (what == "write" && r.fs.written > 5_000_000) op.cancel() }
        assertTrue(r.wait(op) is OpState.Cancelled)
        assertEquals(emptyList<String>(), r.names(b))
        r.intact()
        r.until { ops.active.value.isEmpty() }
        assertNull(ops.current.value)
    }

    @Test fun cancelInATree() {
        for (i in 1..40) r.file("$a/t/$i.bin", 3000 + i)
        val op = ops.move(listOf("$a/t"), b)
        r.fs.hook = { what, p -> if (what == "write" && r.fs.written > 60_000) op.cancel() }
        assertTrue(r.wait(op) is OpState.Cancelled)
        val there = r.names("$b/t").size
        assertTrue("$there", there in 1..39)
        assertEquals(40, there + r.names("$a/t").size)
        r.intact()
        assertTrue(op.canUndo)
        r.fs.hook = { _, _ -> }
        r.done(op.undo()!!)
        assertEquals(40, r.names("$a/t").size)
        assertFalse(r.has("$b/t"))
        r.intact()
    }

    @Test fun cancelWhileAskingAndWhileQueued() {
        clash()
        r.file("$a/y")
        val op = ops.copy(listOf("$a/x.txt"), b)
        r.ask(op)
        val next = ops.copy(listOf("$a/y"), b)
        assertEquals(OpState.Queued, next.state.value)
        next.cancel()
        assertTrue(r.wait(next) is OpState.Cancelled)
        op.cancel()
        assertTrue(r.wait(op) is OpState.Cancelled)
        r.intact()
    }

    @Test fun volumesDisappear() {
        for (out in listOf("volA", "volB")) for (when_ in listOf("write", "sync", "rename", "delete")) Rig().use { r ->
            for (i in 1..6) r.file("${r.a}/t/$i.bin", 100_000 + i)
            var n = 0
            r.fs.hook = { what, _ -> if (what == when_ && ++n == 3) r.fs.gone += "${r.base}/$out" }
            val op = r.ops.move(listOf("${r.a}/t"), r.b)
            val label = "$out at $when_"
            r.failed(op, Reason.VolumeGone)
            r.fs.gone.clear()
            r.fs.hook = { _, _ -> }
            r.ops = r.newOps().also { it.journal.recover(r.fs) } // the card is back
            // Pulled out between copy and delete, one file can be on both cards.
            r.intact(1..2, label)
            assertTrue(label, r.names("${r.a}/t").size + r.names("${r.b}/t").size in 6..7)
        }
    }

    @Test fun aWrongByteIsCaught() {
        r.file("$a/t/good1.bin", 40_000); r.file("$a/t/bad.bin", 40_000); r.file("$a/t/good2.bin", 40_000)
        r.fs.flip = "bad"
        val s = r.done(ops.move(listOf("$a/t"), b)).summary
        assertEquals(Reason.Damaged, s.failed.single().reason)
        assertEquals(listOf("bad.bin"), r.names("$a/t"))
        assertEquals(listOf("good1.bin", "good2.bin"), r.names("$b/t"))
        r.intact()
    }

    @Test fun oneBadFileInATree() {
        for (i in 1..5) r.file("$a/t/s$i/$i.bin", 2000 + i)
        r.fs.hook = { what, p -> if (what == "read" && p == "$a/t/s3/3.bin") throw IOException("read failed: EIO (I/O error)") }
        val op = ops.move(listOf("$a/t"), b)
        val s = r.done(op).summary
        assertEquals(Reason.ReadError, s.failed.single().reason)
        assertEquals(listOf("s3"), r.names("$a/t"))
        assertEquals(4, r.names("$b/t").size)
        r.intact()
        r.fs.hook = { _, _ -> }
        r.done(op.undo()!!)
        assertEquals(5, r.names("$a/t").size)
        assertFalse(r.has("$b/t"))
        r.intact()
    }

    @Test fun sourceThatCannotBeRemoved() {
        r.file("$a/x.bin", 3000)
        r.fs.hook = { what, p -> if (what == "delete" && p == "$a/x.bin") throw IOException("EACCES (Permission denied)") }
        r.failed(ops.move(listOf("$a/x.bin"), b), Reason.Denied)
        assertEquals(emptyList<String>(), r.names(b))
        r.intact()
    }

    @Test fun fileThatChangesDuringTheCopy() {
        r.file("$a/log.txt", 3_000_000)
        var once = true
        r.fs.hook = { what, _ -> if (what == "write" && once) { once = false; File("$a/log.txt").appendBytes(byteArrayOf(1, 2, 3)) } }
        r.failed(ops.move(listOf("$a/log.txt"), b), Reason.Changed)
        assertEquals(3_000_003, File("$a/log.txt").length())
        assertEquals(emptyList<String>(), r.names(b))
    }

    // ---- names ----

    @Test fun renameSwapsAndChains() {
        for (n in listOf("a", "b", "c", "1", "2", "3", "Case")) r.file("$a/$n")
        val op = ops.renameMany(listOf("$a/a" to "b", "$a/b" to "c", "$a/c" to "a", "$a/1" to "2", "$a/2" to "3", "$a/3" to "4", "$a/Case" to "case"))
        r.done(op)
        r.same("$a/b", "$a/a"); r.same("$a/c", "$a/b"); r.same("$a/a", "$a/c")
        r.same("$a/2", "$a/1"); r.same("$a/3", "$a/2"); r.same("$a/4", "$a/3")
        assertTrue("case" in r.names(a))
        r.intact()
        r.done(op.undo()!!)
        for (n in listOf("a", "b", "c", "1", "2", "3", "Case")) r.same("$a/$n", "$a/$n")
        assertTrue("Case" in r.names(a))
        r.intact()
    }

    @Test fun renameFolderAndItsChild() {
        r.file("$a/d/x.txt")
        val op = ops.renameMany(listOf("$a/d" to "e", "$a/d/x.txt" to "y.txt"))
        r.done(op)
        assertTrue(r.has("$a/e/y.txt"))
        r.done(op.undo()!!)
        assertTrue(r.has("$a/d/x.txt"))
    }

    @Test fun renameRefusesAndRollsBack() {
        for (n in listOf("a", "b", "c")) r.file("$a/$n")
        r.failed(ops.rename("$a/a", "b"), Reason.NameTaken)
        r.failed(ops.renameMany(listOf("$a/a" to "x", "$a/b" to "X")), Reason.NameTaken)
        r.failed(ops.rename("$a/a", "../b2"), Reason.BadName)
        var n = 0
        r.fs.hook = { what, _ -> if (what == "rename" && ++n == 3) throw IOException("EIO") }
        r.failed(ops.renameMany(listOf("$a/a" to "b", "$a/b" to "c", "$a/c" to "a")), Reason.ReadError)
        for (x in listOf("a", "b", "c")) r.same("$a/$x", "$a/$x")
        r.intact()
    }

    @Test fun newThings() {
        val op = ops.newFolder(a, "پوشهٔ نو")
        r.done(op)
        r.failed(ops.newFolder(a, "پوشهٔ نو"), Reason.NameTaken)
        r.done(op.undo()!!)
        assertEquals(emptyList<String>(), r.names(a))
        assertEquals(0, r.trash().size)
        val f = ops.newFolder(a, "d")
        r.done(f)
        r.done(ops.newFile("$a/d", "n.txt"))
        r.done(f.undo()!!)
        assertEquals(listOf("n.txt"), r.names("$a/d")) // not empty any more: it stays
    }

    // ---- trash ----

    @Test fun trashAndUndo() {
        tree()
        val before = ops.trashVersion.value
        val op = ops.trash(listOf("$a/t/one.txt", "$a/t/sub"))
        r.done(op)
        assertEquals(listOf("empty", "z.txt"), r.names("$a/t"))
        assertTrue(ops.trashVersion.value > before)
        assertTrue(r.has("$a/.ganjeh-trash/.nomedia"))
        val items = r.trash()
        assertEquals(setOf("$a/t/one.txt", "$a/t/sub"), items.map { it.original }.toSet())
        assertEquals(700_001L, items.single { it.isDir }.size)
        assertEquals(700_001L, r.trash().single { it.isDir }.size)
        assertEquals(30, items[0].daysLeft(30))
        assertEquals(1, items[0].daysLeft(30, items[0].trashed + 29 * TrashItem.DAY + 5))
        assertEquals(-1, items[0].daysLeft(0))
        r.intact()
        r.done(op.undo()!!)
        assertEquals(0, r.trash().size)
        assertEquals(4, r.names("$a/t").size)
        r.intact()
    }

    @Test fun restoreWithClashAndMissingParent() {
        val x = r.file("$a/d/e/x.txt")
        r.done(ops.trash(listOf(x)))
        val new = r.file("$a/d/e/x.txt", 50).also { }
        r.originals["old"] = r.trash().single().let { File(it.path).readBytes() }
        r.done(ops.restore(r.trash().map { it.id }))
        assertEquals(listOf("x (2).txt", "x.txt"), r.names("$a/d/e"))
        r.same("$a/d/e/x (2).txt", "old")
        r.same(new, new)
        r.done(ops.trash(listOf("$a/d/e/x.txt")))
        r.done(ops.trash(listOf("$a/d")))
        r.done(ops.restore(listOf(r.trash().single { !it.isDir }.id)))
        r.same("$a/d/e/x.txt", new)
        r.intact()
        r.failed(ops.restore(listOf("nothing")), Reason.Missing)
        r.failed(ops.restore(listOf("../d")), Reason.Missing)
    }

    /** The list gives folders their size on its first look. A restore that ran meanwhile once put them into the root of the volume. */
    @Test fun listingNeverTouchesTheRecord() {
        r.file("$a/d/e/x.txt")
        r.done(ops.trash(listOf("$a/d/e")))
        val touched = java.util.Collections.synchronizedList(ArrayList<String>())
        r.fs.hook = { what, p -> if (what in setOf("delete", "rename", "create") && nameOf(p) == Trash.INFO) touched += "$what $p" }
        assertEquals(100L, r.trash().single().size)
        assertEquals(100L, r.trash().single().size)
        assertEquals(emptyList<String>(), touched)
    }

    @Test fun restoreWhileOthersList() {
        val stop = java.util.concurrent.atomic.AtomicBoolean()
        val lists = List(3) { Thread { while (!stop.get()) r.trash() }.apply { start() } }
        try {
            for (i in 1..150) {
                r.file("$a/d/e$i/in/x.txt"); r.file("$a/d/e$i/y.txt")
                val op = ops.trash(listOf("$a/d/e$i"))
                r.done(op)
                if (i % 2 == 0) r.done(op.undo()!!) else r.done(ops.restore(listOf(r.trash().single().id)))
                assertEquals("round $i", listOf("d"), r.names(a))
                assertEquals("round $i", listOf("in", "y.txt"), r.names("$a/d/e$i"))
            }
        } finally { stop.set(true); lists.forEach { it.join() } }
        r.intact()
        assertEquals(0, r.trash().size)
    }

    @Test fun withoutARecordItGoesToANamedFolder() {
        val x = r.file("$a/d/x.txt")
        r.done(ops.trash(listOf(x)))
        val t = r.trash().single()
        assertTrue(File(t.path.substringBeforeLast('/'), Trash.INFO).delete())
        assertEquals("", r.trash().single().original)
        assertEquals(listOf("$a/${Trash.FOUND}/x.txt"), r.done(ops.restore(listOf(t.id))).summary.results)
        r.same("$a/${Trash.FOUND}/x.txt", x)
        r.intact()
    }

    @Test fun undoKnowsThePlaceWithoutARecord() {
        val x = r.file("$a/d/x.txt")
        val op = ops.trash(listOf(x))
        r.done(op)
        val box = r.trash().single().path.substringBeforeLast('/')
        assertTrue(File(box, Trash.INFO).delete())
        r.done(op.undo()!!)
        r.same(x, x)
        r.intact()
    }

    @Test fun trashInTrashDeletesForGood() {
        r.file("$a/d/x.txt"); r.file("$a/d/y.txt"); r.file("$a/keep.txt")
        r.done(ops.trash(listOf("$a/d")))
        val t = r.trash().single()
        r.done(ops.trash(listOf("${t.path}/x.txt")))
        assertEquals(listOf("y.txt"), r.names(t.path))
        r.done(ops.trash(listOf(t.path)))
        assertEquals(0, r.trash().size)
        assertEquals(listOf(".nomedia"), r.names("$a/.ganjeh-trash"))
        assertTrue(r.has("$a/keep.txt"))
    }

    @Test fun emptyAndCleanTrash() {
        for (i in 1..3) { r.file("$a/$i"); r.file("$b/$i") }
        r.done(ops.trash((1..3).flatMap { listOf("$a/$it", "$b/$it") }))
        assertEquals(6, r.trash().size)
        assertNull(runBlocking { ops.cleanTrash(0) })
        assertNull(runBlocking { ops.cleanTrash(1) })
        assertEquals(6, r.trash().size)
        val old = File("$a/.ganjeh-trash/${(System.currentTimeMillis() - 3 * TrashItem.DAY).toString(36)}-1").also { it.mkdirs() }
        File(old, "ancient.txt").writeText("x")
        assertEquals("" to "ancient.txt", r.trash().last().let { it.original to it.name }) // no record
        r.done(runBlocking { ops.cleanTrash(2)!! })
        assertFalse(old.exists())
        r.done(ops.deleteFromTrash(listOf(r.trash()[0].id)))
        assertEquals(5, r.trash().size)
        r.done(ops.emptyTrash())
        assertEquals(0, r.trash().size)
    }

    @Test fun corruptAndExtremeTrashBoxes() {
        assertEquals(0L, Trash.timeOf("zzzzzzzzzzzz-1"))
        assertEquals(0L, Trash.timeOf("not-a-time"))
        assertEquals(0L, Trash.timeOf("0-1"))
        val now = System.currentTimeMillis()
        assertEquals(now, Trash.timeOf("${now.toString(36)}-1"))
        val weird = File("$a/.ganjeh-trash/zzzzzzzzzzzz-1").also { it.mkdirs() }
        File(weird, "photo.jpg").writeBytes(byteArrayOf(1, 2, 3))
        val bad = File("$a/.ganjeh-trash/bad-box").also { it.mkdirs() }
        File(bad, "clip.mp4").writeBytes(byteArrayOf(4, 5))
        r.fs.hook = { what, p -> if (what == "list" && p.endsWith("bad-box")) throw SecurityException("denied") }
        val items = r.trash()
        assertEquals(1, items.size)
        assertEquals("photo.jpg", items.single().name)
        assertEquals(0L, items.single().trashed)
    }

    @Test fun noTrashNeverDeletes() {
        val x = r.file("$a/x.txt")
        r.fs.hook = { what, p -> if (what == "mkdir" && Trash.DIR in p) throw IOException("EACCES (Permission denied)") }
        r.failed(ops.trash(listOf(x)), Reason.NoTrash)
        r.intact()
        r.file("$b/x.txt")
        val op = ops.copy(listOf("$b/x.txt"), a)
        r.answer(op, Choice.Replace)
        r.failed(op, Reason.NoTrash)
        r.same(x, x)
        r.intact()
    }

    @Test fun deleteForeverDoesNotFollowLinks() {
        r.file("$a/real/keep.txt"); r.file("$a/d/x.txt")
        File("$a/d/link").mkdir() // stands for a link: the rig fails when it is listed
        r.fs.links += "$a/d/link"
        r.done(ops.deleteForever(listOf("$a/d")))
        assertFalse(r.has("$a/d"))
        assertTrue(r.has("$a/real/keep.txt"))
    }

    @Test fun replaceWithAnEditedCopy() {
        val old = r.file("$a/pic.jpg"); val edit = r.file("$b/cache/tmp123", 60_000)
        val op = ops.replace(old, edit)
        r.done(op)
        r.same(old, edit)
        assertEquals(old, r.trash().single().original)
        r.intact()
        r.done(op.undo()!!)
        r.same(old, old)
        r.intact()
    }

    // ---- crash and failure at every single step ----

    private class Job(val name: String, val moves: Boolean, val setUp: (Rig) -> Unit, val start: (Rig) -> Op)

    private val jobs = listOf(
        Job("move over", true, { r -> r.file("${r.a}/t/1", 900); r.file("${r.a}/t/s/2", 70_000); r.file("${r.a}/t/s/3", 0) }) { r -> r.ops.move(listOf("${r.a}/t"), r.b) },
        Job("copy", false, { r -> r.file("${r.a}/t/1", 900); r.file("${r.a}/t/s/2", 70_000) }) { r -> r.ops.copy(listOf("${r.a}/t"), r.b) },
        Job("move and replace", true, { r -> r.file("${r.a}/x", 900); r.file("${r.b}/x", 800); r.file("${r.a}/d/y", 700); r.file("${r.b}/d/z", 600) }) { r ->
            r.ops.move(listOf("${r.a}/x", "${r.a}/d"), r.b).also { op ->
                for (i in 1..2) if (runCatching { r.answer(op, Choice.Replace) }.isFailure) break
            }
        },
        Job("rename circle", true, { r -> for (n in "abcd") r.file("${r.a}/$n", 500 + n.code) }) { r ->
            r.ops.renameMany(listOf("${r.a}/a" to "b", "${r.a}/b" to "a", "${r.a}/c" to "C", "${r.a}/d" to "e"))
        },
        Job("trash", true, { r -> r.file("${r.a}/x", 900); r.file("${r.a}/d/y", 700) }) { r -> r.ops.trash(listOf("${r.a}/x", "${r.a}/d")) },
        Job("undo of a move", true, { r -> r.file("${r.a}/t/1", 900); r.file("${r.a}/t/s/2", 70_000); r.last = r.ops.move(listOf("${r.a}/t"), r.b).also { r.done(it) } }) { r -> r.last!!.undo()!! },
        Job("merge", true, { r -> r.file("${r.a}/d/1", 900); r.file("${r.a}/d/2", 700); r.file("${r.b}/d/2", 600) }) { r ->
            r.ops.move(listOf("${r.a}/d"), r.b).also { op ->
                for (c in listOf(Choice.Merge, Choice.KeepBoth)) if (runCatching { r.answer(op, c) }.isFailure) break
            }
        },
        Job("restore", true, { r ->
            r.file("${r.a}/x", 900); r.file("${r.a}/d/y", 700)
            r.done(r.ops.trash(listOf("${r.a}/x", "${r.a}/d/y")))
            File("${r.a}/d").delete()
        }) { r -> r.ops.restore(r.trash().map { it.id }) },
    )

    private val changes = setOf("create", "write", "sync", "mkdir", "rename", "delete")

    /** The process dies at step k: nothing after it happens, not even the clean-up. The next start puts it right. */
    @Test fun killedAtEveryStep() {
        for (job in jobs) for (after in listOf(false, true)) {
            var k = 0
            var died: Boolean
            do {
                k++
                died = false
                Rig().use { r ->
                    job.setUp(r)
                    var n = 0
                    r.fs.hook = { what, _ ->
                        if (died) throw Error("dead")
                        if (what in changes && ++n == k) { died = true; if (!after) throw Error("dead") }
                    }
                    r.wait(job.start(r))
                    r.fs.hook = { _, _ -> }
                    r.newOps().journal.recover(r.fs)
                    r.intact(1..2, "${job.name}, killed at $k")
                }
            } while (died)
            assertTrue("${job.name}: $k steps", k > 4)
        }
    }

    /** One step fails, once, with an ordinary error. Each file must be in exactly one place afterwards. */
    @Test fun oneErrorAtEveryStep() {
        for (job in jobs) {
            var k = 0
            var hit: Boolean
            do {
                k++
                hit = false
                Rig().use { r ->
                    job.setUp(r)
                    var n = 0
                    r.fs.hook = { what, _ -> if (what in changes && ++n == k) { hit = true; throw IOException("EIO (I/O error)") } }
                    r.wait(job.start(r))
                    r.fs.hook = { _, _ -> }
                    r.newOps().journal.recover(r.fs)
                    r.intact(if (job.moves) 1..1 else 1..2, "${job.name}, error at $k")
                }
            } while (hit)
            assertTrue("${job.name}: $k steps", k > 4)
        }
    }

    @Test fun journalWaitsForTheCard() {
        r.file("$a/x")
        val half = "$b/.x.part-abc1"
        File(half).writeText("half")
        File("$b/.x.part-notmine").writeText("not in the journal")
        r.journalFile.writeText("P\t$half\n")
        r.fs.gone += b
        r.newOps().journal.recover(r.fs)
        assertTrue(r.has(half))
        r.fs.gone.clear()
        r.newOps().journal.recover(r.fs)
        assertFalse(r.has(half))
        assertTrue(r.has("$b/.x.part-notmine"))
        assertEquals(0, r.journalFile.length())
    }

    /** The same session: the card comes back while the app still runs. */
    @Test fun cardComesBackInTheSameRun() {
        val half = "$b/.x.part-abc1"
        File(half).writeText("half")
        val lost = r.file("$b/.rename-1")
        r.journalFile.writeText("P\t$half\nR\t$lost\t$b/mine.jpg\n")
        r.fs.gone += b
        val o = r.newOps()
        o.journal.recover(r.fs)
        o.journal.tidy()
        r.fs.gone.clear()
        o.journal.recover(r.fs)
        assertFalse(r.has(half))
        r.same("$b/mine.jpg", lost)
        assertEquals(0, r.journalFile.length())
    }

    @Test fun halfCopyOfAPulledCardGoesWhenItIsBack() {
        r.file("$a/x.bin", 300_000)
        r.fs.hook = { what, p -> if (what == "write" && p.startsWith(b)) { r.fs.gone += b } }
        r.wait(ops.copy(listOf("$a/x.bin"), b))
        r.fs.hook = { _, _ -> }
        r.fs.gone.clear()
        ops.journal.recover(r.fs)
        assertEquals(emptyList<String>(), r.names(b))
    }

    @Test fun nothingDeletedIsAFailure() {
        r.file("$a/d/1")
        r.fs.hook = { what, p -> if (what == "delete" && p == "$a/d/1") throw java.nio.file.AccessDeniedException(p) }
        r.failed(ops.deleteForever(listOf("$a/d")), Reason.Denied)
        assertTrue(r.has("$a/d/1"))
    }

    // ---- the word about moved things ----

    @Test fun tellsWhatMoved() {
        tree()
        File("$a/to").mkdir()
        fun told(op: Op, vararg p: Pair<String, String>) {
            r.moves.clear()
            r.wait(op)
            assertEquals(if (p.isEmpty()) emptyList<Any>() else listOf(p.toSet()), r.moves.toList())
        }
        val same = ops.move(listOf("$a/t"), "$a/to")
        told(same, "/volA/t" to "/volA/to/t")
        told(same.undo()!!, "/volA/to/t" to "/volA/t")
        val over = ops.move(listOf("$a/t/one.txt", "$a/t/sub"), b)
        told(over, "/volA/t/one.txt" to "/volB/one.txt", "/volA/t/sub" to "/volB/sub")
        told(over.undo()!!, "/volB/one.txt" to "/volA/t/one.txt", "/volB/sub" to "/volA/t/sub")
        val copy = ops.copy(listOf("$a/t"), b)
        told(copy)
        told(copy.undo()!!)
        val names = ops.renameMany(listOf("$a/t/one.txt" to "z.txt", "$a/t/z.txt" to "one.txt", "$a/t" to "u"))
        told(names, "/volA/t/one.txt" to "/volA/u/z.txt", "/volA/t/z.txt" to "/volA/u/one.txt", "/volA/t" to "/volA/u")
        told(names.undo()!!, "/volA/u/z.txt" to "/volA/t/one.txt", "/volA/u/one.txt" to "/volA/t/z.txt", "/volA/u" to "/volA/t")
        val trash = ops.trash(listOf("$a/t/one.txt"))
        told(trash)
        r.file("$a/t/one.txt")
        told(trash.undo()!!, "/volA/t/one.txt" to "/volA/t/one (2).txt")
        val edit = ops.replace("$a/t/one.txt", r.file("$b/cache"))
        told(edit)
        told(edit.undo()!!)
    }

    @Test fun tellsOnlyWhatReallyMoved() {
        for (i in 1..3) r.file("$a/t/$i", 1000 + i)
        r.fs.hook = { what, p -> if (what == "read" && p == "$a/t/2") throw IOException("EIO") }
        r.done(ops.move(listOf("$a/t"), b))
        assertEquals(setOf("/volA/t/1" to "/volB/t/1", "/volA/t/3" to "/volB/t/3"), r.moves.single())
        r.fs.hook = { _, _ -> }
        r.moves.clear()
        val op = ops.move(listOf("$a/t"), b)
        r.answer(op, Choice.Merge)
        r.done(op)
        assertEquals(setOf("/volA/t/2" to "/volB/t/2", "/volA/t" to "/volB/t"), r.moves.single())
        r.intact()
    }

    // ---- queue ----

    @Test fun shortWorkDoesNotWaitForLongWork() {
        clash()
        r.file("$a/photo.jpg"); r.file("$a/other.txt")
        val long = ops.copy(listOf("$a/x.txt"), b)
        r.ask(long)
        r.done(ops.trash(listOf("$a/photo.jpg"))) // another place: at once
        val same = ops.trash(listOf("$a/x.txt")) // the source of the copy: must wait
        val into = ops.rename(b + "/x.txt", "n.txt") // the target of the copy: must wait
        val second = ops.copy(listOf("$a/other.txt"), b)
        Thread.sleep(50)
        for (o in listOf(same, into, second)) assertEquals(OpState.Queued, o.state.value)
        assertEquals(4, ops.active.value.size)
        r.answer(long, Choice.KeepBoth)
        for (o in listOf(long, same, into, second)) r.done(o)
        assertEquals(listOf("n.txt", "other.txt", "x (2).txt"), r.names(b))
    }

    @Test fun zipAndUnzipGuardTheirFiles() {
        val x = r.file("$a/t/1", 200_000)
        val gate = java.util.concurrent.CountDownLatch(1)
        r.fs.hook = { what, p -> if (what == "read" && p == x) gate.await() }
        val zip = ops.zip(listOf("$a/t"), "$b/t.zip")
        val gone = ops.trash(listOf(x))
        Thread.sleep(50)
        assertEquals(OpState.Queued, gone.state.value)
        gate.countDown()
        r.done(zip); r.done(gone)
        val hold = java.util.concurrent.CountDownLatch(1)
        r.fs.hook = { what, p -> if (what == "read" && p == "$b/t.zip") hold.await() }
        val open = ops.unzip("$b/t.zip", null, "$b/out")
        val away = ops.trash(listOf("$b/out/t/1"))
        Thread.sleep(50)
        assertEquals(OpState.Queued, away.state.value)
        hold.countDown()
        r.done(open); r.done(away)
        assertFalse(r.has("$b/out/t/1"))
    }

    @Test fun progress() {
        for (i in 1..30) r.file("$a/t/$i", 200_000)
        val states = java.util.Collections.synchronizedList(ArrayList<OpState>())
        lateinit var op: Op
        r.fs.hook = { what, _ -> if (what == "write") { Thread.sleep(10); states += op.state.value } }
        op = ops.copy(listOf("$a/t"), b)
        val d = r.done(op)
        val run = states.filterIsInstance<OpState.Running>()
        assertTrue(run.size > 5)
        assertTrue(run.zipWithNext().all { (x, y) -> x.bytes <= y.bytes && x.part <= y.part })
        assertEquals(6_000_000L, run.last().total)
        assertEquals(6_000_000L, d.summary.bytes)
        assertEquals(30, run.last().filesTotal)
        assertNotNull(run.last().name)
    }

    @Test fun speed5000() {
        for (i in 1..5000) { File("$a/many").mkdirs(); File("$a/many/$i.txt").writeText("$i") }
        File("$a/to").mkdir()
        fun time(what: String, op: () -> Unit): Long { val t = System.nanoTime(); op(); return ((System.nanoTime() - t) / 1_000_000).also { println("SPEED $what: $it ms") } }
        time("list 5000") { r.fs.list("$a/many") }
        val copy = time("copy 5000 files to another volume, verified") { r.done(ops.copy(listOf("$a/many"), b)) }
        val move = time("move the folder of 5000 on one volume") { r.done(ops.move(listOf("$a/many"), "$a/to")) }
        time("trash 1000 single files") { r.done(ops.trash((1..1000).map { "$a/to/many/$it.txt" })) }
        time("list the trash") { assertEquals(1000, r.trash().size) }
        time("rename 1000 in a chain") { r.done(ops.renameMany((1..1000).map { "$b/many/$it.txt" to if (it == 1000) "x" else "${it + 1}.txt" })) }
        time("the bare system: rename 1000") { for (i in 1..1000) java.nio.file.Files.move(File("$b/many/${i + 2000}.txt").toPath(), File("$b/many/q$i").toPath()) }
        time("the bare system: copy 1000, sync") {
            for (i in 1..1000) java.io.FileOutputStream("$b/many/w$i").use { it.write(File("$b/many/${i + 3000}.txt").readBytes()); it.fd.sync() }
        }
        time("delete 5000") { r.done(ops.deleteForever(listOf("$b/many"))) }
        assertTrue("$copy", copy < 120_000)
        assertTrue("$move", move < 1000)
    }
}
