package dev.tempus.core

import java.time.Instant

/**
 * The Android tracker's decisions, kept free of Android so they can be tested on
 * the JVM. Same rules as desktop's PlaybackTracker.cs and spec/FORMAT.md "When to
 * write": resume on open when the synced position differs, save every minute while playing and on
 * pause / switch / close, mark watched at 90%, never save under 30 s.
 *
 * Feed it a [Snapshot] per poll (null when VLC has no active session) and carry
 * out the [Action]s it returns.
 */
class SessionTracker(
    private val deviceId: String,
    /** Merged state for a key across all devices; called once per newly opened item. */
    private val lookup: (String) -> ProgressRecord?,
    /**
     * Title -> identity. The app resolves through its library index first (real path,
     * so season folders and the movie hash work); the default only has the title.
     */
    private val resolve: (String) -> Resolved? = { t -> EpisodeKeys.fromTitle(t)?.let { Resolved(it, t) } },
    private val now: () -> Instant = Instant::now,
    /** Read on every open, so a changed setting applies to the next episode. */
    private val options: () -> Options = { Options() },
    /** Monotonic milliseconds, for intervals. */
    private val clockMs: () -> Long = System::currentTimeMillis,
    /** This device's own newest record for a key: where VLC here would remember stopping. */
    private val ownLookup: (String) -> ProgressRecord? = { null },
    /**
     * About how long this key's video runs (its show's usual episode length), or null when unknown.
     * A playing video far off that isn't this episode: VLC kept something else open under its name.
     */
    private val typicalDurMs: (String) -> Long? = { null },
) {
    /** What VLC is doing. [identity] changes when a different item is loaded. */
    data class Snapshot(
        val identity: String,
        val title: String,
        val playing: Boolean,
        val posMs: Long,
        val durMs: Long,
    )

    enum class ResumeMode { JUMP, ASK, OFF }

    /**
     * [rewindMs]: land a little before the saved spot, to catch the last line again.
     * [watchedAt]: share of the episode that counts as watched on this device.
     */
    data class Options(
        val mode: ResumeMode = ResumeMode.JUMP,
        val rewindMs: Long = 0,
        val watchedAt: Double = WatchRules.WATCHED_AT,
        /** Watched on any device: start from 0:00, even if VLC remembers an older spot. */
        val restartFinished: Boolean = true,
    )

    /** What a title turned out to be. [name] is what gets stored in records. */
    /**
     * [launched]: Signum itself just asked VLC to open this episode (Shows screen), so VLC's title came from us.
     * [loadedDurMs]: the length of what VLC had loaded right before, if anything.
     */
    data class Resolved(
        val key: String, val name: String, val hash: String? = null, val size: Long? = null,
        val launched: Boolean = false, val loadedDurMs: Long? = null,
    )

    sealed interface Action {
        data class Seek(val posMs: Long) : Action
        data class Write(val record: ProgressRecord) : Action
        /**
         * [previousPosMs] is where VLC was before the jump, for an Undo. [restored]: VLC came back from
         * unloading the file (Home, PiP closed, screen locked) at the wrong spot and was put back.
         */
        data class Resumed(
            val label: String, val posMs: Long, val fromDevice: String, val previousPosMs: Long,
            val restored: Boolean = false,
        ) : Action
        data class Log(val message: String) : Action
        /** "Ask first": offer the jump instead of making it. */
        data class Offer(val label: String, val posMs: Long, val fromDevice: String) : Action
        /** VLC carries this episode's name but plays something of a very different length: nothing is saved. */
        data class WrongVideo(val label: String) : Action
    }

    private class Item(var identity: String, val title: String, val id: Resolved, val label: String, val wasWatched: Boolean) {
        val key get() = id.key
        var wroteWatched = wasWatched
        var lastPos = 0L
        var lastDur = 0L
        var lastWrittenPos = -1L
        var wasPlaying = false
        var lastWriteMs = 0L
        var writeAfterMs: Long? = null

        // Resume guard: VLC applies its own remembered spot a few seconds into playback,
        // sometimes after our first look. Until guardUntilMs, one such jump gets undone.
        var resumeTarget: Long? = null
        var resumeFrom = ""
        var guardUntilMs = 0L

        // For records that arrive just after opening (the sync engine was still catching up).
        var openedAtMs = 0L
        var anchorPos = 0L // where we last put (or found) VLC
        var wroteSinceOpen = false
        var watchedAt = WatchRules.WATCHED_AT
        var syncedTs: Instant? = null

        // Where VLC on this device may remember stopping: its own last save, and where it stood at open.
        var vlcMemory: List<Long> = emptyList()

        // VLC unloaded the file (reported ~0:00 while not playing) with the real spot here. When it
        // plays again somewhere else, it's put back; a position chosen while paused is the user's.
        var restoreTo: Long? = null
    }

    private var current: Item? = null
    private var ignoredIdentity: String? = null
    /** The episode VLC last let go of, and when: if it comes back soon, it's the same session. */
    private var parked: Item? = null
    private var parkedAtMs = 0L

    /**
     * What this tracker wrote, per key. A write only reaches the file after [onSnapshot] returns,
     * so an episode reopened in the same poll (VLC reloading it under a new id) would otherwise
     * be judged against the file's older position and get sent back there.
     */
    private val written = HashMap<String, ProgressRecord>()

    /** The user moved VLC on purpose (Undo / Start over): stop guarding the resume. */
    fun cancelResumeGuard() {
        current?.resumeTarget = null
    }

    /**
     * Other devices' files changed. Right after an open, a newer spot from another device
     * may only now have arrived; if the user hasn't moved since, jump there after all.
     */
    fun onRemoteUpdate(autoResume: Boolean = true): List<Action> {
        val cur = current ?: return emptyList()
        val sinceOpen = clockMs() - cur.openedAtMs
        val opts = options()
        if (!autoResume || opts.mode == ResumeMode.OFF || sinceOpen > LATE_ARRIVAL_MS || cur.wroteSinceOpen) return emptyList()
        // Further from our spot than playback alone explains: the user moved, leave it alone.
        if (kotlin.math.abs(cur.lastPos - cur.anchorPos) > sinceOpen + RESUME_TOLERANCE_MS) return emptyList()
        val state = lookup(cur.key)?.takeUnless { it.forgotten } ?: return emptyList()
        if (state.device == deviceId || (cur.syncedTs != null && state.ts <= cur.syncedTs)) return emptyList()
        if (!WatchRules.shouldResume(state) || kotlin.math.abs(cur.lastPos - state.pos) <= RESUME_TOLERANCE_MS) return emptyList()

        cur.syncedTs = state.ts
        val target = (state.pos - opts.rewindMs).coerceAtLeast(0)
        val note = Action.Log("newer spot from ${state.device} arrived just after opening: ${state.pos / 1000}s")
        if (opts.mode == ResumeMode.ASK || WatchRules.differentCut(state.dur, cur.lastDur)) return listOf(note, Action.Offer(cur.label, target, state.device))
        cur.resumeTarget = target
        cur.resumeFrom = state.device
        cur.guardUntilMs = clockMs() + RESUME_GUARD_MS
        val before = cur.lastPos
        cur.lastPos = target
        cur.anchorPos = target
        cur.lastWrittenPos = target
        cur.writeAfterMs = null
        return listOf(note, Action.Seek(target), Action.Resumed(cur.label, target, state.device, before))
    }

    /** Label of what's being tracked, for a status line. */
    val currentLabel: String? get() = current?.label
    val currentPosMs: Long get() = current?.lastPos ?: 0

    fun onSnapshot(s: Snapshot?, autoResume: Boolean = true): List<Action> {
        val out = mutableListOf<Action>()

        if (s == null) {
            // Session gone (stopped, PiP closed, or only the screen locking): the last polled position is the
            // final one for now. Kept a while in case the same episode comes back.
            current?.let {
                out += Action.Log("VLC let go of ${it.label} at ${it.lastPos / 1000}s")
                flush(out)
                parked = it
                parkedAtMs = clockMs()
            }
            current = null
            ignoredIdentity = null
            return out
        }

        // The same episode back after VLC let go of it (screen locked and unlocked), or under a new id: the
        // same session carrying on, not a new open. Opening it again would resume, restart a finished episode
        // or undo a skip, all of it unasked.
        val back = current?.takeIf { it.identity != s.identity && it.title == s.title }
            ?: parked?.takeIf { current == null && it.title == s.title && clockMs() - parkedAtMs <= PARK_MS }
        parked = null
        if (back != null) {
            if (back !== current) out += Action.Log("VLC is back on ${back.label} at ${s.posMs / 1000}s: carrying on")
            back.identity = s.identity
            current = back
        }

        if (current?.identity != s.identity) {
            current?.let { out += Action.Log("VLC switched from \"${it.label}\" (at ${it.lastPos / 1000}s) to \"${s.title}\"") }
            flush(out)
            current = null
            if (s.identity != ignoredIdentity) {
                current = open(s, autoResume, out)
                // `s` predates the seek we may just have sent; start tracking next poll.
                return out
            }
        }

        current?.let { track(it, s, out) }
        return out
    }

    private fun open(s: Snapshot, autoResume: Boolean, out: MutableList<Action>): Item? {
        val id = resolve(s.title)
        if (id == null) {
            ignoredIdentity = s.identity
            out += Action.Log("not an episode name and not in the library, not tracking: \"${s.title}\"")
            return null
        }
        val key = id.key
        val label = EpisodeLabel.from(key, id.name).let { if (it.season >= 0) "${it.group} ${it.item}" else it.item }

        // Asked to open an episode while it still had a film loaded, VLC kept the film but took the
        // episode's name. Half or double the usual length can't be the same video: leave it alone.
        // Only when Signum opened it and VLC still plays something exactly as long as what it had loaded
        // before: VLC's own titles are real, and so is a double-length premiere that VLC did switch to.
        val stuck = id.launched && id.loadedDurMs != null && kotlin.math.abs(s.durMs - id.loadedDurMs) <= 2_000
        val typical = if (stuck) typicalDurMs(key) else null
        if (typical != null && typical > 0 && s.durMs > 0 && (s.durMs > typical * 2 || s.durMs * 2 < typical)) {
            ignoredIdentity = s.identity
            out += Action.Log(
                "\"${s.title}\" runs ${s.durMs / 60_000} min but $key usually runs about ${typical / 60_000}: " +
                    "VLC is most likely still playing something else, so nothing is saved for it",
            )
            out += Action.WrongVideo(label)
            return null
        }

        // A "forget" newer than this tracker's own last write wins: the episode starts from nothing.
        val state = listOfNotNull(lookup(key), written[key]).maxByOrNull { it.ts }?.takeUnless { it.forgotten }
        val item = Item(s.identity, s.title, id, label, state?.watched ?: false).apply {
            lastPos = s.posMs
            lastDur = s.durMs
            wasPlaying = s.playing
            lastWriteMs = clockMs()
            openedAtMs = clockMs()
            anchorPos = s.posMs
            syncedTs = state?.ts
            // Where VLC opened only counts as its memory when it's somewhere in: at 0:00 it remembers nothing,
            // and a skip near the start right after a restart is the user's.
            vlcMemory = listOfNotNull(
                ownLookup(key)?.pos, written[key]?.takeIf { it.device == deviceId }?.pos, s.posMs.takeIf { it > RESUME_TOLERANCE_MS },
            )
        }
        out += Action.Log(
            "opened \"${s.title}\" as $key; synced: " +
                (state?.let { "${it.pos / 1000}s watched=${it.watched} from ${it.device}" } ?: "nothing")
        )

        // Newest synced position wins, even over VLC's own resume, which only knows where
        // this phone stopped (phone -> tablet -> phone must land on the tablet's spot).
        // Within the tolerance means VLC already got it right; leave it be.
        val opts = options()
        item.watchedAt = opts.watchedAt
        if (autoResume && opts.mode != ResumeMode.OFF && opts.restartFinished && state != null && state.watched) {
            // Always 0:00: a hand-marked "watched" keeps whatever position it had, so it can't mean "carry on".
            val target = 0L
            if (kotlin.math.abs(s.posMs - target) > RESUME_TOLERANCE_MS) {
                if (opts.mode == ResumeMode.ASK) {
                    out += Action.Offer(label, target, state.device)
                } else {
                    item.resumeTarget = target
                    item.resumeFrom = state.device
                    item.guardUntilMs = clockMs() + RESUME_GUARD_MS
                    out += Action.Seek(target)
                    out += Action.Resumed(label, target, state.device, s.posMs)
                    item.lastPos = target
                    item.anchorPos = target
                    item.lastWrittenPos = target
                }
            } else if (opts.mode == ResumeMode.JUMP) {
                // Already there, but VLC may still jump to its own memory a moment later.
                item.resumeTarget = target
                item.resumeFrom = state.device
                item.guardUntilMs = clockMs() + RESUME_GUARD_MS
            }
            return item
        }
        if (autoResume && opts.mode != ResumeMode.OFF && WatchRules.shouldResume(state)) {
            val target = (state!!.pos - opts.rewindMs).coerceAtLeast(0)
            val off = kotlin.math.abs(s.posMs - state.pos) > RESUME_TOLERANCE_MS
            val cut = WatchRules.differentCut(state.dur, s.durMs)
            if (cut) out += Action.Log("lengths differ (${state.dur / 1000}s synced, ${s.durMs / 1000}s here): offering, not jumping")
            if (opts.mode == ResumeMode.ASK || cut) {
                if (off) out += Action.Offer(label, target, state.device)
                return item
            }
            item.resumeTarget = target
            item.resumeFrom = state.device
            item.guardUntilMs = clockMs() + RESUME_GUARD_MS
            // With a rewind, VLC already being at the saved spot still means "step back a little".
            if (off || (opts.rewindMs > 0 && s.posMs > target + 1_000)) {
                out += Action.Seek(target)
                out += Action.Resumed(label, target, state.device, s.posMs)
                item.lastPos = target
                item.anchorPos = target
                item.lastWrittenPos = target
            }
        }
        return item
    }

    private fun track(cur: Item, s: Snapshot, out: MutableList<Action>) {
        val now = clockMs()

        val target = cur.resumeTarget
        if (target != null && now >= cur.guardUntilMs) cur.resumeTarget = null
        // VLC's own late jump lands where VLC here stopped last or opened (or, after restarting a finished
        // episode, near the end, where finished episodes stop). A skip anywhere else in those seconds is the user's.
        if (cur.resumeTarget != null && kotlin.math.abs(s.posMs - cur.lastPos) > JUMP_THRESHOLD_MS &&
            !(target == 0L && WatchRules.nearEnd(s.posMs, cur.lastDur, cur.watchedAt)) &&
            cur.vlcMemory.none { kotlin.math.abs(s.posMs - it) <= VLC_MEMORY_TOLERANCE_MS }
        ) cur.resumeTarget = null
        if (target != null && cur.resumeTarget != null && now < cur.guardUntilMs &&
            kotlin.math.abs(s.posMs - cur.lastPos) > JUMP_THRESHOLD_MS &&
            kotlin.math.abs(s.posMs - target) > RESUME_TOLERANCE_MS
        ) {
            // VLC's own resume landed after our first look. Once only, so a deliberate
            // scrub in these seconds is fought at most one time.
            cur.resumeTarget = null
            out += Action.Log("VLC jumped to its own spot ${s.posMs / 1000}s; back to ${target / 1000}s")
            out += Action.Seek(target)
            out += Action.Resumed(cur.label, target, cur.resumeFrom, s.posMs)
            cur.lastPos = target
            cur.anchorPos = target
            cur.lastWrittenPos = target
            cur.writeAfterMs = null
            return
        }

        // After an unload: playing again away from the real spot (from 0:00, or from VLC's own older
        // memory) is VLC's doing, so put it back. A spot picked while still paused is the user's.
        cur.restoreTo?.let { spot ->
            if (!s.playing) {
                if (s.posMs < WatchRules.MIN_POSITION_MS) return // still unloaded
                cur.restoreTo = null
            } else {
                cur.restoreTo = null
                if (kotlin.math.abs(s.posMs - spot) > RESUME_TOLERANCE_MS) {
                    out += Action.Log("VLC came back at ${s.posMs / 1000}s after unloading; back to ${spot / 1000}s")
                    out += Action.Seek(spot)
                    out += Action.Resumed(cur.label, spot, deviceId, s.posMs, restored = true)
                    cur.lastPos = spot
                    cur.anchorPos = spot
                    cur.wasPlaying = true
                    cur.lastWriteMs = now
                    return
                }
            }
        }

        // Leaving the player (Home, closing it) can make VLC report 0:00 before the session ends.
        // That's VLC unloading the file, not the user going back: save the real spot and keep it.
        if (!s.playing && s.posMs < WatchRules.MIN_POSITION_MS && cur.lastPos - s.posMs > JUMP_THRESHOLD_MS) {
            if (cur.wasPlaying || cur.lastPos != cur.lastWrittenPos) {
                out += Action.Log("VLC stopped and reset to ${s.posMs / 1000}s; keeping ${cur.lastPos / 1000}s")
                cur.wasPlaying = false
                write(cur, out)
            }
            if (cur.lastPos >= WatchRules.MIN_POSITION_MS && !WatchRules.isShort(cur.lastDur)) cur.restoreTo = cur.lastPos
            return
        }

        if (kotlin.math.abs(s.posMs - cur.lastPos) > JUMP_THRESHOLD_MS) cur.writeAfterMs = now + SEEK_SETTLE_MS

        val pausedNow = cur.wasPlaying && !s.playing
        if (pausedNow) out += Action.Log("paused at ${s.posMs / 1000}s")
        cur.lastPos = s.posMs
        if (s.durMs > 0) cur.lastDur = s.durMs
        cur.wasPlaying = s.playing

        val due = pausedNow ||
            (!cur.wroteWatched && WatchRules.reachedEnd(cur.lastPos, cur.lastDur, cur.watchedAt)) ||
            (s.playing && now - cur.lastWriteMs >= WRITE_INTERVAL_MS) ||
            (cur.writeAfterMs?.let { now >= it } ?: false)
        if (due) write(cur, out)
    }

    private fun flush(out: MutableList<Action>) {
        val cur = current ?: return
        if (cur.lastPos != cur.lastWrittenPos) write(cur, out)
    }

    private fun write(cur: Item, out: MutableList<Action>) {
        cur.writeAfterMs = null
        cur.lastWriteMs = clockMs()
        if (cur.lastPos == cur.lastWrittenPos) return

        // Marked watched (or not) in Signum while this plays, or on another device: newer than our own last
        // save, so that mark is where this one starts from.
        val mine = written[cur.key]
        lookup(cur.key)?.takeIf { !it.forgotten && (mine == null || it.ts > mine.ts) }?.let { cur.wroteWatched = it.watched }
        // Watched once in this session stays watched: skipping back over the credits doesn't unwatch it.
        val watched = WatchRules.watchedAfter(cur.lastPos, cur.lastDur, cur.wroteWatched, cur.watchedAt)
        if (!WatchRules.worthWriting(cur.lastPos, watched, cur.wroteWatched, cur.lastDur)) return

        out += Action.Write(
            ProgressRecord(cur.key, cur.lastPos, cur.lastDur, watched, now(), deviceId, cur.id.hash, cur.id.size, cur.id.name)
        )
        written[cur.key] = (out.last() as Action.Write).record
        cur.lastWrittenPos = cur.lastPos
        cur.wroteWatched = cur.wroteWatched || watched
        cur.wroteSinceOpen = true
    }

    companion object {
        /** Short, so a phone that kills background apps loses at most this much. */
        const val WRITE_INTERVAL_MS = 30_000L
        const val SEEK_SETTLE_MS = 3_000L
        const val JUMP_THRESHOLD_MS = 15_000L
        const val RESUME_TOLERANCE_MS = 10_000L
        /** How long an episode VLC let go of counts as the same session if it comes back. */
        const val PARK_MS = 30 * 60_000L
        const val RESUME_GUARD_MS = 10_000L
        const val LATE_ARRIVAL_MS = 30_000L
        /** VLC saves its spot when it stops; ours is saved every 30 s, so they can be this far apart. */
        const val VLC_MEMORY_TOLERANCE_MS = 45_000L
    }
}
