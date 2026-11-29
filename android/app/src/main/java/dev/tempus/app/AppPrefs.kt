package dev.tempus.app

import android.content.Context
import android.net.Uri
import android.os.Build
import dev.tempus.core.Progress
import dev.tempus.core.SessionTracker

/** Small settings store. Read fresh by the tracker each poll, so changes apply right away. */
private fun animationsOff(context: Context) =
    android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

class AppPrefs(context: Context) {
    private val app = context.applicationContext
    private val p = context.getSharedPreferences("tempus", Context.MODE_PRIVATE)

    enum class NoticeStyle { POPUP, TRAY, OFF }
    enum class SyncMode { BUILTIN, FOLDER }
    enum class EngineRun { ALWAYS, WHILE_WATCHING }

    /** Built-in sync for new installs; installs that already use a Syncthing folder keep it until they switch. */
    var syncMode: SyncMode
        get() = p.getString("syncMode", null)?.let { runCatching { SyncMode.valueOf(it) }.getOrNull() }
            ?: if (syncTree != null) SyncMode.FOLDER else SyncMode.BUILTIN
        set(v) = p.edit().putString("syncMode", v.name).apply()

    /** Always on keeps two phones in step without a PC; while watching saves battery. */
    var engineRun: EngineRun
        get() = p.getString("engineRun", null)?.let { runCatching { EngineRun.valueOf(it) }.getOrNull() } ?: EngineRun.ALWAYS
        set(v) = p.edit().putString("engineRun", v.name).apply()

    var syncTree: Uri?
        get() = p.getString("syncTree", null)?.let(Uri::parse)
        set(v) = p.edit().putString("syncTree", v?.toString()).apply()

    var videoTrees: List<Uri>
        get() = p.getStringSet("videoTrees", emptySet()).orEmpty().sorted().map(Uri::parse)
        set(v) = p.edit().putStringSet("videoTrees", v.map(Uri::toString).toSet()).apply()

    var deviceId: String
        get() = p.getString("deviceId", null) ?: Progress.suggestDeviceId(Build.MODEL)
        set(v) = p.edit().putString("deviceId", v).apply()

    /** A name was chosen and saved; until then [deviceId] is only the suggestion from the model name. */
    val hasDeviceId: Boolean get() = p.contains("deviceId")

    /** This phone's own sync engine ID, so its name file isn't mistaken for another device's. */
    var engineId: String
        get() = p.getString("engineId", "") ?: ""
        set(v) = p.edit().putString("engineId", v).apply()

    /** False until the user has looked at the name once; two phones of the same model would clash. */
    var deviceIdConfirmed: Boolean
        get() = p.getBoolean("deviceIdConfirmed", false)
        set(v) = p.edit().putBoolean("deviceIdConfirmed", v).apply()

    /** The step-by-step introduction has been finished (or skipped) once. */
    var onboardingDone: Boolean
        get() = p.getBoolean("onboardingDone", false)
        set(v) = p.edit().putBoolean("onboardingDone", v).apply()

    var autoResume: Boolean
        get() = p.getBoolean("autoResume", true)
        set(v) = p.edit().putBoolean("autoResume", v).apply()

    /** Jump, ask first, or leave VLC where it is. Older installs only had the on/off switch. */
    var resumeMode: SessionTracker.ResumeMode
        get() = p.getString("resumeMode", null)?.let { runCatching { SessionTracker.ResumeMode.valueOf(it) }.getOrNull() }
            ?: if (autoResume) SessionTracker.ResumeMode.JUMP else SessionTracker.ResumeMode.OFF
        set(v) = p.edit().putString("resumeMode", v.name).apply()

    var rewindSeconds: Int
        get() = p.getInt("rewindSeconds", 0)
        set(v) = p.edit().putInt("rewindSeconds", v).apply()

    var watchedAtPercent: Int
        get() = p.getInt("watchedAtPercent", 90)
        set(v) = p.edit().putInt("watchedAtPercent", v).apply()

    var restartFinished: Boolean
        get() = p.getBoolean("restartFinished", true)
        set(v) = p.edit().putBoolean("restartFinished", v).apply()

    fun trackerOptions() = SessionTracker.Options(resumeMode, rewindSeconds * 1000L, watchedAtPercent / 100.0, restartFinished)

    enum class Look { CINEMATIC, CALM }

    /** Calm by default when the system has animations turned off. */
    fun look(context: Context): Look =
        p.getString("look", null)?.let { runCatching { Look.valueOf(it) }.getOrNull() }
            ?: if (animationsOff(context)) Look.CALM else Look.CINEMATIC

    fun setLook(v: Look) = p.edit().putString("look", v.name).apply()

    /** Starred shows (by show name): pinned on top, and their own view in the menu. */
    var favourites: Set<String>
        get() = p.getStringSet("favourites", emptySet()).orEmpty()
        set(v) {
            p.edit().putStringSet("favourites", v).apply()
            favouritesVersion.value++
        }

    /** Starring is shared: a `fav:` line every device follows (spec "Shared choices"). */
    fun toggleFavourite(show: String): Boolean {
        val now = show !in favourites
        favourites = if (now) favourites + show else favourites - show
        val line = dev.tempus.core.KeyMap.favourite(dev.tempus.core.EpisodeKeys.normalise(show), now, deviceId, java.time.Instant.now())
        Thread { runCatching { ProgressFolders.current(app)?.append(line) } }.start()
        return now
    }

    /** Stars set or cleared on other devices, for the shows in [titles]. Reads the folder: call off the main thread. */
    fun followFavourites(titles: Collection<String>) {
        val shared = runCatching { ProgressFolders.current(app)?.readAll()?.let(dev.tempus.core.KeyMap::favouritesFrom) }.getOrNull() ?: return
        val next = favourites.toMutableSet()
        for (t in titles) shared[dev.tempus.core.EpisodeKeys.normalise(t)]?.let { on -> if (on) next += t else next -= t }
        if (next != favourites) favourites = next
        // Stars from before they were shared: share them once.
        val folder = ProgressFolders.current(app) ?: return
        for (t in favourites.filter { dev.tempus.core.EpisodeKeys.normalise(it) !in shared })
            runCatching { folder.append(dev.tempus.core.KeyMap.favourite(dev.tempus.core.EpisodeKeys.normalise(t), true, deviceId, java.time.Instant.now())) }
    }

    companion object {
        /** Bumped on every change, so open lists re-sort. */
        val favouritesVersion = kotlinx.coroutines.flow.MutableStateFlow(0)
    }

    enum class ThemeMode { SYSTEM, LIGHT, DARK }

    var themeMode: ThemeMode
        get() = p.getString("themeMode", null)?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM
        set(v) = p.edit().putString("themeMode", v.name).apply()

    /** Shows list: most recently watched (on any device) first, instead of A to Z. */
    var sortRecent: Boolean
        get() = p.getBoolean("sortRecent", false)
        set(v) = p.edit().putBoolean("sortRecent", v).apply()

    /** Coming back to Signum (after VLC, say) opens the show you were in, not the list. */
    var reopenShow: Boolean
        get() = p.getBoolean("reopenShow", true)
        set(v) = p.edit().putBoolean("reopenShow", v).apply()

    /** The show open in Shows, kept even when Android closes Signum in the background. */
    var lastShow: String?
        get() = p.getString("lastShow", null)
        set(v) = p.edit().putString("lastShow", v).apply()

    enum class SeasonLayout { INSIDE, CARDS, ONE_LIST }

    /** Seasons as sections inside one show (default), as cards of their own, or one long list. */
    var seasonLayout: SeasonLayout
        get() = p.getString("seasonLayout", null)?.let { runCatching { SeasonLayout.valueOf(it) }.getOrNull() } ?: SeasonLayout.INSIDE
        set(v) = p.edit().putString("seasonLayout", v.name).apply()

    /** Trailers, commercials, openings and menus under each show. */
    var showExtras: Boolean
        get() = p.getBoolean("showExtras", true)
        set(v) = p.edit().putBoolean("showExtras", v).apply()

    /** Opt-in: fetch official artwork from TVmaze / AniList (sends show names there). */
    var fetchArt: Boolean
        get() = p.getBoolean("fetchArt", false)
        set(v) = p.edit().putBoolean("fetchArt", v).apply()

    /** The newest shared "artwork" choice from another device this phone has followed (epoch ms). */
    var artSyncSeen: Long
        get() = p.getLong("artSyncSeen", 0)
        set(v) = p.edit().putLong("artSyncSeen", v).apply()

    /** Artwork lookups only on Wi-Fi (or another unmetered network). */
    var artWifiOnly: Boolean
        get() = p.getBoolean("artWifiOnly", false)
        set(v) = p.edit().putBoolean("artWifiOnly", v).apply()

    /** Shows where the user chose "Use a frame instead". */
    var artOff: Set<String>
        get() = p.getStringSet("artOff", emptySet()).orEmpty()
        set(v) = p.edit().putStringSet("artOff", v).apply()

    /** Ask GitHub once a day whether a newer release is out. */
    var checkUpdates: Boolean
        get() = p.getBoolean("checkUpdates", true)
        set(v) = p.edit().putBoolean("checkUpdates", v).apply()

    var lastUpdateCheck: Long
        get() = p.getLong("lastUpdateCheck", 0)
        set(v) = p.edit().putLong("lastUpdateCheck", v).apply()

    /** Newest release seen at the last check, so the reminder survives a restart without asking again. */
    var latestSeen: String?
        get() = p.getString("latestSeen", null)
        set(v) = p.edit().putString("latestSeen", v).apply()

    var latestSeenUrl: String?
        get() = p.getString("latestSeenUrl", null)
        set(v) = p.edit().putString("latestSeenUrl", v).apply()

    /** The newest release seen at the last check (Updates.Release as JSON), so the reminder survives a restart. */
    var latestRelease: String?
        get() = p.getString("latestRelease", null)
        set(v) = p.edit().putString("latestRelease", v).apply()

    /** The release the user said "Later" to. */
    var updateLater: String?
        get() = p.getString("updateLater", null)
        set(v) = p.edit().putString("updateLater", v).apply()

    /** Experiment: open VLC in a task of its own, so swiping back from the player lands in Signum. */
    var returnToTempus: Boolean
        get() = p.getBoolean("returnToTempus", false)
        set(v) = p.edit().putBoolean("returnToTempus", v).apply()

    /** "Belongs to…" choices, by file path. Display only, this phone only. */
    var placements: Map<String, dev.tempus.core.Shelf.Placement>
        get() = runCatching {
            val o = org.json.JSONObject(p.getString("placements", "{}")!!)
            o.keys().asSequence().associateWith { k ->
                val v = o.getJSONObject(k)
                dev.tempus.core.Shelf.Placement(
                    v.optString("show").ifEmpty { null },
                    v.optString("kind").ifEmpty { null }?.let { runCatching { dev.tempus.core.Shelf.Kind.valueOf(it) }.getOrNull() },
                )
            }
        }.getOrDefault(emptyMap())
        set(v) {
            val o = org.json.JSONObject()
            for ((k, pl) in v) o.put(k, org.json.JSONObject().put("show", pl.show ?: "").put("kind", pl.kind?.name ?: ""))
            p.edit().putString("placements", o.toString()).apply()
        }

    /** Spoiler guard: blur frames of episodes not started yet. On by default in Calm only. */
    fun hideUnwatchedFrames(calm: Boolean): Boolean = p.getBoolean("hideUnwatchedFrames", calm).let {
        if (p.contains("hideUnwatchedFrames")) it else calm
    }

    fun setHideUnwatchedFrames(v: Boolean) = p.edit().putBoolean("hideUnwatchedFrames", v).apply()

    /** Android 12+: take primary colours from the wallpaper instead of the gold. */
    var wallpaperColours: Boolean
        get() = p.getBoolean("wallpaperColours", false)
        set(v) = p.edit().putBoolean("wallpaperColours", v).apply()

    var noticeStyle: NoticeStyle
        get() = p.getString("noticeStyle", null)?.let { runCatching { NoticeStyle.valueOf(it) }.getOrNull() }
            // Before this setting there was a plain on/off switch.
            ?: if (p.getBoolean("notifyOnResume", true)) NoticeStyle.POPUP else NoticeStyle.OFF
        set(v) = p.edit().putString("noticeStyle", v.name).apply()

    /** How long the pop-up style stays, in seconds. */
    var noticeSeconds: Int
        get() = p.getInt("noticeSeconds", 5)
        set(v) = p.edit().putInt("noticeSeconds", v).apply()

    /** Same-device jumps (VLC's memory vs our last save) are correct but not news. */
    var noticeOnlyFromOtherDevices: Boolean
        get() = p.getBoolean("noticeOnlyFromOtherDevices", true)
        set(v) = p.edit().putBoolean("noticeOnlyFromOtherDevices", v).apply()
}
