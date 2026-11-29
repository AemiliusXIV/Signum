package dev.tempus.core

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VersionsTests {
    @Test
    fun comparesReleaseTags() {
        assertTrue(Versions.isNewer("v1.0.0", "0.9.7"))
        assertTrue(Versions.isNewer("0.9.10", "0.9.9"))
        assertFalse(Versions.isNewer("1.0", "1.0.0.0"))
        assertFalse(Versions.isNewer("v0.9.6", "0.9.7"))
        assertFalse(Versions.isNewer("1.0.0-beta", "0.9.7"))
        assertFalse(Versions.isNewer("", "0.9.7"))
    }

    @Test
    fun findsAChecksumByFileName() {
        val sums = "a".repeat(64) + "  Signum-Setup-1.0.0.exe\r\n" + "B".repeat(64) + " *Signum-1.0.0.apk\n"
        org.junit.jupiter.api.Assertions.assertEquals("b".repeat(64), Versions.checksumFor(sums, "Signum-1.0.0.apk"))
        org.junit.jupiter.api.Assertions.assertNull(Versions.checksumFor(sums, "other.apk"))
    }
}
