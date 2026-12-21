package com.sm.ganjeh.core.text

/** What a video file name says. [season] and [episode] are -1 and [year] is 0 when the name does not say them. */
class CleanName(
    /** Never empty: the whole name when nothing else is there. */
    val title: String,
    val season: Int = -1,
    val episode: Int = -1,
    val episodeTitle: String = "",
    val year: Int = 0,
    /** "1080p", "4K" … or empty. */
    val quality: String = "",
    val dubbed: Boolean = false,
    val subbed: Boolean = false,
) {
    val isEpisode get() = episode >= 0

    /** The same for all episodes of a show (and all copies of a film), whatever the dots, case or letter variants. */
    val groupKey: String = SearchText.norm(title).filter { it.isLetterOrDigit() }
}

object VideoNames {
    /** [parentPath] helps with names such as "02.mkv" in "Show/Season 1". */
    fun clean(fileName: String, parentPath: String = ""): CleanName {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val base = if (ext in EXT) fileName.dropLast(ext.length + 1) else fileName
        if (CAMERA.containsMatchIn(base)) return CleanName(base)

        // [o] is the text to show, [w] the same places in a form that is easy to search. Both keep their length.
        val o = StringBuilder(Persian.letters(base, whenUnsure = true))
        blankBoxes(o)
        val spaces = BOX.replace(base, "").trim().count { it == ' ' }
        val dots = o.count { it == '.' } > spaces
        val dashes = spaces == 0 && o.none { it == '.' || it == '_' } && o.count { it == '-' } >= 2
        for (i in o.indices) if (o[i] == '_' || o[i] == '+' || dots && o[i] == '.' || dashes && o[i] == '-') o[i] = ' '
        blank(o, SITE)
        val w = search(o)
        val all = search(StringBuilder(base))

        val dubbed = DUBBED.containsMatchIn(all)
        val subbed = SUBBED.containsMatchIn(all)
        val quality = (QUALITY.find(all) ?: QUALITY_BARE.find(all, minOf(1, all.length)))?.let {
            val v = it.groupValues[1].lowercase()
            if (v == "4k" || v == "uhd") "4K" else if (v == "8k") "8K" else v + if (it.value.trimEnd().endsWith("i", true)) "i" else "p"
        } ?: ""

        var season = -1; var episode = -1
        var markAt = -1; var markEnd = -1
        val m = EPISODES.firstNotNullOfOrNull { it.find(w) }
        if (m != null) {
            season = number(m.groupValues[1]); episode = number(m.groupValues[2])
            markAt = m.range.first; markEnd = m.range.last + 1
        } else {
            val se = SEASON.find(w); val ep = EPISODE.find(w) ?: LAST_NUMBER.find(w) ?: BOX_NUMBER.find(all)?.let { episode = number(it.groupValues[1]); null }
            // "Open Season 2.mkv" is a film; only a folder can be a whole season.
            if (se != null && (ep != null || episode >= 0 || ext !in EXT)) { season = number(se.groupValues[1]); markAt = se.range.first; markEnd = se.range.last + 1 }
            if (ep != null) {
                episode = number(ep.groupValues[1])
                markAt = if (markAt < 0) ep.range.first else minOf(markAt, ep.range.first)
                markEnd = maxOf(markEnd, ep.range.last + 1)
            }
        }
        if (parentPath.isNotEmpty() && episode < 0 && ONLY_NUMBER.matches(w)) {
            episode = number(w.trim()); markAt = 0; markEnd = w.length
        }

        // The year: the last one that has a title before it.
        val persian = w.any { Persian.isLetter(it) }
        val years = YEAR.findAll(w).filter { hasText(w, 0, it.range.first) && (it.value[0] != '1' || it.value[1] == '9' || persian) }.toList()
        val y = years.lastOrNull { markAt < 0 || it.range.first < markAt } ?: years.lastOrNull()
        val yearInBox = if (y == null) YEAR.findAll(all).lastOrNull { it.value[0] == '2' || it.value[1] == '9' }?.takeIf { it.range.first > 0 && base[it.range.first - 1] in "[(" } else null
        val year = (y ?: yearInBox)?.let { number(it.value) } ?: 0

        fun cut(from: Int): Int {
            var c = w.length
            if (y != null && y.range.first >= from) c = y.range.first
            for (r in CUTS) {
                var f = r.find(w, from)
                while (f != null && from == 0 && !hasText(w, 0, f.range.first)) f = if (f.range.last + 1 <= w.length) r.find(w, f.range.last + 1) else null
                if (f != null) c = minOf(c, f.range.first)
            }
            return c
        }

        var title: String
        var episodeTitle = ""
        if (markAt >= 0 && hasText(w, 0, markAt)) {
            title = tidy(o, 0, minOf(cut(0), markAt))
            if (episode >= 0 && markEnd < w.length && !(w[markEnd] == '-' && w.indexOf(' ', markEnd) < 0)) {
                val e = cut(markEnd)
                if (hasLetters(w, markEnd, e) && !JUNK_START.containsMatchIn(w.substring(markEnd, e))) episodeTitle = tidy(o, markEnd, e)
            }
        } else if (markAt >= 0) title = tidy(o, markEnd, cut(markEnd))
        else title = tidy(o, 0, cut(0))
        title = LEADING.replace(title, "").ifEmpty { title }

        if (title.isEmpty()) {
            val f = folderTitle(parentPath)
            if (f != null) { title = f.title; if (season < 0) season = f.season }
        } else if (episode >= 0 && season < 0 && parentPath.isNotEmpty()) {
            SEASON_FOLDER.find(search(StringBuilder(parentPath.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\'))))?.let { season = number(it.groupValues[1]) }
        }
        if (title.isEmpty()) title = base
        if (title.none { it.isUpperCase() } && title.any { it in 'a'..'z' } && title.length < base.length) title = capitals(title)
        return CleanName(title, season, episode, episodeTitle, year, quality, dubbed, subbed)
    }

    private fun folderTitle(path: String): CleanName? {
        var season = -1
        for (p in path.split('/', '\\').filter { it.isNotEmpty() }.asReversed().take(2)) {
            val s = SEASON_FOLDER.find(search(StringBuilder(p)))
            if (s != null) { season = number(s.groupValues[1]); continue }
            if (p.lowercase() in PLACES || p.none { it.isLetter() }) return null
            val c = clean(p)
            return CleanName(c.title, if (season >= 0) season else c.season)
        }
        return null
    }

    /** `[...]` holds the site, the group or the quality. It goes, unless nothing would be left. */
    private fun blankBoxes(o: StringBuilder) {
        val rest = BOX.replace(o, " ")
        if (!rest.any { it.isLetter() }) { for (i in o.indices) if (o[i] == '[' || o[i] == ']') o[i] = ' ' } else blank(o, BOX)
        blank(o, CHANNEL)
    }

    private fun blank(o: StringBuilder, r: Regex) {
        for (m in r.findAll(o.toString()).toList()) for (i in m.range) o[i] = ' '
    }

    /** Same length: separators are spaces, digits are ASCII, half-spaces are spaces. */
    private fun search(o: StringBuilder): String {
        val a = CharArray(o.length)
        for (i in a.indices) {
            val c = o[i]
            a[i] = when (c) {
                '.', '_', '+', '\u200C', '\u00A0', '\t' -> ' '
                'ي', 'ى' -> 'ی'
                'ك' -> 'ک'
                else -> if (c.code >= 0x80 && c.isDigit()) '0' + Character.digit(c, 10) else c
            }
        }
        return String(a)
    }

    private fun number(s: String): Int = s.trim().toIntOrNull() ?: ORDINALS.indexOf(s.trim()).let { if (it < 0) -1 else it + 1 }

    private fun hasText(s: String, from: Int, to: Int): Boolean { for (i in from until to) if (s[i].isLetterOrDigit()) return true; return false }
    private fun hasLetters(s: String, from: Int, to: Int): Boolean { for (i in from until to) if (s[i].isLetter()) return true; return false }

    private fun tidy(o: StringBuilder, from: Int, to: Int): String {
        val s = SPACES.replace(o.substring(from, to), " ").trim(' ', '-', '–', '_', '.', ',', '،', ':', '|', '~', '\u200C')
            .trimEnd('(', '[', '{', ' ', '-').trimStart(')', ']', '}', ' ', '-')
        // A bracket that lost its other half.
        return if (s.endsWith(')') && s.indexOf('(') < 0) s.dropLast(1).trimEnd() else s
    }

    private fun capitals(s: String): String {
        val a = s.toCharArray()
        for (i in a.indices) if (i == 0 || a[i - 1] == ' ') a[i] = a[i].uppercaseChar()
        return String(a)
    }

    private val EXT = setOf(
        "mkv", "mp4", "avi", "mov", "wmv", "flv", "webm", "m4v", "ts", "m2ts", "mts", "mpg", "mpeg", "3gp", "3g2", "vob", "ogv", "divx", "rmvb", "rm", "asf",
        "srt", "ass", "ssa", "vtt", "sub", "idx")
    private val PLACES = setOf(
        "download", "downloads", "movies", "movie", "video", "videos", "telegram", "telegram video", "dcim", "camera", "serial", "series", "film", "films",
        "0", "sdcard", "storage", "emulated", "دانلود", "فیلم", "سریال", "ویدیو", "ویدئو", "tv shows", "tv", "subs", "bluetooth", "whatsapp video", "eitaa", "rubika", "bale")

    private const val B = "(?<![A-Za-z0-9])"
    private const val E = "(?![A-Za-z0-9])"
    private val I = RegexOption.IGNORE_CASE

    /** Cameras, screen recorders and messengers: the name is all there is. */
    private val CAMERA = Regex("^(?:(?:VID|IMG|MOV|MVI|PXL|DSC|DSCN|WIN|REC|MAH|GOPR|GH[0-9]{2}|DJI|SCR|TRIM|InShot|VN|CapCut|video|screen[-_ ]?record(?:er|ing)?|record|whatsapp[-_ ]video|telegram|signal|snapchat|instagram|lv)[-_ ]?(?:at )?[0-9]{4,}|[0-9]{8}[-_ ][0-9]{4,}|[0-9a-f-]{24,}$|[0-9_-]{6,}$)", I)
    private val BOX = Regex("\\[[^\\]]*\\]|【[^】]*】")
    private val CHANNEL = Regex("(?<![A-Za-z0-9])@[A-Za-z][A-Za-z0-9_]{3,}")
    private val SPACES = Regex(" {2,}")

    private const val SITES = "avamovie|film2media|f2media|30nama|digimoviez?|film2movies?|f2m|f2my|myf2m|mobomoviez?|donyaye? ?serial|upera|namava|filimo|filmnet|" +
        "tinymoviez|zardfilm|iranfilm|bia2movies|bia2hd|valamovie|salamdl|uptvs?|doostihaa?|avadl|serialbaz|dlmacvin|heymovie|mrmoviez?|moboland|golchindl|nightmovie|" +
        "hexdownload|yasdl|softgozar|p30download|irib|telewebion|televebion|cinemafreedom|moviepovie|serialmovie|dibamoviez?|aionet|" +
        "sermovie|subkade|worldsubtitle|subf2m|subscene|opensubtitles|animelist|anime ?list|animworld|yts(?: ?(?:mx|am|lt|ag))|rarbg|eztv|ettv"
    private const val HOST = "(?:com|ir|net|org|info|top|xyz|site|online|co|me|mx|to|tv|cc|biz|fun|click|pw|ws)"
    private val SITE = Regex("$B(?:https?:/*)?(?:www[ .][A-Za-z0-9-]+[ .]$HOST|(?:www[ .])?(?:$SITES)(?:[ .]$HOST)?|[A-Za-z0-9-]*(?:movie|film|serial|download|sub)[A-Za-z0-9-]*\\.$HOST)$E", I)

    private const val ORDINAL = "اول|دوم|سوم|چهارم|پنجم|ششم|هفتم|هشتم|نهم|دهم|یازدهم|دوازدهم|سیزدهم|چهاردهم|پانزدهم|شانزدهم|هفدهم|هجدهم|نوزدهم|بیستم"
    private val ORDINALS = ORDINAL.split('|')
    private const val FA_END = "(?![0-9\\u0620-\\u06D3])"
    private const val FA_START = "(?<![\\u0620-\\u06D3])"

    /** Season and episode in one mark. */
    private val EPISODES = arrayOf(
        Regex("${B}S([0-9]{1,2}) ?[-x]? ?EP? ?([0-9]{1,4})(?: ?-? ?E[0-9]{1,4}|-[0-9]{2})*(?:v[0-9])?$E", I),
        Regex("$B([0-9]{1,2})x([0-9]{2,3})$E", I),
        Regex("${B}Season ?([0-9]{1,2})[ ,-]*(?:Episode|Ep|E) ?([0-9]{1,4})$E", I),
        Regex("${FA_START}فصل[ :-]*([0-9]{1,2}|$ORDINAL)[ ,،:-]*قسمت[ :-]*([0-9]{1,4}|$ORDINAL)$FA_END"),
        Regex("${B}(?:Fasl|Season)[ -]*([0-9]{1,2})[ -]*(?:Ghesmat|Qesmat|Gesmat)[ -]*([0-9]{1,4})$E", I),
    )
    private val SEASON = Regex("(?:${B}(?:Season|Fasl) ?|${B}S(?=[0-9]{2}$E)|${FA_START}فصل[ :-]*)([0-9]{1,2}|$ORDINAL)(?![0-9A-Za-z\\u0620-\\u06D3])", I)
    private val SEASON_FOLDER = Regex("^ *(?:.*$B)?(?:Season|Fasl|S|.*?${FA_START}فصل)[ :-]*([0-9]{1,2}|$ORDINAL) *$", I)
    private val EPISODE = Regex("(?:${B}(?:(?:Episode|Ep|Ghesmat|Qesmat|Gesmat)[ -]*|E)(?=[0-9])|${FA_START}قسمت[ :-]*)([0-9]{1,4}|$ORDINAL)(?:v[0-9])?(?![0-9A-Za-z\\u0620-\\u06D3])", I)
    /** "Show - 05" and "Show 05": two dashes or a leading zero, at the end of the title. */
    private val LAST_NUMBER = Regex("(?: - (?=[0-9]{2,3})| (?=0[0-9]))([0-9]{2,3})(?:v[0-9])?(?= *(?:$|[\\[(]|(?:480|540|720|1080|2160)p))", I)
    private val BOX_NUMBER = Regex("\\[([0-9]{2,3})(?:v[0-9])?\\]")
    private val ONLY_NUMBER = Regex("^ *[0-9]{1,3} *$")
    private val YEAR = Regex("(?<![0-9A-Za-z])(?:19[2-9][0-9]|20[0-3][0-9]|13[4-9][0-9]|140[0-9]|141[0-9])(?![0-9A-Za-z])")

    private val QUALITY = Regex("(?<![0-9A-Za-z])(2160|1440|1080|720|576|540|480|360|240)(?: ?p| ?i)(?![A-Za-z])", I)
    private val QUALITY_BARE = Regex("$B(2160|1080|720|480|4k|8k|uhd)(?= |$|[\\])])", I)
    private val DUBBED = Regex("دوبله|dubbed|dubled|${B}(?:duble|doble|dub|farsi dub)$E|dual ?-?audio|2 ?audio", I)
    private val SUBBED = Regex("زیر ?نویس|soft ?-?sub|hard ?-?sub|${B}(?:subbed|sub(?:title)?s?|farsi ?sub|persian ?sub)$E", I)

    private const val JUNK = "[xh] ?26[45]|hevc|avc|xvid|divx|(?:8|10) ?bits?|blu ?-?ray|b[rd] ?-?rip|web ?-?rip|web ?-?dl|web(?= (?:x|h) ?26)|hd ?-?rip|hd ?-?tv|hd ?-?ts|hd ?-?cam|" +
        "dvd ?-?(?:rip|scr)?|remux|repack|hdr10|hdr|dolby|atmos|aac(?:[0-9])?|e?-?ac3|dts(?: hd)?|ddp?[257]|[26]ch|(?:farsi|persian)(?= ?(?:dub|sub|soft|hard|audio|$))|dubbed|dubled|duble|doble|dub|" +
        "dual ?-?audio|2 ?audio|multi ?-?audio|soft ?-?sub(?:bed)?|hard ?-?sub(?:bed)?|subbed|esub|nf|amzn|dsnp|hmax|atvp|unrated|extended(?= (?:cut|edition|[0-9]{3,4}p))"
    private val CUTS = arrayOf(
        Regex("$B(?:$JUNK)$E", I),
        Regex("(?<![0-9A-Za-z])(?:(?:2160|1440|1080|720|576|540|480|360|240) ?[pi]|4k|8k|uhd|(?:2160|1080|720|480)(?= *$| (?:x|h|web|blu)))(?![A-Za-z0-9])", I),
        Regex("${FA_START}(?:با )?(?:دوبله|زیر ?نویس|سانسور|بدون سانسور|کیفیت|نسخه)"),
    )
    private val JUNK_START = Regex("^ *(?:$JUNK)$E", I)
    /** Words before a Persian title that only say what it is. */
    private val LEADING = Regex("^(?:(?:دانلود|سریال|فیلم سینمایی|فیلم|انیمیشن|انیمه|کارتون|مینی سریال)[ :-]+)+(?=[^ ])")
}
