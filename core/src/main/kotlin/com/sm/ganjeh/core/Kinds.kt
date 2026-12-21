package com.sm.ganjeh.core

import android.webkit.MimeTypeMap

/** What a file is, by its name. Decides icon, colour, thumb and what opens it. */
enum class Kind { FOLDER, IMAGE, VIDEO, AUDIO, DOC, PDF, TEXT, ZIP, APK, SUBTITLE, OTHER }

object Kinds {
    private val map = HashMap<String, Kind>().apply {
        fun add(k: Kind, s: String) = s.split(' ').forEach { put(it, k) }
        add(Kind.IMAGE, "jpg jpeg png gif webp heic heif avif bmp dng svg ico tif tiff")
        add(Kind.VIDEO, "mp4 mkv webm avi mov m4v 3gp 3g2 ts m2ts mts flv wmv mpg mpeg vob ogv")
        add(Kind.AUDIO, "mp3 m4a flac ogg opus wav aac wma amr mid midi oga m4b ape aiff mka")
        add(Kind.DOC, "doc docx odt rtf xls xlsx ods ppt pptx odp epub mobi azw3 fb2 djvu")
        add(Kind.PDF, "pdf")
        add(Kind.TEXT, "txt md json xml log csv ini conf cfg yml yaml properties html htm css js kt java py sh c cpp h rs toml lrc m3u m3u8 nfo gradle kts bat sql")
        add(Kind.ZIP, "zip rar 7z tar gz tgz bz2 xz jar cbz cbr")
        add(Kind.APK, "apk apks xapk apkm")
        add(Kind.SUBTITLE, "srt ass ssa vtt sub")
    }

    fun ext(name: String): String {
        val d = name.lastIndexOf('.')
        return if (d <= 0 || d == name.length - 1 || name.length - d > 12) "" else name.substring(d + 1).lowercase()
    }

    fun of(name: String): Kind = map[ext(name)] ?: Kind.OTHER

    fun mime(name: String): String {
        val e = ext(name)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(e) ?: when (of(name)) {
            Kind.VIDEO -> "video/*"
            Kind.AUDIO -> "audio/*"
            Kind.IMAGE -> "image/*"
            Kind.TEXT, Kind.SUBTITLE -> "text/plain"
            Kind.APK -> "application/vnd.android.package-archive"
            else -> "application/octet-stream"
        }
    }

    /** The thumb of a file on disk, or null when its type has no picture. [id] = media database id when known. */
    fun thumb(path: String, modified: Long, id: Long = 0): ThumbKey? = when (of(path.substringAfterLast('/'))) {
        Kind.IMAGE -> if (path.endsWith(".svg", true)) null else ThumbKey(ThumbKey.IMAGE, id, path, modified)
        Kind.VIDEO -> ThumbKey(ThumbKey.VIDEO, id, path, modified)
        Kind.AUDIO -> ThumbKey(ThumbKey.AUDIO, id, path, modified)
        Kind.APK -> if (path.endsWith(".apk", true)) ThumbKey(ThumbKey.APK, 0, path, modified) else null
        Kind.PDF -> ThumbKey(ThumbKey.PDF, 0, path, modified)
        else -> null
    }
}
