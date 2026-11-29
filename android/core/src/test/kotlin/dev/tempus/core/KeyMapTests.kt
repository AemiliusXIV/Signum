package dev.tempus.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class KeyMapTests {
    private fun at(minute: Int) = Instant.parse("2026-10-14T20:%02d:00Z".format(minute))
    private fun rec(key: String, pos: Long, minute: Int, device: String = "pc") = ProgressRecord(key, pos, 1_400_000, false, at(minute), device)
    private fun file(vararg lines: ProgressRecord) = lines.joinToString("") { it.toJsonLine() + "\n" }

    @Test
    fun joinedShowsShareHistoryNewestWins() {
        val files = listOf(
            "progress-pc.jsonl" to file(rec("show:owaru-no-kishi|s01e01", 600_000, 1), rec("show:owaru-no-kishi|s01e02", 300_000, 2)),
            "progress-phone.jsonl" to file(
                rec("show:seraph-of-the-end|s01e01", 900_000, 5, "phone"),
                KeyMap.join("owaru-no-kishi", "seraph-of-the-end", "phone", at(6)),
            ),
        )
        val merged = Progress.mergeFiles(files)
        val e1 = merged.getValue("show:seraph-of-the-end|s01e01")
        assertEquals(900_000, e1.pos)
        assertEquals("show:seraph-of-the-end|s01e02", merged.getValue("show:seraph-of-the-end|s01e02").key)
        // The old name still finds it, for a tracker that read it off a file name.
        assertEquals(e1, merged.getValue("show:owaru-no-kishi|s01e01"))
        assertTrue(merged.keys.none { it.startsWith("same:") })
        // Lists group on canonical keys only.
        assertEquals(2, merged.filter { it.key == it.value.key }.size)
    }

    @Test
    fun separatingAgainRestoresBothShows() {
        val files = listOf(
            "progress-pc.jsonl" to file(
                rec("show:a|s01e01", 600_000, 1),
                KeyMap.join("a", "b", "pc", at(2)),
                KeyMap.join("a", "", "pc", at(3)),
            ),
        )
        assertEquals(600_000, Progress.mergeFiles(files).getValue("show:a|s01e01").pos)
        assertFalse("show:b|s01e01" in Progress.mergeFiles(files))
    }

    @Test
    fun chainsResolveAndLoopsStop() {
        val m = KeyMap(mapOf("a" to "b", "b" to "c"))
        assertEquals("show:c|s01e02", m.canonical("show:a|s01e02"))
        assertEquals(listOf("a", "b"), m.joinedInto("c"))
        val loop = KeyMap(mapOf("a" to "b", "b" to "a"))
        assertEquals("a", loop.canonicalShow("a"))
    }

    @Test
    fun keyMovesCarryOldHistoryOver() {
        val files = listOf("progress-phone.jsonl" to file(rec("file:00000000000000aa", 500_000, 1, "phone")))
        val moves = mapOf("file:00000000000000aa" to "show:chronicle-of-a-fallen-squire|s01e01")
        val merged = Progress.mergeFiles(files, moves = moves)
        assertEquals(500_000, merged.getValue("show:chronicle-of-a-fallen-squire|s01e01").pos)
        assertEquals(500_000, merged.getValue("file:00000000000000aa").pos)
    }

    @Test
    fun carryOverTellsTheOtherDevices() {
        val junk = "show:47-s01p01-sp-1080p-x265-lantern|s01e05"
        val records = listOf(
            rec(junk, 576_000, 1, "phone"),
            rec("file:00000000000000aa", 500_000, 2, "pc"),
        )
        val moves = mapOf(
            junk to "show:47|s01e05",
            "show:47-s01p01-sp-1080p-x265-lantern|s01e06" to "show:47|s01e06",
            "file:00000000000000aa" to "show:chronicle-of-a-fallen-squire|s01e01",
        )
        val out = KeyMap.carryOver(records, moves, "phone", at(9))
        // One join for the show (not one per episode), a copy keeping its device and time, a forget.
        assertEquals(1, out.count { KeyMap.isJoin(it) && it.name == "47" })
        val copy = out.single { it.key == "show:chronicle-of-a-fallen-squire|s01e01" }
        assertEquals(500_000, copy.pos)
        assertEquals("pc", copy.device)
        assertEquals(at(2), copy.ts)
        assertTrue(out.any { it.key == "file:00000000000000aa" && it.forgotten })

        // What another device sees afterwards, without knowing any moves.
        val merged = Progress.mergeFiles(listOf("progress-x.jsonl" to (records + out).joinToString("") { it.toJsonLine() + "\n" }))
        assertEquals(576_000, merged.getValue("show:47|s01e05").pos)
        assertEquals(500_000, merged.getValue("show:chronicle-of-a-fallen-squire|s01e01").pos)
        assertFalse("file:00000000000000aa" in merged)

        // And on a device that knows the moves too, the forget of the old key doesn't hide the new one.
        val knowing = Progress.mergeFiles(listOf("progress-x.jsonl" to (records + out).joinToString("") { it.toJsonLine() + "\n" }), moves = moves)
        assertEquals(500_000, knowing.getValue("show:chronicle-of-a-fallen-squire|s01e01").pos)

        // Done once: nothing more to write.
        assertTrue(KeyMap.carryOver(records + out, moves, "phone", at(10)).isEmpty())
    }

    @Test
    fun sharedChoicesStayOutOfTheEpisodes() {
        val files = listOf(
            "progress-pc.jsonl" to file(
                rec("show:a|s01e01", 600_000, 1),
                KeyMap.setting("artwork", "on", "pc", at(2)),
                KeyMap.artChoice("a", "id=anilist:12345", "pc", at(3)),
            ),
            "progress-phone.jsonl" to file(
                KeyMap.setting("artwork", "off", "phone", at(4)),
                KeyMap.artChoice("a", "", "phone", at(5)),
            ),
        )
        val merged = Progress.mergeFiles(files)
        assertEquals(setOf("show:a|s01e01"), merged.keys)
        val all = Progress.readFiles(files)
        val artwork = KeyMap.settingsFrom(all).getValue("artwork")
        assertEquals("off", artwork.name)
        assertEquals("phone", artwork.device)
        assertTrue(KeyMap.artChoicesFrom(all).isEmpty()) // cleared on the phone, newest
    }

    @Test
    fun joinedForgetCoversBothNames() {
        val files = listOf(
            "progress-pc.jsonl" to file(
                rec("show:a|s01e01", 600_000, 1),
                KeyMap.join("a", "b", "pc", at(2)),
                ProgressRecord.forget("show:b|s01e01", "pc", at(3)),
            ),
        )
        assertTrue(Progress.mergeFiles(files).isEmpty())
    }

    @Test
    fun favouritesFollowTheNewestLineAndAreNeverEpisodes() {
        val t = Instant.parse("2026-10-18T10:00:00Z")
        val records = listOf(
            KeyMap.favourite("faro", true, "phone", t),
            KeyMap.favourite("faro", false, "desktop", t.plusSeconds(60)),
            KeyMap.favourite("47", true, "desktop", t),
        )
        val favs = KeyMap.favouritesFrom(records)
        assertFalse(favs.getValue("faro"))
        assertTrue(favs.getValue("47"))
        assertTrue(records.all(KeyMap::isMeta))
    }

    @Test
    fun aRemovedDeviceComesBackWhenPairedAgain() {
        val t = Instant.parse("2026-11-07T10:00:00Z")
        val records = listOf(
            KeyMap.gone("AAAA", true, "phone", t),
            KeyMap.gone("AAAA", false, "desktop", t.plusSeconds(60)),
            KeyMap.gone("BBBB", true, "desktop", t),
        )
        assertEquals(setOf("BBBB"), KeyMap.goneFrom(records))
        assertTrue(records.all(KeyMap::isMeta))
    }
}
