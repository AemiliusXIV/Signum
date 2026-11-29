package dev.tempus.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import java.io.File

class PairingTests {
    @TestFactory
    fun confirmationCodes(): List<DynamicTest> {
        val doc = Json.parseToJsonElement(File(System.getProperty("tempus.testdata"), "pairing/cases.json").readText()).jsonObject
        val ids = doc["ids"]!!.jsonObject
        return doc["codes"]!!.jsonArray.map { c ->
            val o = c.jsonObject
            val x = ids[o["x"]!!.jsonPrimitive.content]!!.jsonPrimitive.content
            val y = ids[o["y"]!!.jsonPrimitive.content]!!.jsonPrimitive.content
            val want = o["code"]!!.jsonPrimitive.content
            val n = c.jsonObject["n"]?.jsonPrimitive?.content.orEmpty()
            dynamicTest("${x.take(7)} + ${y.take(7)} $n") { assertEquals(want, Pairing.confirmationCode(x, y, n)) }
        }
    }

    @Test
    fun inviteRoundTrips() {
        val invite = Pairing.Invite("OP4BE5N-JZXKFTJ", "pc", listOf("tcp://192.168.1.20:22100"), "0123456789abcdef")
        assertEquals(invite, Pairing.decode(Pairing.encode(invite)))
    }

    @Test
    fun rejectsOtherCodes() {
        assertNull(Pairing.decode("not json"))
        assertNull(Pairing.decode("""{"t":"something-else","v":1,"id":"X"}"""))
        assertNull(Pairing.decode("""{"t":"tempus-pair","v":2,"id":"X"}"""))
        assertNull(Pairing.decode("""{"t":"tempus-pair","v":1}"""))
        // Someone else's JSON QR code: a list or object where a value belongs, no crash.
        assertNull(Pairing.decode("""{"t":{"a":1}}"""))
        assertNull(Pairing.decode("""{"t":"tempus-pair","v":[1],"id":"X"}"""))
        assertNull(Pairing.decode("""{"t":"tempus-pair","v":1,"id":["X"]}"""))
    }
}
