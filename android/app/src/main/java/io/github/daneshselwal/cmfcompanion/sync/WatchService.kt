package io.github.daneshselwal.cmfcompanion.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import io.github.daneshselwal.cmfcompanion.MainActivity
import io.github.daneshselwal.cmfcompanion.R
import io.github.daneshselwal.cmfcompanion.phone.WeatherFetcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps the watch connected (like Nothing X does) so notifications, music and find-my-phone work.
 * Reconnects after drops, syncs data every hour and sends weather every 3 hours if enabled.
 */
class WatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val sync = WatchSync(this)
        if (!WatchSettings(this).keepConnected || sync.key() == null || !sync.hasBlePermission()) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTIF_ID, notification("Connecting to your watch…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: Exception) {
            AppLog.add("connection service not allowed to start now: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        io.github.daneshselwal.cmfcompanion.phone.NotifyListener.rebind(this)
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        WatchLink.drop()
        super.onDestroy()
    }

    private suspend fun run() {
        val sync = WatchSync(this)
        val settings = WatchSettings(this)
        var backoff = 15_000L
        var lastWeather = 0L
        while (scope.isActive) {
            if (!settings.keepConnected || sync.key() == null) {
                stopSelf()
                return
            }
            try {
                val now = System.currentTimeMillis() / 1000
                WatchLink.use { c -> if (now - sync.lastFetch() > 3600) sync.fetch(c) }
                if (settings.weatherEnabled && now - lastWeather > 3 * 3600) {
                    WeatherFetcher.fetch(this)?.let { WatchLink.sendWeather(it) }
                    lastWeather = now
                }
                val info = sync.info()
                update("Connected to ${info.name ?: "watch"}${info.battery?.let { " · battery $it%" } ?: ""}")
                backoff = 15_000L
                // Wake up when the link drops, or every 10 minutes for the periodic jobs.
                withTimeoutOrNull(10 * 60_000L) { WatchLink.connected.first { !it } }
            } catch (e: Exception) {
                update("Reconnecting… (${e.message?.take(60)})")
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(10 * 60_000L)
            }
        }
    }

    private fun notification(text: String) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_launcher_monochrome)
        .setContentTitle("CMF Companion")
        .setContentText(text)
        .setOngoing(true)
        .setPriority(NotificationCompat.PRIORITY_MIN)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .build()

    private fun update(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(text))
    }

    companion object {
        private const val CHANNEL = "watch_link"
        private const val NOTIF_ID = 3

        fun start(context: Context) {
            val sync = WatchSync(context)
            if (!WatchSettings(context).keepConnected || sync.key() == null || !sync.hasBlePermission()) return
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Watch connection", NotificationManager.IMPORTANCE_MIN),
            )
            runCatching { context.startForegroundService(Intent(context, WatchService::class.java)) }
                .onFailure { AppLog.add("could not start the connection service: ${it.message}") }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WatchService::class.java))
        }
    }
}

/** Restart the watch connection after the phone reboots or the app is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            WatchService.start(context)
        }
    }
}
