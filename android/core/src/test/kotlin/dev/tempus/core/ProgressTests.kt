package dev.tempus.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class ProgressTests {
    private fun rec(key: String, pos: Long, minute: Int, device: String = "phone-a") =
        ProgressRecord(key, pos, 3_300_000, false, Instant.parse("2026-10-04T20:%02d:00Z".format(minute)), device,
            name = "Pokémon S01E01.mkv")

    @Test
    fun roundTripKeepsEverythingAndDoesNotEscapeUnicode() {
        val r = rec("show:pokémon|s01e01", 120_000, 1).copy(hash = "a9c25fbdf0e6fdbc", size = 200_000)
        val line = r.toJsonLine()
        assertTrue("Pokémon" in line, line)
        assertEquals(r, ProgressRecord.tryParse(line))
    }

    @Test
    fun lineFormatMatchesDesktopFieldOrder() {
        val line = rec("show:a|s01e01", 120_000, 1).copy(name = null).toJsonLine()
        assertEquals(
            """{"v":1,"key":"show:a|s01e01","pos":120000,"dur":3300000,"watched":false,"ts":"2026-10-04T20:01:00.000Z","device":"phone-a"}""",
            line,
        )
    }

    @Test
    fun appendAfterTornLineStartsOnANewLine() {
        val torn = rec("show:a|s01e01", 100_000, 1).toJsonLine() + "\n" + """{"v":1,"key":"show:a|s01e01","pos":99"""
        val text = torn + Progress.appendText(torn, rec("show:a|s01e02", 200_000, 2))
        val merged = Progress.merge(Progress.parseLines(text))
        assertEquals(100_000, merged.getValue("show:a|s01e01").pos)
        assertEquals(200_000, merged.getValue("show:a|s01e02").pos)
    }

    @Test
    fun compactKeepsLatestPerKey() {
        val text = listOf(rec("show:a|s01e01", 100_000, 1), rec("show:a|s01e01", 200_000, 2), rec("show:a|s01e02", 300_000, 3))
            .joinToString("") { it.toJsonLine() + "\n" }
        val compacted = Progress.parseLines(Progress.compact(text))
        assertEquals(2, compacted.size)
        assertEquals(200_000, compacted.first { it.key == "show:a|s01e01" }.pos)
    }

    @Test
    fun forgetLineRoundTripsAndSurvivesCompaction() {
        val forget = ProgressRecord.forget("show:a|s01e01", "phone-a", Instant.parse("2026-10-04T20:05:00Z"))
        val line = forget.toJsonLine()
        assertTrue(line.endsWith(",\"forgotten\":true}"), line)
        assertEquals(forget, ProgressRecord.tryParse(line))
        assertFalse(ProgressRecord.tryParse(rec("show:a|s01e01", 1, 1).toJsonLine())!!.forgotten)

        val text = rec("show:a|s01e01", 100_000, 1).toJsonLine() + "\n" + line + "\n"
        val compacted = Progress.parseLines(Progress.compact(text))
        assertEquals(listOf(true), compacted.map { it.forgotten })
        assertTrue(Progress.mergeFiles(listOf("progress-phone-a.jsonl" to text)).isEmpty())
    }

    @Test
    fun clockGuardLandsAfterWhatWasSeen() {
        val seen = rec("show:a|s01e01", 600_000, 10, device = "pc")
        val late = rec("show:a|s01e01", 0, 7) // this device's clock runs 3 minutes behind
        assertEquals(seen.ts.plusMillis(1), Progress.stampedAfter(late, seen).ts)
        val fine = rec("show:a|s01e01", 0, 12)
        assertEquals(fine, Progress.stampedAfter(fine, seen))
        assertEquals(fine, Progress.stampedAfter(fine, null))
    }

    @Test
    fun clockGuardCoversSharedChoices() {
        // The PC starred a show with its clock 5 minutes fast; this phone unstars it a minute later.
        val t = java.time.Instant.parse("2026-12-01T20:00:00Z")
        val files = listOf("progress-pc.jsonl" to KeyMap.favourite("northbound", true, "pc", t.plusSeconds(300)).toJsonLine() + "\n")
        val off = KeyMap.favourite("northbound", false, "phone-a", t.plusSeconds(60))
        val stamped = Progress.stampedAfter(off, Progress.seenFor(files, off))
        val all = files + ("progress-phone-a.jsonl" to stamped.toJsonLine() + "\n")
        assertEquals(false, KeyMap.favouritesFrom(Progress.readFiles(all))["northbound"])
    }

    @Test
    fun shortVideosOnlyKeepWatched() {
        val trailer = 90_000L
        assertTrue(WatchRules.isShort(trailer))
        assertFalse(WatchRules.isShort(0))
        assertFalse(WatchRules.worthWriting(60_000, false, false, trailer))
        assertTrue(WatchRules.worthWriting(85_000, true, false, trailer))
        assertTrue(WatchRules.worthWriting(60_000, false, false, 0))
        assertFalse(WatchRules.shouldResume(ProgressRecord("k", 60_000, trailer, false, Instant.EPOCH, "pc")))
        assertTrue(WatchRules.shouldResume(ProgressRecord("k", 60_000, 1_400_000, false, Instant.EPOCH, "pc")))
    }

    @Test
    fun deviceIds() {
        assertEquals("pixel-8-pro", Progress.suggestDeviceId("Pixel 8 Pro"))
        assertEquals("device", Progress.suggestDeviceId("  "))
        assertFalse(Progress.isValidDeviceId("My Phone"))
    }

    @Test
    fun resumeRules() {
        val base = rec("k", 1_200_000, 1)
        assertTrue(WatchRules.shouldResume(base))
        assertTrue(WatchRules.shouldResume(base.copy(dur = 0)))
        assertFalse(WatchRules.shouldResume(base.copy(pos = 29_999)))
        assertTrue(WatchRules.shouldResume(base.copy(pos = 3_000_000))) // 91%: a 95% device hasn't finished it
        assertFalse(WatchRules.shouldResume(base.copy(pos = 3_200_000)))
        assertFalse(WatchRules.shouldResume(base.copy(watched = true)))
        assertTrue(WatchRules.watchedAfter(60_000, 3_300_000, alreadyWatched = true))
        assertFalse(WatchRules.worthWriting(5_000, watched = false, previouslyWatched = false))
    }

    @Test
    fun labels() {
        assertEquals(EpisodeLabel("The Office Us", "S02E05", 2, 5), EpisodeLabel.from("show:the-office-us|s02e05", null))
        assertEquals("Inception (2010)", EpisodeLabel.from("file:abc", "Inception (2010).mkv").item)
    }

    @Test
    fun renameMovesOurOwnHistoryToTheNewName() {
        val a = ProgressRecord("show:x|s01e01", 600_000, 1_400_000, false, java.time.Instant.parse("2026-10-06T20:00:00Z"), "phone")
        val b = a.copy(key = "show:x|s01e02", watched = true)
        val text = a.toJsonLine() + "\n" + "garbage\n" + b.toJsonLine() + "\n"
        val out = Progress.parseLines(Progress.renamed(text, "phone"))
        org.junit.jupiter.api.Assertions.assertEquals(listOf("phone", "phone"), out.map { it.device })
        org.junit.jupiter.api.Assertions.assertEquals(listOf(a.key, b.key), out.map { it.key })
        org.junit.jupiter.api.Assertions.assertEquals(a.ts, out[0].ts) // times unchanged, so merging is unaffected
    }
}
