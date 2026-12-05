package dev.tempus.core

import dev.tempus.core.SessionTracker.Action
import dev.tempus.core.SessionTracker.Snapshot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class SessionTrackerTests {
    private val key = "show:faro-zero|s01e09"
    private val dur = 1_576_785L
    private var clock = 0L
    private val synced = mutableMapOf<String, ProgressRecord>()
    private var own: ProgressRecord? = null
    private val tracker = SessionTracker(
        "phone-a", lookup = { synced[it] }, now = { Instant.ofEpochMilli(1_700_000_000_000 + clock) }, clockMs = { clock },
        ownLookup = { own },
    )

    private fun snap(pos: Long, playing: Boolean = true, title: String = "Faro Zero - E09", id: String = "723") =
        Snapshot(id, title, playing, pos, dur)

    /** Advance the clock, feed a snapshot, return actions. */
    private fun at(ms: Long, s: Snapshot?, autoResume: Boolean = true): List<Action> {
        clock = ms
        return tracker.onSnapshot(s, autoResume)
    }

    private fun writes(actions: List<Action>) = actions.filterIsInstance<Action.Write>().map { it.record }

    private fun remote(pos: Long, watched: Boolean = false) {
        synced[key] = ProgressRecord(key, pos, dur, watched, Instant.ofEpochMilli(1_600_000_000_000), "pc")
    }

    @Test
    fun titleKeysWithAndWithoutExtension() {
        assertEquals(key, EpisodeKeys.fromTitle("Faro Zero - E09"))
        assertEquals(key, EpisodeKeys.fromTitle("Faro Zero - E09.mkv"))
        assertEquals("show:show-name|s01e01", EpisodeKeys.fromTitle("Show.Name.S01E01"))
        assertEquals(null, EpisodeKeys.fromTitle("Inception"))
        assertEquals("show:a-b|s01e02", EpisodeKeys.fromTitle("A/B S01E02"))
    }

    @Test
    fun resumesFromAnotherDeviceOnFreshOpen() {
        remote(1_200_000)
        val actions = at(0, snap(2_000))
        assertTrue(Action.Seek(1_200_000) in actions)
        assertTrue(actions.any { it is Action.Resumed && it.fromDevice == "pc" && it.previousPosMs == 2_000L })
        // Next poll after the seek must not count as a jump that triggers a save.
        assertTrue(writes(at(2_000, snap(1_202_000))).isEmpty())
    }

    @Test
    fun newerPositionFromAnotherDeviceBeatsVlcsOwnResume() {
        // Phone -> tablet -> phone: VLC on the phone resumes its own stale 5:00, the tablet got to 20:00.
        remote(1_200_000)
        assertTrue(Action.Seek(1_200_000) in at(0, snap(300_000)))
    }

    @Test
    fun leavesVlcAloneWhenItAlreadyMatches() {
        remote(1_200_000)
        assertFalse(at(0, snap(1_195_000)).any { it is Action.Seek })
    }

    @Test
    fun lateVlcResumeIsUndoneOnce() {
        // Opened from the Shows tab: VLC starts at our position, then applies its own memory: where this
        // device last stopped, which is in this device's own history.
        remote(380_000)
        own = ProgressRecord(key, 1_008_000, dur, false, Instant.ofEpochMilli(1_500_000_000_000), "phone-a")
        assertTrue(at(0, snap(381_000)).none { it is Action.Seek })
        assertTrue(writes(at(2_000, snap(383_000))).isEmpty())
        val fix = at(4_000, snap(1_008_000))
        assertTrue(Action.Seek(380_000) in fix)
        assertTrue(fix.any { it is Action.Resumed && it.previousPosMs == 1_008_000L })
        assertTrue(writes(fix).isEmpty())
        // A second jump inside the window is the user's; leave it.
        assertTrue(at(6_000, snap(900_000)).none { it is Action.Seek })
    }

    @Test
    fun aSkipRightAfterRestartingAFinishedEpisodeIsTheUsers() {
        remote(1_500_000, watched = true)
        assertTrue(Action.Seek(0) in at(0, snap(1_500_000)))
        at(2_000, snap(1_000))
        // The user skips to 8:20 within the guard's seconds: not VLC's memory (that's near the end).
        assertTrue(at(4_000, snap(500_000)).none { it is Action.Seek })
        assertTrue(at(6_000, snap(502_000)).none { it is Action.Seek })
    }

    @Test
    fun vlcJumpingToTheEndAfterARestartIsStillUndone() {
        remote(1_500_000, watched = true)
        at(0, snap(1_500_000))
        at(2_000, snap(1_000))
        assertTrue(Action.Seek(0) in at(4_000, snap(1_480_000)))
    }

    @Test
    fun comingBackFromAnUnloadAtZeroIsPutBack() {
        // Home with VLC set to stop in the background: paused 0:00, then back from the start.
        at(0, snap(600_000))
        at(2_000, snap(602_000))
        assertEquals(listOf(602_000L), writes(at(4_000, snap(0, playing = false))).map { it.pos })
        assertTrue(at(30_000, snap(0, playing = false)).none { it is Action.Seek }) // still away
        val back = at(40_000, snap(1_000))
        assertTrue(Action.Seek(602_000) in back)
        assertTrue(back.any { it is Action.Resumed && it.restored && it.previousPosMs == 1_000L })
        // And carries on from there, no write of the 0:00 moment.
        assertTrue(writes(at(42_000, snap(604_000))).isEmpty())
    }

    @Test
    fun aSpotPickedWhilePausedAfterAnUnloadIsTheUsers() {
        at(0, snap(600_000))
        at(2_000, snap(602_000))
        at(4_000, snap(0, playing = false))
        at(6_000, snap(300_000, playing = false)) // the user scrubbed to 5:00
        assertTrue(at(8_000, snap(302_000)).none { it is Action.Seek })
    }

    @Test
    fun reopenedUnderANewIdJudgesAgainstWhatWasJustWritten() {
        remote(100_000) // the file still says 1:40 (from the PC, an hour ago)
        at(0, snap(100_000))
        at(2_000, snap(700_000)) // watched on to 11:40 (a scrub)
        at(6_000, snap(704_000))
        // VLC reloads the same file under another id, still at 11:44: no jump back to 1:40.
        val re = at(8_000, Snapshot("other-id", "Faro Zero - E09", true, 706_000, dur))
        assertTrue(re.none { it is Action.Seek }, re.toString())
    }

    @Test
    fun differentLengthOffersInsteadOfJumping() {
        remote(1_200_000)
        // Same name, but this copy is 20 minutes: another cut, or the wrong file.
        val actions = at(0, Snapshot("723", "Faro Zero - E09", true, 2_000, 1_200_000))
        assertTrue(actions.none { it is Action.Seek })
        assertTrue(actions.any { it is Action.Offer && it.posMs == 1_200_000L })
    }

    @Test
    fun stopResetToZeroKeepsTheRealSpot() {
        // Home from the player: VLC unloads and shows paused 0:00 before the session goes.
        at(0, snap(600_000))
        at(2_000, snap(602_000))
        val stop = at(4_000, snap(0, playing = false))
        assertEquals(listOf(602_000L), writes(stop).map { it.pos })
        assertTrue(writes(at(6_000, snap(0, playing = false))).isEmpty())
        assertTrue(writes(at(8_000, null)).isEmpty())
    }

    @Test
    fun noGuardAfterTheWindow() {
        remote(380_000)
        at(0, snap(381_000))
        at(5_000, snap(386_000))
        assertTrue(at(12_000, snap(1_008_000)).none { it is Action.Seek })
    }

    @Test
    fun undoCancelsTheGuard() {
        remote(1_080_000)
        assertTrue(Action.Seek(1_080_000) in at(0, snap(380_000)))
        tracker.cancelResumeGuard()
        // User tapped Undo: VLC back at 6:20 must not be "corrected" again.
        assertTrue(at(3_000, snap(380_000)).none { it is Action.Seek })
    }

    @Test
    fun noResumeWhenTurnedOff() {
        remote(1_200_000)
        assertFalse(at(0, snap(2_000), autoResume = false).any { it is Action.Seek })
    }

    @Test
    fun noResumeForWatchedEpisode() {
        remote(1_200_000, watched = true)
        assertFalse(at(0, snap(2_000)).any { it is Action.Seek })
    }

    @Test
    fun savesEvery30SecondsWhilePlaying() {
        at(0, snap(100_000))
        assertTrue(writes(at(20_000, snap(120_000))).isEmpty())
        val w = writes(at(30_000, snap(130_000)))
        assertEquals(1, w.size)
        assertEquals(130_000, w[0].pos)
        assertEquals("phone-a", w[0].device)
        assertEquals("Faro Zero - E09", w[0].name)
    }

    @Test
    fun savesOnPause() {
        at(0, snap(100_000))
        at(2_000, snap(102_000))
        assertEquals(102_000, writes(at(4_000, snap(102_000, playing = false))).single().pos)
    }

    @Test
    fun scrubSavesAfterSettling() {
        at(0, snap(100_000))
        assertTrue(writes(at(2_000, snap(600_000))).isEmpty())
        assertEquals(604_000, writes(at(6_000, snap(604_000))).single().pos)
    }

    @Test
    fun marksWatchedAtNinetyPercent() {
        at(0, snap(1_400_000))
        val w = writes(at(2_000, snap(1_420_000)))
        assertTrue(w.single().watched)
        // Only once.
        assertTrue(writes(at(4_000, snap(1_422_000))).isEmpty())
    }

    @Test
    fun sessionEndFlushesLastPolledPosition() {
        at(0, snap(100_000))
        at(2_000, snap(102_000))
        val w = writes(at(4_000, null))
        assertEquals(102_000, w.single().pos)
        // Nothing more to say once flushed.
        assertTrue(at(6_000, null).isEmpty())
    }

    @Test
    fun switchingEpisodesFlushesTheOldOne() {
        at(0, snap(100_000))
        at(2_000, snap(102_000))
        val w = writes(at(4_000, snap(1_000, title = "Faro Zero - E10", id = "724")))
        assertEquals(key, w.single().key)
    }

    @Test
    fun shortVisitsAreNotSaved() {
        at(0, snap(1_000))
        at(2_000, snap(5_000))
        assertTrue(writes(at(4_000, null)).isEmpty())
    }

    @Test
    fun shortRewatchKeepsWatched() {
        remote(1_550_000, watched = true)
        at(0, snap(0))
        at(2_000, snap(100_000, playing = false))
        val w = writes(at(4_000, null))
        assertTrue(w.isEmpty() || w.single().watched)
    }

    @Test
    fun nonEpisodeTitlesAreIgnored() {
        val a = at(0, snap(100_000, title = "Inception", id = "9"))
        assertTrue(a.single() is Action.Log)
        assertTrue(at(2_000, snap(102_000, title = "Inception", id = "9")).isEmpty())
        assertTrue(writes(at(4_000, null)).isEmpty())
    }

    private fun remoteAt(pos: Long, tsMs: Long, device: String = "tablet") {
        synced[key] = ProgressRecord(key, pos, dur, false, Instant.ofEpochMilli(tsMs), device)
    }

    private fun late(ms: Long): List<Action> {
        clock = ms
        return tracker.onRemoteUpdate()
    }

    @Test
    fun newerSpotArrivingJustAfterOpenStillResumes() {
        // Phone resumed its own stale spot; the tablet's newer one arrives a few seconds later.
        remoteAt(300_000, 1_600_000_000_000, device = "phone-a")
        at(0, snap(300_500))
        at(2_000, snap(302_500))
        remoteAt(1_000_000, 1_650_000_000_000)
        val acts = late(5_000)
        assertTrue(Action.Seek(1_000_000) in acts)
        assertTrue(acts.any { it is Action.Resumed && it.fromDevice == "tablet" && it.previousPosMs == 302_500L })
        // Once only.
        assertTrue(late(6_000).isEmpty())
    }

    @Test
    fun lateArrivalIgnoredAfterTheWindowOrWhenUserMoved() {
        at(0, snap(1_000))
        remoteAt(1_000_000, 1_650_000_000_000)
        assertTrue(late(LATE + 1).isEmpty())
    }

    @Test
    fun lateArrivalIgnoredWhenUserScrubbed() {
        at(0, snap(1_000))
        at(2_000, snap(600_000)) // user dragged the slider
        remoteAt(1_000_000, 1_650_000_000_000)
        assertTrue(late(4_000).isEmpty())
    }

    @Test
    fun lateArrivalIgnoresOwnAndOlderRecords() {
        remoteAt(1_200_000, 1_650_000_000_000)
        at(0, snap(1_201_000))
        assertTrue(late(3_000).isEmpty()) // same record we opened with
        remoteAt(400_000, 1_650_000_000_001, device = "phone-a")
        assertTrue(late(4_000).isEmpty()) // our own
    }

    private fun trackerWith(o: SessionTracker.Options) = SessionTracker(
        "phone-a", lookup = { synced[it] }, now = { Instant.ofEpochMilli(1_700_000_000_000 + clock) }, clockMs = { clock },
        options = { o },
    )

    @Test
    fun aFilmUnderAnEpisodesNameIsNotSaved() {
        // VLC kept a film open but took the episode's name: 113 minutes where the show runs 25.
        remote(600_000)
        val t = SessionTracker(
            "phone-a", lookup = { synced[it] }, now = { Instant.ofEpochMilli(1_700_000_000_000 + clock) }, clockMs = { clock },
            typicalDurMs = { 25 * 60_000L },
            // Opened from the Shows screen while VLC had the 113-minute film loaded.
            resolve = { title ->
                EpisodeKeys.fromTitle(title)?.let { SessionTracker.Resolved(it, title, launched = true, loadedDurMs = 113 * 60_000L) }
            },
        )
        val film = Snapshot("723", "Faro Zero - E09", true, 70 * 60_000L, 113 * 60_000L)
        clock = 0
        val opened = t.onSnapshot(film)
        assertTrue(opened.any { it is Action.WrongVideo })
        assertFalse(opened.any { it is Action.Seek })
        clock = 120_000
        val later = t.onSnapshot(film.copy(posMs = 72 * 60_000L)) + t.onSnapshot(null)
        assertTrue(writes(later).isEmpty())
    }

    @Test
    fun theRealEpisodeStillSaves() {
        val t = SessionTracker(
            "phone-a", lookup = { synced[it] }, now = { Instant.ofEpochMilli(1_700_000_000_000 + clock) }, clockMs = { clock },
            typicalDurMs = { 25 * 60_000L },
        )
        clock = 0
        t.onSnapshot(snap(60_000))
        clock = 120_000
        assertTrue(writes(t.onSnapshot(snap(180_000, playing = false))).isNotEmpty())
    }

    @Test
    fun aLongEpisodeOpenedInVlcStillSaves() {
        // A double-length premiere opened in VLC itself: the title is real, so the length check stays out of it.
        val t = SessionTracker(
            "phone-a", lookup = { synced[it] }, now = { Instant.ofEpochMilli(1_700_000_000_000 + clock) }, clockMs = { clock },
            typicalDurMs = { 25 * 60_000L },
        )
        val premiere = Snapshot("724", "Faro Zero - E01", true, 60_000L, 70 * 60_000L)
        clock = 0
        assertFalse(t.onSnapshot(premiere).any { it is Action.WrongVideo })
        clock = 120_000
        assertTrue(writes(t.onSnapshot(premiere.copy(posMs = 180_000L, playing = false))).isNotEmpty())
    }

    @Test
    fun aLongFinaleOpenedFromShowsStillSaves() {
        // Opened from the Shows screen while VLC had a 25-minute episode loaded; VLC did switch to the 70-minute finale.
        val t = SessionTracker(
            "phone-a", lookup = { synced[it] }, now = { Instant.ofEpochMilli(1_700_000_000_000 + clock) }, clockMs = { clock },
            typicalDurMs = { 25 * 60_000L },
            resolve = { title ->
                EpisodeKeys.fromTitle(title)?.let { SessionTracker.Resolved(it, title, launched = true, loadedDurMs = 25 * 60_000L) }
            },
        )
        val finale = Snapshot("725", "Faro Zero - E12", true, 60_000L, 70 * 60_000L)
        clock = 0
        assertFalse(t.onSnapshot(finale).any { it is Action.WrongVideo })
        clock = 120_000
        assertTrue(writes(t.onSnapshot(finale.copy(posMs = 180_000L, playing = false))).isNotEmpty())
    }

    @Test
    fun aForgetBeatsThisTrackersOwnEarlierWrite() {
        // Watched to 25:00 here, then "Forget this episode", then opened again while the tracker still runs.
        at(0, snap(1_000_000))
        assertTrue(writes(at(120_000, snap(1_500_000, playing = false))).isNotEmpty())
        at(130_000, null)
        synced[key] = ProgressRecord.forget(key, "phone-a", Instant.ofEpochMilli(1_700_000_000_000 + 140_000))
        val reopened = at(150_000, snap(5_000, id = "724"))
        assertFalse(reopened.any { it is Action.Seek }, "nothing to resume after a forget")
    }

    @Test
    fun markingThePlayingEpisodeWatchedSticks() {
        at(0, snap(600_000))
        assertTrue(writes(at(40_000, snap(640_000, playing = false))).none { it.watched })
        // "Mark as watched" in Signum while VLC still has it open.
        synced[key] = ProgressRecord(key, 640_000, dur, true, Instant.ofEpochMilli(1_700_000_000_000 + 50_000), "phone-a")
        at(60_000, snap(640_000))
        val next = writes(at(100_000, snap(680_000, playing = false)))
        assertTrue(next.isNotEmpty() && next.all { it.watched }, "the mark stays")
    }

    @Test
    fun aQuickSkipRightAfterAResumeIsTheUsers() {
        // Resumed at 20:00 from the PC; a few seconds later the user goes back a minute themselves.
        remote(1_200_000)
        assertTrue(Action.Seek(1_200_000) in at(0, snap(2_000)))
        at(2_000, snap(1_202_000))
        val skip = at(4_000, snap(1_142_000))
        assertFalse(skip.any { it is Action.Seek }, "the user's skip stays")
    }

    @Test
    fun lockingAndUnlockingCarriesOn() {
        // A finished episode restarted from 0:00 and watched to 5:00, then the screen locks (VLC lets go) and
        // unlocks (VLC is back, under a new id). Opening it again would jump back to 0:00.
        remote(dur - 10_000, watched = true)
        assertTrue(Action.Seek(0) in at(0, snap(dur - 10_000)))
        at(2_000, snap(2_000))
        at(30_000, snap(300_000))
        at(32_000, null)
        val back = at(40_000, snap(300_000, id = "999")) + at(42_000, snap(302_000, id = "999"))
        assertFalse(back.any { it is Action.Seek }, "no jump after unlocking")
        assertFalse(back.any { it is Action.Resumed }, "no resume notice after unlocking")
    }

    @Test
    fun aNewIdForTheSameEpisodeCarriesOn() {
        remote(1_200_000)
        assertTrue(Action.Seek(1_200_000) in at(0, snap(2_000)))
        at(2_000, snap(1_202_000))
        at(60_000, snap(600_000)) // the user went back to 10:00 themselves
        val after = at(62_000, snap(602_000, id = "724")) + at(64_000, snap(604_000, id = "724"))
        assertFalse(after.any { it is Action.Seek }, "the user's own position stays")
    }

    @Test
    fun anotherEpisodeAfterALockStillOpensNormally() {
        at(0, snap(300_000))
        at(30_000, null)
        synced["show:faro-zero|s01e10"] = ProgressRecord("show:faro-zero|s01e10", 900_000, dur, false, Instant.ofEpochMilli(1_600_000_000_000), "pc")
        val other = at(40_000, Snapshot("725", "Faro Zero - E10", true, 2_000, dur))
        assertTrue(Action.Seek(900_000) in other, "a different episode is a real open")
    }

    @Test
    fun skippingBackPastTheCreditsStaysWatched() {
        val seen = mutableListOf<Action>()
        seen += at(0, snap(dur - 60_000))
        seen += at(2_000, snap(dur - 58_000, playing = false))
        seen += at(8_000, snap(dur - 58_000, playing = false))
        assertTrue(writes(seen).any { it.watched }, "past the watched mark")
        seen.clear()
        seen += at(10_000, snap(dur - 300_000))
        seen += at(12_000, snap(dur - 298_000))
        seen += at(20_000, snap(dur - 290_000, playing = false))
        seen += at(30_000, snap(dur - 290_000, playing = false))
        val after = writes(seen)
        assertTrue(after.isNotEmpty(), "the earlier position is saved")
        assertTrue(after.all { it.watched }, "and the episode stays watched")
    }

    @Test
    fun rewindLandsALittleEarlier() {
        remote(1_200_000)
        val t = trackerWith(SessionTracker.Options(rewindMs = 10_000))
        clock = 0
        assertTrue(Action.Seek(1_190_000) in t.onSnapshot(snap(2_000)))
    }

    @Test
    fun rewindStillStepsBackWhenVlcIsAlreadyThere() {
        remote(1_200_000)
        val t = trackerWith(SessionTracker.Options(rewindMs = 5_000))
        clock = 0
        assertTrue(Action.Seek(1_195_000) in t.onSnapshot(snap(1_200_500)))
    }

    @Test
    fun askModeOffersInsteadOfJumping() {
        remote(1_200_000)
        val t = trackerWith(SessionTracker.Options(mode = SessionTracker.ResumeMode.ASK))
        clock = 0
        val acts = t.onSnapshot(snap(2_000))
        assertTrue(acts.none { it is Action.Seek })
        val offer = acts.filterIsInstance<Action.Offer>().single()
        assertEquals(1_200_000L, offer.posMs)
        assertEquals("pc", offer.fromDevice)
    }

    @Test
    fun watchedThresholdIsASetting() {
        val t = trackerWith(SessionTracker.Options(watchedAt = 0.95))
        val at92 = (dur * 0.92).toLong()
        clock = 0
        t.onSnapshot(snap(1_000))
        clock = 2_000
        val w = writes(t.onSnapshot(snap(at92, playing = false)) + t.onSnapshot(null))
        assertTrue(w.isNotEmpty() && w.none { it.watched })
    }

    @Test
    fun finishedElsewhereStartsFromTheBeginning() {
        remote(dur - 30_000, watched = true) // finished on the PC
        clock = 0
        val acts = tracker.onSnapshot(snap(600_000)) // VLC on this phone remembers 10:00
        assertTrue(Action.Seek(0) in acts)
        assertTrue(acts.any { it is Action.Resumed && it.posMs == 0L && it.fromDevice == "pc" })
    }

    @Test
    fun finishedEpisodeLateVlcJumpIsUndone() {
        remote(dur - 30_000, watched = true)
        own = ProgressRecord(key, 600_000, dur, false, Instant.ofEpochMilli(1_500_000_000_000), "phone-a") // this phone stopped at 10:00
        clock = 0
        assertTrue(tracker.onSnapshot(snap(500)).none { it is Action.Seek })
        clock = 2_000
        assertTrue(Action.Seek(0) in tracker.onSnapshot(snap(600_000)))
    }

    @Test
    fun finishedEpisodesCanBeLeftAlone() {
        remote(dur - 30_000, watched = true)
        val t = trackerWith(SessionTracker.Options(restartFinished = false))
        clock = 0
        assertTrue(t.onSnapshot(snap(600_000)).none { it is Action.Seek })
    }

    private val LATE = SessionTracker.LATE_ARRIVAL_MS
}
