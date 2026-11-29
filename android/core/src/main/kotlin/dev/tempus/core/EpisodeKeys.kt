package dev.tempus.core

import java.text.Normalizer
import java.util.Locale

/** Episode identity from a file name. Rules in spec/FORMAT.md; mirrors desktop's EpisodeKeys.cs. */
object EpisodeKeys {
    // No (?U) flag: Android's ICU regex engine rejects it (the first spike crashed on it).
    // Word boundaries and whitespace are spelled out instead, so the JVM (where the tests
    // run) and Android behave the same. Digits are [0-9] on purpose.
    private const val NB = """(?<![\p{L}\p{N}_])""" // like \b before a word
    private const val NA = """(?![\p{L}\p{N}_])"""  // like \b after a word
    private const val WS = """[\s\p{Z}]"""

    private val PAT_A = Regex("""(?i)${NB}S([0-9]{1,2})$WS*[-.]?$WS*E([0-9]{1,3})""")
    private val PAT_B = Regex("""(?i)$NB([0-9]{1,2})x([0-9]{2,3})$NA""")
    private val PAT_C = Regex("""(?i)${NB}Season$WS*([0-9]{1,2})$WS*Episode$WS*([0-9]{1,3})$NA""")
    private val PAT_E = Regex("""(?i)$NB(?:Episode|Ep|E)$WS*\.?$WS*([0-9]{1,4})$NA""")
    private val PAT_D = Regex("""(?i)^(.+?)$WS+-$WS+([0-9]{1,4})(?:v[0-9])?(?:$WS|$)""")
    private val SEASON_NUMBER = Regex("""(?i)^(?:Season$WS*([0-9]+)|S([0-9]{1,2}))$""")

    private val GROUPS = Regex("""\[[^\]]*\]|\([^)]*\)""")
    private val SQUARE_GROUPS = Regex("""\[[^\]]*\]""")
    private val YEAR = Regex("""^(19|20)[0-9]{2}$""")
    private val SEASON_DIR = Regex("""(?i)^(Season$WS*[0-9]+|S[0-9]{1,2}|Specials|Extras)$""")
    private val NOT_LETTER_OR_DIGIT = Regex("""[^\p{L}\p{N}]+""")
    private val WHITESPACE = Regex("""$WS+""")

    // Name reader v2 (spec "Loose names"): technical words dropped before looking for a bare
    // number, the way Anitomy and GuessIt do. Only used where the rules above find nothing,
    // so keys that already worked never change.
    private val TECH = Regex(
        """(?i)$NB(?:[0-9]{3,4}[pi]|4k|uhd|x26[45]|h$WS?26[45]|hevc|avc|av1|xvid|divx|10$WS?bits?|8$WS?bits?|hi10p?|""" +
            """blu$WS?ray|bdrip|brrip|bd|web(?:(?:-|$WS)?(?:dl|rip))?|hdtv|dvd(?:$WS?rip)?|remux|hdr(?:10)?|""" +
            """(?:dd|ddp|e?ac3|aac|dts|truehd|opus|flac)(?:[0-9]+(?:$WS[0-9])?)?|atmos|dual$WS?audio|multi$WS?subs?|[0-9a-f]{8})$NA"""
    )
    private val LOOSE = Regex("""(?i)^(.+?)$WS+#?([0-9]{1,4})(?:v[0-9])?$""")
    private val FOLDER_CUT = Regex("""(?i)$NB(?:S[0-9]{1,2}(?:[EP][0-9]{1,3})?|Season$WS*[0-9]{1,2})$NA""")
    private val YEAR_ANYWHERE = Regex("""(?<![0-9])(19|20)[0-9]{2}(?![0-9])""")

    /** `show:...` key for a relative path (`/`-separated), or null. */
    fun fromPath(path: String): String? = key(path, legacy = false)

    /** The rules before name reader v2, kept so old keys can be mapped onto new ones. */
    fun legacyFromPath(path: String): String? = key(path, legacy = true)

    private fun key(path: String, legacy: Boolean): String? {
        val parts = path.replace('\\', '/').split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null

        val file = parts.last()
        val dot = file.lastIndexOf('.')
        val base = Normalizer.normalize(if (dot > 0) file.substring(0, dot) else file, Normalizer.Form.NFC)
            .replace('.', ' ').replace('_', ' ')

        val (show, season, episode) = match(base, parts) ?: (if (legacy) null else loose(base, parts)) ?: return null

        var norm = normalise(show)
        if (norm.isEmpty()) {
            val folder = parts.dropLast(1).lastOrNull { !SEASON_DIR.matches(it) && (legacy || !sameSeason(it, season)) }
            norm = folder?.let { normalise(if (legacy) it else cleanFolder(it)) }.orEmpty()
        }
        return if (norm.isEmpty()) null else build(norm, season, episode)
    }

    fun fromHash(hash: String) = "file:$hash"

    private val VIDEO_EXTENSION = Regex("""(?i)\.(mkv|mp4|m4v|avi|mov|webm|wmv|flv|ts|m2ts|mts|mpg|mpeg|ogv|3gp)$""")

    /**
     * Key from a VLC media-session title. VLC reports the file name, with the
     * extension when Signum passed the title and without it when opened from VLC's
     * own library. Never strip a "dot something" blindly: `Show.Name.S01E01` would
     * lose its episode. Slashes can't be folders in a title.
     */
    fun fromTitle(title: String): String? {
        val flat = title.replace('/', ' ').replace('\\', ' ').trim()
        if (flat.isEmpty()) return null
        return fromPath(if (VIDEO_EXTENSION.containsMatchIn(flat)) flat else "$flat.x")
    }

    /**
     * The show's name as the file spells it, for lists: "Clayton's Farm - S02E01.mkv" gives "Clayton's Farm"
     * where the key only has "clayton-s-farm". Null when the name has none, or it's all lower case (then the
     * key's words, capitalised, read better). Same as desktop's ShowTitle.
     */
    fun showTitle(fileName: String): String? {
        val dot = fileName.lastIndexOf('.')
        val b = Normalizer.normalize(if (dot > 0) fileName.substring(0, dot) else fileName, Normalizer.Form.NFC)
            .replace('.', ' ').replace('_', ' ')
        var show = match(b, listOf(fileName))?.first ?: return null
        show = SQUARE_GROUPS.replace(show, " ")
        show = show.split(WHITESPACE).filter { it.isNotEmpty() && !YEAR.matches(it.trim('(', ')')) }.joinToString(" ")
            .replace("()", "").trim(' ', '-')
        return show.takeIf { it.isNotEmpty() && it != lower(it) }
    }

    /**
     * Lower case one letter at a time, the way the PC does it (.NET's invariant culture, plus "İ" to "i"), so
     * both build the same keys. Java's own lowercase turns "İ" into "i" and a combining dot, and a word-final
     * "Σ" into "ς"; the PC does neither.
     */
    fun lower(s: String): String {
        val b = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            b.appendCodePoint(Character.toLowerCase(cp))
            i += Character.charCount(cp)
        }
        return b.toString()
    }

    fun normalise(text: String): String {
        var s = Normalizer.normalize(text, Normalizer.Form.NFC)
        s = SQUARE_GROUPS.replace(s, " ").replace('(', ' ').replace(')', ' ')
        s = s.split(WHITESPACE).filter { it.isNotEmpty() && !YEAR.matches(it) }.joinToString(" ")
        s = lower(s)
        s = NOT_LETTER_OR_DIGIT.replace(s, " ").trim()
        return s.split(' ').filter { it.isNotEmpty() }.joinToString("-")
    }

    private fun match(name: String, parts: List<String>): Triple<String, Int, Int>? {
        for (pat in listOf(PAT_A, PAT_B, PAT_C)) {
            val m = pat.find(name) ?: continue
            return Triple(name.substring(0, m.range.first), m.groupValues[1].toInt(), m.groupValues[2].toInt())
        }
        val e = PAT_E.find(name)
        if (e != null && !YEAR.matches(e.groupValues[1])) {
            return Triple(name.substring(0, e.range.first), seasonFromFolders(parts), e.groupValues[1].toInt())
        }
        val d = PAT_D.find(GROUPS.replace(name, " "))
        if (d != null && !YEAR.matches(d.groupValues[2])) {
            return Triple(d.groupValues[1], seasonFromFolders(parts), d.groupValues[2].toInt())
        }
        return null
    }

    /**
     * "Chronicle of a Fallen Squire 01": a bare number at the end, once technical words are gone.
     * Only inside a folder named after the show, so "Apollo 13" in a Movies folder stays a movie,
     * and never when the whole name is a folder's name ("Rozen Maiden 3/Rozen Maiden 3.mkv").
     */
    private val SIDE_FOLDER = Regex(
        """(?i)^(specials?|sps?|extras?|bonus|nc|ncop|nced|nc ?op ?ed|creditless|menus?|trailers?|pvs?|cms?|ovas?|oads?|featurettes?|soundtracks?|ost)$"""
    )

    private fun loose(name: String, parts: List<String>): Triple<String, Int, Int>? {
        if (YEAR_ANYWHERE.containsMatchIn(name)) return null // a year usually means a film
        // In a Specials or Extras folder a trailing number counts extras, not episodes ("Faro Zero_10").
        if (parts.size >= 2 && SIDE_FOLDER.matches(parts[parts.size - 2])) return null
        val clean = strip(GROUPS.replace(name, " "))
        val m = LOOSE.matchEntire(clean) ?: return null
        val show = normalise(m.groupValues[1])
        if (show.isEmpty()) return null
        val folders = parts.dropLast(1).map { normalise(cleanFolder(it)) }
        if (normalise(clean) in folders) return null
        if (folders.none { it == show || it.startsWith("$show-") || show.startsWith("$it-") }) return null
        return Triple(m.groupValues[1], seasonFromFolders(parts), m.groupValues[2].toInt())
    }

    /** Technical words out, separators tidied. */
    private fun strip(text: String): String =
        TECH.replace(text, " ").split(WHITESPACE).filter { it.isNotEmpty() }.joinToString(" ").trim(' ', '-').trim()

    /** "47 - S01P01 - SP 1080p BluRay x265-LANTERN" -> "47". Falls back to the plain name. */
    fun cleanFolder(name: String): String {
        var s = SQUARE_GROUPS.replace(name.replace('.', ' ').replace('_', ' '), " ")
        FOLDER_CUT.find(s)?.let { if (s.substring(0, it.range.first).isNotBlank()) s = s.substring(0, it.range.first) }
        s = strip(s)
        return s.ifBlank { name }
    }

    // Only another digit ends the match early, as on the PC: "Season 1A" and "Season 1_Part 2" are season 1 too.
    private val SEASON_PART = Regex("""(?i)^Season$WS*([0-9]+)(?![0-9])""")

    /**
     * "Season 1 Part 2" or "Season 1 - The Animation" above a file of season 1: a season of the show
     * the folder above it is named after, not a show of its own. Only when the season numbers agree,
     * so a season 2 file in such a folder can't turn into the show's season 1.
     */
    private fun sameSeason(folder: String, season: Int): Boolean =
        SEASON_PART.find(folder)?.takeIf { it.range.first == 0 }?.groupValues?.get(1)?.toInt() == season

    /** For names without a season: a "Season 2" / "S02" folder above the file, else 1. */
    private fun seasonFromFolders(parts: List<String>): Int {
        for (dir in parts.dropLast(1).asReversed()) {
            val m = SEASON_NUMBER.matchEntire(dir) ?: continue
            return (m.groupValues[1].ifEmpty { m.groupValues[2] }).toInt()
        }
        return 1
    }

    private fun build(show: String, season: Int, episode: Int) =
        "show:$show|s${season.toString().padStart(2, '0')}e${episode.toString().padStart(2, '0')}"
}

/** Human-readable bits of a key for lists. Mirrors desktop's EpisodeLabel.cs. */
data class EpisodeLabel(val group: String, val item: String, val season: Int, val episode: Int) {
    companion object {
        const val OTHER_GROUP = "Other videos"
        private val SHOW_KEY = Regex("""^show:(.+)\|s([0-9]+)e([0-9]+)$""")

        fun from(key: String, fileName: String?): EpisodeLabel {
            SHOW_KEY.matchEntire(key)?.let { m ->
                val s = m.groupValues[2].toInt()
                val e = m.groupValues[3].toInt()
                val show = m.groupValues[1].split('-').filter { it.isNotEmpty() }
                    .joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.ROOT) } }
                // Locale.ROOT: some phone locales would otherwise print non-ASCII digits.
                return EpisodeLabel(show, String.format(Locale.ROOT, "S%02dE%02d", s, e), s, e)
            }
            val item = fileName?.substringBeforeLast('.')?.takeIf { it.isNotEmpty() } ?: key
            return EpisodeLabel(OTHER_GROUP, item, -1, -1)
        }
    }
}
