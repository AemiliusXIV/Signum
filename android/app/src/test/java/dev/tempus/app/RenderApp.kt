package dev.tempus.app

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The real activity drawn to PNGs in build/renders (menu, Settings, Help, first-run steps). Not a behaviour test. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-night-xxhdpi")
class RenderApp {
    @get:Rule val rule = createEmptyComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun save(name: String) {
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        File("build/renders").mkdirs()
        File("build/renders/$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun go(screen: String) {
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText(screen).onFirst().performClick()
    }

    @Test
    fun menuSettingsHelp() {
        AppPrefs(ctx).apply { onboardingDone = true; deviceIdConfirmed = true; deviceId = "phone" }
        ActivityScenario.launch(MainActivity::class.java).use {
            save("app-home")
            rule.onNodeWithContentDescription("Menu").performClick()
            save("app-menu")
            rule.onAllNodesWithText("Settings").onFirst().performClick()
            save("settings-1")
            rule.onNode(hasScrollAction()).performScrollToNode(hasText("How shows are listed"))
            save("settings-2")
            rule.onNode(hasScrollAction()).performScrollToNode(hasText("Advanced"))
            save("settings-3")
            go("Help & About")
            save("help")
        }
    }

    @Test
    fun firstRun() {
        ActivityScenario.launch(MainActivity::class.java).use {
            save("intro-0")
            rule.onNodeWithText("Get started").performClick()
            save("intro-1")
            // Past the five-second notice, then VLC, to the access and notifications step.
            rule.mainClock.advanceTimeBy(6_000)
            rule.onNodeWithText("I understand").performClick()
            save("intro-2")
            rule.onNodeWithText("Next").performClick()
            save("intro-3")
        }
    }
    /** A small library on disk, as the app's own scan would leave it. */
    private fun seedLibrary() {
        val paths = listOf(
            "Anime/Faro Zero/Season 1/Faro Zero - S01E01.mkv", "Anime/Faro Zero/Season 1/Faro Zero - S01E02.mkv",
            "Anime/Faro Zero/Season 2/Faro Zero - S02E01.mkv", "Anime/Owaru no Kishi/Owaru No Kishi - S01E01.mkv",
            "Anime/Owaru no Kishi/Specials/[Reel Time] Owaru No Kishi OVA.mkv", "Anime/Hushfield/Hushfield - S01E01.mkv",
            "TV/Sevrin/Sevrin - S01E01.mkv",
        )
        val arr = org.json.JSONArray()
        paths.forEachIndexed { i, p -> arr.put(org.json.JSONObject().put("p", p).put("u", "content://x/$i").put("s", 1L).put("h", "%016x".format(i))) }
        File(ctx.filesDir, "library.json").writeText(arr.toString())
        LibraryStore.forget()
        AppPrefs(ctx).apply { onboardingDone = true; deviceIdConfirmed = true; deviceId = "tablet" }
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-night-xhdpi")
    fun tabletLandscape() {
        seedLibrary()
        ActivityScenario.launch(MainActivity::class.java).use {
            save("tablet-landscape")
            rule.onAllNodesWithText("Faro Zero", substring = true, ignoreCase = true, useUnmergedTree = true).onFirst().performClick()
            save("tablet-landscape-open")
        }
    }

    @Test @Config(qualifiers = "w800dp-h1280dp-night-xhdpi")
    fun tabletPortrait() {
        seedLibrary()
        ActivityScenario.launch(MainActivity::class.java).use { save("tablet-portrait") }
    }
}
