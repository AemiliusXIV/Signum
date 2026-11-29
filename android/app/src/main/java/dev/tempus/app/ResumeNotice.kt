package dev.tempus.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * "Resumed at 12:34 (from tablet)". A notification rather than a toast: Android
 * (and some phone makers in particular) drops toasts from apps that aren't on screen, which
 * is always the case for the background tracker.
 */
object ResumeNotice {
    private const val CHANNEL = "resume_notices"
    private const val CHANNEL_QUIET = "resume_quiet"
    private const val ID = 1
    private const val GOLD = 0xFFE9B949.toInt()

    private fun channel(context: Context, quiet: Boolean): String {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.deleteNotificationChannel("resume") // the channel early builds used
        // Created again each time: Android keeps the user's own settings for a channel but takes a new name.
        run {
            // High importance so it pops briefly over the video; no sound or vibration.
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Resumed playback", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "A short notification when Signum moves VLC to your synced position"
                    setSound(null, null)
                    enableVibration(false)
                }
            )
        }
        run {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_QUIET, "Resumed playback (stays in notifications)", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "The same notification, kept in the notification shade"
                }
            )
        }
        return if (quiet) CHANNEL_QUIET else CHANNEL
    }

    /** "Ask first": the jump is a button, VLC stays put until it's pressed. */
    fun offer(context: Context, label: String, posMs: Long, from: String) {
        val b = NotificationCompat.Builder(context, channel(context, quiet = false))
            .setSmallIcon(R.drawable.ic_stat_tempus)
            .setColor(GOLD)
            .setContentTitle("Pick up at ${SessionListener.clock(posMs)}$from?")
            .setContentText(label)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .addAction(0, "Jump to ${SessionListener.clock(posMs)}", action(context, SeekReceiver.JUMP, posMs))
            .setTimeoutAfter(30_000)
        @Suppress("MissingPermission") // callers check canPost
        NotificationManagerCompat.from(context).notify(ID, b.build())
    }

    fun canPost(context: Context) =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** [undoPosMs] is where VLC was before Signum moved it. */
    fun show(context: Context, title: String, text: String, undoPosMs: Long) {
        val prefs = AppPrefs(context)
        if (prefs.noticeStyle == AppPrefs.NoticeStyle.OFF || !canPost(context)) return

        val b = NotificationCompat.Builder(context, channel(context, quiet = prefs.noticeStyle == AppPrefs.NoticeStyle.TRAY))
            .setSmallIcon(R.drawable.ic_stat_tempus)
            .setColor(GOLD)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .addAction(0, "Start over", action(context, SeekReceiver.START_OVER, 0))
            .addAction(0, "Undo", action(context, SeekReceiver.UNDO, undoPosMs))
        if (prefs.noticeStyle == AppPrefs.NoticeStyle.POPUP) b.setTimeoutAfter(prefs.noticeSeconds * 1000L)

        @Suppress("MissingPermission") // checked in canPost
        NotificationManagerCompat.from(context).notify(ID, b.build())
    }

    fun cancel(context: Context) = NotificationManagerCompat.from(context).cancel(ID)

    private fun action(context: Context, what: String, posMs: Long): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            what.hashCode(),
            Intent(context, SeekReceiver::class.java).setAction(what).putExtra(SeekReceiver.EXTRA_POS, posMs),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}

/** The notification's buttons: ask VLC to jump, then clear the notification. */
class SeekReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pos = intent.getLongExtra(EXTRA_POS, 0)
        TrackerHub.noteUserSeek() // before the seek, so the tracker never sees it as VLC's doing
        val vlc = VlcSession.controller(context)
        if (vlc == null) {
            TrackerHub.log(context, "${intent.action}: VLC isn't playing any more")
        } else {
            vlc.transportControls.seekTo(pos)
            TrackerHub.log(
                context,
                when (intent.action) {
                    START_OVER -> "start over: back to 0:00"
                    JUMP -> "jumped to ${SessionListener.clock(pos)}"
                    else -> "undo: back to ${SessionListener.clock(pos)}"
                },
            )
        }
        ResumeNotice.cancel(context)
    }

    companion object {
        const val START_OVER = "dev.tempus.app.START_OVER"
        const val UNDO = "dev.tempus.app.UNDO"
        const val JUMP = "dev.tempus.app.JUMP"
        const val EXTRA_POS = "pos"
    }
}
