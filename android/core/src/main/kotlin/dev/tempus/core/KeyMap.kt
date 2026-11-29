package dev.tempus.core

/**
 * Which keys count as the same episode (spec "Joined shows" and "Key moves"). Mirrors desktop's KeyMap.cs.
 *
 * [shows]: "Same show as…" joins, show name -> show name, synced as `same:` records.
 * [moves]: this device's own old key -> current key (name reader v2, or a movie-style `file:` key
 * that now reads as an episode). Local knowledge, never synced: each device knows its own files.
 */
class KeyMap(val shows: Map<String, String> = emptyMap(), val moves: Map<String, String> = emptyMap()) {

    fun canonical(key: String): String {
        val moved = moves[key] ?: key
        val m = SHOW_KEY.matchEntire(moved) ?: return moved
        val show = canonicalShow(m.groupValues[1])
        return if (show == m.groupValues[1]) moved else "show:$show|${m.groupValues[2]}"
    }

    /** Follows joins (A -> B -> C); a loop someone made by hand stops where it started. */
    fun canonicalShow(show: String): String {
        var cur = show
        val seen = HashSet<String>()
        while (seen.add(cur)) cur = shows[cur] ?: return cur
        return show
    }

    /** Every show joined into [show], directly or through another. */
    fun joinedInto(show: String): List<String> = shows.keys.filter { it != show && canonicalShow(it) == show }.sorted()

    companion object {
        const val JOIN_PREFIX = "same:"
        private val SHOW_KEY = Regex("""^show:(.+)\|(s[0-9]+e[0-9]+)$""")

        fun showOf(key: String): String? = SHOW_KEY.matchEntire(key)?.groupValues?.get(1)

        fun isJoin(r: ProgressRecord) = r.key.startsWith(JOIN_PREFIX)

        const val SETTING_PREFIX = "setting:"
        const val ART_PREFIX = "art:"
        const val FAV_PREFIX = "fav:"
        const val GONE_PREFIX = "gone:"

        /** Lines that aren't about an episode (spec "Shared choices"): never listed, never merged as one. */
        fun isMeta(r: ProgressRecord) = isJoin(r) || r.key.startsWith(SETTING_PREFIX) || r.key.startsWith(ART_PREFIX) || r.key.startsWith(FAV_PREFIX) || r.key.startsWith(GONE_PREFIX)

        /** A show starred (or unstarred) on one device, for all of them; [show] is the show's slug. */
        fun favourite(show: String, on: Boolean, device: String, ts: java.time.Instant) =
            ProgressRecord(FAV_PREFIX + show, 0, 0, false, ts, device, name = if (on) "on" else "")

        /** A paired device removed on one device, for all of them; [gone] false = paired again. */
        fun gone(engineId: String, gone: Boolean, device: String, ts: java.time.Instant) =
            ProgressRecord(GONE_PREFIX + engineId, 0, 0, false, ts, device, name = if (gone) "gone" else "")

        /** Engine IDs whose newest `gone:` line says removed. */
        fun goneFrom(records: Iterable<ProgressRecord>): Set<String> =
            Progress.merge(records.filter { it.key.startsWith(GONE_PREFIX) }).values
                .filter { it.name == "gone" }.map { it.key.removePrefix(GONE_PREFIX) }.toSet()

        /** Slug -> starred, from the newest `fav:` line per show. */
        fun favouritesFrom(records: Iterable<ProgressRecord>): Map<String, Boolean> =
            Progress.merge(records.filter { it.key.startsWith(FAV_PREFIX) }).values
                .associate { it.key.removePrefix(FAV_PREFIX) to (it.name == "on") }

        /** A choice for all of the user's devices ("artwork" -> "on"), newest wins. */
        fun setting(name: String, value: String, device: String, ts: java.time.Instant) =
            ProgressRecord(SETTING_PREFIX + name, 0, 0, false, ts, device, name = value)

        /** How a show's artwork is found on every device: "id=anilist:12345", "alias=Faro/Zero", "frame", or "" to clear. */
        fun artChoice(show: String, value: String, device: String, ts: java.time.Instant) =
            ProgressRecord(ART_PREFIX + show, 0, 0, false, ts, device, name = value)

        /** Newest record per shared choice, by name ("artwork"), with who set it and when. */
        fun settingsFrom(records: Iterable<ProgressRecord>): Map<String, ProgressRecord> =
            Progress.merge(records.filter { it.key.startsWith(SETTING_PREFIX) }).mapKeys { it.key.removePrefix(SETTING_PREFIX) }

        /** Newest artwork choice per show; cleared ones left out. */
        fun artChoicesFrom(records: Iterable<ProgressRecord>): Map<String, String> =
            Progress.merge(records.filter { it.key.startsWith(ART_PREFIX) }).values
                .filter { !it.name.isNullOrEmpty() }
                .associate { it.key.removePrefix(ART_PREFIX) to it.name!! }

        /** "Same show as": [show]'s history counts as [target]'s on every device; "" separates them again. */
        fun join(show: String, target: String, device: String, ts: java.time.Instant) =
            ProgressRecord(JOIN_PREFIX + show, 0, 0, false, ts, device, name = target)

        /**
         * Spec "Key moves", shared: what this device appends so the others see a moved key's
         * history under its new key too (they don't have its files, so can't work it out).
         * A show whose name changed gets a join; a `file:` key that became an episode gets its
         * newest record copied under the new key (same time and device, so newest still wins
         * fairly) and the old key forgotten. Nothing when that's already done.
         */
        fun carryOver(records: List<ProgressRecord>, moves: Map<String, String>, device: String, now: java.time.Instant): List<ProgressRecord> {
            val joins = joinsFrom(records)
            val raw = Progress.merge(records.filterNot(::isJoin))
            val known = KeyMap(joins)
            val out = mutableListOf<ProgressRecord>()
            val joined = HashSet<String>()
            for ((old, new) in moves.toSortedMap()) {
                val a = showOf(old)
                val b = showOf(new)
                if (a != null && b != null) {
                    // Any `same:` line for it, a separation included, is the user's say: leave it.
                    val decided = records.any { it.key == JOIN_PREFIX + a }
                    if (a != b && !decided && known.canonicalShow(a) != known.canonicalShow(b) && joined.add(a) &&
                        raw.keys.any { showOf(it) == a }
                    ) out += join(a, b, device, now)
                } else if (old.startsWith("file:") && b != null) {
                    val r = raw[old]?.takeIf { !it.forgotten } ?: continue
                    val there = raw[new]
                    if (there == null || there.ts < r.ts) out += r.copy(key = new)
                    // After the record it retires, even one from a device whose clock runs ahead (spec "Clock guard").
                    out += ProgressRecord.forget(old, device, maxOf(now, r.ts.plusMillis(1)))
                }
            }
            return out
        }

        /** Joins from the newest `same:` record per show. */
        fun joinsFrom(records: Iterable<ProgressRecord>): Map<String, String> =
            Progress.merge(records.filter(::isJoin)).values
                .filter { !it.name.isNullOrEmpty() && !it.forgotten }
                .associate { it.key.removePrefix(JOIN_PREFIX) to it.name!! }
    }
}
