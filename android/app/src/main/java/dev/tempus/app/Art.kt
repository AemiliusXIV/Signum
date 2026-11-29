package dev.tempus.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.util.LruCache
import dev.tempus.core.EpisodeLabel
import dev.tempus.core.Shelf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Official show artwork, only when the user turns it on (it sends show names to TVmaze,
 * AniList and Kitsu, the one time Signum talks to anything but the user's own devices).
 * Wide background or banner images suit the title cards. One show at a time, while the
 * app is open, kept on the phone, and only accepted when the title really matches.
 */
object Art {
    private const val AGENT = "Signum (github.com/AemiliusXIV/Signum)"
    private const val RETRY_MS = 14L * 24 * 3600 * 1000
    const val OWN = "Your image"

    enum class Status { FOUND, MISSING, OFF, WAITING }

    /** A lookup over the whole library, for the progress line and the summary. */
    data class Run(
        val running: Boolean,
        val done: Int,
        val total: Int,
        val current: String? = null,
        val found: List<String> = emptyList(),
        val missing: List<String> = emptyList(),
        val waitingForWifi: Boolean = false,
    )

    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val memory = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    private val _run = MutableStateFlow<Run?>(null)
    val run: StateFlow<Run?> = _run

    fun dismissRun() {
        if (_run.value?.running != true) _run.value = null
    }

    // ------------------------------------------------------------------ reading

    /** Artwork for a show, fetching it if needed (blocking; off the main thread). Null: none, off or not allowed now. */
    suspend fun get(context: Context, show: String): Bitmap? {
        val prefs = AppPrefs(context)
        if (!prefs.fetchArt || show in prefs.artOff) return null
        val key = key(show)
        memory.get(key)?.let { return it }
        val f = file(context, key)
        if (f.exists()) return BitmapFactory.decodeFile(f.path)?.also { memory.put(key, it) }
        if (recentlyMissed(context, show) || !networkAllowed(context)) return null
        return lock.withLock { if (f.exists()) BitmapFactory.decodeFile(f.path) else fetch(context, show) }
    }

    /**
     * Season [n] (2 and up) of a show: AniList's chain of sequels from the show's own entry, so the
     * picture belongs to that show and not to something with a similar name. Null: the show's own
     * picture is the fallback (its entry isn't on AniList, or that season has no wide image).
     */
    suspend fun season(context: Context, show: String, n: Int): Bitmap? {
        if (n <= 1) return get(context, show)
        val prefs = AppPrefs(context)
        if (!prefs.fetchArt || show in prefs.artOff) return null
        get(context, show) // the show's own entry first; its AniList id is kept with it
        val k = "s$n-" + key(show)
        memory.get(k)?.let { return it }
        val f = file(context, k)
        if (f.exists()) return BitmapFactory.decodeFile(f.path)?.also { memory.put(k, it) }
        val missed = store(context).getLong("miss:$k", 0)
        if (System.currentTimeMillis() - missed < RETRY_MS || !networkAllowed(context)) return null
        return lock.withLock {
            if (f.exists()) return@withLock BitmapFactory.decodeFile(f.path)
            // A refused request (too many at once) isn't a miss: try again next time.
            val chain = runCatching { chain(context, show, n) }.getOrElse { return@withLock null }
            val url = chain.getOrNull(n - 1)?.let { runCatching { byId(context, "anilist:$it") }.getOrElse { return@withLock null }?.url }
            val bmp = url?.let { runCatching { download(context, it) }.getOrNull() }
            if (bmp == null) {
                store(context).edit().putLong("miss:$k", System.currentTimeMillis()).apply()
                return@withLock null
            }
            save(f, bmp)
            memory.put(k, bmp)
            TrackerHub.log(context, "artwork: \"$show\" season $n from AniList")
            _version.value++
            bmp
        }
    }

    /** The AniList ids of a show's seasons in order, walked as far as [n] and kept, so each step is asked once. */
    private fun chain(context: Context, show: String, n: Int): List<Int> {
        val k = "chain:" + key(show)
        val chain = store(context).getString(k, null)?.split(',')?.mapNotNull { it.toIntOrNull() }?.toMutableList() ?: mutableListOf()
        if (chain.isEmpty()) {
            val start = store(context).getStringSet("ids:" + key(show), emptySet()).orEmpty()
                .firstOrNull { it.startsWith("anilist:") }?.removePrefix("anilist:")?.toIntOrNull() ?: return chain
            chain += start
        }
        var grew = false
        while (chain.size < n) {
            val next = sequelOf(context, chain.last()) ?: break
            if (next in chain) break
            chain += next
            grew = true
        }
        if (grew || !store(context).contains(k)) store(context).edit().putString(k, chain.joinToString(",")).apply()
        return chain
    }

    /** The next season on AniList: a sequel that's a series (TV first, then ONA or OVA, as some sequels are). */
    private fun sequelOf(context: Context, id: Int): Int? {
        val q = "query(\$i:Int){Media(id:\$i,type:ANIME){relations{edges{relationType node{id type format}}}}}"
        val body = JSONObject().put("query", q).put("variables", JSONObject().put("i", id)).toString()
        val edges = JSONObject(http(context, "https://graphql.anilist.co", body)).optJSONObject("data")?.optJSONObject("Media")
            ?.optJSONObject("relations")?.optJSONArray("edges") ?: return null
        val sequels = (0 until edges.length()).map { edges.getJSONObject(it) }
            .filter { it.optString("relationType") == "SEQUEL" }
            .mapNotNull { it.optJSONObject("node") }
            .filter { it.optString("type") == "ANIME" }
        val rank = listOf("TV", "TV_SHORT", "ONA", "OVA")
        return sequels.filter { it.optString("format") in rank }.minByOrNull { rank.indexOf(it.optString("format")) }?.optInt("id")
    }

    fun status(context: Context, show: String): Status = when {
        show in AppPrefs(context).artOff -> Status.OFF
        file(context, key(show)).exists() -> Status.FOUND
        recentlyMissed(context, show) -> Status.MISSING
        else -> Status.WAITING
    }

    /** "TVmaze", "AniList", "Kitsu" or "Your image". */
    fun source(context: Context, show: String): String? = store(context).getString("src:" + key(show), null)

    /** The other name the user asked to search with, if any. */
    fun alias(context: Context, show: String): String? = store(context).getString("alias:" + key(show), null)

    /** Data used by lookups and downloads so far, in bytes. */
    fun bytesUsed(context: Context): Long = store(context).getLong("bytes", 0)

    fun networkAllowed(context: Context): Boolean {
        if (!AppPrefs(context).artWifiOnly) return true
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    // ------------------------------------------------------------------ the library run

    /** Show names in the library, as artwork is looked up by them. */
    fun libraryShows(context: Context): List<String> =
        LibraryStore.current(context).shows(emptyMap(), AppPrefs(context).placements)
            .filter { it.title != EpisodeLabel.OTHER_GROUP }.map { it.artTitle }.distinct()

    /**
     * Look up every show that has no artwork yet. [again] also retries ones that weren't found
     * recently. Nothing to do: no run (and no banner).
     */
    fun startRun(context: Context, again: Boolean = false) {
        val app = context.applicationContext
        if (_run.value?.running == true || !AppPrefs(app).fetchArt) return
        scope.launch {
            val shows = libraryShows(app)
            if (again) shows.forEach { store(app).edit().remove("miss:" + key(it)).apply() }
            val work = shows.filter { status(app, it) == Status.WAITING }
            // Found before ids were kept: look the id up (no image download), for "same show" hints.
            val unknown = shows.filter { status(app, it) == Status.FOUND && source(app, it) != OWN && !store(app).contains("ids:" + key(it)) }
            if (unknown.isNotEmpty() && networkAllowed(app)) {
                for (s in unknown) lock.withLock {
                    val ids = hits(app, alias(app, s) ?: s).map { it.id }.toSet()
                    store(app).edit().putStringSet("ids:" + key(s), ids).apply()
                }
                _version.value++
            }
            if (work.isEmpty()) return@launch
            if (!networkAllowed(app)) {
                _run.value = Run(false, 0, work.size, waitingForWifi = true)
                return@launch
            }
            val found = mutableListOf<String>()
            val missing = mutableListOf<String>()
            work.forEachIndexed { i, s ->
                _run.value = Run(true, i, work.size, s, found.toList(), missing.toList())
                if (get(app, s) != null) found += s else missing += s
            }
            _run.value = Run(false, work.size, work.size, null, found, missing)
            TrackerHub.log(app, "artwork: found ${found.size} of ${work.size}" + if (missing.isEmpty()) "" else "; not found: ${missing.joinToString()}")
        }
    }

    // ------------------------------------------------------------------ the same show twice

    /**
     * Shows that turned out to be one entry in a database ("Owaru no Kishi" and "Knight of the End"
     * both AniList 12345), minus pairs the user said aren't the same. Only a suggestion: joining is theirs.
     */
    fun sameShows(context: Context, shows: List<String>): List<List<String>> {
        val st = store(context)
        val notSame = st.getStringSet("notsame", emptySet()).orEmpty()
        // Shows sharing any id end up in one group (TVmaze for one name, AniList for both, ...).
        val ids = shows.associateWith { st.getStringSet("ids:" + key(it), emptySet()).orEmpty() }.filterValues { it.isNotEmpty() }
        val groups = mutableListOf<MutableSet<String>>()
        for ((show, its) in ids) {
            val touching = groups.filter { g -> g.any { other -> ids.getValue(other).any(its::contains) } }
            val merged = touching.flatten().toMutableSet().apply { add(show) }
            groups.removeAll(touching)
            groups += merged
        }
        return groups.map { it.sorted() }.filter { g -> g.size > 1 && g.joinToString("|") !in notSame }
    }

    fun notSame(context: Context, group: List<String>) {
        val st = store(context)
        st.edit().putStringSet("notsame", st.getStringSet("notsame", emptySet()).orEmpty() + group.sorted().joinToString("|")).apply()
        _version.value++
    }

    // ------------------------------------------------------------------ fixing one show

    // ------------------------------------------------------------------ shared with the other devices

    private fun slug(show: String) = dev.tempus.core.EpisodeKeys.normalise(show.substringBefore(" · "))

    /** Per-show artwork choices every device follows (spec "Shared choices"). */
    private fun shared(context: Context): Map<String, String> =
        runCatching { ProgressFolders.current(context)?.readAll()?.let(dev.tempus.core.KeyMap::artChoicesFrom) }.getOrNull().orEmpty()

    private fun share(context: Context, show: String, value: String) {
        val folder = ProgressFolders.current(context) ?: return
        runCatching { folder.append(dev.tempus.core.KeyMap.artChoice(slug(show), value, AppPrefs(context).deviceId, java.time.Instant.now())) }
            .onFailure { TrackerHub.log(context, "couldn't share the artwork choice: $it") }
    }

    private val _sharedNotice = MutableStateFlow<String?>(null)
    /** "pc turned artwork on for all your devices": shown once on the Shows screen. */
    val sharedNotice: StateFlow<String?> = _sharedNotice

    fun dismissSharedNotice() {
        _sharedNotice.value = null
    }

    /** Turn artwork on or off on every device (the "also on my other devices" choice). */
    fun shareSetting(context: Context, on: Boolean) {
        val folder = ProgressFolders.current(context) ?: return
        runCatching { folder.append(dev.tempus.core.KeyMap.setting("artwork", if (on) "on" else "off", AppPrefs(context).deviceId, java.time.Instant.now())) }
            .onSuccess { TrackerHub.log(context, "artwork turned ${if (on) "on" else "off"} for all devices") }
    }

    /**
     * Another device turned artwork on or off for all devices: follow it once per change, and say so.
     * This phone's own switch still decides after that.
     */
    fun followShared(context: Context) {
        val prefs = AppPrefs(context)
        val r = runCatching { ProgressFolders.current(context)?.readAll()?.let(dev.tempus.core.KeyMap::settingsFrom)?.get("artwork") }.getOrNull() ?: return
        if (r.device == prefs.deviceId || r.ts.toEpochMilli() <= prefs.artSyncSeen) return
        prefs.artSyncSeen = r.ts.toEpochMilli()
        val on = r.name == "on"
        if (prefs.fetchArt == on) return
        prefs.fetchArt = on
        if (!on) clear(context) else startRun(context)
        _sharedNotice.value = if (on) "${r.device} turned artwork on for all your devices. You can turn it off for this ${context.deviceWord()} in Settings > Library."
        else "${r.device} turned artwork off for all your devices. You can turn it back on for this ${context.deviceWord()} in Settings > Library."
        _version.value++
    }

    /** Search again under another name ("Faro/Zero" for "Faro Zero"). Blank: back to the show's own name. */
    suspend fun searchAs(context: Context, show: String, name: String): Boolean {
        share(context, show, if (name.isBlank()) "" else "alias=${name.trim()}")
        val k = key(show)
        store(context).edit().apply { if (name.isBlank()) remove("alias:$k") else putString("alias:$k", name.trim()) }
            .remove("miss:$k").apply()
        forget(context, show)
        AppPrefs(context).artOff = AppPrefs(context).artOff - show
        return get(context, show) != null
    }

    /** The user's own picture from the phone, cropped by the cards like any other. */
    fun useOwnImage(context: Context, show: String, uri: Uri): Boolean {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return false
        val bmp = decodeScaled(bytes) ?: return false
        val k = key(show)
        save(file(context, k), bmp)
        memory.put(k, bmp)
        store(context).edit().putString("src:$k", OWN).remove("miss:$k").apply()
        AppPrefs(context).artOff = AppPrefs(context).artOff - show
        _version.value++
        return true
    }

    /** "Use a frame instead" for one show, or back to artwork. */
    fun setOff(context: Context, show: String, off: Boolean) {
        val prefs = AppPrefs(context)
        prefs.artOff = if (off) prefs.artOff + show else prefs.artOff - show
        share(context, show, if (off) "frame" else "")
        _version.value++
    }

    /** Throw away this show's image so the next look fetches it fresh. */
    fun forget(context: Context, show: String) {
        val k = key(show)
        file(context, k).delete()
        memory.remove(k)
        store(context).edit().remove("src:$k").remove("miss:$k").remove("ids:$k").remove("chain:$k").apply()
        // Its seasons came from the same entry, so they go too.
        File(context.filesDir, "art").listFiles { f -> f.name.endsWith("-$k.webp") }?.forEach { memory.remove(it.nameWithoutExtension); it.delete() }
        _version.value++
    }

    /** Turning the setting off forgets every image (not the user's other-name searches). */
    fun clear(context: Context) {
        File(context.filesDir, "art").deleteRecursively()
        val s = store(context)
        s.edit().apply { s.all.keys.filter { !it.startsWith("alias:") && it != "bytes" }.forEach { remove(it) } }.apply()
        memory.evictAll()
        _run.value = null
        _version.value++
    }

    // ------------------------------------------------------------------ sources

    /** A show found in a database: its id there ("anilist:20651") and a wide image, if it has one. */
    private data class Hit(val id: String, val url: String?, val source: String)

    private fun hits(context: Context, name: String): Sequence<Hit> = sequence {
        runCatching { tvmaze(context, name) }.getOrNull()?.let { yield(it) }
        runCatching { anilist(context, name) }.getOrNull()?.let { yield(it) }
        runCatching { kitsu(context, name) }.getOrNull()?.let { yield(it) }
    }

    private fun fetch(context: Context, show: String): Bitmap? {
        // What another device already settled for this show: the same entry, the same other name, or a frame.
        val choice = shared(context)[slug(show)]
        if (choice == "frame") {
            AppPrefs(context).artOff = AppPrefs(context).artOff + show
            _version.value++
            return null
        }
        val name = alias(context, show) ?: choice?.takeIf { it.startsWith("alias=") }?.removePrefix("alias=") ?: show
        val k = key(show)
        val exact = choice?.takeIf { it.startsWith("id=") }?.let { runCatching { byId(context, it.removePrefix("id=")) }.getOrNull() }
        // All sources once: the image comes from the first that has one, and every id is kept, since
        // one name may be found on TVmaze and another on AniList.
        val all = if (exact != null) listOf(exact) else hits(context, name).toList()
        val hit = all.firstOrNull { it.url != null }
        val source = hit?.source
        val url = hit?.url
        if (all.isNotEmpty()) store(context).edit().putStringSet("ids:$k", all.map { it.id }.toSet()).apply()
        val bmp = url?.let { runCatching { download(context, it) }.getOrNull() }
        if (bmp == null) {
            store(context).edit().putLong("miss:$k", System.currentTimeMillis()).apply()
            TrackerHub.log(context, "artwork: nothing found for \"$name\"")
            return null
        }
        save(file(context, k), bmp)
        memory.put(k, bmp)
        store(context).edit().putString("src:$k", source).apply()
        // First device to find it says where, so the others show the same picture.
        if (choice == null) hit?.let { share(context, show, "id=${it.id}") }
        TrackerHub.log(context, "artwork: \"$name\" from $source")
        _version.value++
        return bmp
    }

    /** The entry another device chose, fetched exactly ("anilist:12345"). */
    private fun byId(context: Context, id: String): Hit? {
        val (src, n) = id.split(':', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } ?: return null
        return when (src) {
            "tvmaze" -> JSONObject(http(context, "https://api.tvmaze.com/shows/" + enc(n) + "?embed=images", null))
                .let { Hit(id, tvmazeImage(it), "TVmaze") }
            "anilist" -> {
                val q = "query(\$i:Int){Media(id:\$i,type:ANIME){id bannerImage}}"
                val body = JSONObject().put("query", q).put("variables", JSONObject().put("i", n.toInt())).toString()
                val m = JSONObject(http(context, "https://graphql.anilist.co", body)).optJSONObject("data")?.optJSONObject("Media") ?: return null
                Hit(id, m.optString("bannerImage").takeIf { it.startsWith("https://") }, "AniList")
            }
            "kitsu" -> {
                val a = JSONObject(http(context, "https://kitsu.io/api/edge/anime/" + enc(n), null, "application/vnd.api+json"))
                    .optJSONObject("data")?.optJSONObject("attributes") ?: return null
                val cover = a.optJSONObject("coverImage")
                Hit(id, cover?.let { (it.optString("original").ifEmpty { it.optString("large") }).takeIf { u -> u.startsWith("https://") } }, "Kitsu")
            }
            else -> null
        }
    }

    /** TVmaze: free, no key. Its "background" images are wide; banners are a fallback. */
    private fun tvmaze(context: Context, show: String): Hit? {
        val o = JSONObject(http(context, "https://api.tvmaze.com/singlesearch/shows?embed=images&q=" + enc(show), null))
        if (!same(o.optString("name"), show)) return null
        return Hit("tvmaze:" + o.optInt("id"), tvmazeImage(o), "TVmaze")
    }

    private fun tvmazeImage(o: JSONObject): String? {
        val images = o.optJSONObject("_embedded")?.optJSONArray("images") ?: return null
        fun pick(type: String) = (0 until images.length()).map { images.getJSONObject(it) }
            .filter { it.optString("type") == type }
            .sortedByDescending { it.optBoolean("main") }
            .firstNotNullOfOrNull { it.optJSONObject("resolutions")?.optJSONObject("original")?.optString("url")?.ifEmpty { null } }
        return pick("background") ?: pick("banner")
    }

    /** AniList: free, no key, wide banners for most anime. */
    private fun anilist(context: Context, show: String): Hit? {
        val q = "query(\$s:String){Media(search:\$s,type:ANIME){id title{romaji english native} synonyms bannerImage}}"
        val body = JSONObject().put("query", q).put("variables", JSONObject().put("s", show)).toString()
        val m = JSONObject(http(context, "https://graphql.anilist.co", body)).optJSONObject("data")?.optJSONObject("Media") ?: return null
        val t = m.optJSONObject("title")
        val names = listOfNotNull(t?.optString("romaji"), t?.optString("english"), t?.optString("native")) +
            (0 until (m.optJSONArray("synonyms")?.length() ?: 0)).map { m.getJSONArray("synonyms").getString(it) }
        if (names.none { same(it, show) }) return null
        return Hit("anilist:" + m.optInt("id"), m.optString("bannerImage").takeIf { it.startsWith("https://") }, "AniList")
    }

    /** Kitsu: free, no key; its "cover" images are wide banners too. Catches anime AniList misses. */
    private fun kitsu(context: Context, show: String): Hit? {
        val o = JSONObject(http(context, "https://kitsu.io/api/edge/anime?page%5Blimit%5D=3&filter%5Btext%5D=" + enc(show), null, "application/vnd.api+json"))
        val data = o.optJSONArray("data") ?: return null
        for (i in 0 until data.length()) {
            val a = data.getJSONObject(i).optJSONObject("attributes") ?: continue
            val titles = a.optJSONObject("titles")
            val names = listOfNotNull(a.optString("canonicalTitle")) +
                (titles?.keys()?.asSequence()?.map { titles.optString(it) }?.toList().orEmpty()) +
                (0 until (a.optJSONArray("abbreviatedTitles")?.length() ?: 0)).map { a.getJSONArray("abbreviatedTitles").getString(it) }
            if (names.none { same(it, show) }) continue
            val cover = a.optJSONObject("coverImage")
            val url = cover?.let { (it.optString("original").ifEmpty { it.optString("large") }).takeIf { u -> u.startsWith("https://") } }
            return Hit("kitsu:" + data.getJSONObject(i).optString("id"), url, "Kitsu")
        }
        return null
    }

    /** "Faro/Zero" = "Faro Zero"; "47: Forty Seven" = "47". Starting the same way is enough, with the whole of ours. */
    private fun same(theirs: String, ours: String): Boolean {
        val a = Shelf.words(theirs)
        val b = Shelf.words(ours)
        return b.isNotEmpty() && (a == b || a.startsWith("$b "))
    }

    private fun http(context: Context, url: String, postJson: String?, accept: String = "application/json"): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 10000
            c.setRequestProperty("User-Agent", AGENT)
            c.setRequestProperty("Accept", accept)
            if (postJson != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(postJson.toByteArray()) }
                count(context, postJson.length.toLong())
            }
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            val text = c.inputStream.bufferedReader().readText()
            count(context, text.length.toLong() + 600) // body plus rough headers
            return text
        } finally {
            c.disconnect()
        }
    }

    private fun download(context: Context, url: String): Bitmap? {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 15000
            c.setRequestProperty("User-Agent", AGENT)
            if (c.responseCode !in 200..299) return null
            val bytes = c.inputStream.use { it.readBytes() }
            count(context, bytes.size.toLong() + 600)
            return decodeScaled(bytes)
        } finally {
            c.disconnect()
        }
    }

    /** At most ~1000 px wide; the cards never need more. */
    private fun decodeScaled(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 1000) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun count(context: Context, n: Long) {
        val s = store(context)
        s.edit().putLong("bytes", s.getLong("bytes", 0) + n).apply()
    }

    private fun recentlyMissed(context: Context, show: String) =
        System.currentTimeMillis() - store(context).getLong("miss:" + key(show), 0) < RETRY_MS

    private fun save(f: File, b: Bitmap) {
        f.parentFile?.mkdirs()
        @Suppress("DEPRECATION")
        val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        f.outputStream().use { b.compress(format, 85, it) }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun store(context: Context) = context.getSharedPreferences("art", Context.MODE_PRIVATE)

    private fun key(show: String) =
        MessageDigest.getInstance("SHA-1").digest(Shelf.words(show).toByteArray()).joinToString("") { "%02x".format(it) }

    private fun file(context: Context, key: String) = File(File(context.filesDir, "art"), "$key.webp")
}
