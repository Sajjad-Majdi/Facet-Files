package com.sm.ganjeh.files

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.sm.ganjeh.core.Core
import com.sm.ganjeh.core.ops.Choice
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.Op
import com.sm.ganjeh.core.ops.OpState
import com.sm.ganjeh.core.ops.Reason
import com.sm.ganjeh.core.ops.Zips
import com.sm.ganjeh.core.text.TextFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.File
import java.security.MessageDigest

/**
 * Debug only: runs the file engine on the real storage of the device and compares checksums before and after.
 * adb: am broadcast -n <id>/com.sm.ganjeh.files.Probe --es sd /storage/1234-5678   (log tag "probe"). Works only inside its own folder.
 */
class Probe : BroadcastReceiver() {
    private companion object { val busy = java.util.concurrent.atomic.AtomicBoolean() }

    /** Writes down every step that takes something away. */
    private class LogFs : com.sm.ganjeh.core.ops.NioFs() {
        override fun delete(path: String) { Log.i("probefs", "delete $path"); super.delete(path) }
        override fun rename(from: String, to: String) { Log.i("probefs", "rename $from -> $to"); super.rename(from, to) }
    }

    private val root = "/sdcard/GanjehTest/probe".let { File(it).canonicalPath.also { p -> check("GanjehTest" in p) } }
    private var bad = 0
    private var good = 0

    override fun onReceive(c: Context, i: Intent) {
        val sd = i.getStringExtra("sd")
        if (!busy.compareAndSet(false, true)) { Log.e("probe", "FAIL already running"); return }
        if (i.hasExtra("log")) FileOps.fs = LogFs()
        Core.scope.launch(Dispatchers.IO) {
            try { if (i.hasExtra("hunt")) hunt(i.getStringExtra("hunt")!!, i.getStringExtra("n")?.toInt() ?: 20) else if (i.hasExtra("pull")) pull(sd!!) else { all(root, "$root/other"); if (sd != null) all(root, "$sd/GanjehProbe") } } catch (e: Throwable) { bad++; Log.e("probe", "FAIL crash", e) }
            Log.i("probe", "END good=$good bad=$bad")
            busy.set(false)
        }
    }

    private fun ok(what: String, yes: Boolean, more: () -> String = { "" }) { if (yes) good++ else bad++; Log.i("probe", (if (yes) "ok   " else "FAIL ") + what + if (yes) "" else "  " + more()) }

    private fun sum(f: File): String = f.inputStream().use { s ->
        val md = MessageDigest.getInstance("SHA-256")
        val b = ByteArray(1 shl 18)
        while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) }
        md.digest().joinToString("") { "%02x".format(it) }.take(16)
    }

    /** Every file and folder below [d]: relative path, checksum and date in seconds. */
    private fun snap(d: String): Map<String, String> = File(d).walkTopDown().filter { it.path != d }.associate { it.path.substring(d.length) to if (it.isDirectory) "dir" else sum(it) }
    private fun dates(d: String): Map<String, Long> = File(d).walkTopDown().filter { it.isFile }.associate { it.path.substring(d.length) to it.lastModified() / 2000 }
    private fun same(what: String, a: Map<String, String>, b: Map<String, String>) = ok(what, a == b) { "only left ${a.entries.filter { b[it.key] != it.value }.take(4)} only right ${b.entries.filter { a[it.key] != it.value }.take(4)}" }

    private suspend fun Op.end(): OpState.End = withTimeout(120_000) { await() }
    private fun OpState.End.fine() = this is OpState.Done && summary.failedCount == 0
    private fun say(e: OpState.End) = "${e.javaClass.simpleName} ${(e as? OpState.Failed)?.let { it.reason.toString() + " " + it.detail } ?: ""} ${e.summary.failed.map { it.detail }.take(3)}"
    private suspend fun run(what: String, o: Op): Op { val e = o.end(); ok(what, e.fine()) { say(e) }; return o }

    private fun make(d: String, big: Int) {
        File(d).deleteRecursively()
        File("$d/deep/deeper").mkdirs()
        File("$d/empty").mkdirs()
        val r = java.util.Random(7)
        for (i in 1..9) File("$d/note $i.txt").writeText("number $i ${r.nextLong()}")
        File("$d/\u0633\u0641\u0631 \u0634\u0645\u0627\u0644.txt").writeText("\u0633\u0644\u0627\u0645")
        File("$d/zero.dat").createNewFile()
        val b = ByteArray(1 shl 20)
        for ((p, n) in listOf("deep/r1.bin" to 3, "deep/deeper/r2.bin" to 7, "deep/deeper/r3.bin" to big)) File("$d/$p").outputStream().use { o -> repeat(n) { r.nextBytes(b); o.write(b) } }
        File("$d/note 1.txt").setLastModified(1_600_000_000_000)
    }

    private fun leftovers(vararg d: String) = d.flatMap { File(it).walkTopDown().filter { f -> ".part-" in f.name || f.name.startsWith(".rename-") }.map { f -> f.path } }

    private suspend fun all(home: String, other: String) {
        val src = "$home/src"
        val n = if (other.startsWith(home)) "same volume" else "other volume"
        File(other).deleteRecursively()
        File(other).mkdirs()
        make(src, 40)
        val want = snap(src)
        val time = dates(src)

        var o = run("$n copy", FileOps.copy(listOf(src), other))
        same("$n copy: content", want, snap("$other/src")); same("$n copy: source", want, snap(src))
        ok("$n copy: dates", time == dates("$other/src")) { "${time.filter { dates("$other/src")[it.key] != it.value }}" }
        run("$n undo copy", o.undo()!!)
        ok("$n undo copy: gone", !File("$other/src").exists()); same("$n undo copy: source", want, snap(src))

        o = run("$n move", FileOps.move(listOf(src), other))
        same("$n move: content", want, snap("$other/src")); ok("$n move: source gone", !File(src).exists())
        ok("$n move: dates", time == dates("$other/src"))
        run("$n undo move", o.undo()!!)
        same("$n undo move: back", want, snap(src)); ok("$n undo move: gone there", !File("$other/src").exists())

        // cancel in the middle: every file is whole and in exactly one place
        for (move in listOf(false, true)) {
            make(src, 160)
            val all = snap(src)
            val w = "$n cancel ${if (move) "move" else "copy"}"
            o = if (move) FileOps.move(listOf(src), other) else FileOps.copy(listOf(src), other)
            withTimeout(60_000) { o.state.first { it is OpState.End || it is OpState.Running && it.bytes > 60 shl 20 } }
            val early = o.state.value is OpState.End
            o.cancel()
            val e = o.end()
            if (early) ok("$w: was done before the cancel", e.fine()) { say(e) } else ok("$w: stopped", e is OpState.Cancelled) { say(e) }
            ok("$w: no half files", leftovers(home, other).isEmpty()) { leftovers(home, other).toString() }
            val a = if (File(src).exists()) snap(src) else emptyMap()
            val b = if (File("$other/src").exists()) snap("$other/src") else emptyMap()
            if (!move) same("$w: source whole", all, a)
            ok("$w: nothing lost, nothing bent", all.all { (k, v) -> a[k] == v || b[k] == v } && b.all { (k, v) -> all[k] == v }) { "${all.filter { (k, v) -> a[k] != v && b[k] != v }.keys}" }
            if (move) ok("$w: no file twice", all.none { (k, v) -> v != "dir" && k in a && k in b })
            o.undo()?.let { u -> val x = u.end(); ok("$w: undo", x.fine()) { say(x) } }
            same("$w: after undo", all, snap(src))
            ok("$w: undo leaves nothing there", !File("$other/src").exists() || snap("$other/src").isEmpty())
            File("$other/src").deleteRecursively()
        }

        clashes(home, other, n)

        // trash
        make(src, 2)
        val t = snap(src)
        o = run("$n trash", FileOps.trash(listOf("$other/x".also { File(src).copyRecursively(File(it)) })))
        ok("$n trash: gone from its place", !File("$other/x").exists())
        val item = FileOps.trashItems().find { it.original == "$other/x" }
        ok("$n trash: listed", item != null)
        if (item != null) { same("$n trash: whole", t, snap(item.path)); run("$n restore", FileOps.restore(listOf(item.id))); same("$n restore: content", t, snap("$other/x")) }
        o = run("$n trash again", FileOps.trash(listOf("$other/x")))
        run("$n undo trash", o.undo()!!)
        same("$n undo trash: content", t, snap("$other/x"))
        // its place is taken meanwhile: both stay
        o = run("$n trash 3", FileOps.trash(listOf("$other/x/note 2.txt")))
        File("$other/x/note 2.txt").writeText("somebody else")
        run("$n undo to a taken place", o.undo()!!)
        ok("$n undo to a taken place: both", File("$other/x/note 2.txt").readText() == "somebody else" && sum(File("$other/x/note 2 (2).txt")) == t["/note 2.txt"])
        run("$n delete for good", FileOps.trash(listOf("$other/x")))
        FileOps.trashItems().find { it.original == "$other/x" }?.let { x -> run("$n delete from trash", FileOps.deleteFromTrash(listOf(x.id))); ok("$n delete from trash: gone", !File(x.path).exists()) }

        names(other, n)
        zips(src, other, n, t)

        // save
        val f = "$other/text.txt"
        TextFiles.save(f, "old", Charsets.UTF_8)
        val tmp = File(Core.app.cacheDir, "text.txt").also { it.writeText("new \u0645\u062A\u0646") }
        run("$n replace", FileOps.replace(f, tmp.path))
        ok("$n replace: new text", File(f).readText() == "new \u0645\u062A\u0646" && !tmp.exists())
        val was = FileOps.trashItems().find { it.original == f }
        ok("$n replace: old one in the trash", was != null && File(was.path).readText() == "old")
        TextFiles.save(f, "third", Charsets.UTF_8)
        ok("$n direct save", File(f).readText() == "third" && File(other).list()!!.none { it.startsWith(".ganjeh") && it.endsWith(".tmp") })

        ok("$n no leftovers", leftovers(home, other).isEmpty()) { leftovers(home, other).toString() }
        clear("$other/")
        if (other.startsWith("/storage/") && !other.startsWith(home)) File(other).deleteRecursively()
        clear("$home/")
        File(home).deleteRecursively()
    }

    /** Only what this probe has put into the trash. */
    private suspend fun clear(prefix: String) { FileOps.trashItems().filter { it.original.startsWith(prefix) }.map { it.id }.let { if (it.isNotEmpty()) FileOps.deleteFromTrash(it).end() } }

    private suspend fun clashes(home: String, other: String, n: String) {
        for (move in listOf(false, true)) for (c in listOf(Choice.Skip, Choice.KeepBoth, Choice.Replace, Choice.Merge)) {
            val w = "$n ${if (move) "move" else "copy"} clash $c"
            val a = "$home/c1/box"
            val b = "$other/c2/box"
            File("$home/c1").deleteRecursively(); File("$other/c2").deleteRecursively()
            File(a).mkdirs(); File(b).mkdirs()
            File("$a/one.txt").writeText("new one"); File("$a/two.txt").writeText("new two")
            File("$b/one.txt").writeText("old one"); File("$b/three.txt").writeText("old three")
            val before = snap(a) to snap(b)
            val o = if (move) FileOps.move(listOf(a), "$other/c2") else FileOps.copy(listOf(a), "$other/c2")
            var asked = 0
            while (true) {
                val s = withTimeout(30_000) { o.state.first { it is OpState.Asking && !it.clash.let { x -> x === last } || it is OpState.End } }
                if (s is OpState.End) break
                val q = (s as OpState.Asking).clash
                last = q
                asked++
                o.answer(q, if (c in q.choices) c else Choice.Replace)
            }
            val e = o.end()
            ok("$w: done, asked $asked", e.fine() && asked >= 1) { say(e) }
            val left = if (File(a).exists()) snap(a) else emptyMap()
            val now = snap(b)
            val two = File("$other/c2/box (2)").let { if (it.exists()) snap(it.path) else emptyMap() }
            when (c) {
                Choice.Skip -> { same("$w: old stays", before.second, now); same("$w: new stays", before.first, left) }
                Choice.KeepBoth -> { same("$w: old stays", before.second, now); same("$w: new beside", before.first, two); ok("$w: source", if (move) left.isEmpty() else left == before.first) }
                Choice.Replace -> {
                    same("$w: new in place", before.first, now)
                    val x = FileOps.trashItems().find { it.original == b }
                    ok("$w: old whole in the trash", x != null && snap(x.path) == before.second)
                }
                Choice.Merge -> {
                    val x = FileOps.trashItems().find { it.original == "$b/one.txt" }
                    ok("$w: all there", now.keys == setOf("/one.txt", "/two.txt", "/three.txt") && now["/one.txt"] == before.first["/one.txt"]) { now.toString() }
                    ok("$w: replaced one in the trash", x != null && sum(File(x.path)) == before.second["/one.txt"])
                }
            }
            if (c != Choice.Skip) {
                val u = o.undo()?.end()
                ok("$w: undo", u?.fine() == true) { u?.let { say(it) } ?: "no undo" }
                same("$w: undo source", before.first, snap(a)); same("$w: undo target", before.second, snap(b))
            }
            clear("$home/c1"); clear("$other/c2")
        }
        File("$home/c1").deleteRecursively(); File("$other/c2").deleteRecursively()
    }

    private var last: Any? = null

    private suspend fun names(other: String, n: String) {
        val d = "$other/names"
        File(d).mkdirs()
        for (i in 1..4) File("$d/n$i.txt").writeText("$i")
        fun text(f: String) = File("$d/$f").let { if (it.exists()) it.readText() else "?" }
        var o = run("$n rename", FileOps.rename("$d/n1.txt", "\u0646\u0627\u0645 \u062A\u0627\u0632\u0647.txt"))
        ok("$n rename: content", text("\u0646\u0627\u0645 \u062A\u0627\u0632\u0647.txt") == "1" && text("n1.txt") == "?")
        run("$n undo rename", o.undo()!!)
        ok("$n undo rename: content", text("n1.txt") == "1")
        o = run("$n only big letters", FileOps.rename("$d/n1.txt", "N1.txt"))
        ok("$n only big letters: name", File(d).list()!!.contains("N1.txt") && text("N1.txt") == "1") { File(d).list()!!.toList().toString() }
        run("$n undo big letters", o.undo()!!)
        ok("$n undo big letters: name", File(d).list()!!.contains("n1.txt")) { File(d).list()!!.toList().toString() }
        o = run("$n names go round", FileOps.renameMany(listOf("$d/n1.txt" to "n2.txt", "$d/n2.txt" to "n3.txt", "$d/n3.txt" to "n1.txt")))
        ok("$n names go round: content", text("n2.txt") == "1" && text("n3.txt") == "2" && text("n1.txt") == "3" && text("n4.txt") == "4")
        run("$n undo round", o.undo()!!)
        ok("$n undo round: content", (1..4).all { text("n$it.txt") == "$it" })
        val e = FileOps.rename("$d/n1.txt", "n4.txt").end()
        ok("$n rename to a taken name is refused", e is OpState.Failed && e.reason == Reason.NameTaken && text("n1.txt") == "1" && text("n4.txt") == "4") { say(e) }
        val m = FileOps.renameMany(listOf("$d/n1.txt" to "m1.txt", "$d/n2.txt" to "n4.txt")).end()
        ok("$n one bad name stops all", m is OpState.Failed && (1..4).all { text("n$it.txt") == "$it" }) { say(m) }
        run("$n new folder", FileOps.newFolder(d, "made")); ok("$n new folder: there", File("$d/made").isDirectory)
        run("$n new file", FileOps.newFile(d, "made.txt")); ok("$n new file: there", File("$d/made.txt").isFile)
        val x = FileOps.newFolder(d, "MADE").end()
        ok("$n new folder over an old one is refused", x is OpState.Failed && x.reason == Reason.NameTaken) { say(x) }
        val into = FileOps.move(listOf(d), "$d/made").end()
        ok("$n a folder into itself is refused", into is OpState.Failed && File("$d/n1.txt").exists()) { say(into) }
    }

    private suspend fun zips(src: String, other: String, n: String, want: Map<String, String>) {
        var o = run("$n zip", FileOps.zip(listOf(src), "$other/z.zip"))
        same("$n zip: source", want, snap(src))
        ok("$n zip: files", Zips.open("$other/z.zip").files == want.count { it.value != "dir" })
        o = run("$n unzip", FileOps.unzip("$other/z.zip", null, "$other/out"))
        same("$n unzip: content", want, snap("$other/out/src"))
        run("$n undo unzip", o.undo()!!)
        ok("$n undo unzip: gone", !File("$other/out").exists())
        run("$n unzip one folder", FileOps.unzip("$other/z.zip", listOf("src/deep"), "$other/part"))
        same("$n unzip one folder: content", want.filter { it.key.startsWith("/deep/") }.mapKeys { it.key.removePrefix("/deep") }, snap("$other/part/deep"))
    }

    /**
     * Does a folder vanish after it came back from the trash? Every file has a name that was never used before, and nothing here deletes.
     * [how]: words out of noscan (our media scan off), nolist (no trashItems() in between), pause (1.5 s in between), plain (renames
     * without the engine), par (with plain: another thread lists the box and writes and renames a small file in it, as Trash.list did),
     * rmbox (with plain: the record and the box go right after the way back),
     * undo with trash, move or rename. Stops at the first failure and leaves everything as it is.
     */
    private suspend fun hunt(how: String, rounds: Int) = kotlinx.coroutines.coroutineScope {
        val run = System.currentTimeMillis().toString(36)
        val home = "$root-$run"
        val box = "/storage/emulated/0/.ganjeh-trash"
        val keep = FileOps.media
        if ("noscan" in how) FileOps.media = {}
        fun free() = File("/storage/emulated/0").usableSpace shr 10
        fun ls(d: String) = File(d).list()?.sorted()?.joinToString(",") ?: "-"
        rounds@ for (k in 1..rounds) {
            val u = "q$run-$k"
            val x = "$home/$u-box"
            File("$x/$u-deep/$u-deeper").mkdirs()
            for (i in 1..6) File("$x/$u-n$i.txt").writeText("round $k number $i")
            File("$x/$u-deep/$u-a.bin").writeBytes(ByteArray(300_000) { (it * k).toByte() })
            File("$x/$u-deep/$u-deeper/$u-b.bin").outputStream().use { o -> val b = ByteArray(1 shl 20) { (it + k).toByte() }; repeat(20) { o.write(b) }; o.fd.sync() }
            val want = snap(x)
            val before = free()
            Log.i("probe", "round $how $k start $u free $before")
            var where = ""
            if ("plain" in how) {
                val h = "$home/.hidden/$u"
                File(h).mkdirs()
                File("$h/.info").writeText("1")
                where = "$h/$u-box"
                ok("$how $k out", File(x).renameTo(File(where)))
                val other = if ("par" in how) launch(Dispatchers.IO) {
                    try {
                        File(h).listFiles(); File(where).walkTopDown().sumOf { it.length() }
                        File("$h/.info.new").writeText("2"); java.nio.file.Files.deleteIfExists(File("$h/.info").toPath()); File("$h/.info.new").renameTo(File("$h/.info"))
                    } catch (_: java.io.IOException) { }
                } else null
                if ("pause" in how) delay(1500)
                ok("$how $k back", File(where).renameTo(File(x)))
                if ("rmbox" in how) { for (n in File(h).list() ?: emptyArray()) if (n.startsWith(".info")) File(h, n).delete(); File(h).delete() }
                other?.join()
            } else if ("undo" in how) {
                // the step and its undo at once, as a quick thumb does it
                val o = when {
                    "move" in how -> { File("$home/to").mkdirs(); FileOps.move(listOf(x), "$home/to") }
                    "rename" in how -> FileOps.rename(x, "$u-new")
                    else -> FileOps.trash(listOf(x))
                }
                val e = o.end()
                ok("$how $k there", e.fine() && !File(x).exists()) { say(e) }
                if ("pause" in how) delay(1500)
                val b = o.undo()!!.end()
                ok("$how $k back", b.fine()) { say(b) }
            } else {
                val had = File(box).list()?.toSet() ?: emptySet()
                val t = FileOps.trash(listOf(x)).end()
                ok("$how $k trash", t.fine()) { say(t) }
                if ("pause" in how) delay(1500)
                val id = if ("nolist" in how) (File(box).list()!!.toSet() - had).single { File("$box/$it/$u-box").exists() } else FileOps.trashItems().first { it.original == x }.id
                where = "$box/$id"
                val e = FileOps.restore(listOf(id)).end()
                ok("$how $k restore", e.fine() && e.summary.results == listOf(x)) { say(e) + e.summary.results }
            }
            for (t in listOf(0L, 150, 1000)) {
                delay(t)
                val n = if (File(x).exists()) snap(x) else emptyMap()
                if (n == want) { good++; continue }
                val rows = Core.app.contentResolver.query(android.provider.MediaStore.Files.getContentUri("external"), arrayOf("_data"), "_data LIKE ?", arrayOf("%$u%"), null)?.use { c -> List(c.count) { c.moveToNext(); c.getString(0) } }
                ok("$how $k +$t", false) { "GONE $u: ${n.size} of ${want.size}; free before $before now ${free()}; home: ${ls(home)}; was in $where: ${ls(where)}; rows: $rows" }
                break@rounds
            }
        }
        FileOps.media = keep
    }

    /** A long copy to the card; the tester pulls the card out meanwhile. */
    private suspend fun pull(sd: String) {
        val src = "$root/src"
        make(src, 200)
        val want = snap(src)
        val o = FileOps.move(listOf(src), sd)
        o.state.first { it is OpState.End || it is OpState.Running && it.bytes > 20 shl 20 }
        Log.i("probe", "PULL NOW")
        val e = o.end()
        ok("pull: it says that the storage is gone", e is OpState.Failed && e.reason == Reason.VolumeGone) { say(e) }
        val left = snap(src)
        ok("pull: what is left is whole", left.all { (k, v) -> want[k] == v })
        Log.i("probe", "WAIT for the card; still here ${left.count { it.value != "dir" }} of ${want.count { it.value != "dir" }}")
        withTimeout(120_000) { while (!File(sd).canRead() || File(sd).list() == null) delay(500) }
        delay(4000)
        val there = if (File("$sd/src").exists()) snap("$sd/src") else emptyMap()
        ok("pull: nothing lost", want.all { (k, v) -> left[k] == v || there[k] == v }) { want.filter { (k, v) -> left[k] != v && there[k] != v }.keys.toString() }
        ok("pull: half files are cleaned", leftovers(sd).isEmpty()) { leftovers(sd).toString() }
        File("$sd/src").deleteRecursively()
        File(root).deleteRecursively()
    }
}
