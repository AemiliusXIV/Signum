package dev.tempus.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.activity.ComponentActivity
import dev.tempus.app.ui.TempusTheme
import dev.tempus.core.EpisodeKeys
import dev.tempus.core.EpisodeLabel
import dev.tempus.core.Library
import dev.tempus.core.ProgressRecord
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant

/**
 * Not a test of behaviour: draws the redesigned screens with made-up shows to PNGs in
 * build/renders, so the look can be checked on the PC. Run: gradlew :app:testDebugUnitTest --tests '*RenderScreens*'
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-night-xxhdpi")
class RenderScreens {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = Instant.now()

    private fun show(name: String, folder: String, count: Int, watched: Int, progressOn: Int? = null, posFrac: Double = 0.45): Library.Show {
        val rows = (1..count).map { e ->
            val path = "Anime/$folder/$folder - S01E%02d.mkv".format(e)
            val key = EpisodeKeys.fromPath(path)!!
            val dur = 1_429_000L
            val state = when {
                e <= watched -> ProgressRecord(key, dur - 60_000, dur, true, now.minusSeconds(86_400L * (count - e)), "phone")
                e == progressOn -> ProgressRecord(key, (dur * posFrac).toLong(), dur, false, now.minusSeconds(3_000), "pc")
                else -> null
            }
            Library.EpisodeRow(Library.Entry(path, "content://x/$e", 1L), key, EpisodeLabel.from(key, path.substringAfterLast('/')), state)
        }
        return Library.Show(rows.first().label.group, rows)
    }

    private val shows = listOf(
        show("Faro Zero", "Faro Zero", 25, 9, progressOn = 10),
        show("Chronicle of a Fallen Squire", "Chronicle of a Fallen Squire", 12, 0, progressOn = 3, posFrac = 0.33),
        show("Hushfield", "Hushfield", 12, 12),
        show("Sevrin", "Sevrin", 9, 2),
    )

    private fun render(name: String, look: AppPrefs.Look, content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent {
            TempusTheme(look, wallpaper = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Column { content() } }
            }
        }
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val out = File("build/renders").also { it.mkdirs() }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun showsCinematic() = render("shows-cinematic", AppPrefs.Look.CINEMATIC) {
        ShowList(shows, scanning = false, rescan = {}, onOpen = {}, onPlay = {})
    }

    @Test fun showsCalm() = render("shows-calm", AppPrefs.Look.CALM) {
        ShowList(shows, scanning = false, rescan = {}, onOpen = {}, onPlay = {})
    }

    @Test fun episodesCinematic() = render("episodes-cinematic", AppPrefs.Look.CINEMATIC) {
        EpisodeList(shows[0], onBack = {}, onPlay = {}, onMenu = {})
    }

    @Test @Config(qualifiers = "w400dp-h860dp-notnight-xxhdpi")
    fun showsLight() = render("shows-light", AppPrefs.Look.CINEMATIC) {
        ShowList(shows, scanning = false, rescan = {}, onOpen = {}, onPlay = {})
    }

    /** A made-up "frame": sky, ground and a bright sun, enough to judge the scrim and crop. */
    private fun fakeFrame(seed: Int): Bitmap {
        val b = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val skies = intArrayOf(0xFF3B6EA8.toInt(), 0xFFB0603A.toInt(), 0xFF2E5E4E.toInt(), 0xFF6A4C8C.toInt())
        p.shader = android.graphics.LinearGradient(0f, 0f, 0f, 270f, skies[seed % 4], 0xFF101418.toInt(), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 480f, 270f, p)
        p.shader = null
        p.color = 0xFFF2D27A.toInt(); c.drawCircle(120f + seed * 70f, 90f, 40f, p)
        p.color = 0xFF1E2A20.toInt(); c.drawRect(0f, 190f, 480f, 270f, p)
        return b
    }

    @Test fun showsWithFrames() {
        Frames.testSource = { fakeFrame(it.relPath.hashCode().and(7)) }
        try {
            render("shows-frames", AppPrefs.Look.CINEMATIC) { ShowList(shows, scanning = false, rescan = {}, onOpen = {}, onPlay = {}) }
        } finally { Frames.testSource = null }
    }

    @Test fun episodesWithFrames() {
        Frames.testSource = { fakeFrame(it.relPath.hashCode().and(7)) }
        try {
            render("episodes-frames-calm", AppPrefs.Look.CALM) { EpisodeList(shows[0], onBack = {}, onPlay = {}, onMenu = {}) }
        } finally { Frames.testSource = null }
    }
    /** A real arrangement from file paths: two seasons, a special folder, extras and a movie. */
    private fun library(): List<Library.Show> {
        val paths = listOf(
            "Anime/Faro Zero/Season 1/Faro Zero - S01E01.mkv", "Anime/Faro Zero/Season 1/Faro Zero - S01E02.mkv",
            "Anime/Faro Zero/Season 1/Faro Zero - S01E03.mkv",
            "Anime/Faro Zero/Season 2/Faro Zero - S02E01.mkv", "Anime/Faro Zero/Season 2/Faro Zero - S02E02.mkv",
            "Anime/Faro Zero/SPs/[Kiln-Studio] Faro Zero [CM01 30sec. ver.][Ma10p_1080p].mkv",
            "Anime/Faro Zero/SPs/[Kiln-Studio] Faro Zero [2nd Season Trailer][Ma10p_1080p].mkv",
            "Anime/Owaru no Kishi/Owaru No Kishi - S01E01.mkv",
            "Anime/Owaru no Kishi/Specials/[Reel Time] Owaru No Kishi OVA.mkv",
            "Anime/Owaru no Kishi/Specials/[Reel Time] Owaru No Kishi Special - 01-04.mkv",
            "Movies/Inception (2010).mkv",
        )
        var n = 0
        val lib = Library(paths.map { Library.Entry(it, "content://x/${++n}", 1L, hash = "%016x".format(n)) })
        val k = "show:faro-zero|s01e02"
        return lib.shows(mapOf(k to ProgressRecord(k, 600_000, 1_429_000, false, now.minusSeconds(600), "pc"),
            "show:faro-zero|s01e01" to ProgressRecord("show:faro-zero|s01e01", 1_420_000, 1_429_000, true, now.minusSeconds(9000), "pc")))
    }

    @Test fun libraryList() = render("library-list", AppPrefs.Look.CINEMATIC) {
        ShowList(library(), scanning = false, rescan = {}, onOpen = {}, onPlay = {})
    }

    @Test fun librarySeasons() = render("library-seasons", AppPrefs.Look.CINEMATIC) {
        EpisodeList(library().first { it.title == "Faro Zero" }, onBack = {}, onPlay = {}, onMenu = {})
    }

    @Test fun librarySpecials() = render("library-specials", AppPrefs.Look.CINEMATIC) {
        EpisodeList(library().first { it.title == "Owaru No Kishi" }, onBack = {}, onPlay = {}, onMenu = {})
    }
}
