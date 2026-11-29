package dev.tempus.app

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import androidx.core.app.NotificationManagerCompat

/** Reads VLC's media session: what's playing, where, and lets us seek it. */
object VlcSession {
    const val VLC_PACKAGE = "org.videolan.vlc"

    fun hasAccess(context: Context) =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    fun controller(context: Context): MediaController? = runCatching {
        val msm = context.getSystemService(MediaSessionManager::class.java)
        msm.getActiveSessions(ComponentName(context, SessionListener::class.java))
            .firstOrNull { it.packageName == VLC_PACKAGE }
    }.getOrNull()

    /** Position now, extrapolated from the last update when playing. */
    fun positionMs(state: PlaybackState): Long {
        if (state.state != PlaybackState.STATE_PLAYING) return state.position
        val since = SystemClock.elapsedRealtime() - state.lastPositionUpdateTime
        return state.position + (since * state.playbackSpeed).toLong()
    }

    fun stateName(state: Int) = when (state) {
        PlaybackState.STATE_PLAYING -> "playing"
        PlaybackState.STATE_PAUSED -> "paused"
        PlaybackState.STATE_STOPPED -> "stopped"
        PlaybackState.STATE_BUFFERING -> "buffering"
        PlaybackState.STATE_NONE -> "none"
        else -> "state $state"
    }

    /** Every key VLC publishes, to learn what we can match on (title? file URI?). */
    fun dumpMetadata(m: MediaMetadata?): List<String> {
        if (m == null) return listOf("(no metadata)")
        return m.keySet().sorted().map { k ->
            val text = m.getText(k)
            val value = when {
                text != null -> "\"$text\""
                m.getBitmap(k) != null -> "(image)"
                else -> m.getLong(k).toString()
            }
            "${k.removePrefix("android.media.metadata.")} = $value"
        }
    }
}
