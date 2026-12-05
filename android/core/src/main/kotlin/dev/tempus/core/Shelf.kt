package dev.tempus.core

import java.text.Normalizer

/**
 * How the library is laid out on screen: which show a file belongs to, whether it's an
 * episode, a special or an extra, and what it's called there. Display only: progress keys
 * (and so syncing) never depend on any of this.
 */
object Shelf {
    enum class Kind { EPISODE, SPECIAL, FILM, EXTRA, OTHER }

    /** How a file got its place, for the log. */
    enum class By { KEY, OVERRIDE, FOLDER, NAME, OWN_FOLDER, NONE }

    /** The user's "Belongs to…" choice for one file (by path). Null show = not part of a show. */
    data class Placement(val show: String?, val kind: Kind? = null)

    // Words that mark an extra or a special. Extras are checked first: "Special Trailer" is a trailer.
    private val EXTRA = Regex(
        """(?i)\b(trailers?|teasers?|promos?|previews?|next ?up|pv ?[0-9]*|cm ?[0-9]*|spots?|nc ?op ?[0-9]*|nc ?ed ?[0-9]*|creditless|non-?credit|""" +
            """clean ?(opening|ending)|menus?|openings?|endings?|op ?[0-9]*|ed ?[0-9]*|making ?of|behind the scenes|bts|interviews?|bonus|documentary|""" +
            """panel|soundtracks?|ost)\b"""
    )
    private val SPECIAL = Regex("""(?i)\b(ova ?[0-9]*|ovas|oad ?[0-9]*|ona|specials?|sp ?[0-9]*|sps|s00(e[0-9]+)?|recap|picture drama)\b""")
    private val FILM = Regex("""(?i)\b(movies?|films?)\b""")

    // Bracket contents that are release details, not names.
    private val TECH = Regex(
        """(?i)^(.*\b([0-9]{3,4}p|ma10p|hi10p|x26[45]|h\.?26[45]|hevc|avc|aac|flac|ac3|opus|dts|bd|bdrip|blu-?ray|""" +
            """web(-?dl|rip)?|dual[- ]audio|multi[- ]?subs?|10[- ]?bits?|[0-9]+bit|remux|uncensored)\b.*|[0-9a-f]{8}|(19|20)[0-9]{2})$"""
    )
    private val BRACKET = Regex("""[\[(]([^\])]*)[\])]""")
    // "Season 2", "Season 1 Part 2", "Season 3 - Imperial Rise of the Tides", "Overseer Season 4", "2nd Season".
    private val SEASON_DIR = Regex("""(?i)^(season|series|s|part)[ ._-]*[0-9]+\b.*$|^[0-9]+(st|nd|rd|th) season$|^.+ season [0-9]+$""")
    private val SIDE_DIR = Regex(
        """(?i)^(specials?|sps?|extras?|bonus|ova|ovas|oads?|nc|nc ?op ?ed|ncoped|creditless|menus?|trailers?|pvs?|cms?|movies?|films?|""" +
            """soundtracks?|ost|recaps?|.*\b(openings?|endings?|non-?credit|promotional|specials?|ovas?|movies?)\b.*)$"""
    )
    private val SEASON_MARK = Regex("""(?i)^(s ?[0-9]+|season [0-9]+|[0-9]+(st|nd|rd|th) season|part [0-9]+|[ivx]+)$""")
    private val SEASON_TITLE = Regex("""(?i)^(season|part|series) [0-9]+\b.*""")

    /**
     * "[Kiln-Studio] Faro Zero [CM01 30sec. ver.][Ma10p_1080p].mkv" -> "Faro Zero CM01 30sec. ver."
     * Drops a leading release-group tag and technical tags; keeps bracketed words that name the video.
     */
    fun cleanName(fileName: String): String {
        var s = fileName.substringBeforeLast('.', fileName)
        if (!s.contains(' ')) s = s.replace('.', ' ')
        s = s.replace('_', ' ')
        var first = true
        s = BRACKET.replace(s) { m ->
            val inner = m.groupValues[1].trim().replace('_', ' ')
            val atStart = first && s.substring(0, m.range.first).isBlank()
            first = false
            if (atStart || inner.isEmpty() || TECH.matches(inner)) " " else " $inner "
        }
        return s.replace(Regex("""\s+"""), " ").trim().trim('-', ' ').trim()
    }

    /** From the name first, then the folders it sits in (deepest first; the picked folder itself doesn't count). */
    fun kindOf(cleanName: String, dirs: List<String>): Kind? {
        if (EXTRA.containsMatchIn(cleanName)) return Kind.EXTRA
        if (FILM.containsMatchIn(cleanName)) return Kind.FILM
        if (SPECIAL.containsMatchIn(cleanName)) return Kind.SPECIAL
        for (d in dirs.drop(1).asReversed()) {
            if (!SIDE_DIR.matches(d)) continue
            return when {
                EXTRA.containsMatchIn(d) -> Kind.EXTRA
                FILM.containsMatchIn(d) -> Kind.FILM
                SPECIAL.containsMatchIn(d) -> Kind.SPECIAL
                else -> Kind.EXTRA
            }
        }
        return null
    }

    /**
     * Only for a video with no episode number whose name and folders say nothing: over an hour is a film,
     * under five minutes an extra, anything between a special. Null when the length isn't known.
     */
    fun kindByLength(durMs: Long?): Kind? = when {
        durMs == null || durMs <= 0 -> null
        durMs > 60 * 60_000L -> Kind.FILM
        durMs < 5 * 60_000L -> Kind.EXTRA
        else -> Kind.SPECIAL
    }

    /** Lowercase words only, for comparing names. */
    fun words(s: String): String =
        EpisodeKeys.lower(Normalizer.normalize(s, Normalizer.Form.NFC)).replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()

    /** "(2011) Faro Zero" -> "Faro Zero", "[Reel Time] Strike the Tide II" -> "Strike the Tide II". */
    // Where release details start in a folder name: "1080p", "Dual Audio", "BDRip", "x265-LANTERN".
    private val RELEASE_DETAIL = Regex("""(?i)\b([0-9]{3,4}p|ma10p|hi10p|x26[45]|h\.?26[45]|hevc|avc|aac|flac|ac3|opus|dts|bdrip|blu-?ray|web(-?dl|rip)?|dual[- ]audio|multi[- ]?subs?|10[- ]?bits?|[0-9]+bit|remux)\b""")
    private val SEASON_CODE = Regex("""(?i)\bS([0-9]{1,2})(?:\s*P(?:art)?\s*([0-9]{1,2}))?\b""")
    private val SPECIALS_TOO = Regex("""(?i)\s*[+-]\s*SP\b""")
    private val FROM_SEASON = Regex("""(?i)\bSeason\s+[0-9]+.*$""")

    /**
     * A season or series tab named after its folder: "47 S01P01+SP 1080p Dual Audio BDRip x265-LANTERN" reads
     * "Season 1 Part 1". Release details go, season codes are spelled out, and a season inside the show is named
     * by the season alone. Other names ("Faro Zero", "Season 1 - The Animation") only get [cleanFolder].
     */
    fun sectionName(folder: String): String {
        var s = cleanFolder(folder)
        RELEASE_DETAIL.find(s)?.let { if (s.substring(0, it.range.first).isNotBlank()) s = s.substring(0, it.range.first) }
        s = SPECIALS_TOO.replace(s, " ")
        s = SEASON_CODE.replace(s) { m ->
            "Season ${m.groupValues[1].toInt()}" + (m.groupValues[2].takeIf { it.isNotEmpty() }?.let { " Part ${it.toInt()}" } ?: "")
        }
        FROM_SEASON.find(s)?.let { if (it.range.first > 0) s = it.value }
        s = s.replace(Regex("""\s+"""), " ").trim().trim('-', ' ').trim()
        return s.ifBlank { cleanFolder(folder) }
    }

    fun cleanFolder(name: String): String {
        val s = BRACKET.replace(name.replace('_', ' ')) { m ->
            val inner = m.groupValues[1].trim()
            if (inner.isEmpty() || TECH.matches(inner) || m.range.first == 0) " " else m.value
        }
        return s.replace(Regex("""\s+"""), " ").trim().trim('-', ' ').trim()
    }

    private typealias Row = Library.EpisodeRow

    /**
     * Shows as the lists show them. A show folder holds the show: what's inside it joins, whatever the
     * files call themselves (a franchise folder holding several series, arcs, "Season 1 Part 2"), as
     * long as the folder's name goes with at least one show in it. Seasons and series become sections;
     * openings, menus and trailers go to extras; OVAs, movies and season 0 to specials.
     */
    fun arrange(rows: List<Library.EpisodeRow>, placements: Map<String, Placement> = emptyMap()): List<Library.Show> {
        val episodic = rows.filter { it.label.season >= 0 && placements[it.entry.relPath] == null }
        val loose = rows - episodic.toSet()

        // 1. Episodes, by the show name in their key.
        val buckets = linkedMapOf<String, Bucket>()
        for (r in episodic) buckets.getOrPut(r.label.group) { Bucket(r.label.group) }.eps += r
        for (b in buckets.values) {
            val dirs = b.eps.map { dirOf(it.entry.relPath) }
            b.home = homeOf(dirs)
            b.dir = commonOf(dirs)
            shelfOf(b)
        }

        // 2. Same show folder, one show. Then a folder that goes with its show takes in the shows inside it.
        val groups = mutableListOf<Group>()
        for (b in buckets.values) {
            val g = b.shelf?.let { s -> groups.firstOrNull { it.shelf == s } } ?: Group(b.shelf).also { groups += it }
            g.buckets += b
            g.absorbs = g.absorbs || b.related
        }
        for (g in groups.sortedByDescending { it.shelf?.count { c -> c == '/' } ?: -1 }) {
            val s = g.shelf ?: continue
            val into = groups.filter { it !== g && it.absorbs && it.shelf != null && s.startsWith(it.shelf + "/") }
                .maxByOrNull { it.shelf!!.length } ?: continue
            into.buckets += g.buckets
            g.buckets.clear()
        }
        // History of episodes that aren't on this device: with the show whose folder carries its name.
        for (g in groups.filter { it.shelf == null && it.buckets.all { b -> b.dir == null } }) {
            val names = g.buckets.map { words(it.title) }
            val into = groups.firstOrNull { o ->
                o !== g && o.shelf != null && (names.any { n -> startsWithWords(n, words(cleanFolder(o.shelf.substringAfterLast('/')))) } ||
                    o.buckets.any { b -> words(b.title) in names })
            } ?: continue
            into.buckets += g.buckets
            g.buckets.clear()
        }
        groups.removeAll { it.buckets.isEmpty() }
        for (g in groups) settle(g)

        // 3. Everything else: the user's choice, then the folder, then the name, then its own folder.
        val other = mutableListOf<Row>()
        for (r in loose) {
            val dirs = r.entry.relPath.split('/').dropLast(1)
            val clean = cleanName(r.entry.name)
            val p = placements[r.entry.relPath]
            var target: Group? = null
            var by = By.NONE
            if (p != null) {
                if (p.show != null) {
                    target = groups.firstOrNull { words(it.title) == words(p.show) }
                        ?: Group(null).also { it.title = p.show; groups += it }
                }
                by = By.OVERRIDE
            } else {
                val dir = dirs.joinToString("/")
                target = groups.filter { g -> g.place?.let { h -> dir == h || dir.startsWith("$h/") } == true }
                    .maxByOrNull { it.place!!.length }
                if (target != null) by = By.FOLDER
                if (target == null) {
                    val w = words(clean)
                    target = groups.filter { g -> g.names().any { startsWithWords(w, words(it)) } }
                        .maxByOrNull { it.title.length }
                    if (target != null) by = By.NAME
                }
                // Specials and extras with no show of their own in the library: their folder is the show.
                if (target == null && dirs.size >= 2 && kindOf(clean, dirs) != null) {
                    val folder = dirs.lastOrNull { !SIDE_DIR.matches(it) && !SEASON_DIR.matches(it) }
                    if (folder != null && folder != dirs.first()) {
                        val title = cleanName(folder)
                        target = groups.firstOrNull { words(it.title) == words(title) }
                            ?: Group(null).also { it.title = title; groups += it }
                        by = By.OWN_FOLDER
                    }
                }
            }
            val kind = p?.kind ?: when {
                r.label.season == 0 -> Kind.SPECIAL
                target == null -> Kind.OTHER
                else -> kindOf(clean, dirs) ?: kindByLength(r.entry.durMs) ?: Kind.SPECIAL
            }
            val title = when {
                r.label.season >= 0 -> r.label.item
                target != null -> withoutShow(clean, target.names())
                else -> clean.ifEmpty { r.label.item }
            }
            val row = r.copy(kind = if (target == null) Kind.OTHER else kind, title = title, by = by)
            if (target == null) other += row else target.loose += row
        }

        val shows = groups.filter { it.main.isNotEmpty() || it.side.isNotEmpty() || it.loose.isNotEmpty() }.map { g ->
            val zero = g.main.flatMap { b -> b.eps.filter { it.label.season == 0 }.map { it.copy(kind = Kind.SPECIAL, title = sideTitle(it, g, b.title)) } }
            val sideRows = g.side.flatMap { b -> b.eps.map { r -> r.copy(kind = b.kind!!, title = sideTitle(r, g)) } }
            val episodes = sections(g)
            // Films stay in the specials list (neither counts), told apart by their kind.
            val side = (zero + sideRows + g.loose).filter { it.kind == Kind.SPECIAL || it.kind == Kind.FILM }
            val specials = placeSides(g, episodes, side).sortedWith(natural)
            val extras = (sideRows.filter { it.kind == Kind.EXTRA } + g.loose.filter { it.kind == Kind.EXTRA }).sortedWith(natural)
            Library.Show(g.title, episodes, specials, extras, artTitle = g.artTitle ?: g.title)
        }.sortedBy { it.title.lowercase() }

        // Loose videos keep the old place at the bottom, as the "episodes" of Other videos.
        return if (other.isEmpty()) shows else shows + Library.Show(EpisodeLabel.OTHER_GROUP, other.sortedWith(natural))
    }

    /**
     * Specials and films under the tab of the series whose folder they're in, and a folder below the show that
     * holds only films as a tab of its own. Anything else keeps section "" (the show's general Specials or Films).
     * A placed row's name loses its tab's name ("Faro stay night Heaven's Edge I" under "Faro Stay Night").
     */
    private fun placeSides(g: Group, episodes: List<Row>, side: List<Row>): List<Row> {
        val shelf = g.shelf ?: return side
        fun subOf(r: Row): String? = dirOf(r.entry.relPath).takeIf { it.startsWith("$shelf/") }?.removePrefix("$shelf/")?.substringBefore('/')
        // Which folder each series tab comes from, as the episodes name it.
        val bySub = HashMap<String, String>()
        for (e in episodes) {
            if (e.section.isEmpty()) continue
            val sub = subOf(e) ?: continue
            bySub.putIfAbsent(sub, seriesOf(e.section) ?: e.section)
        }
        val filmFolders = side.groupBy(::subOf).filter { (sub, rows) ->
            sub != null && sub !in bySub && !SIDE_DIR.matches(sub) && !SEASON_DIR.matches(sub) && rows.all { it.kind == Kind.FILM }
        }.keys
        return side.map { r ->
            val sub = subOf(r)
            val tab = when {
                sub == null -> ""
                sub in bySub -> bySub.getValue(sub)
                sub in filmFolders -> sectionName(sub)
                else -> ""
            }
            if (tab.isEmpty()) r else r.copy(section = tab, title = trimTab(r, tab))
        }
    }

    private fun trimTab(r: Row, tab: String): String {
        val clean = cleanName(r.entry.name)
        var t = withoutShow(clean, listOf(tab, tab.substringBefore(" - ")).distinct())
        // The tab already says whose it is: "the Movie - Moonrise" and "S00E01 - Prologue" lose their lead-in.
        val tidy = SIDE_LEAD_IN.replace(t, "")
        if (tidy.isNotEmpty()) t = tidy
        return if (t != clean && t.isNotEmpty()) t else r.title
    }

    private val SIDE_LEAD_IN = Regex("""(?i)^(?:(?:the\s+)?(?:movie|film)|s[0-9]{1,2}e[0-9]{1,3})\s*[-:]\s*""")

    /**
     * The tab a special or film is listed under: the last tab of its series, its own film tab, or "" for the
     * show's general Specials and Films. Both apps' show pages use this.
     */
    fun sideTab(show: Library.Show, row: Library.EpisodeRow): String {
        if (row.section.isEmpty()) return ""
        return show.episodes.map { it.section }.distinct().lastOrNull { it == row.section || seriesOf(it) == row.section } ?: row.section
    }

    /** Episodes under one show name: [home] above season folders, [dir] where they all sit, [shelf] the show's folder. */
    private class Bucket(val title: String) {
        val eps = mutableListOf<Row>()
        var home: String? = null
        var dir: String? = null
        var shelf: String? = null
        /** The shelf folder's name goes with this show's name (or the show is only "Season 1 Part 2"). */
        var related = false
        var kind: Kind? = null
    }

    private class Group(val shelf: String?) {
        val buckets = mutableListOf<Bucket>()
        var absorbs = false
        var title = ""
        var artTitle: String? = null
        val main = mutableListOf<Bucket>()
        val side = mutableListOf<Bucket>()
        val loose = mutableListOf<Row>()
        /** Where a loose video's folder places it in this show. */
        val place: String?
            get() = shelf?.takeIf { absorbs } ?: buckets.singleOrNull()?.home?.takeIf { h -> goesWith(h.substringAfterLast('/'), title) }
        fun names(): List<String> = buckets.map { it.title } + title
    }

    /** The highest folder above a show whose name goes with it; else where its episodes are. */
    private fun shelfOf(b: Bucket) {
        val home = b.home ?: return
        val segs = home.split('/')
        for (depth in 2..segs.size) {
            if (goesWith(segs[depth - 1], b.title)) {
                b.shelf = segs.take(depth).joinToString("/")
                b.related = true
                return
            }
        }
        b.shelf = home
        b.related = SEASON_TITLE.matches(words(b.title))
    }

    /** "Faro" goes with "Faro Zero", "The Seven Quiet Bells" with itself; "Anime" goes with nothing. */
    private fun goesWith(folder: String, title: String): Boolean {
        val f = words(cleanFolder(folder)).removePrefix("the ").substringBefore(' ')
        val t = words(title).removePrefix("the ").substringBefore(' ')
        return f.isNotEmpty() && f == t
    }

    /** Which buckets are the show and which are its specials or extras; the show's name and art name. */
    private fun settle(g: Group) {
        val shelf = g.shelf
        for (b in g.buckets) {
            val d = b.dir
            val below = if (shelf != null && d != null && d.startsWith("$shelf/")) d.removePrefix("$shelf/").split('/') else emptyList()
            b.kind = if (g.buckets.size > 1) kindOf(b.title, listOf("") + below) else null
        }
        g.main += g.buckets.filter { it.kind == null }
        g.side += g.buckets.filter { it.kind != null }
        if (g.main.isEmpty()) {
            g.main += g.side
            g.side.clear()
            g.main.forEach { it.kind = null }
        }
        val folder = shelf?.substringAfterLast('/')?.let(::cleanFolder)
        g.title = if (g.main.size == 1 || folder == null) g.main.minByOrNull { it.title.length }!!.title
        else {
            // The folder's name, or a show's own shorter name when the folder adds to it ("Code Lantern - Kaze no Rowan").
            val fw = words(folder)
            g.main.map { it.title }.filter { startsWithWords(fw, words(it)) && words(it).length < fw.length }.minByOrNull { it.length } ?: folder
        }
        val first = sectionsOf(g).firstOrNull()?.bucket
        val same = g.main.firstOrNull { words(it.title) == words(g.title) }
        g.artTitle = when {
            same != null -> same.title
            // "High School QxR S1" in a High School QxR folder: the show's own name finds its art.
            first != null && SEASON_MARK.matches(words(withoutShow(first.title, listOf(g.title)))) -> g.title
            first != null && !SEASON_TITLE.matches(words(first.title)) -> first.title
            else -> g.title
        }
    }

    /** Each main bucket with its section name and sort key, in show order: seasons first, then by folder name. */
    private class Sec(val bucket: Bucket, val name: String, val sortKey: String, val inFolder: Boolean)

    private fun sectionsOf(g: Group): List<Sec> {
        val shelf = g.shelf
        return g.main.map { b ->
            val d = b.dir
            val sub = if (shelf != null && d != null && d.startsWith("$shelf/")) d.removePrefix("$shelf/").substringBefore('/') else null
            if (sub != null) Sec(b, sectionName(sub), sub, true) else Sec(b, b.title, b.title, false)
        }.sortedWith(
            compareBy<Sec> { if (SEASON_TITLE.matches(words(it.name))) 0 else 1 }
                .thenComparator { a, c -> naturalCompare(a.sortKey, c.sortKey) }
        )
    }

    private fun sections(g: Group): List<Row> {
        val list = sectionsOf(g)
        val many = list.size > 1
        return list.flatMap { sec ->
            val b = sec.bucket
            val sub = sec.inFolder
            val eps = b.eps.filter { it.label.season != 0 }
                .sortedWith(compareBy({ it.label.season }, { it.label.episode }, { it.label.item.lowercase() }))
            val seasons = eps.map { it.label.season }.distinct().size
            // One season over several folders ("Season 1 Part 1", "Season 1 Part 2"): the folders are the sections.
            val d = b.dir
            fun folderOf(r: Row) = if (d == null) null else dirOf(r.entry.relPath).removePrefix(d).trimStart('/').substringBefore('/').ifEmpty { null }
            val byFolder = seasons == 1 && d != null && eps.mapNotNull(::folderOf).distinct().size > 1
            eps.map { r ->
                val section = when {
                    byFolder -> folderOf(r)?.let(::sectionName) ?: sec.name
                    sub && seasons > 1 -> "${sec.name} · Season ${r.label.season}"
                    sub && many -> sec.name
                    seasons > 1 -> "Season ${r.label.season}"
                    many -> withoutShow(b.title, listOf(g.title)).let { if (words(it) == words(b.title) || words(it) == words(g.title)) "Season ${r.label.season}" else it }
                    else -> ""
                }
                r.copy(section = section)
            }
        }
    }

    /**
     * The series a section belongs to, when it's named after one ("Faro Zero", "Faro Zero · Season 2" -> "Faro Zero");
     * null for plain seasons ("Season 2", "Season 1 Part 2") and the unnamed section.
     */
    fun seriesOf(section: String): String? {
        val name = section.substringBefore(" · ").trim()
        return name.takeIf { it.isNotEmpty() && !SEASON_TITLE.matches(words(it)) }
    }

    /** Where a section's picture comes from: a show name and which season of it (1 = the show's own). */
    data class ArtRef(val name: String, val season: Int)

    /**
     * A picture per section. A series with its own name ("Unending Glass Towers", "Revival of the
     * Commandments") is looked up by that name; numbered seasons ("Season 2", "S3", "II", "Part 2")
     * count along from the show's own entry, so the picture is that show's and not a namesake's.
     */
    fun sectionArt(show: Library.Show): Map<String, ArtRef> {
        val out = linkedMapOf<String, ArtRef>()
        var n = 0
        for ((section, rows) in show.episodes.groupBy { it.section }) {
            if (section.isEmpty()) continue
            val bucket = rows.first().label.group
            val rest = words(withoutShow(bucket, listOf(show.title, show.artTitle)))
            val ownName = words(bucket) != words(show.artTitle) && !SEASON_MARK.matches(rest) && !SEASON_TITLE.matches(words(bucket))
            n++
            out[section] = if (ownName) ArtRef(bucket, 1) else ArtRef(show.artTitle, numberIn(words(section)) ?: numberIn(rest) ?: n)
        }
        return out
    }

    // At most four digits, as on the PC: a longer run would overflow toInt().
    private val NUMBERED = Regex("""^(?:season ([0-9]{1,4})|s ?([0-9]{1,4})|([0-9]{1,4})(?:st|nd|rd|th) season|([ivx]+))$""")
    private val ROMAN = listOf("i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x")

    /** "season 4" / "s4" / "2nd season" / "iii" -> the number; "part 2" and anything else: null (count along). */
    private fun numberIn(words: String): Int? {
        val m = NUMBERED.matchEntire(words) ?: return null
        for (g in 1..3) m.groups[g]?.let { return it.value.toInt() }
        return ROMAN.indexOf(m.groups[4]?.value).takeIf { it >= 0 }?.plus(1)
    }

    /** "High School QxR S1 - OVA 1" in High School QxR -> "S1 - OVA 1"; a season 0 file loses its own series' name. */
    private fun sideTitle(r: Row, g: Group, own: String? = null): String {
        val clean = cleanName(r.entry.name)
        val t = withoutShow(clean, listOfNotNull(own, g.title)).let { if (it != clean) it else withoutShow(clean, g.main.map { b -> b.title }) }
        return t.ifEmpty { r.label.item }
    }

    private fun startsWithWords(text: String, prefix: String) =
        prefix.isNotEmpty() && (text == prefix || text.startsWith("$prefix "))

    /** "Owaru No Kishi Special - 01-04" under Owaru No Kishi -> "Special - 01-04". */
    private fun withoutShow(clean: String, names: Collection<String>): String {
        val tokens = clean.split(' ')
        for (n in names.sortedByDescending { it.length }) {
            val want = words(n).split(' ')
            if (tokens.size <= want.size) continue
            val head = tokens.take(want.size).map { words(it) }
            if (head == want) {
                val rest = tokens.drop(want.size).joinToString(" ").trim().trimStart('-', ':', '–', ' ').trim()
                if (rest.isNotEmpty()) return rest
            }
        }
        return clean
    }

    private fun dirOf(path: String) = path.substringBeforeLast('/', "")

    /** The deepest folder all of [dirs] share. */
    private fun commonOf(dirs: List<String>): String? {
        if (dirs.isEmpty()) return null
        var common = dirs.first().split('/')
        for (d in dirs.drop(1)) {
            val p = d.split('/')
            var i = 0
            while (i < common.size && i < p.size && common[i] == p[i]) i++
            common = common.take(i)
        }
        return common.joinToString("/")
    }

    /**
     * Deepest folder holding all of a show's episodes, above "Season 2"-style folders. Null when
     * that's only the picked folder itself (shared by everything in it).
     */
    private fun homeOf(dirs: List<String>): String? {
        var common = commonOf(dirs)?.split('/') ?: return null
        while (common.isNotEmpty() && (SEASON_DIR.matches(common.last()) || SIDE_DIR.matches(common.last()))) common = common.dropLast(1)
        return if (common.size >= 2) common.joinToString("/") else null
    }

    /** "Special 2" before "Special 10". */
    private val natural = Comparator<Library.EpisodeRow> { a, b -> naturalCompare(a.title, b.title) }

    private fun naturalCompare(a: String, b: String): Int {
        val ra = Regex("""[0-9]+|[^0-9]+""").findAll(a.lowercase()).map { it.value }.toList()
        val rb = Regex("""[0-9]+|[^0-9]+""").findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(ra.size, rb.size)) {
            val x = ra[i]; val y = rb[i]
            val c = if (x[0].isDigit() && y[0].isDigit()) x.trimStart('0').padStart(20, '0').compareTo(y.trimStart('0').padStart(20, '0')) else x.compareTo(y)
            if (c != 0) return c
        }
        return ra.size - rb.size
    }
}
