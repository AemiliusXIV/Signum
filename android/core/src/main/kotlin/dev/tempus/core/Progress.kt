package dev.tempus.core

/** Merging, file naming and compaction. Storage-agnostic so the app can feed it SAF reads. */
object Progress {
    private val FILE_NAME = Regex("""^progress-([a-z0-9-]+)\.jsonl$""")
    private val DEVICE_ID = Regex("""^[a-z0-9-]{1,40}$""")

    fun isProgressFile(name: String) = FILE_NAME.matches(name)

    fun fileNameFor(deviceId: String) = "progress-$deviceId.jsonl"

    fun isValidDeviceId(id: String) = DEVICE_ID.matches(id)

    fun suggestDeviceId(name: String): String {
        var s = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        if (s.length > 40) s = s.take(40).trimEnd('-')
        return s.ifEmpty { "device" }
    }

    fun parseLines(text: String): List<ProgressRecord> =
        text.split('\n').mapNotNull { ProgressRecord.tryParse(it.trimEnd('\r')) }

    /** Latest record per key. Input order matters for ties: files sorted, lines in order. */
    fun merge(records: Iterable<ProgressRecord>): Map<String, ProgressRecord> {
        val best = HashMap<String, ProgressRecord>()
        for (r in records) {
            val cur = best[r.key]
            if (cur == null || beats(r, cur)) best[r.key] = r
        }
        return best
    }

    /**
     * (file name, content) pairs from the sync folder; ignores anything that isn't a progress file.
     * A key whose newest line is a "forget" is left out, as if it was never watched.
     */
    fun mergeFiles(
        files: Iterable<Pair<String, String>>,
        includeForgotten: Boolean = false,
        /** This device's own key moves (see [KeyMap]). */
        moves: Map<String, String> = emptyMap(),
    ): Map<String, ProgressRecord> {
        val records = readFiles(files)
        val map = KeyMap(KeyMap.joinsFrom(records), moves)
        val merged = mergeKeyed(records.filterNot(KeyMap::isMeta), map)
        val out = if (includeForgotten) merged else merged.filterValues { !it.forgotten }.toMutableMap()
        return out
    }

    /** Every record from the progress files, in merge order. */
    fun readFiles(files: Iterable<Pair<String, String>>): List<ProgressRecord> =
        files.filter { isProgressFile(it.first) }
            .sortedBy { it.first } // String.compareTo is ordinal, same as desktop
            .flatMap { parseLines(it.second) }

    /** The joins and moves as one [KeyMap], for lists that group by show. */
    fun keyMap(files: Iterable<Pair<String, String>>, moves: Map<String, String> = emptyMap()) =
        KeyMap(KeyMap.joinsFrom(readFiles(files)), moves)

    /**
     * Records under their canonical key, newest wins. The old keys are also kept as lookups
     * pointing at the same record (its `key` is the canonical one), so a tracker asking for
     * the key it derived from a file name still finds it; lists keep `key == record.key` only.
     */
    fun mergeKeyed(records: List<ProgressRecord>, map: KeyMap): MutableMap<String, ProgressRecord> {
        if (map.shows.isEmpty() && map.moves.isEmpty()) return merge(records).toMutableMap()
        val aliases = HashMap<String, String>()
        val rekeyed = records.map { r ->
            // A forget of a moved key is about the old key only (carry-over writes one after copying).
            if (r.forgotten && r.key in map.moves) return@map r
            val c = map.canonical(r.key)
            if (c == r.key) r else r.copy(key = c).also { aliases[r.key] = c }
        }
        val out = merge(rekeyed).toMutableMap()
        for ((from, to) in aliases) out[to]?.let { if (from !in out) out[from] = it }
        for ((from, to) in map.moves) out[map.canonical(to)]?.let { if (from !in out) out[from] = it }
        return out
    }

    /**
     * Spec "Clock guard": a new record lands after the newest one this device has seen for its
     * key ([seen], forget lines included), so a clock running behind can't lose the user's action.
     */
    /**
     * The newest record already in the folder for [record]'s key, for [stampedAfter] (forgets included).
     * Shared choices (favourites, joins, artwork, removals) aren't in the merged episode view: looked up raw.
     */
    fun seenFor(files: Iterable<Pair<String, String>>, record: ProgressRecord, moves: Map<String, String> = emptyMap()): ProgressRecord? =
        if (KeyMap.isMeta(record)) merge(readFiles(files).filter { it.key == record.key })[record.key]
        else mergeFiles(files, includeForgotten = true, moves = moves)[record.key]

    fun stampedAfter(record: ProgressRecord, seen: ProgressRecord?): ProgressRecord =
        if (seen == null || record.ts.isAfter(seen.ts)) record else record.copy(ts = seen.ts.plusMillis(1))

    /** Records stamped more than a day ahead of [now]: a device with its clock set wrong. */
    fun aheadOfClock(records: Collection<ProgressRecord>, now: java.time.Instant): List<ProgressRecord> =
        records.filter { it.ts.isAfter(now.plus(java.time.Duration.ofDays(1))) }

    /** Our own file reduced to its latest line per key, oldest first. */
    fun compact(ownContent: String): String =
        merge(parseLines(ownContent)).values.sortedBy { it.ts }.joinToString("") { it.toJsonLine() + "\n" }

    /**
     * A renamed device's own history under its new name (spec "Renaming a device"). Only ever
     * for our own file, so no other device's records change hands.
     */
    fun renamed(ownContent: String, newId: String): String =
        parseLines(ownContent).joinToString("") { it.copy(device = newId).toJsonLine() + "\n" }

    /** Text to append to our own file, guarding against a torn last line. */
    fun appendText(existing: String, record: ProgressRecord): String {
        val line = record.toJsonLine() + "\n"
        return if (existing.isNotEmpty() && !existing.endsWith('\n')) "\n$line" else line
    }

    private fun beats(challenger: ProgressRecord, current: ProgressRecord): Boolean {
        val byTime = challenger.ts.compareTo(current.ts)
        return if (byTime != 0) byTime > 0 else challenger.device >= current.device
    }
}

/** Watched / resume / write thresholds from spec/FORMAT.md. */
object WatchRules {
    const val MIN_POSITION_MS = 30_000L
    /** Shorter videos (trailers, openings) are only watched or not: no position, no resume. */
    const val SHORT_VIDEO_MS = 5 * 60_000L
    /** Default share of an episode that counts as watched; a per-device setting can change it. */
    const val WATCHED_AT = 0.9

    fun reachedEnd(pos: Long, dur: Long, at: Double = WATCHED_AT) = dur > 0 && pos >= dur * at

    fun watchedAfter(pos: Long, dur: Long, alreadyWatched: Boolean, at: Double = WATCHED_AT) =
        alreadyWatched || reachedEnd(pos, dur, at)

    fun isShort(dur: Long) = dur in 1 until SHORT_VIDEO_MS

    /**
     * Where VLC's own memory of a finished episode sits: around the end. A jump landing anywhere
     * else, right after Signum restarted a finished episode, is the user's (spec "Guard window").
     */
    fun nearEnd(pos: Long, dur: Long, at: Double = WATCHED_AT) = dur > 0 && pos >= dur * (at - 0.1)

    /**
     * Lengths more than 10% apart: likely another cut, or a name that matched the wrong file.
     * A resume from it is offered, not made (spec "Resume rule").
     */
    fun differentCut(syncedDur: Long, playingDur: Long) =
        syncedDur > 0 && playingDur > 0 && kotlin.math.abs(syncedDur - playingDur) > maxOf(syncedDur, playingDur) / 10

    /**
     * Up to the highest watched share a device can be set to: a device set to 95% leaves an episode at 92%
     * in progress, and it should carry on from there everywhere.
     */
    const val RESUME_UP_TO = 0.95

    fun shouldResume(state: ProgressRecord?) =
        state != null && !state.watched && state.pos >= MIN_POSITION_MS && !isShort(state.dur) &&
            (state.dur == 0L || !reachedEnd(state.pos, state.dur, RESUME_UP_TO))

    /** [dur] 0 means unknown, which counts as a normal-length video. */
    fun worthWriting(pos: Long, watched: Boolean, previouslyWatched: Boolean, dur: Long = 0) =
        watched != previouslyWatched || (pos >= MIN_POSITION_MS && !isShort(dur))
}
