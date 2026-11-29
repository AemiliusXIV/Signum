package dev.tempus.app

import android.content.Context
import android.util.Log
import dev.tempus.core.Library
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Shared between the background tracker and the screen (same process): a status
 * line and a small rolling log file, so a test run can be read back from the app.
 */
object TrackerHub {
    private val _status = MutableStateFlow("Getting ready")
    val status: StateFlow<String> = _status

    private val _logVersion = MutableStateFlow(0)
    val logVersion: StateFlow<Int> = _logVersion

    /** Bumped when any progress file changes (ours or one arriving), so lists can reload. */
    private val _progressVersion = MutableStateFlow(0)
    val progressVersion: StateFlow<Int> = _progressVersion

    fun progressChanged() {
        _progressVersion.value++
    }

    private const val MAX_LINES = 300
    private val stamp = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
    private val lock = Any()

    /**
     * Set by the Shows screen right before it opens an episode in VLC, so the tracker
     * knows exactly which file that title is (no guessing with duplicate names).
     */
    /** [loadedDurMs]: how long the video VLC had loaded just before was, if it had one. */
    data class LaunchHint(val entry: Library.Entry, val atMs: Long, val loadedDurMs: Long?)
    @Volatile private var launchHint: LaunchHint? = null

    fun setLaunchHint(entry: Library.Entry, loadedDurMs: Long? = null) {
        launchHint = LaunchHint(entry, android.os.SystemClock.elapsedRealtime(), loadedDurMs)
    }

    /** The hint if [title] is its entry and it's recent; used once. */
    fun takeLaunchHint(title: String): LaunchHint? {
        val h = launchHint ?: return null
        val fresh = android.os.SystemClock.elapsedRealtime() - h.atMs < 120_000
        if (!fresh || (title != h.entry.name && title != h.entry.nameNoExt)) return null
        launchHint = null
        return h
    }

    /** Set by the notification's Undo / Start over so the tracker stops guarding its resume. */
    @Volatile private var userSeek = false

    fun noteUserSeek() {
        userSeek = true
    }

    fun takeUserSeek(): Boolean = userSeek.also { userSeek = false }

    fun setStatus(text: String) {
        _status.value = text
    }

    fun log(context: Context, message: String) {
        val line = "${LocalDateTime.now().format(stamp)}  $message"
        Log.i("Signum", line)
        synchronized(lock) {
            val f = file(context)
            runCatching {
                f.appendText(line + "\n")
                // Trim now and then rather than on every line.
                if (f.length() > 64_000) f.writeText(f.readLines().takeLast(MAX_LINES).joinToString("\n", postfix = "\n"))
            }
        }
        _logVersion.value++
    }

    fun read(context: Context): List<String> = synchronized(lock) {
        runCatching { file(context).readLines() }.getOrDefault(emptyList())
    }

    fun clear(context: Context) {
        synchronized(lock) { file(context).delete() }
        _logVersion.value++
    }

    private fun file(context: Context) = File(context.filesDir, "tracker-log.txt")
}
