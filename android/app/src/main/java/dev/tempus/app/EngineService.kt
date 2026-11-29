package dev.tempus.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Keeps the built-in sync engine alive: Android only lets long background work continue
 * inside a foreground service, which must show a notification. Runs all the time, or
 * (battery saver) while VLC plays or Signum is open, plus a few minutes after.
 */
class EngineService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var lastBusyMs = SystemClock.elapsedRealtime()

    private val watchdog = object : Runnable {
        override fun run() {
            check()
            handler.postDelayed(this, CHECK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutDown("stopped")
            return START_NOT_STICKY
        }
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(),
            when {
                Build.VERSION.SDK_INT >= 34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                Build.VERSION.SDK_INT >= 29 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                else -> 0
            },
        )
        lastBusyMs = SystemClock.elapsedRealtime()
        startEngine()
        handler.removeCallbacks(watchdog)
        handler.postDelayed(watchdog, CHECK_MS)
        return START_STICKY
    }

    private fun startEngine() {
        if (engine?.running == true || starting) return
        starting = true
        _state.value = "starting…"
        Thread {
            val e = EngineController(applicationContext)
            runCatching { e.start() }
                .onSuccess { engine = e; _state.value = "Running"; TrackerHub.log(this, "sync engine started as ${e.deviceId.take(7)}") }
                .onFailure { _state.value = "Couldn't start"; TrackerHub.log(this, "sync engine failed: $it") }
            starting = false
        }.start()
    }

    /** Once a minute: bring a crashed engine back, and in battery-saver mode stop when idle. */
    private fun check() {
        val prefs = AppPrefs(this)
        if (prefs.syncMode != AppPrefs.SyncMode.BUILTIN) return shutDown("off")
        val now = SystemClock.elapsedRealtime()
        if (MainActivity.visible || VlcSession.controller(this) != null) lastBusyMs = now
        if (prefs.engineRun == AppPrefs.EngineRun.WHILE_WATCHING && now - lastBusyMs > IDLE_STOP_MS) {
            TrackerHub.log(this, "sync paused until you watch something or open Signum")
            return shutDown("paused (battery saver)")
        }
        val e = engine
        if (e != null && e.running) Thread {
            val gone = runCatching { ProgressFolders.current(this)?.readAll()?.let(dev.tempus.core.KeyMap::goneFrom) }.getOrNull().orEmpty()
            val n = runCatching { e.applyRemovals(gone) }.getOrDefault(0)
            if (n > 0) TrackerHub.log(this, "removed $n device(s) that were removed on another device")
        }.start()
        if (e != null && !e.running) {
            TrackerHub.log(this, "sync engine had stopped; starting it again")
            engine = null
            startEngine()
        } else if (e == null && !starting && !_state.value.startsWith("Couldn't")) {
            startEngine()
        }
    }

    private fun shutDown(state: String) {
        handler.removeCallbacks(watchdog)
        val e = engine
        engine = null
        Thread { e?.stop(); _state.value = state }.start()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Only reached on API levels that cap data-sync services (we use special use from 14). */
    override fun onTimeout(startId: Int, fgsType: Int) {
        TrackerHub.log(this, "sync engine stopped: Android's daily background limit reached")
        shutDown("paused for today. Android limits how long apps sync in the background")
    }

    override fun onDestroy() {
        handler.removeCallbacks(watchdog)
        val e = engine
        if (e != null) Thread { e.stop() }.start()
        engine = null
        super.onDestroy()
    }

    private fun notification() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_notify_sync)
        .setContentTitle("Signum sync is on")
        .setContentText("Keeping your progress in step with your other devices")
        .setContentIntent(
            // The same as tapping the app's icon: brings an open Signum forward instead of stacking a second one.
            PendingIntent.getActivity(
                this, 0,
                packageManager.getLaunchIntentForPackage(packageName) ?: Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
        )
        .setOngoing(true)
        .setSilent(true)
        .build()
        .also { ensureChannel(this) }

    companion object {
        private const val CHANNEL = "engine"
        private const val NOTIFICATION_ID = 2
        private const val ACTION_STOP = "dev.tempus.app.STOP_ENGINE"
        private const val CHECK_MS = 60_000L
        private const val IDLE_STOP_MS = 3 * 60_000L

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Sync", NotificationManager.IMPORTANCE_LOW))
            }
        }

        /** The user can switch the "sync is on" notice off in Android's settings; sync keeps running. */
        fun noticeHidden(context: Context): Boolean {
            val nm = context.getSystemService(NotificationManager::class.java)
            return !nm.areNotificationsEnabled() || nm.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
        }

        /** Android's own page for that one notice. Apps can't hide a running service's notice themselves. */
        fun openNoticeSettings(context: Context) {
            ensureChannel(context)
            context.startActivity(Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, CHANNEL))
        }

        @Volatile var engine: EngineController? = null; private set
        @Volatile private var starting = false
        @Volatile private var lastFailedStartMs = 0L
        private val _state = MutableStateFlow("stopped")
        val state: StateFlow<String> = _state

        /**
         * Start it if built-in sync is on and it isn't running. Android may refuse from the
         * background; that's logged (rarely) and the next chance tries again.
         */
        fun ensureRunning(context: Context) {
            if (AppPrefs(context).syncMode != AppPrefs.SyncMode.BUILTIN) return
            if (engine?.running == true || starting) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, EngineService::class.java))
            } catch (e: Exception) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastFailedStartMs > 10 * 60_000L) TrackerHub.log(context, "Android didn't let sync start right now: ${e.javaClass.simpleName}")
                lastFailedStartMs = now
            }
        }

        fun stop(context: Context) = context.startService(Intent(context, EngineService::class.java).setAction(ACTION_STOP))
    }
}

/** Sync back on after a restart or an app update (always-on mode). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = AppPrefs(context)
        if (prefs.syncMode == AppPrefs.SyncMode.BUILTIN && prefs.engineRun == AppPrefs.EngineRun.ALWAYS) {
            EngineService.ensureRunning(context)
        }
    }
}
