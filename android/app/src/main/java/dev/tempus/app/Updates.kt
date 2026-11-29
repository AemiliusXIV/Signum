package dev.tempus.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import dev.tempus.core.Versions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Asks GitHub once a day whether a newer release is out (Settings can turn it off). Only the
 * latest release is read; nothing about the user or their videos is sent. "Update now" downloads
 * the release's APK, checks it against the release's SHA256SUMS.txt and hands it to Android's own
 * installer, which asks the user to confirm. Android only accepts it when it's signed with the same
 * key as the installed app.
 */
object Updates {
    /** Same repository as the project page, so the rename changes one place. */
    val REPO = Official.PROJECT_PAGE.removePrefix("https://github.com/")
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    data class Release(val version: String, val url: String, val apk: String? = null, val apkName: String? = null, val sums: String? = null) {
        val canInstall get() = apk != null && apkName != null && sums != null

        fun toJson(): String = JSONObject().put("v", version).put("url", url).put("apk", apk).put("apkName", apkName).put("sums", sums).toString()

        companion object {
            fun fromJson(s: String?): Release? = runCatching {
                val o = JSONObject(s ?: return null)
                Release(o.getString("v"), o.getString("url"), o.optString("apk").ifEmpty { null }, o.optString("apkName").ifEmpty { null }, o.optString("sums").ifEmpty { null })
            }.getOrNull()
        }
    }

    private val _available = MutableStateFlow<Release?>(null)
    /** A release newer than this app that the user hasn't put off with "Later". */
    val available: StateFlow<Release?> = _available

    private val _progress = MutableStateFlow<String?>(null)
    /** "Downloading 45%", "Waiting for you to confirm", or what went wrong. */
    val progress: StateFlow<String?> = _progress

    fun installed(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()

    fun checkIfDue(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        val prefs = AppPrefs(app)
        if (!prefs.checkUpdates) return
        val now = System.currentTimeMillis()
        if (!force && now - prefs.lastUpdateCheck < DAY_MS) {
            show(app, Release.fromJson(prefs.latestRelease))
            return
        }
        prefs.lastUpdateCheck = now
        Thread {
            runCatching { latest() }
                .onSuccess { r ->
                    if (r != null) {
                        prefs.latestRelease = r.toJson()
                        show(app, r)
                    }
                }
                .onFailure { TrackerHub.log(app, "update check failed: ${it.message}") }
        }.start()
    }

    /** "Later": quiet until a release newer than this one. */
    fun later(context: Context) {
        _available.value?.let { AppPrefs(context).updateLater = it.version }
        _available.value = null
    }

    private fun show(context: Context, r: Release?) {
        if (r == null) return
        val prefs = AppPrefs(context)
        _available.value = if (Versions.isNewer(r.version, installed(context)) && r.version != prefs.updateLater) r else null
    }

    private fun latest(): Release? {
        val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 10000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "Signum-Android")
            if (c.responseCode == 404) return null // no release yet
            val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
            val tag = o.optString("tag_name").removePrefix("v")
            val url = o.optString("html_url").takeIf { it.startsWith("https://github.com/") } ?: return null
            var apk: String? = null
            var apkName: String? = null
            var sums: String? = null
            val assets = o.optJSONArray("assets")
            for (i in 0 until (assets?.length() ?: 0)) {
                val a = assets!!.getJSONObject(i)
                val name = a.optString("name")
                val link = a.optString("browser_download_url").takeIf { it.startsWith("https://github.com/") } ?: continue
                when {
                    name.endsWith(".apk", ignoreCase = true) -> { apk = link; apkName = name }
                    name.equals("SHA256SUMS.txt", ignoreCase = true) -> sums = link
                }
            }
            return Release(tag, url, apk, apkName, sums)
        } finally {
            c.disconnect()
        }
    }

    // ------------------------------------------------------------------ installing

    /** Android asks once whether Signum may install updates; until then, its settings page opens. */
    fun canInstallNow(context: Context) = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** Download, check, then Android's installer. Runs off the main thread; [progress] tells how it goes. */
    fun install(context: Context, r: Release) {
        val app = context.applicationContext
        if (!r.canInstall) {
            _progress.value = "This release can't be installed from here; open the page instead."
            return
        }
        Thread {
            runCatching {
                _progress.value = "Getting ready…"
                val expected = Versions.checksumFor(text(r.sums!!), r.apkName!!)
                    ?: error("the release has no checksum for its APK, so it wasn't installed")
                val dir = File(app.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
                val file = File(dir, r.apkName)
                download(r.apk!!, file)
                val actual = file.inputStream().use { input ->
                    val md = MessageDigest.getInstance("SHA-256")
                    val buf = ByteArray(65536)
                    while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
                    md.digest().joinToString("") { "%02x".format(it) }
                }
                if (actual != expected) {
                    file.delete()
                    error("the download didn't match the release's checksum, so it wasn't installed")
                }
                _progress.value = "Waiting for you to confirm…"
                val installer = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(app.packageName)
                }
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("update.apk", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; session.fsync(out) }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val pi = PendingIntent.getBroadcast(app, 0, Intent(app, UpdateReceiver::class.java), flags)
                    session.commit(pi.intentSender)
                }
                TrackerHub.log(app, "update ${r.version} downloaded and checked; handed to Android's installer")
            }.onFailure {
                _progress.value = "The update didn't go through. Check your internet connection and try again, or get it from Signum's GitHub page."
                TrackerHub.log(app, "update failed: $it")
            }
        }.start()
    }

    private fun text(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 15000
            c.setRequestProperty("User-Agent", "Signum-Android")
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun download(url: String, to: File) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 30000
            c.setRequestProperty("User-Agent", "Signum-Android")
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            val total = c.contentLengthLong
            var done = 0L
            c.inputStream.use { input ->
                to.outputStream().use { out ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) _progress.value = "Downloading… ${done * 100 / total}%"
                    }
                }
            }
        } finally {
            c.disconnect()
        }
    }

    internal fun report(text: String?) {
        _progress.value = text
    }
}

/** Android's installer reports back here: ask the user to confirm, or say what went wrong. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Updates.report(null)
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                // A test build signed with another key can't be updated in place: Android refuses it.
                Updates.report(
                    if (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, 0) == PackageInstaller.STATUS_FAILURE_CONFLICT)
                        "Android refused the update: this copy was signed differently. Uninstall it and install the new version from Signum's GitHub page."
                    else "The update didn't go through. Try again, or get it from Signum's GitHub page."
                )
                TrackerHub.log(context, "update install status ${intent.getIntExtra(PackageInstaller.EXTRA_STATUS, 0)}: $msg")
            }
        }
    }
}
