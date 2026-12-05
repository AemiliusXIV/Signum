package dev.tempus.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.tempus.core.KeyMap
import dev.tempus.core.ProgressRecord
import dev.tempus.core.Shelf
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.security.MessageDigest
import java.time.Instant

/**
 * The README pictures for the phone, from the made-up shows in testdata/demo (names, history, artwork),
 * so no real show, release name or folder ends up in them. Drawn to build/renders/demo-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenderDemo {
    @get:Rule val rule = createEmptyComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val demoDir = File("../../testdata/demo")
    private val demo by lazy { JSONObject(File(demoDir, "demo.json").readText()) }

    private fun save(name: String) {
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        File("build/renders").mkdirs()
        File("build/renders/demo-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** "Videos/Northbound/Season 1/Northbound - S01E01 - First Light.mkv" and so on. */
    private fun relPaths(): List<String> {
        val files = demo.getJSONObject("files")
        return files.keys().asSequence().flatMap { folder ->
            val f = files.getJSONObject(folder)
            val titles = f.getJSONArray("titles")
            (0 until titles.length()).map { i ->
                "Videos/$folder/" + f.getString("pattern").replace("{e:02}", "%02d".format(i + 1)).replace("{t}", titles.getString(i))
            }
        }.toList()
    }

    private fun records(now: Instant): List<ProgressRecord> {
        val lengths = demo.getJSONObject("lengthMinutes")
        val names = relPaths()
        val out = mutableListOf<ProgressRecord>()
        val recs = demo.getJSONArray("records")
        for (i in 0 until recs.length()) {
            val r = recs.getJSONObject(i)
            val pattern = r.getString("key")
            val range = Regex("""\{(\d+)-(\d+)\}""").find(pattern)
            val keys = if (range == null) listOf(pattern)
            else (range.groupValues[1].toInt()..range.groupValues[2].toInt()).map { pattern.replace(range.value, "%02d".format(it)) }
            for (key in keys) {
                val dur = (lengths.getDouble(KeyMap.showOf(key)!!) * 60_000).toLong()
                val watched = r.optBoolean("watched")
                val pos = if (watched) dur - 60_000 else (r.getDouble("posMinutes") * 60_000).toLong()
                val ts = now.minusSeconds((r.getDouble("hoursAgo") * 3600).toLong())
                val name = names.firstOrNull { dev.tempus.core.EpisodeKeys.fromPath(it) == key }?.substringAfterLast('/')
                out += ProgressRecord(key, pos, dur, watched, ts, r.getString("device"), name = name)
            }
        }
        val favs = demo.getJSONArray("favourites")
        for (i in 0 until favs.length()) out += KeyMap.favourite(favs.getString(i), true, "phone", now.minusSeconds(300 * 3600))
        return out
    }

    /** Same names the app's artwork store uses: a hash of the show's words, "s2-" in front for a season. */
    private fun artKey(show: String) =
        MessageDigest.getInstance("SHA-1").digest(Shelf.words(show).toByteArray()).joinToString("") { "%02x".format(it) }

    private fun seed() {
        val paths = relPaths()
        val arr = JSONArray()
        paths.forEachIndexed { i, p -> arr.put(JSONObject().put("p", p).put("u", "content://demo/$i").put("s", 1L).put("h", "%016x".format(i))) }
        File(ctx.filesDir, "library.json").writeText(arr.toString())
        LibraryStore.forget()

        val folder = ProgressFolders.engineDir(ctx).apply { mkdirs() }
        File(folder, "progress-desktop.jsonl").writeText(records(Instant.now()).joinToString("\n") { it.toJsonLine() } + "\n")

        val art = File(ctx.filesDir, "art").apply { mkdirs() }
        val shows = mapOf(
            "northbound" to "Northbound", "northbound_s2" to "s2:Northbound", "the-lighthouse-keepers" to "The Lighthouse Keepers",
            "paper-moons" to "Paper Moons", "paper-moons-tidewater" to "Paper Moons Tidewater",
            "glasshouse" to "Glasshouse", "glasshouse_s2" to "s2:Glasshouse",
        )
        for ((file, show) in shows) {
            val bmp = BitmapFactory.decodeFile(File(demoDir, "art/$file.jpg").path) ?: continue
            val key = if (show.startsWith("s2:")) "s2-" + artKey(show.removePrefix("s2:")) else artKey(show)
            @Suppress("DEPRECATION")
            File(art, "$key.webp").outputStream().use { bmp.compress(Bitmap.CompressFormat.WEBP, 90, it) }
        }
        // Saltwater has no picture on purpose (it shows Signum's own title card): don't go looking for one.
        ctx.getSharedPreferences("art", Context.MODE_PRIVATE).edit().putLong("miss:" + artKey("Saltwater"), System.currentTimeMillis()).commit()
        // Episode frames: the show's own picture, so the episode rows aren't empty squares.
        Frames.testSource = { entry ->
            val name = entry.relPath.split('/').getOrNull(1)?.lowercase()?.replace(' ', '-')
            name?.let { File(demoDir, "art/$it.jpg") }?.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
        }

        // A set-up phone: notification access granted, tracker idle (so the header shows the last watched).
        android.provider.Settings.Secure.putString(
            ctx.contentResolver, "enabled_notification_listeners",
            android.content.ComponentName(ctx, SessionListener::class.java).flattenToString(),
        )
        TrackerHub.setStatus("Waiting for VLC")
        AppPrefs(ctx).apply {
            onboardingDone = true; deviceIdConfirmed = true; deviceId = "phone"
            syncMode = AppPrefs.SyncMode.BUILTIN
            fetchArt = true; artWifiOnly = false; sortRecent = true
            favourites = setOf("Northbound")
            lastShow = null // every shot starts on the list
        }
    }

    private fun shoot(theme: String) {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            rule.mainClock.advanceTimeBy(2_000)
            save("phone-shows-$theme")
            rule.onAllNodesWithContentDescription("Northbound", substring = true).onFirst().performClick()
            rule.mainClock.advanceTimeBy(1_000)
            save("phone-show-$theme")
        }
    }

    @Test @Config(sdk = [35], qualifiers = "w400dp-h860dp-night-xxhdpi")
    fun phoneDark() = shoot("dark")

    @Test @Config(sdk = [35], qualifiers = "w400dp-h860dp-notnight-xxhdpi")
    fun phoneLight() = shoot("light")

    /** A series tab with its own film and special under headings (tall, so they're in view). */
    @Test @Config(sdk = [35], qualifiers = "w400dp-h1500dp-night-xxhdpi")
    fun phoneFilms() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            rule.mainClock.advanceTimeBy(2_000)
            rule.onAllNodesWithContentDescription("Paper Moons", substring = true).onFirst().performClick()
            rule.mainClock.advanceTimeBy(1_000)
            rule.onAllNodesWithText("Paper Moons  ✓").onFirst().performClick()
            rule.mainClock.advanceTimeBy(1_000)
            save("phone-films")
        }
    }

    @Test @Config(sdk = [35], qualifiers = "w1280dp-h800dp-night-xhdpi")
    fun tablet() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            rule.mainClock.advanceTimeBy(2_000)
            rule.onAllNodesWithContentDescription("Northbound", substring = true).onFirst().performClick()
            rule.mainClock.advanceTimeBy(1_000)
            save("tablet")
        }
    }
}
