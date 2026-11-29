package dev.tempus.app

import android.content.Context
import dev.tempus.core.Pairing
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.security.SecureRandom

/**
 * Signum's own Syncthing engine on Android: the binary ships as libsyncthing.so
 * (an executable; jniLibs is the only place Android lets an app run one from) and
 * runs with its own settings, identity and port, driven over its local REST API.
 * Mirrors the PC's EngineHost. Blocking calls: use from a background thread.
 */
private const val LOCKED_GUI_PASSWORD = "\$2a\$10\$bxElpxkqzfiuI9ZRyuslt.Ybc.k1kMeOHYCw1KwJrqBzrYt8K0URi"

class EngineController(private val context: Context) {
    /** [lastSeen] is when the engine last had a connection to it (null if never). */
    data class Device(val id: String, val name: String, val connected: Boolean, val lastSeen: java.time.Instant? = null)

    val home = File(context.filesDir, "engine")
    val syncDir = ProgressFolders.engineDir(context)
    private val exe = File(context.applicationInfo.nativeLibraryDir, "libsyncthing.so")

    @Volatile private var process: Process? = null
    @Volatile private var guiPort = 0
    @Volatile private var apiKey = ""
    @Volatile var deviceId = ""; private set
    @Volatile var startedAtMs = 0L; private set

    val running get() = process?.isAlive == true && deviceId.isNotEmpty()

    fun start() {
        if (running) return
        check(exe.exists()) { "sync engine missing at $exe" }
        home.mkdirs()
        syncDir.mkdirs()
        val config = File(home, "config.xml")
        if (!config.exists()) run("generate", "--home=${home.path}")
        // Also when a first start was cut short right after the engine wrote its settings.
        if (!config.readText().contains("tcp://0.0.0.0:${Pairing.LISTEN_PORT}")) patchConfig(config)
        lockGui(config)

        apiKey = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { String.format(java.util.Locale.ROOT, "%02x", it) }
        guiPort = ServerSocket(0).use { it.localPort }
        val pb = ProcessBuilder(
            exe.path, "serve", "--home=${home.path}", "--no-browser", "--no-restart", "--no-upgrade",
            "--gui-address=127.0.0.1:$guiPort", "--gui-apikey=$apiKey", "--log-file=${File(home, "engine.log").path}",
        )
        pb.environment().apply {
            put("STNODEFAULTFOLDER", "1")
            put("STNOUPGRADE", "1")
            put("HOME", home.path)
            put("TMPDIR", context.cacheDir.path)
        }
        pb.redirectErrorStream(true)
        pb.redirectOutput(File(home, "stdout.log"))
        process = pb.start()

        var lastError: Throwable? = null
        repeat(60) {
            if (deviceId.isEmpty() && process?.isAlive == true) {
                runCatching { deviceId = get("rest/system/status").getString("myID") }.onFailure { lastError = it }
                if (deviceId.isEmpty()) Thread.sleep(500)
            }
        }
        if (deviceId.isEmpty()) {
            // Say why, or the next failure is as blind as the first one was.
            val exited = process?.let { if (it.isAlive) null else it.exitValue() }
            val out = runCatching { File(home, "stdout.log").readText().takeLast(400) }.getOrDefault("")
            process?.destroyForcibly()
            process = null
            error(buildString {
                append(if (exited != null) "sync engine exited ($exited)" else "sync engine not answering")
                lastError?.let { append("; last error: ${it.javaClass.simpleName}: ${it.message}") }
                if (out.isNotBlank()) append("; output: ").append(out.trim())
            })
        }
        startedAtMs = System.currentTimeMillis()
        AppPrefs(context).engineId = deviceId
        ensureFolder()
        runCatching { ensureIntroducers() }
        // Other devices should see "phone", not the phone model the engine guesses.
        runCatching { announceName(AppPrefs(context).deviceId) }
    }

    /** What this device puts in its QR code; [session] is new for every code shown. */
    fun invite(name: String, session: String) = Pairing.Invite(deviceId, name, lanAddresses(), session)

    /**
     * Our name, for every paired device: a small name-<id>.txt in the shared folder, which
     * syncs like the progress files, so a rename shows up everywhere within seconds. Also our
     * own engine config, which is what a device asking to pair sees first.
     */
    fun announceName(name: String) {
        val f = File(syncDir, "name-$deviceId.txt")
        if (!f.exists() || f.readText().trim() != name) {
            syncDir.mkdirs()
            f.writeText(name)
            runCatching { scanNow(f.name) }
        }
        val me = get("rest/config/devices/$deviceId")
        if (me.optString("name") != name) put("rest/config/devices/$deviceId", me.put("name", name))
    }

    /** The name a device announced for itself, if its name file has arrived. */
    private fun announcedName(id: String): String? =
        runCatching { File(syncDir, "name-$id.txt").readText().trim().take(40) }.getOrNull()?.ifEmpty { null }

    /** What the scanned QR offered: trust that device and share the folder with it. */
    fun pairWith(invite: Pairing.Invite) = trust(invite.deviceId, invite.name, invite.addresses)

    fun pending(): List<Pair<String, String>> {
        val o = get("rest/cluster/pending/devices")
        return o.keys().asSequence().map { id -> id to (o.optJSONObject(id)?.optString("name")?.ifEmpty { null } ?: "device") }.toList()
    }

    /** Trust the device and share the folder with it. */
    fun accept(id: String, name: String) = trust(id, name, emptyList())

    fun reject(id: String) {
        request("DELETE", "rest/cluster/pending/devices?device=$id", null)
    }

    /**
     * Introducer both ways, so a new device pairs once with any device already in the
     * group and learns the rest from it (Syncthing's own "introducer" feature).
     */
    private fun trust(id: String, name: String, addresses: List<String>) {
        put("rest/config/devices/$id", JSONObject()
            .put("deviceID", id).put("name", name).put("addresses", JSONArray(addresses + "dynamic"))
            .put("introducer", true).put("autoAcceptFolders", false))
        shareFolderWith(id)
    }

    private fun shareFolderWith(id: String) {
        val folder = get("rest/config/folders/${Pairing.FOLDER_ID}")
        val devices = folder.getJSONArray("devices")
        if ((0 until devices.length()).none { devices.getJSONObject(it).getString("deviceID") == id }) {
            devices.put(JSONObject().put("deviceID", id))
            put("rest/config/folders/${Pairing.FOLDER_ID}", folder)
        }
    }

    /** "Remove this device": no more syncing with it from here. The caller tells the other devices. */
    fun remove(id: String) {
        val folder = get("rest/config/folders/${Pairing.FOLDER_ID}")
        val devices = folder.getJSONArray("devices")
        val kept = JSONArray()
        for (i in 0 until devices.length()) if (devices.getJSONObject(i).getString("deviceID") != id) kept.put(devices.getJSONObject(i))
        put("rest/config/folders/${Pairing.FOLDER_ID}", folder.put("devices", kept))
        request("DELETE", "rest/config/devices/$id", null)
    }

    /** Devices removed on another device (spec "Shared choices", `gone:`) leave this engine too. Returns how many. */
    fun applyRemovals(gone: Set<String>): Int {
        if (gone.isEmpty()) return 0
        val list = getArray("rest/config/devices")
        val ids = (0 until list.length()).map { list.getJSONObject(it).getString("deviceID") }
        return ids.count { id -> id != deviceId && id in gone && runCatching { remove(id) }.isSuccess }
    }

    fun devices(): List<Device> {
        val list = getArray("rest/config/devices")
        val conns = get("rest/system/connections").getJSONObject("connections")
        val stats = runCatching { get("rest/stats/device") }.getOrNull()
        return (0 until list.length()).map { list.getJSONObject(it) }
            .filter { it.getString("deviceID") != deviceId }
            .map { d ->
                val id = d.getString("deviceID")
                // Syncthing reports 1970 for "never".
                val seen = stats?.optJSONObject(id)?.optString("lastSeen")
                    ?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant() }.getOrNull() }
                    ?.takeIf { it.epochSecond > 86_400 }
                Device(id, announcedName(id) ?: d.optString("name"), conns.optJSONObject(id)?.optBoolean("connected") == true, seen)
            }
    }

    /** Look at this file now rather than at the next periodic scan, so it goes out straight away. */
    fun scanNow(fileName: String) {
        request("POST", "rest/db/scan?folder=${Pairing.FOLDER_ID}&sub=${java.net.URLEncoder.encode(fileName, "UTF-8")}", null)
    }

    /** The engine's own log, last lines, for "Send log". */
    fun logTail(lines: Int): String =
        runCatching { File(home, "engine.log").readLines().takeLast(lines).joinToString("\n") }.getOrDefault("")

    fun stop() {
        val p = process ?: return
        runCatching { request("POST", "rest/system/shutdown", null) }
        if (!p.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly()
        process = null
        deviceId = ""
    }

    // ------------------------------------------------------------------ helpers

    /** Devices paired by early builds didn't have the introducer flag yet. */
    private fun ensureIntroducers() {
        val list = getArray("rest/config/devices")
        for (i in 0 until list.length()) {
            val d = list.getJSONObject(i)
            if (d.getString("deviceID") != deviceId && !d.optBoolean("introducer")) {
                put("rest/config/devices/${d.getString("deviceID")}", d.put("introducer", true))
            }
        }
    }

    private fun lanAddresses(): List<String> = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<java.net.Inet4Address>()
            .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            .map { "tcp://${it.hostAddress}:${Pairing.LISTEN_PORT}" }
            .distinct().take(4)
    }.getOrDefault(emptyList())

    private fun ensureFolder() {
        if (runCatching { get("rest/config/folders/${Pairing.FOLDER_ID}") }.isSuccess) return
        put("rest/config/folders/${Pairing.FOLDER_ID}", JSONObject()
            .put("id", Pairing.FOLDER_ID).put("label", "Signum").put("path", syncDir.path)
            .put("type", "sendreceive").put("fsWatcherEnabled", true).put("fsWatcherDelayS", 1)
            .put("rescanIntervalS", 60))
    }

    /**
     * Every app on a phone shares 127.0.0.1, so the engine's own web page gets a login nobody has: a hash of a
     * random password that was thrown away. Signum itself never logs in; it uses the API key. Checked on every
     * start, so an engine set up by an older Signum gets it too.
     */
    private fun lockGui(file: File) {
        val text = file.readText()
        val locked = "<user>signum</user><password>$LOCKED_GUI_PASSWORD</password>"
        if (text.contains(locked)) return
        var x = text.replace(Regex("<user>[^<]*</user>"), "").replace(Regex("<password>[^<]*</password>"), "")
        val g = Regex("<gui\\b[^>]*>").find(x) ?: return
        x = x.substring(0, g.range.last + 1) + locked + x.substring(g.range.last + 1)
        file.writeText(x)
    }

    /** Own port, no usage or crash reports, no self-updates: same as the PC (spec "Pairing"). */
    private fun patchConfig(file: File) {
        var x = file.readText()
        x = x.replace(Regex("<listenAddress>[^<]*</listenAddress>"), "")
        x = x.replaceFirst("<options>",
            "<options><listenAddress>tcp://0.0.0.0:${Pairing.LISTEN_PORT}</listenAddress>" +
                "<listenAddress>quic://0.0.0.0:${Pairing.LISTEN_PORT}</listenAddress>" +
                "<listenAddress>dynamic+https://relays.syncthing.net/endpoint</listenAddress>")
        x = x.replace(Regex("<urAccepted>-?[0-9]+</urAccepted>"), "<urAccepted>-1</urAccepted>")
        x = x.replace(Regex("<autoUpgradeIntervalH>[0-9]+</autoUpgradeIntervalH>"), "<autoUpgradeIntervalH>0</autoUpgradeIntervalH>")
        x = x.replace(Regex("<crashReportingEnabled>[a-z]+</crashReportingEnabled>"), "<crashReportingEnabled>false</crashReportingEnabled>")
        file.writeText(x)
    }

    private fun run(vararg args: String) {
        val pb = ProcessBuilder(listOf(exe.path) + args).redirectErrorStream(true)
        pb.environment().apply { put("STNODEFAULTFOLDER", "1"); put("HOME", home.path); put("TMPDIR", context.cacheDir.path) }
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { "sync engine '${args[0]}' failed: ${out.takeLast(300)}" }
    }

    private fun get(path: String) = JSONObject(request("GET", path, null))
    private fun getArray(path: String) = JSONArray(request("GET", path, null))
    private fun put(path: String, body: JSONObject) { request("PUT", path, body.toString()) }

    private fun request(method: String, path: String, body: String?): String {
        val c = URL("http://127.0.0.1:$guiPort/$path").openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 3000
            c.readTimeout = 5000
            c.setRequestProperty("X-API-Key", apiKey)
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            if (code !in 200..299) throw java.io.IOException("$method $path -> HTTP $code")
            return c.inputStream.bufferedReader().readText()
        } finally {
            c.disconnect()
        }
    }
}
