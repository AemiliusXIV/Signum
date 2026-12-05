package dev.tempus.core

/**
 * The phone's video files, as found in the folders the user picked. Two jobs:
 * turn a VLC session title back into a real path (so season folders and the
 * movie hash work like on the PC), and feed the Shows screen.
 */
class Library(val entries: List<Entry>) {
    /**
     * [relPath] starts with the picked folder's own name ("Anime/Faro Zero/Season 2/x.mkv"),
     * so a pick of the "Season 2" folder itself still carries its season.
     * [hash] is only filled in for files whose name wasn't an episode name under the old rules.
     */
    /** [durMs]: the video's length, read once and only for videos without an episode number (films vs specials). */
    data class Entry(val relPath: String, val uri: String, val size: Long, val hash: String? = null, val durMs: Long? = null) {
        val name: String get() = relPath.substringAfterLast('/')
        val nameNoExt: String get() = name.substringBeforeLast('.', name)
        val key: String? get() = EpisodeKeys.fromPath(relPath) ?: hash?.let(EpisodeKeys::fromHash)
        /** No episode number in its name: the videos whose length tells a film from a special. */
        val unnumbered: Boolean get() = key.let { it == null || EpisodeLabel.from(it, name).season < 0 }
        /** What the rules before name reader v2 made of it. */
        val legacyKey: String? get() = EpisodeKeys.legacyFromPath(relPath) ?: hash?.let(EpisodeKeys::fromHash)
    }

    /** Old key -> current key for files whose key changed with name reader v2 (spec "Key moves"). */
    val moves: Map<String, String> by lazy {
        entries.mapNotNull { e -> val old = e.legacyKey; val new = e.key; if (old != null && new != null && old != new) old to new else null }.toMap()
    }

    /**
     * [title] is what the list shows (an extra's tidied name); [section] the heading it sits
     * under ("Season 2"); [kind] and [by] say where it was placed and why. Display only.
     */
    data class EpisodeRow(
        val entry: Entry,
        val key: String,
        val label: EpisodeLabel,
        val state: ProgressRecord?,
        val kind: Shelf.Kind = Shelf.Kind.EPISODE,
        val title: String = label.item,
        val section: String = "",
        val by: Shelf.By = Shelf.By.KEY,
    ) {
        val watched get() = state?.watched == true
        val inProgress get() = state != null && !state.watched && state.pos >= WatchRules.MIN_POSITION_MS
    }

    /** [episodes] count for progress; [specials] and [extras] are listed but not counted. */
    data class Show(
        val title: String,
        val episodes: List<EpisodeRow>,
        val specials: List<EpisodeRow> = emptyList(),
        val extras: List<EpisodeRow> = emptyList(),
        /** The name artwork is looked up by: a merged show's own first series ("Faro Zero" for a "Faro" folder). */
        val artTitle: String = title,
        /** 2 and up: that season of [artTitle] (AniList's sequels), for a season's own card. */
        val artSeason: Int = 1,
    ) {
        val watchedCount get() = episodes.count { it.watched }

        /**
         * In a show made of several series (a Faro folder), the one being watched and its episodes, so a card
         * can say "Faro Zero 9 of 27" next to the total. Null for a show of plain seasons.
         */
        val currentSeries: Pair<String, List<EpisodeRow>>?
            get() {
                val bySeries = episodes.groupBy { Shelf.seriesOf(it.section) }
                if (bySeries.keys.count { it != null } < 2) return null
                val at = nextUp ?: episodes.filter { it.state != null }.maxByOrNull { it.state!!.ts } ?: return null
                val name = Shelf.seriesOf(at.section) ?: return null
                return name to bySeries.getValue(name)
            }
        val all get() = episodes + specials + extras

        /**
         * What to watch next: the last episode touched if it's still going, or the one after it if it was
         * finished; else the most recently touched unfinished episode, else the
         * first unwatched one after the last watched, else the first unwatched.
         */
        val nextUp: EpisodeRow?
            get() {
                // Carry on from the last thing watched: still going, that one; finished, the next one after it
                // (so finishing a series in a show with several goes on in that series, not an older half-watched one).
                val last = episodes.filter { it.state != null }.maxByOrNull { it.state!!.ts }
                if (last != null && last.inProgress) return last
                if (last != null && last.watched) episodes.drop(episodes.indexOf(last) + 1).firstOrNull { !it.watched }?.let { return it }
                episodes.filter { it.inProgress }.maxByOrNull { it.state!!.ts }?.let { return it }
                val lastWatched = episodes.indexOfLast { it.watched }
                return episodes.drop(lastWatched + 1).firstOrNull { !it.watched }
                    ?: episodes.firstOrNull { !it.watched }
            }
    }

    private val byName: Map<String, List<Entry>> by lazy {
        val m = HashMap<String, MutableList<Entry>>()
        for (e in entries) {
            m.getOrPut(e.name) { mutableListOf() } += e
            m.getOrPut(e.nameNoExt) { mutableListOf() } += e
        }
        m
    }

    /** Library match for a VLC title, or null when there's none or it's ambiguous. */
    fun resolve(title: String): SessionTracker.Resolved? {
        val hits = byName[title].orEmpty().filter { it.key != null }
        val keys = hits.mapNotNull { it.key }.distinct()
        if (keys.size != 1) return null // nothing, or "Episode 01" in five show folders
        val e = hits.first()
        return SessionTracker.Resolved(keys.single(), e.name, e.hash, e.size)
    }

    fun shows(merged: Map<String, ProgressRecord>, placements: Map<String, Shelf.Placement> = emptyMap(), keys: KeyMap = KeyMap()): List<Show> {
        val rows = entries.mapNotNull { e ->
            val key = e.key?.let(keys::canonical) ?: return@mapNotNull null
            EpisodeRow(e, key, EpisodeLabel.from(key, e.name), merged[key])
        }.distinctBy { it.key } // 720p and 1080p copies of the same episode count once
        return Shelf.arrange(rows, placements)
    }
}
