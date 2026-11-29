package dev.tempus.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory
import java.io.File

/** testdata/shelf: real folder layouts and the shows they should make; the desktop runs the same file. */
class ShelfFixtureTests {
    private val file = File(System.getProperty("tempus.testdata") ?: error("tempus.testdata not set; run through Gradle"), "shelf/folders.json")

    @TestFactory
    fun folders(): List<DynamicTest> {
        val root = Json.parseToJsonElement(file.readText()).jsonObject
        var n = 0
        val entries = root["paths"]!!.jsonArray.map { Library.Entry(it.jsonPrimitive.content, "content://x/${n}", 1000, hash = "%016x".format(++n)) }
        val shows = Library(entries).shows(emptyMap())
        val tests = root["shows"]!!.jsonArray.map { it.jsonObject }.map { want ->
            val title = want["title"]!!.jsonPrimitive.content
            dynamicTest(title) {
                val s = shows.firstOrNull { it.title == title } ?: error("no show $title; have ${shows.map { it.title }}")
                assertEquals(want["sections"]!!.jsonArray.map { it.jsonPrimitive.content }, s.episodes.map { it.section }.distinct().filter { it.isNotEmpty() }, "sections " + s.episodes.map { it.label.group + "@" + it.entry.relPath })
                assertEquals(want["specials"]!!.jsonPrimitive.int, s.specials.size, "specials ${s.specials.map { it.title }}")
                assertEquals(want["extras"]!!.jsonPrimitive.int, s.extras.size, "extras ${s.extras.map { it.title }}")
            }
        }
        val count = dynamicTest("no other shows") {
            val wanted = root["shows"]!!.jsonArray.map { it.jsonObject["title"]!!.jsonPrimitive.content }.toSet()
            assertEquals(wanted, shows.map { it.title }.filter { it != EpisodeLabel.OTHER_GROUP }.toSet())
            assertEquals(root["other"]!!.jsonPrimitive.int, shows.firstOrNull { it.title == EpisodeLabel.OTHER_GROUP }?.episodes?.size ?: 0)
        }
        val art = dynamicTest("section pictures") {
            fun refs(title: String) = Shelf.sectionArt(shows.first { it.title == title })
            assertEquals(Shelf.ArtRef("High School QxR", 1), refs("High School QxR")["Season 1"])
            assertEquals(Shelf.ArtRef("High School QxR", 4), refs("High School QxR")["Season 4"])
            assertEquals(Shelf.ArtRef("Faro Zero", 1), refs("Faro")["Faro Zero"])
            assertEquals(1, refs("The Seven Quiet Bells")["Season 2 - Return of the Lanterns"]!!.season)
            assertEquals(2, refs("Strike the Tide")["Strike the Tide II"]!!.season)
            assertEquals(Shelf.ArtRef("47", 2), refs("47")["Season 1 Part 2"])
        }
        val series = dynamicTest("series counts") {
            assertEquals("Faro Zero", shows.first { it.title == "Faro" }.currentSeries?.first)
            assertEquals(null, shows.first { it.title == "High School QxR" }.currentSeries) // plain seasons: one total
        }
        return tests + count + art + series
    }
}
