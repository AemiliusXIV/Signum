package dev.tempus.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Instant

class LibraryTests {
    private fun e(path: String, hash: String? = null) = Library.Entry(path, "content://x/$path", 1000, hash)

    private val lib = Library(
        listOf(
            e("Anime/Faro Zero/Season 2/Faro Zero - E09.mkv"),
            e("Anime/Faro Zero/Season 2/Faro Zero - E10.mkv"),
            e("Anime/Faro Zero/Season 2/Faro Zero - E11.mkv"),
            e("Anime/Faro Zero/Season 2/Faro Zero - E11 [720p].mkv"),
            e("Shows/Alpha/Episode 01.mkv"),
            e("Shows/Beta/Episode 01.mkv"),
            e("Movies/Inception (2010).mkv", hash = "a9c25fbdf0e6fdbc"),
        )
    )

    private fun rec(key: String, pos: Long, watched: Boolean, minute: Int) =
        ProgressRecord(key, pos, 1_400_000, watched, Instant.parse("2026-10-06T20:%02d:00Z".format(minute)), "pc")

    @Test
    fun titleResolvesThroughTheSeasonFolder() {
        // Title alone would say s01e09; the library knows it sits in Season 2, like the PC does.
        assertEquals("show:faro-zero|s01e09", EpisodeKeys.fromTitle("Faro Zero - E09"))
        val r = lib.resolve("Faro Zero - E09")!!
        assertEquals("show:faro-zero|s02e09", r.key)
        assertEquals("Faro Zero - E09.mkv", r.name)
        assertEquals("show:faro-zero|s02e09", lib.resolve("Faro Zero - E09.mkv")!!.key)
    }

    @Test
    fun moviesResolveToTheSameHashKeyAsThePc() {
        val r = lib.resolve("Inception (2010)")!!
        assertEquals("file:a9c25fbdf0e6fdbc", r.key)
        assertEquals("a9c25fbdf0e6fdbc", r.hash)
    }

    @Test
    fun ambiguousNamesResolveToNothing() {
        assertNull(lib.resolve("Episode 01"))
        assertNull(lib.resolve("Not In Library"))
    }

    @Test
    fun showsGroupSortAndDeduplicate() {
        val shows = lib.shows(emptyMap())
        assertEquals(listOf("Alpha", "Beta", "Faro Zero", EpisodeLabel.OTHER_GROUP), shows.map { it.title })
        assertEquals(listOf("S02E09", "S02E10", "S02E11"), shows.first { it.title == "Faro Zero" }.episodes.map { it.label.item })
    }

    @Test
    fun nextUpPrefersTheEpisodeInProgress() {
        val merged = mapOf(
            "show:faro-zero|s02e09" to rec("show:faro-zero|s02e09", 1_390_000, true, 1),
            "show:faro-zero|s02e11" to rec("show:faro-zero|s02e11", 300_000, false, 2),
        )
        assertEquals("S02E11", lib.shows(merged).first { it.title == "Faro Zero" }.nextUp!!.label.item)
    }

    @Test
    fun nextUpFollowsTheLastWatched() {
        val merged = mapOf("show:faro-zero|s02e09" to rec("show:faro-zero|s02e09", 1_390_000, true, 1))
        val fz = lib.shows(merged).first { it.title == "Faro Zero" }
        assertEquals("S02E10", fz.nextUp!!.label.item)
        assertEquals(1, fz.watchedCount)
    }

    @Test
    fun nextUpGoesOnFromTheNewestFinishedEpisode() {
        // An older half-watched S02E09, then S02E10 finished later: go on with S02E11.
        val merged = mapOf(
            "show:faro-zero|s02e09" to rec("show:faro-zero|s02e09", 600_000, false, 1),
            "show:faro-zero|s02e10" to rec("show:faro-zero|s02e10", 1_390_000, true, 5),
        )
        assertEquals("S02E11", lib.shows(merged).first { it.title == "Faro Zero" }.nextUp!!.label.item)
    }

    @Test
    fun nextUpIsNullWhenEverythingIsWatched() {
        val merged = listOf(9, 10, 11).associate { n ->
            val k = "show:faro-zero|s02e%02d".format(n)
            k to rec(k, 1_390_000, true, n)
        }
        assertNull(lib.shows(merged).first { it.title == "Faro Zero" }.nextUp)
    }
}
