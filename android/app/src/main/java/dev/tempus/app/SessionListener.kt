package dev.tempus.app

import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.FileObserver
import android.os.Handler
import android.os.HandlerThread
import android.service.notification.NotificationListenerService
import dev.tempus.core.EpisodeKeys
import dev.tempus.core.SessionTracker
import dev.tempus.core.SessionTracker.Action
import dev.tempus.core.SessionTracker.Snapshot

/**
 * Never reads notifications. Android only lets an app see other apps' media
 * sessions while it holds notification access, and grants that access to a
 * listener service, which the system also keeps running. So this is where the
 * background tracker lives: it polls VLC's session every couple of seconds while
 * one exists and hands what it sees to [SessionTracker].
 */
class SessionListener : NotificationListenerService() {
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var tracker: SessionTracker? = null
    private var trackerConfig: Pair<String, String>? = null
    private var polling = false
    private var observer: FileObserver? = null
    private var lastSeen = ""
    /** The episode VLC was asked to open but didn't switch to, while it keeps playing the other video. */
    private var wrongVideo: String? = null

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { startPolling() }

    private val poll = object : Runnable {
        override fun run() {
            val again = runCatching { pollOnce() }.getOrElse { e ->
                TrackerHub.log(this@SessionListener, "poll failed: $e")
                true
            }
            if (again) handler?.postDelayed(this, POLL_MS) else polling = false
        }
    }

    override fun onListenerConnected() {
        val t = HandlerThread("tempus-tracker").also { it.start() }
        thread = t
        handler = Handler(t.looper)
        runCatching {
            getSystemService(MediaSessionManager::class.java)
                .addOnActiveSessionsChangedListener(sessionsChanged, ComponentName(this, SessionListener::class.java), handler)
        }.onFailure { TrackerHub.log(this, "couldn't watch sessions: $it") }
        TrackerHub.log(this, "tracker started")
        watchEngineFolder()
        val prefs = AppPrefs(this)
        if (prefs.engineRun == AppPrefs.EngineRun.ALWAYS) EngineService.ensureRunning(this)
        startPolling()
    }

    /**
     * Files arriving from other devices. Mostly nothing to do (the next open reads them),
     * but one arriving just after an episode opened can still move VLC to the newer spot.
     */
    private fun watchEngineFolder() {
        val dir = ProgressFolders.engineDir(this).also { it.mkdirs() }
        @Suppress("DEPRECATION") // the File constructor needs API 29
        val o = object : FileObserver(dir.path, CLOSE_WRITE or MOVED_TO) {
            override fun onEvent(event: Int, path: String?) {
                val name = path ?: return
                val prefs = AppPrefs(this@SessionListener)
                if (prefs.syncMode != AppPrefs.SyncMode.BUILTIN || !dev.tempus.core.Progress.isProgressFile(name)) return
                if (name == dev.tempus.core.Progress.fileNameFor(prefs.deviceId)) return
                TrackerHub.progressChanged()
                handler?.post {
                    runCatching { handle(tracker?.onRemoteUpdate(prefs.resumeMode != dev.tempus.core.SessionTracker.ResumeMode.OFF).orEmpty(), VlcSession.controller(this@SessionListener)) }
                }
            }
        }
        o.startWatching()
        observer = o
    }

    override fun onListenerDisconnected() {
        TrackerHub.log(this, "tracker stopped by Android")
        observer?.stopWatching()
        observer = null
        runCatching { getSystemService(MediaSessionManager::class.java).removeOnActiveSessionsChangedListener(sessionsChanged) }
        handler?.removeCallbacksAndMessages(null)
        // Save where we were; the session may still be there but we won't see it.
        handler?.post { runCatching { handle(tracker?.onSnapshot(null).orEmpty(), null) } }
        thread?.quitSafely()
        polling = false
        TrackerHub.setStatus("Can't see VLC: notification access is off")
    }

    private fun startPolling() {
        val h = handler ?: return
        h.post {
            if (!polling) {
                polling = true
                h.post(poll)
            }
        }
    }

    /** One look at VLC. Returns whether to keep polling (only while VLC has a session). */
    private fun pollOnce(): Boolean {
        val prefs = AppPrefs(this)
        val folder = ProgressFolders.current(this)
        if (folder == null) {
            TrackerHub.setStatus("Pick your Syncthing folder so Signum can share your progress.")
            return VlcSession.controller(this) != null
        }

        // Our own file down to its newest line per episode, once a run (built-in sync; a picked folder
        // can't swap a file in whole, so it's left as it is).
        if (folder is EngineFolder && !EngineFolder.tidied) {
            EngineFolder.tidied = true
            val me = prefs.deviceId
            Thread {
                runCatching { folder.compactOwn(me) }
                    .onSuccess { n -> if (n > 0) TrackerHub.log(this, "tidied this device's progress file: $n older lines dropped") }
                    .onFailure { TrackerHub.log(this, "couldn't tidy this device's progress file: $it") }
            }.start()
        }

        val config = "${prefs.syncMode}|${prefs.syncTree}" to prefs.deviceId
        if (config != trackerConfig) {
            handle(tracker?.onSnapshot(null).orEmpty(), null) // finish with the old settings first
            tracker = SessionTracker(
                prefs.deviceId,
                // Forgotten keys included, so a "Forget" beats this tracker's own earlier write; under the
                // show's joined name too ("Same show as…"), which is where the other devices' records are.
                lookup = { key ->
                    runCatching {
                        val merged = folder.loadMerged(includeForgotten = true)
                        merged[key] ?: merged[folder.keyMap().canonical(key)]
                    }
                        .onFailure { TrackerHub.log(this, "couldn't read sync folder: $it") }
                        .getOrNull()
                },
                resolve = ::resolve,
                options = { AppPrefs(this).trackerOptions() },
                ownLookup = { key ->
                    runCatching { folder.readAll().filter { it.key == key && it.device == prefs.deviceId }.maxByOrNull { it.ts } }.getOrNull()
                },
                typicalDurMs = { key -> runCatching { typicalLength(folder.loadMerged(), key) }.getOrNull() },
            )
            trackerConfig = config
        }
        val t = tracker!!

        val controller = VlcSession.controller(this)
        if (controller != null) EngineService.ensureRunning(this) // battery saver: sync while watching
        // What VLC itself reports, on each change, so a lost position can be traced in the log.
        val seen = controller?.playbackState?.let { "${VlcSession.stateName(it.state)} ${clock(VlcSession.positionMs(it))}" } ?: "no session"
        if (seen.substringBefore(' ') != lastSeen.substringBefore(' ')) TrackerHub.log(this, "VLC: $seen")
        lastSeen = seen
        if (TrackerHub.takeUserSeek()) t.cancelResumeGuard()
        handle(t.onSnapshot(snapshot(controller), prefs.resumeMode != dev.tempus.core.SessionTracker.ResumeMode.OFF), controller)

        if (t.currentLabel != null || controller == null) wrongVideo = null
        TrackerHub.setStatus(
            when {
                t.currentLabel != null -> "Watching ${t.currentLabel} at ${clock(t.currentPosMs)}"
                wrongVideo != null -> "VLC didn't switch to $wrongVideo. Close the video in VLC, then tap the episode again."
                controller != null -> "VLC is playing something Signum doesn't track"
                else -> "Waiting for VLC"
            }
        )
        return controller != null
    }

    /**
     * Title -> identity. An episode just opened from the Shows screen is known exactly;
     * otherwise the library (real path: season folders, movie hash), then the bare title.
     */
    private fun resolve(title: String): SessionTracker.Resolved? {
        TrackerHub.takeLaunchHint(title)?.let { h ->
            val e = h.entry
            e.key?.let { return SessionTracker.Resolved(it, e.name, e.hash, e.size, launched = true, loadedDurMs = h.loadedDurMs) }
        }
        LibraryStore.current(this).resolve(title)?.let { return it }
        return EpisodeKeys.fromTitle(title)?.let { SessionTracker.Resolved(it, title) }
    }

    private fun snapshot(c: MediaController?): Snapshot? {
        val st = c?.playbackState ?: return null
        val playing = when (st.state) {
            PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING -> true
            PlaybackState.STATE_PAUSED -> false
            else -> return null // stopped / none / error: treat as gone
        }
        val md = c.metadata ?: return null
        val title = md.getText(MediaMetadata.METADATA_KEY_TITLE)?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val id = md.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty()
        val dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION)
        // The position is worked out from VLC's last update; after a long sleep that guess can run
        // past the end (VLC not having said it paused), which would read as "finished".
        val pos = VlcSession.positionMs(st).let { if (dur > 0) it.coerceIn(0, dur) else it.coerceAtLeast(0) }
        return Snapshot("$id|$title", title, playing, pos, dur)
    }

    private fun handle(actions: List<Action>, controller: MediaController?) {
        for (a in actions) when (a) {
            is Action.Seek -> controller?.transportControls?.seekTo(a.posMs)
            is Action.Write -> {
                val folder = ProgressFolders.current(this) ?: continue
                runCatching { folder.append(a.record) }
                    .onSuccess {
                        TrackerHub.log(this, "saved ${a.record.key} at ${clock(a.record.pos)}" + if (a.record.watched) " (watched)" else "")
                    }
                    .onFailure { TrackerHub.log(this, "couldn't save progress: $it") }
            }
            is Action.Resumed -> {
                val prefs = AppPrefs(this)
                val ownDevice = a.fromDevice == prefs.deviceId
                val from = if (ownDevice) "" else " (from ${a.fromDevice})"
                TrackerHub.log(this, "resumed ${a.label} at ${clock(a.posMs)}$from")
                when {
                    prefs.noticeStyle == AppPrefs.NoticeStyle.OFF -> Unit
                    // Put back after VLC lost its place: worth a word even from this phone, with Undo.
                    ownDevice && prefs.noticeOnlyFromOtherDevices && !a.restored -> Unit
                    !ResumeNotice.canPost(this) -> TrackerHub.log(this, "no message shown: notification permission is off")
                    else -> ResumeNotice.show(
                        this,
                        when {
                            a.restored -> "Back at ${clock(a.posMs)}, where you were"
                            a.posMs == 0L -> "Started from the beginning$from"
                            else -> "Resumed at ${clock(a.posMs)}$from"
                        },
                        a.label, a.previousPosMs,
                    )
                }
            }
            is Action.Log -> TrackerHub.log(this, a.message)
            // Kept until VLC plays something tracked or closes, so the status line below doesn't cover it.
            is Action.WrongVideo -> wrongVideo = a.label
            is Action.Offer -> {
                val from = if (a.fromDevice == AppPrefs(this).deviceId) "" else " (from ${a.fromDevice})"
                TrackerHub.log(this, "offered ${a.label} at ${clock(a.posMs)}$from")
                if (ResumeNotice.canPost(this)) ResumeNotice.offer(this, a.label, a.posMs, from)
            }
        }
    }

    companion object {
        private const val POLL_MS = 2_000L

        /**
         * How long an episode of this show usually runs: the middle length of its other episodes (season 1 and
         * up), which a single wrong record can't skew; this key's own length only when there's nothing else.
         */
        fun typicalLength(merged: Map<String, dev.tempus.core.ProgressRecord>, key: String): Long? {
            if (!key.startsWith("show:") || !key.contains("|s") || key.contains("|s00")) return null
            val show = key.substringBefore('|')
            val others = merged.filterKeys { it != key && it.startsWith("$show|s") && !it.contains("|s00") }
                .values.map { it.dur }.filter { it > 0 }.sorted()
            if (others.size >= 2) return others[others.size / 2]
            return merged[key]?.dur?.takeIf { it > 0 }
        }

        fun clock(ms: Long): String {
            val s = ms / 1000
            val root = java.util.Locale.ROOT // ASCII digits whatever the phone's language
            return if (s >= 3600) String.format(root, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
            else String.format(root, "%d:%02d", s / 60, s % 60)
        }
    }
}
