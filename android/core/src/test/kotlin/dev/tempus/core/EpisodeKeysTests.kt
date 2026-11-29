package dev.tempus.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class EpisodeKeysTests {
    @Test
    fun showTitleKeepsTheFilesSpelling() {
        assertEquals("Clayton's Farm", EpisodeKeys.showTitle("Clayton's Farm - S02E01 - Kill or Cure.mkv"))
        assertEquals("show:clayton-s-farm|s02e01", EpisodeKeys.fromPath("Clayton's Farm - S02E01 - Kill or Cure.mkv"))
        assertEquals("Faro Zero", EpisodeKeys.showTitle("Faro Zero (2011) - S01E10.mkv"))
        assertNull(EpisodeKeys.showTitle("sevrin s01e02.mkv")) // all lower case: the key's words read better
        assertNull(EpisodeKeys.showTitle("Inception.mkv"))
    }
}
