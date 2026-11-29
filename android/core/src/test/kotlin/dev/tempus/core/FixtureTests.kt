package dev.tempus.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import java.io.File

/** The shared testdata/ fixtures; the desktop runs the same ones (FixtureTests.cs). */
class FixtureTests {
    private val testData = File(
        System.getProperty("tempus.testdata") ?: error("tempus.testdata not set; run through Gradle")
    )

    private fun json(vararg path: String) = Json.parseToJsonElement(File(testData, path.joinToString("/")).readText())

    @TestFactory
    fun parse(): List<DynamicTest> = json("parse", "cases.json").jsonArray.map { c ->
        val o = c.jsonObject
        val path = o["path"]!!.jsonPrimitive.content
        val expected = o["key"].takeUnless { it is JsonNull }?.jsonPrimitive?.content
        dynamicTest(path) {
            assertEquals(expected, EpisodeKeys.fromPath(path))
            // Name reader v2 only adds: a key the old rules gave stays, except where a case says it moved on purpose
            // (a cleaned-up folder name); history under the old key carries over (spec "Key moves").
            val old = EpisodeKeys.legacyFromPath(path)
            val moved = o["moved"]?.jsonPrimitive?.content == "true"
            if (old != null && !moved) assertEquals(old, EpisodeKeys.fromPath(path), "legacy key changed")
        }
    }

    @TestFactory
    fun hash(): List<DynamicTest> = json("hash", "cases.json").jsonObject["cases"]!!.jsonArray.map { c ->
        val size = c.jsonObject["size"]!!.jsonPrimitive.int
        val expected = c.jsonObject["hash"]!!.jsonPrimitive.content
        dynamicTest("size $size") { assertEquals(expected, FileHash.compute(generate(size))) }
    }

    @Test
    fun hashGeneratorMatchesFixture() {
        val expected = json("hash", "cases.json").jsonObject["first8BytesHex"]!!.jsonPrimitive.content
        assertEquals(expected, generate(8).joinToString("") { "%02x".format(it) })
    }

    @TestFactory
    fun merge(): List<DynamicTest> = File(testData, "merge").listFiles()!!.filter { it.isDirectory }.sortedBy { it.name }
        .map { dir ->
            dynamicTest(dir.name) {
                val files = dir.listFiles()!!.filter { it.isFile }.map { it.name to it.readText(Charsets.UTF_8) }
                val merged = Progress.mergeFiles(files)
                val expected = Json.parseToJsonElement(File(dir, "expected.json").readText()).jsonObject

                assertEquals(expected.keys.sorted(), merged.keys.sorted())
                for ((key, e) in expected) {
                    val want = e as JsonObject
                    val got = merged.getValue(key)
                    assertEquals(want["pos"]!!.jsonPrimitive.long, got.pos, "$key pos")
                    assertEquals(want["dur"]!!.jsonPrimitive.long, got.dur, "$key dur")
                    assertEquals(want["watched"]!!.jsonPrimitive.boolean, got.watched, "$key watched")
                    assertEquals(want["device"]!!.jsonPrimitive.content, got.device, "$key device")
                    assertEquals(ProgressRecord.parseTs(want["ts"]!!.jsonPrimitive.content), got.ts, "$key ts")
                }
            }
        }

    private fun generate(size: Int): ByteArray {
        val out = ByteArray(size)
        var s = 12345L
        for (i in 0 until size) {
            s = (s * 1103515245L + 12345L) and 0x7FFFFFFF
            out[i] = ((s shr 16) and 0xFF).toByte()
        }
        return out
    }
}
