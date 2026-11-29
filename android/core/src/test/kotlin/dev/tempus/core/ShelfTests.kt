package dev.tempus.core

import dev.tempus.core.Shelf.By
import dev.tempus.core.Shelf.Kind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Placing extras and specials, with the kind of names seen on the user's phone (2026-10-12). */
class ShelfTests {
    private var n = 0
    private fun e(path: String) = Library.Entry(path, "content://x/$path", 1000, hash = "%016x".format(++n))

    @Test
    fun cleanNamesDropReleaseTags() {
        assertEquals("Faro Zero CM01 30sec. ver.", Shelf.cleanName("[Kiln-Studio] Faro Zero [CM01 30sec. ver.][Ma10p_1080p].mkv"))
        assertEquals("Faro Zero 2nd Season Trailer", Shelf.cleanName("[Kiln-Studio] Faro Zero [2nd Season Trailer][Ma10p_1080p].mkv"))
        assertEquals("Owaru No Kishi Special - 01-04", Shelf.cleanName("[Reel Time] Owaru No Kishi Special - 01-04.mkv"))
        assertEquals("Owaru No Kishi OVA", Shelf.cleanName("[Reel Time] Owaru No Kishi OVA [1080p][HEVC 10bit x265][AAC].mkv"))
        assertEquals("Show Name OVA", Shelf.cleanName("Show.Name.OVA.1080p.mkv").replace(" 1080p", ""))
        assertEquals("Inception", Shelf.cleanName("Inception (2010).mkv"))
    }

    @Test
    fun kindsFromNameThenFolder() {
        assertEquals(Kind.EXTRA, Shelf.kindOf("Faro Zero CM01 30sec. ver.", emptyList()))
        assertEquals(Kind.EXTRA, Shelf.kindOf("Faro Zero 2nd Season Trailer", emptyList()))
        assertEquals(Kind.EXTRA, Shelf.kindOf("Owaru No Kishi Special Trailer", emptyList()))
        assertEquals(Kind.SPECIAL, Shelf.kindOf("Owaru No Kishi OVA", emptyList()))
        assertEquals(Kind.SPECIAL, Shelf.kindOf("Owaru No Kishi Special - 01-04", emptyList()))
        assertEquals(Kind.EXTRA, Shelf.kindOf("Something", listOf("Anime", "Show", "Extras")))
        assertEquals(Kind.SPECIAL, Shelf.kindOf("Something", listOf("Anime", "Show", "SPs")))
        assertEquals(null, Shelf.kindOf("Inception", listOf("Movies")))
        assertEquals(null, Shelf.kindOf("Spy Family", emptyList())) // "sp" inside a word isn't a special
    }

    private val lib = Library(
        listOf(
            e("Anime/Faro Zero/Faro Zero - S01E01.mkv"),
            e("Anime/Faro Zero/Faro Zero - S01E02.mkv"),
            e("Anime/Faro Zero/SPs/[Kiln-Studio] Faro Zero [CM01 30sec. ver.][Ma10p_1080p].mkv"),
            e("Anime/Faro Zero/SPs/[Kiln-Studio] Faro Zero [2nd Season Trailer][Ma10p_1080p].mkv"),
            e("Anime/Owaru no Kishi/Owaru No Kishi - S01E01.mkv"),
            e("Anime/Loose/[Reel Time] Owaru No Kishi OVA.mkv"),
            e("Anime/Loose/[Reel Time] Owaru No Kishi Special - 08-09.mkv"),
            e("Anime/Loose/[Reel Time] Owaru No Kishi Special - 01-04.mkv"),
            e("Anime/Hushfield Bonus/[Grp] Hushfield Picture Drama 1.mkv"),
            e("Movies/Inception (2010).mkv"),
        )
    )

    private fun show(shows: List<Library.Show>, title: String) = shows.first { it.title == title }

    @Test
    fun extrasInsideAShowFolderGoToThatShow() {
        val fz = show(lib.shows(emptyMap()), "Faro Zero")
        assertEquals(listOf("S01E01", "S01E02"), fz.episodes.map { it.title })
        assertEquals(listOf("2nd Season Trailer", "CM01 30sec. ver."), fz.extras.map { it.title })
        assertTrue(fz.extras.all { it.by == By.FOLDER })
        assertEquals(2, fz.episodes.size) // extras don't count towards "x of y watched"
    }

    @Test
    fun specialsElsewhereFindTheirShowByName() {
        val os = show(lib.shows(emptyMap()), "Owaru No Kishi")
        assertEquals(listOf("OVA", "Special - 01-04", "Special - 08-09"), os.specials.map { it.title })
        assertTrue(os.specials.all { it.by == By.NAME })
    }

    @Test
    fun specialsWithNoShowUseTheirFolder() {
        val h = show(lib.shows(emptyMap()), "Hushfield Bonus")
        assertEquals(Kind.SPECIAL, h.specials.single().kind)
        assertEquals(By.OWN_FOLDER, h.specials.single().by)
    }

    @Test
    fun moviesStayInOtherVideos() {
        val other = show(lib.shows(emptyMap()), EpisodeLabel.OTHER_GROUP)
        assertEquals(listOf("Inception"), other.episodes.map { it.title })
    }

    @Test
    fun theUsersChoiceWins() {
        val moved = mapOf(
            "Movies/Inception (2010).mkv" to Shelf.Placement("Faro Zero", Kind.EXTRA),
            "Anime/Loose/[Reel Time] Owaru No Kishi OVA.mkv" to Shelf.Placement(null),
        )
        val shows = lib.shows(emptyMap(), moved)
        assertTrue(show(shows, "Faro Zero").extras.any { it.title == "Inception" && it.by == By.OVERRIDE })
        assertTrue(show(shows, EpisodeLabel.OTHER_GROUP).episodes.any { it.title.contains("OVA") })
    }

    @Test
    fun oneShowSplitOverSeasonFoldersBecomesOneCard() {
        val l = Library(
            listOf(
                e("Anime/Faro Zero/Season 1/Faro Zero - S01E01.mkv"),
                e("Anime/Faro Zero/Season 2/Faro Zero 2nd Season - S01E01.mkv"),
                e("Anime/Faro Zero/Season 2/Faro Zero 2nd Season - S01E02.mkv"),
                e("Anime/Other Show/Other Show - S01E01.mkv"),
            )
        )
        val shows = l.shows(emptyMap())
        assertEquals(listOf("Faro Zero", "Other Show"), shows.map { it.title })
        assertEquals(listOf("Season 1", "Season 2", "Season 2"), show(shows, "Faro Zero").episodes.map { it.section })
    }

    @Test
    fun seasonZeroIsSpecials() {
        val l = Library(listOf(e("TV/Show/Show - S01E01.mkv"), e("TV/Show/Show - S00E01.mkv")))
        val s = l.shows(emptyMap()).single()
        assertEquals(listOf("S01E01"), s.episodes.map { it.title })
        assertEquals(listOf("S00E01"), s.specials.map { it.title })
    }

    @org.junit.jupiter.api.Test
    fun seasonTabsReadAsSeasons() {
        mapOf(
            "47 S01P01+SP 1080p Dual Audio BDRip 10 bits DD+ x265-LANTERN" to "Season 1 Part 1",
            "47 - S01P02 - SP 1080p Dual Audio BDRip 10 bits DD+ x265-LANTERN" to "Season 1 Part 2",
            "[LANTERN] 47 S02 [1080p] [Dual Audio]" to "Season 2",
            "Season 1 Part 1" to "Season 1 Part 1",
            "Season 1 - The Animation" to "Season 1 - The Animation",
            "(2011) Faro Zero" to "Faro Zero",
            "Driftmoor 3 - Dusk Arc" to "Driftmoor 3 - Dusk Arc",
        ).forEach { (folder, tab) -> org.junit.jupiter.api.Assertions.assertEquals(tab, Shelf.sectionName(folder), folder) }
    }
}
