package com.sm.ganjeh.core.text

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.Charset
import java.util.Base64
import java.util.zip.InflaterInputStream

/** What a song file says about itself. Texts are already repaired; null, 0 or NaN means "not there". */
class SongTags {
    var title: String? = null; internal set
    var artist: String? = null; internal set
    var albumArtist: String? = null; internal set
    var album: String? = null; internal set
    var genre: String? = null; internal set
    var year = 0; internal set
    var track = 0; internal set
    var disc = 0; internal set
    /** Plain lyrics (the text only, also when it came with times). */
    var lyrics: String? = null; internal set
    var syncedLyrics: Lyrics? = null; internal set
    var cover: Cover? = null; internal set
    /** Replay gain of the track in dB, against 89 dB. */
    var gain = Float.NaN; internal set
    var peak = Float.NaN; internal set
    var albumGain = Float.NaN; internal set
    internal var coverIsFront = false

    /** Where the cover lies in the file. When [isPlain], these bytes are the picture itself; [read] works for all. */
    class Cover internal constructor(val offset: Long, val length: Int, val mime: String, private val kind: Int, private val base: Long, private val end: Long) {
        val isPlain get() = kind == PLAIN

        fun read(file: File): ByteArray? = try { RandomAccessFile(file, "r").use { read(it.channel) } } catch (_: IOException) { null }

        fun read(ch: FileChannel): ByteArray? = if (length > 48 shl 20) null else try {
            val f = FileSrc(ch)
            when (kind) {
                PLAIN -> f.bytes(offset, length)
                UNSYNC -> UnsyncSrc(f, base, end).bytes(offset, length)
                else -> {
                    val s = if (kind == BASE64_OGG) Tags.oggComments(f) else f
                    val all = s?.let { Base64.getMimeDecoder().decode(it.bytes(offset, (end - offset).toInt())) }
                    if (all == null || base >= all.size) null else all.copyOfRange(base.toInt(), minOf(all.size, base.toInt() + length))
                }
            }?.takeIf { it.isNotEmpty() }
        } catch (_: IOException) { null } catch (_: RuntimeException) { null }

        internal companion object { const val PLAIN = 0; const val UNSYNC = 1; const val BASE64 = 2; const val BASE64_OGG = 3 }
    }
}

/** Reads the tags of MP3 (ID3v1, v2.2, v2.3, v2.4), MP4/M4A, FLAC and Ogg (Vorbis, Opus, FLAC). Never throws. */
object Tags {
    fun read(file: File): SongTags = try {
        RandomAccessFile(file, "r").use { read(it.channel) }
    } catch (_: IOException) { SongTags() }

    /** Reads at absolute places; the position of [ch] stays as it is. */
    fun read(ch: FileChannel): SongTags {
        val t = SongTags()
        try {
            val f = FileSrc(ch)
            var at = 0L
            var n = 0
            while (n++ < 4 && f.be24(at) == 0x494433) { // "ID3", some files have more than one
                val next = id3(f, at, t)
                if (next <= at) break
                at = next
            }
            when {
                f.int(at) == FLAC -> flac(f, at + 4, t)
                f.int(0) == OGGS -> oggComments(f)?.let { vorbis(it, 0, it.size, t, true) }
                f.int(4) == FTYP -> mp4(f, 0, f.size, 0, t)
                else -> if (t.title == null || t.artist == null) id3v1(f, t)
            }
        } catch (_: IOException) {
        } catch (_: RuntimeException) {
        }
        finish(t)
        return t
    }

    private const val MAX_TEXT = 1 shl 16
    private const val MAX_LYRICS = 1 shl 19

    private fun finish(t: SongTags) {
        val l = t.lyrics ?: return
        if (l.indexOf('[') >= 0) {
            val p = Lyrics.parse(l)
            if (p.synced) { if (t.syncedLyrics == null) t.syncedLyrics = p; t.lyrics = p.toString().trim() }
        }
        if (t.lyrics.isNullOrBlank()) t.lyrics = null
    }

    // ---- ID3 ----

    private fun id3(f: Src, start: Long, t: SongTags): Long {
        val ver = f.b(start + 3); val flags = f.b(start + 5)
        val end = minOf(start + 10 + synchsafe(f, start + 6), f.size)
        val next = end + if (flags and 0x10 != 0) 10 else 0
        if (ver !in 2..4 || ver == 2 && flags and 0x40 != 0) return next
        val unsync = flags and 0x80 != 0
        var s = f; var p = start + 10; var e = end
        if (unsync && ver < 4) { s = UnsyncSrc(f, p, end); e = end - p; p = 0 }
        if (ver > 2 && flags and 0x40 != 0) {
            val skip = if (ver == 3) s.be32(p) + 4 else synchsafe(s, p)
            if (skip < e - p) p += skip
        }
        val head = if (ver == 2) 6 else 10
        while (p + head < e) {
            val id = if (ver == 2) s.be24(p) else s.int(p)
            if (!isFrameId(id, ver)) break
            var len = when (ver) {
                2 -> s.be24(p + 3).toLong()
                3 -> s.be32(p + 4)
                else -> frameSize4(s, p, e)
            }
            val data = p + head
            p = data + len
            len = minOf(len, e - data)
            if (len > 0) try {
                frame(ver, id, if (ver == 2) 0 else s.b(data - 1), unsync, s, data, len, t)
            } catch (_: RuntimeException) { /* a broken frame does not cost the others */ }
        }
        return next
    }

    private fun isFrameId(id: Int, ver: Int): Boolean {
        for (k in 0 until if (ver == 2) 3 else 4) {
            val c = id shr (8 * k) and 255
            if (c !in 65..90 && c !in 48..57 && !(k == 0 && ver > 2 && (c == 0 || c == 32) && id != 0)) return false
        }
        return true
    }

    /** iTunes wrote plain sizes into v2.4 tags. The next frame tells which reading is right. */
    private fun frameSize4(s: Src, p: Long, e: Long): Long {
        val plain = s.be32(p + 4)
        if (plain and 0x80808080L != 0L) return plain
        val safe = synchsafe(s, p + 4)
        if (safe == plain) return safe
        fun fits(len: Long): Boolean {
            val q = p + 10 + len
            return q == e || q < e && (s.b(q) == 0 || q + 4 <= e && isFrameId(s.int(q), 4))
        }
        return if (!fits(safe) && fits(plain)) plain else safe
    }

    private fun synchsafe(s: Src, p: Long): Long {
        val v = s.be32(p)
        return (v and 0x7F) or (v shr 1 and 0x3F80) or (v shr 2 and 0x1FC000) or (v shr 3 and 0xFE00000)
    }

    private fun frame(ver: Int, rawId: Int, flags: Int, allUnsync: Boolean, src: Src, at: Long, size: Long, t: SongTags) {
        val id = if (ver == 2) V22[rawId] ?: return else rawId
        val isText = id ushr 24 == 'T'.code
        if (!isText && id != APIC && id != USLT && id != SYLT) return
        var s = src; var a = at; var n = size
        var kind = if (src is UnsyncSrc) SongTags.Cover.UNSYNC else SongTags.Cover.PLAIN
        var base = 0L; var end = 0L
        if (src is UnsyncSrc) { base = src.from; end = src.to }
        var packed = false
        if (ver == 3) {
            if (flags and 0x40 != 0) return
            if (flags and 0x80 != 0) { packed = true; a += 4; n -= 4 }
            if (flags and 0x20 != 0) { a++; n-- }
        } else if (ver == 4) {
            if (flags and 4 != 0) return
            if (flags and 0x40 != 0) { a++; n-- }
            if (flags and 1 != 0) { a += 4; n -= 4 }
            packed = flags and 8 != 0
            if (allUnsync || flags and 2 != 0) {
                kind = SongTags.Cover.UNSYNC; base = a; end = a + n
                s = UnsyncSrc(src, base, end); a = 0
            }
        }
        if (n <= 1) return
        if (packed) {
            if (id == APIC) return
            val out = ByteArray(MAX_LYRICS)
            var got = 0
            try {
                InflaterInputStream(ByteArrayInputStream(s.bytes(a, minOf(n, MAX_LYRICS.toLong()).toInt()))).use {
                    while (got < out.size) { val r = it.read(out, got, out.size - got); if (r <= 0) break; got += r }
                }
            } catch (_: IOException) { }
            s = BytesSrc(out.copyOf(got)); a = 0; n = got.toLong()
        }
        when (id) {
            APIC -> picture3(ver, s, a, n, kind, base, end, t)
            USLT -> {
                if (t.lyrics != null) return
                val enc = s.b(a)
                val from = afterText(s, a + 4, a + n, enc)
                t.lyrics = text(s.bytes(from, minOf(a + n - from, MAX_LYRICS.toLong()).toInt()), enc).trim('\u0000', ' ', '\n', '\r').ifEmpty { null }
            }
            SYLT -> if (t.syncedLyrics == null) sylt(s, a, a + n, t)
            else -> {
                var enc = s.b(a)
                if (enc > 3) enc = 0 else { a++; n-- } // no encoding byte at all
                textFrame(id, text(s.bytes(a, minOf(n, MAX_TEXT.toLong()).toInt()), enc), t)
            }
        }
    }

    private fun textFrame(id: Int, s: String, t: SongTags) {
        when (id) {
            TIT2 -> t.title = t.title ?: one(s)
            TPE1 -> t.artist = t.artist ?: many(s)
            TPE2 -> t.albumArtist = t.albumArtist ?: many(s)
            TALB -> t.album = t.album ?: one(s)
            TCON -> t.genre = t.genre ?: genre(s)
            TYER, TDRC, TDRL -> if (t.year == 0) t.year = year(s)
            TRCK -> if (t.track == 0) t.track = number(s)
            TPOS -> if (t.disc == 0) t.disc = number(s)
            TXXX -> { val z = s.indexOf('\u0000'); if (z > 0) named(s.substring(0, z), s.substring(z + 1).trim('\u0000'), t) }
        }
    }

    /** Values that all formats store by name. */
    private fun named(key: String, value: String, t: SongTags) {
        when (key.uppercase()) {
            "REPLAYGAIN_TRACK_GAIN" -> if (t.gain.isNaN()) t.gain = decimal(value)
            "REPLAYGAIN_TRACK_PEAK" -> if (t.peak.isNaN()) t.peak = decimal(value)
            "REPLAYGAIN_ALBUM_GAIN" -> if (t.albumGain.isNaN()) t.albumGain = decimal(value)
            // Opus: 1/256 dB against -23 LUFS, which is 5 dB below replay gain.
            "R128_TRACK_GAIN" -> if (t.gain.isNaN()) t.gain = decimal(value) / 256f + 5f
            "R128_ALBUM_GAIN" -> if (t.albumGain.isNaN()) t.albumGain = decimal(value) / 256f + 5f
            // ffmpeg writes a text frame that is called USLT.
            "LYRICS", "UNSYNCEDLYRICS", "UNSYNCED LYRICS", "USLT" -> if (t.lyrics == null && value.isNotBlank()) t.lyrics = value
            "SYNCEDLYRICS" -> if (t.syncedLyrics == null) t.syncedLyrics = Lyrics.parse(value).takeIf { it.synced }
        }
    }

    private fun picture3(ver: Int, s: Src, at: Long, n: Long, kind: Int, base: Long, end: Long, t: SongTags) {
        val to = at + n
        val enc = s.b(at)
        val typeAt = if (ver == 2) at + 4 else afterText(s, at + 1, minOf(to, at + 128), 0)
        if (typeAt >= to) return
        val front = s.b(typeAt) == 3
        if (t.cover != null && (t.coverIsFront || !front)) return
        var data = afterText(s, typeAt + 1, minOf(to, typeAt + 1024), enc)
        var mime = imageType(s, data)
        if (mime == null) {
            // The description is not written as its encoding says: look for the picture itself.
            data = typeAt + 1
            val stop = minOf(to - 4, typeAt + 1024)
            while (data < stop && imageType(s, data).also { mime = it } == null) data++
        }
        mime?.let { t.cover = SongTags.Cover(data, (to - data).toInt(), it, kind, base, end); t.coverIsFront = front }
    }

    private fun imageType(s: Src, p: Long): String? = when (s.b(p)) {
        0xFF -> if (s.b(p + 1) == 0xD8 && s.b(p + 2) == 0xFF) "image/jpeg" else null
        0x89 -> if (s.int(p) == 0x89504E47.toInt()) "image/png" else null
        0x47 -> if (s.int(p) == 0x47494638) "image/gif" else null
        0x52 -> if (s.int(p) == 0x52494646 && s.int(p + 8) == 0x57454250) "image/webp" else null
        0x42 -> if (s.b(p + 1) == 0x4D && s.b(p + 5) == 0 && s.b(p + 6) == 0) "image/bmp" else null
        else -> null
    }

    private fun sylt(s: Src, a: Long, to: Long, t: SongTags) {
        val enc = s.b(a)
        val inFrames = s.b(a + 4) == 1
        val type = s.b(a + 5)
        if (type > 2) return // chords, events …
        var p = afterText(s, a + 6, to, enc)
        val times = ArrayList<Int>()
        val all = StringBuilder()
        while (p + 4 < to && times.size < 10_000) {
            val e = afterText(s, p, to, enc)
            if (e + 4 > to) break
            all.append(raw(s.bytes(p, minOf(e - p, 4096L).toInt()), enc).trimEnd('\u0000')).append('\u0001')
            val v = s.be32(e)
            times.add((if (inFrames) v * 1152_000 / 44_100 else v).coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
            p = e + 4
        }
        if (times.isEmpty()) return
        // Repaired in one go: a single word is too little to tell the encoding.
        val parts = Repair.text(all.toString()).split('\u0001')
        val byWord = parts.any { it.startsWith("\n") || it.startsWith("\r") }
        val at = ArrayList<Int>(); val lines = ArrayList<String>()
        for (i in times.indices) {
            val x = parts.getOrElse(i) { "" }
            if (!byWord || lines.isEmpty() || x.startsWith("\n") || x.startsWith("\r")) { at.add(times[i]); lines.add(x.trimStart('\n', '\r')) }
            else lines[lines.size - 1] += x
        }
        for (i in lines.indices) lines[i] = lines[i].trim()
        if (lines.any { it.isNotEmpty() }) t.syncedLyrics = Lyrics.of(at, lines)
    }

    /** The place after a text that ends with NUL (two NULs for UTF-16). */
    private fun afterText(s: Src, from: Long, to: Long, enc: Int): Long {
        var p = from
        if (enc == 1 || enc == 2) { while (p + 1 < to) { if (s.b(p) == 0 && s.b(p + 1) == 0) return p + 2; p += 2 } }
        else while (p < to) { if (s.b(p) == 0) return p + 1; p++ }
        return to
    }

    private fun id3v1(f: Src, t: SongTags) {
        if (f.size < 128) return
        val b = f.bytes(f.size - 128, 128)
        if (b.size < 128 || b[0] != 'T'.code.toByte() || b[1] != 'A'.code.toByte() || b[2] != 'G'.code.toByte()) return
        fun field(from: Int, n: Int): String? {
            var e = from
            while (e < from + n && b[e] != 0.toByte()) e++
            return one(text(b.copyOfRange(from, e), 0))
        }
        t.title = t.title ?: field(3, 30)
        t.artist = t.artist ?: field(33, 30)
        t.album = t.album ?: field(63, 30)
        if (t.year == 0) t.year = year(field(93, 4) ?: "")
        if (t.track == 0 && b[125] == 0.toByte()) t.track = b[126].toInt() and 255
        t.genre = t.genre ?: GENRES.getOrNull(b[127].toInt() and 255)
    }

    // ---- Texts ----

    private fun text(b: ByteArray, enc: Int): String = Repair.text(raw(b, enc))

    private fun raw(b: ByteArray, enc: Int): String {
        val bom = if (b.size < 2) 0 else (b[0].toInt() and 255 shl 8) or (b[1].toInt() and 255)
        val cs: Charset = when {
            bom == 0xFFFE && enc != 3 -> Charsets.UTF_16LE
            bom == 0xFEFF && enc != 3 -> Charsets.UTF_16BE
            enc == 1 -> Encoding.utf16(b) ?: Charsets.UTF_16LE
            enc == 2 -> Charsets.UTF_16BE
            enc == 3 && Utf8Count(b).run { bad == 0 } -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }
        val s = String(b, 0, if (cs == Charsets.UTF_16LE || cs == Charsets.UTF_16BE) b.size and -2 else b.size, cs)
        // Each value of a list may bring its own BOM.
        return if (s.indexOf('\uFEFF') >= 0) s.replace("\uFEFF", "") else s
    }

    private fun one(s: String): String? = Repair.tag(s.trim('\u0000').substringBefore('\u0000')).ifEmpty { null }

    /** ID3v2.4 lists are separated by NUL. */
    private fun many(s: String): String? =
        s.split('\u0000').mapNotNull { v -> Repair.tag(v).ifEmpty { null } }.distinct().joinToString(", ").ifEmpty { null }

    private fun number(s: String): Int {
        var v = 0; var i = 0
        while (i < s.length && s[i] == ' ') i++
        while (i < s.length && v < 10_000) { val d = Character.digit(s[i], 10); if (d < 0) break; v = v * 10 + d; i++ }
        return v
    }

    private fun year(s: String): Int {
        var v = 0; var n = 0
        for (c in s) {
            val d = Character.digit(c, 10)
            if (d >= 0) { v = v * 10 + d; if (++n == 4) return if (v in 1000..2999) v else 0 } else { v = 0; n = 0 }
        }
        return 0
    }

    private fun decimal(s: String): Float {
        val v = s.trim().replace(',', '.')
        var e = 0
        while (e < v.length && (v[e] in '0'..'9' || v[e] == '.' || v[e] == '-' || v[e] == '+')) e++
        val f = v.substring(0, e).toFloatOrNull() ?: Float.NaN
        return if (f > -70_000f && f < 70_000f) f else Float.NaN
    }

    /** "Pop", "13", "(13)", "(13)Pop". */
    private fun genre(s: String): String? {
        val v = one(s) ?: return null
        if (v[0] == '(') {
            val e = v.indexOf(')')
            val name = if (e > 0) v.substring(1, e).toIntOrNull()?.let { GENRES.getOrNull(it) } else null
            if (e > 0 && name != null) return v.substring(e + 1).trim().ifEmpty { name }
        }
        return v.toIntOrNull()?.let { GENRES.getOrNull(it) } ?: v
    }

    // ---- MP4 ----

    private fun mp4(f: Src, from: Long, to: Long, depth: Int, t: SongTags) {
        var p = from; var n = 0
        while (p + 8 <= to && n++ < 10_000) {
            var len = f.be32(p); val type = f.int(p + 4)
            var head = 8
            if (len == 1L) { len = (f.be32(p + 8) shl 32) or f.be32(p + 12); head = 16 } else if (len == 0L) len = to - p
            if (len < head) return
            if (len > to - p) len = to - p
            val a = p + head; val e = p + len
            when {
                depth == 4 -> item(f, type, a, e, t)
                type == MOOV && depth == 0 -> { mp4(f, a, e, 1, t); return }
                type == UDTA && depth == 1 -> mp4(f, a, e, 2, t)
                type == META && depth in 1..2 -> mp4(f, if (f.int(a + 4) == HDLR) a else a + 4, e, 3, t)
                type == ILST && depth == 3 -> mp4(f, a, e, 4, t)
            }
            p = e
        }
    }

    private fun item(f: Src, type: Int, a: Long, e: Long, t: SongTags) {
        var p = a; var name = ""; var n = 0
        while (p + 8 <= e && n++ < 64) {
            var len = f.be32(p); val kind = f.int(p + 4)
            if (len < 8) return
            if (len > e - p) len = e - p
            val d = p + 16; val size = p + len - d
            if (kind == NAME) name = text(f.bytes(p + 12, minOf(len - 12, 256L).toInt().coerceAtLeast(0)), 3)
            else if (kind == DATA && size > 0) {
                if (type == COVR) {
                    imageType(f, d)?.let { t.cover = SongTags.Cover(d, minOf(size, Int.MAX_VALUE.toLong()).toInt(), it, SongTags.Cover.PLAIN, 0, 0); return }
                } else {
                    value(f, type, name, f.b(p + 11), d, size, t)
                    return
                }
            }
            p += len
        }
    }

    private fun value(f: Src, type: Int, name: String, kind: Int, d: Long, size: Long, t: SongTags) {
        when (type) {
            TRKN -> { t.track = f.b(d + 2) shl 8 or f.b(d + 3); return }
            DISK -> { t.disc = f.b(d + 2) shl 8 or f.b(d + 3); return }
            GNRE -> { t.genre = t.genre ?: GENRES.getOrNull((f.b(d) shl 8 or f.b(d + 1)) - 1); return }
            C_NAM, C_ART, AART, C_ALB, C_DAY, C_GEN, C_LYR, FREE -> Unit
            else -> return
        }
        val isLyrics = type == C_LYR || type == FREE
        val s = text(f.bytes(d, minOf(size, if (isLyrics) MAX_LYRICS.toLong() else MAX_TEXT.toLong()).toInt()), if (kind == 2) 2 else 3)
        when (type) {
            C_NAM -> t.title = one(s)
            C_ART -> t.artist = many(s)
            AART -> t.albumArtist = many(s)
            C_ALB -> t.album = one(s)
            C_DAY -> t.year = year(s)
            C_GEN -> t.genre = one(s)
            C_LYR -> t.lyrics = s.trim('\u0000')
            FREE -> named(name, s, t)
        }
    }

    // ---- FLAC, Ogg ----

    private fun flac(f: Src, from: Long, t: SongTags) {
        var p = from; var n = 0
        while (p + 4 <= f.size && n++ < 1000) {
            val head = f.b(p); val len = f.be24(p + 1)
            val a = p + 4; val e = minOf(a + len, f.size)
            when (head and 0x7F) {
                4 -> vorbis(f, a, e, t, false)
                6 -> picture(f, a, e, t)
                127 -> return
            }
            if (head and 0x80 != 0) return
            p = a + len
        }
    }

    private fun vorbis(s: Src, from: Long, to: Long, t: SongTags, ogg: Boolean) {
        var p = from + 4 + s.le32(from)
        val count = s.le32(p); p += 4
        var i = 0
        while (i++ < minOf(count, 10_000L) && p + 4 <= to) {
            val a = p + 4
            val e = minOf(a + s.le32(p), to)
            p = e
            var eq = a
            while (eq < e && eq - a < 40 && s.b(eq) != '='.code) eq++
            if (eq >= e || s.b(eq) != '='.code) continue
            val key = String(s.bytes(a, (eq - a).toInt()), Charsets.ISO_8859_1).uppercase()
            if (key == "METADATA_BLOCK_PICTURE") {
                try { picture64(s, eq + 1, e, t, ogg) } catch (_: IllegalArgumentException) { }
                continue
            }
            if (key !in KEYS) continue
            val v = text(s.bytes(eq + 1, minOf(e - eq - 1, MAX_LYRICS.toLong()).toInt()), 3)
            when (key) {
                "TITLE" -> t.title = t.title ?: one(v)
                "ARTIST" -> one(v)?.let { x -> t.artist = t.artist?.let { if (it == x) it else "$it, $x" } ?: x }
                "ALBUMARTIST", "ALBUM ARTIST" -> t.albumArtist = t.albumArtist ?: one(v)
                "ALBUM" -> t.album = t.album ?: one(v)
                "DATE", "YEAR" -> if (t.year == 0) t.year = year(v)
                "TRACKNUMBER" -> if (t.track == 0) t.track = number(v)
                "DISCNUMBER" -> if (t.disc == 0) t.disc = number(v)
                "GENRE" -> t.genre = t.genre ?: genre(v)
                else -> named(key, v, t)
            }
        }
    }

    /** The bytes before the picture: type, mime, description, sizes. */
    private fun picture(s: Src, a: Long, e: Long, t: SongTags) {
        val front = s.be32(a) == 3L
        if (t.cover != null && (t.coverIsFront || !front)) return
        val mimeLen = s.be32(a + 4)
        val descAt = a + 8 + mimeLen
        val data = descAt + 4 + s.be32(descAt) + 20
        if (data >= e) return
        val mime = imageType(s, data) ?: return
        t.cover = SongTags.Cover(data, minOf(s.be32(data - 4), e - data).toInt(), mime, SongTags.Cover.PLAIN, 0, 0)
        t.coverIsFront = front
    }

    private fun picture64(s: Src, a: Long, e: Long, t: SongTags, ogg: Boolean) {
        val head = s.bytes(a, minOf(e - a, 4096L).toInt() and -4)
        val h = BytesSrc(Base64.getMimeDecoder().decode(head))
        val front = h.be32(0) == 3L
        if (t.cover != null && (t.coverIsFront || !front)) return
        val descAt = 8 + h.be32(4)
        val data = descAt + 4 + h.be32(descAt) + 20
        if (data + 12 > h.size) return
        val mime = imageType(h, data) ?: return
        val most = (e - a) / 4 * 3 - data
        t.cover = SongTags.Cover(a, minOf(h.be32(data - 4), most).toInt(), mime, if (ogg) SongTags.Cover.BASE64_OGG else SongTags.Cover.BASE64, data, e)
        t.coverIsFront = front
    }

    /** The comment packet of the first stream (it may run over many pages), without its name at the start. */
    internal fun oggComments(f: Src): Src? {
        val serial = f.int(14)
        var p = 0L
        val at = ArrayList<Long>(); val len = ArrayList<Int>()
        var packet = 0; var pages = 0
        while (pages++ < 4000 && f.int(p) == OGGS) {
            val n = f.b(p + 26)
            var d = p + 27 + n
            val mine = f.int(p + 14) == serial
            var run = 0
            var done = false
            for (i in 0 until n) {
                val l = f.b(p + 27 + i)
                run += l
                if (l < 255) {
                    if (mine) { if (packet == 1) { at.add(d); len.add(run); done = true; break }; packet++ }
                    d += run; run = 0
                }
            }
            if (done) break
            if (run > 0) { if (mine && packet == 1) { at.add(d); len.add(run) }; d += run }
            p = d
        }
        if (at.isEmpty()) return null
        val s = PiecesSrc(f, at.toLongArray(), len.toIntArray())
        val skip = when (s.b(0)) { 3 -> 7; 'O'.code -> 8; 4, 0x84 -> 4; else -> return null }
        return PiecesSrc(s, longArrayOf(skip.toLong()), intArrayOf((s.size - skip).toInt()))
    }

    private fun cc(s: String) = s[0].code shl 24 or (s[1].code shl 16) or (s[2].code shl 8) or s[3].code

    private const val FLAC = 0x664C6143
    private const val OGGS = 0x4F676753
    private const val FTYP = 0x66747970
    private val MOOV = cc("moov"); private val UDTA = cc("udta"); private val META = cc("meta"); private val HDLR = cc("hdlr"); private val ILST = cc("ilst")
    private val NAME = cc("name"); private val DATA = cc("data"); private val COVR = cc("covr"); private val FREE = cc("----")
    private val TRKN = cc("trkn"); private val DISK = cc("disk"); private val GNRE = cc("gnre"); private val AART = cc("aART")
    private val C_NAM = cc("\u00A9nam"); private val C_ART = cc("\u00A9ART"); private val C_ALB = cc("\u00A9alb")
    private val C_DAY = cc("\u00A9day"); private val C_GEN = cc("\u00A9gen"); private val C_LYR = cc("\u00A9lyr")
    private val TIT2 = cc("TIT2"); private val TPE1 = cc("TPE1"); private val TPE2 = cc("TPE2"); private val TALB = cc("TALB")
    private val TCON = cc("TCON"); private val TYER = cc("TYER"); private val TDRC = cc("TDRC"); private val TDRL = cc("TDRL")
    private val TRCK = cc("TRCK"); private val TPOS = cc("TPOS"); private val TXXX = cc("TXXX")
    private val APIC = cc("APIC"); private val USLT = cc("USLT"); private val SYLT = cc("SYLT")
    private val V22 = HashMap<Int, Int>().apply {
        for (s in "TT2TIT2 TP1TPE1 TP2TPE2 TALTALB TCOTCON TYETYER TRKTRCK TPATPOS TXXTXXX PICAPIC ULTUSLT SLTSYLT".split(' '))
            put(cc("\u0000" + s.substring(0, 3)), cc(s.substring(3)))
    }
    private val KEYS = setOf(
        "TITLE", "ARTIST", "ALBUMARTIST", "ALBUM ARTIST", "ALBUM", "DATE", "YEAR", "TRACKNUMBER", "DISCNUMBER", "GENRE", "LYRICS", "UNSYNCEDLYRICS",
        "UNSYNCED LYRICS", "SYNCEDLYRICS", "REPLAYGAIN_TRACK_GAIN", "REPLAYGAIN_TRACK_PEAK", "REPLAYGAIN_ALBUM_GAIN", "R128_TRACK_GAIN", "R128_ALBUM_GAIN")
    private val GENRES by lazy(LazyThreadSafetyMode.PUBLICATION) {
        ("Blues|Classic Rock|Country|Dance|Disco|Funk|Grunge|Hip-Hop|Jazz|Metal|New Age|Oldies|Other|Pop|R&B|Rap|Reggae|Rock|Techno|Industrial|" +
            "Alternative|Ska|Death Metal|Pranks|Soundtrack|Euro-Techno|Ambient|Trip-Hop|Vocal|Jazz+Funk|Fusion|Trance|Classical|Instrumental|Acid|House|" +
            "Game|Sound Clip|Gospel|Noise|Alternative Rock|Bass|Soul|Punk|Space|Meditative|Instrumental Pop|Instrumental Rock|Ethnic|Gothic|Darkwave|" +
            "Techno-Industrial|Electronic|Pop-Folk|Eurodance|Dream|Southern Rock|Comedy|Cult|Gangsta|Top 40|Christian Rap|Pop/Funk|Jungle|Native US|" +
            "Cabaret|New Wave|Psychedelic|Rave|Showtunes|Trailer|Lo-Fi|Tribal|Acid Punk|Acid Jazz|Polka|Retro|Musical|Rock & Roll|Hard Rock|Folk|" +
            "Folk-Rock|National Folk|Swing|Fast Fusion|Bebop|Latin|Revival|Celtic|Bluegrass|Avantgarde|Gothic Rock|Progressive Rock|Psychedelic Rock|" +
            "Symphonic Rock|Slow Rock|Big Band|Chorus|Easy Listening|Acoustic|Humour|Speech|Chanson|Opera|Chamber Music|Sonata|Symphony|Booty Bass|Primus|" +
            "Porn Groove|Satire|Slow Jam|Club|Tango|Samba|Folklore|Ballad|Power Ballad|Rhythmic Soul|Freestyle|Duet|Punk Rock|Drum Solo|A Cappella|" +
            "Euro-House|Dance Hall").split('|')
    }
}

/** Random reads with a small window, so that headers cost few system calls. Beyond the end all bytes are missing. */
internal abstract class Src {
    abstract val size: Long
    /** Reads up to [n] bytes; 0 at the end. */
    abstract fun raw(pos: Long, b: ByteArray, off: Int, n: Int): Int

    private val win = ByteArray(2048)
    private var at = 0L
    private var have = 0

    /** The byte at [p], 0 when there is none. */
    fun b(p: Long): Int {
        if (p < at || p >= at + have) {
            if (p < 0 || p >= size) return 0
            at = p
            have = maxOf(0, raw(p, win, 0, win.size))
            if (have == 0) return 0
        }
        return win[(p - at).toInt()].toInt() and 255
    }

    fun be24(p: Long): Int = b(p) shl 16 or (b(p + 1) shl 8) or b(p + 2)
    fun int(p: Long): Int = b(p) shl 24 or be24(p + 1)
    fun be32(p: Long): Long = int(p).toLong() and 0xFFFFFFFFL
    fun le32(p: Long): Long = (b(p + 3).toLong() shl 24) or (b(p + 2) shl 16 or (b(p + 1) shl 8) or b(p)).toLong()

    /** Up to [n] bytes; never more than the source holds. */
    fun bytes(p: Long, n: Int): ByteArray {
        val want = minOf(n.toLong(), size - p).toInt()
        if (want <= 0 || p < 0) return ByteArray(0)
        val out = ByteArray(want)
        val got = raw(p, out, 0, want)
        return if (got == want) out else out.copyOf(maxOf(0, got))
    }
}

internal class FileSrc(private val ch: FileChannel) : Src() {
    override val size = ch.size()
    override fun raw(pos: Long, b: ByteArray, off: Int, n: Int): Int {
        val buf = ByteBuffer.wrap(b, off, n)
        var got = 0
        while (got < n) { val r = ch.read(buf, pos + got); if (r <= 0) break; got += r }
        return got
    }
}

internal class BytesSrc(private val a: ByteArray) : Src() {
    override val size get() = a.size.toLong()
    override fun raw(pos: Long, b: ByteArray, off: Int, n: Int): Int {
        if (pos >= a.size) return 0
        val k = minOf(n, a.size - pos.toInt())
        System.arraycopy(a, pos.toInt(), b, off, k)
        return k
    }
}

/** ID3 "unsynchronisation" taken out: a 0 after FF is not data. Quick when read forward. [size] is an upper bound. */
internal class UnsyncSrc(private val s: Src, val from: Long, val to: Long) : Src() {
    override val size get() = to - from
    private var logical = 0L
    private var real = from
    private var afterFf = false

    private fun next(): Int {
        if (real >= to) return -1
        var c = s.b(real++)
        if (afterFf && c == 0) { if (real >= to) return -1; c = s.b(real++) }
        afterFf = c == 0xFF
        logical++
        return c
    }

    override fun raw(pos: Long, b: ByteArray, off: Int, n: Int): Int {
        if (pos < logical) { logical = 0; real = from; afterFf = false }
        while (logical < pos) if (next() < 0) return 0
        for (i in 0 until n) { val c = next(); if (c < 0) return i; b[off + i] = c.toByte() }
        return n
    }
}

/** Pieces of another source, read as one. */
internal class PiecesSrc(private val s: Src, private val at: LongArray, private val len: IntArray) : Src() {
    override val size: Long
    private val starts = LongArray(at.size)

    init { var sum = 0L; for (i in at.indices) { starts[i] = sum; sum += len[i] }; size = sum }

    override fun raw(pos: Long, b: ByteArray, off: Int, n: Int): Int {
        var i = starts.binarySearch(pos)
        if (i < 0) i = -i - 2
        var got = 0
        while (i in at.indices && got < n) {
            val skip = (pos + got - starts[i]).toInt()
            val k = minOf(n - got, len[i] - skip)
            if (k > 0) {
                val r = s.raw(at[i] + skip, b, off + got, k)
                if (r <= 0) break
                got += r
                if (r < k) break
            }
            i++
        }
        return got
    }
}
