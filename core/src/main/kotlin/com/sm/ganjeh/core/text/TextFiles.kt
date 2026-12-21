package com.sm.ganjeh.core.text

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** A loaded text. [text] has only `\n` line ends; [eol] is what the file uses. */
class TextFile(
    val text: String,
    val charset: Charset,
    val hasBom: Boolean,
    val eol: String,
    /** The file is longer than the limit: show it, but never save it. */
    val isCut: Boolean,
    /** Not a text at all. */
    val isBinary: Boolean,
)

object TextFiles {
    /** Reads up to [limit] bytes. */
    @Throws(IOException::class)
    fun load(path: String, limit: Int = 2 shl 20): TextFile {
        val file = File(path)
        val size = file.length()
        var bytes = ByteArray(minOf(size, limit.toLong()).toInt())
        FileInputStream(file).use { s ->
            var n = 0
            while (n < bytes.size) { val r = s.read(bytes, n, bytes.size - n); if (r < 0) break; n += r }
            if (n < bytes.size) bytes = bytes.copyOf(n)
        }
        val isCut = size > bytes.size
        val charset = Encoding.detect(bytes)
        if (isCut) bytes = wholeCharacters(bytes, charset)
        val raw = Encoding.decode(bytes, charset)
        val eol = lineEnd(raw)
        val text = if (raw.indexOf('\r') < 0) raw else raw.replace("\r\n", "\n").replace('\r', '\n')
        return TextFile(text, charset, Encoding.bomLength(bytes, charset) > 0, eol, isCut, Encoding.looksBinary(bytes))
    }

    /** Saves [text] the way [old] was stored. Returns the encoding that was used, see the other [save]. */
    @Throws(IOException::class)
    fun save(path: String, text: String, old: TextFile): Charset {
        if (old.isCut) throw IOException("only a part of the file was loaded")
        return save(path, text, old.charset, old.hasBom, old.eol)
    }

    /**
     * Writes to a new file beside the old one, forces it to disk, then renames it over the old one: a crash leaves the
     * old or the new text, never half of it. When [charset] cannot hold the text it is saved as UTF-8; the result says so.
     */
    @Throws(IOException::class)
    fun save(path: String, text: String, charset: Charset, bom: Boolean = false, eol: String = "\n"): Charset {
        val body = if (eol == "\n") text else text.replace("\r\n", "\n").replace("\n", eol)
        var used = charset
        val data = encode(body, charset) ?: run { used = Charsets.UTF_8; ByteBuffer.wrap(body.toByteArray(Charsets.UTF_8)) }
        // Follow a link, so that the link itself stays.
        val target = File(path).canonicalFile
        val temp = File.createTempFile(".ganjeh", ".tmp", target.parentFile)
        try {
            FileOutputStream(temp).use { out ->
                if (bom) when (used) {
                    Charsets.UTF_8 -> out.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                    Charsets.UTF_16LE -> out.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
                    Charsets.UTF_16BE -> out.write(byteArrayOf(0xFE.toByte(), 0xFF.toByte()))
                }
                out.write(data.array(), data.arrayOffset() + data.position(), data.remaining())
                out.fd.sync()
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            temp.delete() // only still there when something failed
        }
        return used
    }

    /** Windows-1256 has no Persian ی: the Arabic ي stands for it, as every Persian 1256 file has it. */
    private fun encode(s: String, charset: Charset): ByteBuffer? = try {
        val t = if (charset == Encoding.CP1256) s.replace('ی', 'ي').replace('ک', 'ك') else s
        charset.newEncoder().encode(CharBuffer.wrap(t))
    } catch (_: CharacterCodingException) { null }

    /** The line end that most lines have. */
    private fun lineEnd(s: String): String {
        var crlf = 0; var lf = 0; var cr = 0
        for (i in s.indices) when (s[i]) {
            '\n' -> if (i > 0 && s[i - 1] == '\r') crlf++ else lf++
            '\r' -> if (i + 1 >= s.length || s[i + 1] != '\n') cr++
        }
        return if (crlf > 0 && crlf >= lf && crlf >= cr) "\r\n" else if (cr > lf) "\r" else "\n"
    }

    /** Without the half of a character that the limit cut off. */
    private fun wholeCharacters(b: ByteArray, charset: Charset): ByteArray = when (charset) {
        Charsets.UTF_8 -> { val at = Utf8Count(b).cutAt; if (at >= 0) b.copyOf(at) else b }
        Charsets.UTF_16LE, Charsets.UTF_16BE -> if (b.size % 2 != 0) b.copyOf(b.size - 1) else b
        else -> b
    }
}
