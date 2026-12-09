package io.github.daneshselwal.cmfcompanion.phone

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import io.github.daneshselwal.cmfcompanion.R
import io.github.daneshselwal.cmfcompanion.sync.AppLog

/** "Find my phone" from the watch: ring loudly and vibrate for up to 30 s, with a Stop button. */
object PhoneFinder {
    private const val CHANNEL = "find_phone"
    private const val NOTIF_ID = 7
    private var ringtone: Ringtone? = null
    private val handler = Handler(Looper.getMainLooper())

    fun start(context: Context) = handler.post {
        if (ringtone?.isPlaying == true) return@post
        AppLog.add("watch is looking for the phone")
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        ringtone = RingtoneManager.getRingtone(context, uri)?.apply {
            audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            isLooping = true
            play()
        }
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator?.vibrate(
            VibrationEffect.createWaveform(longArrayOf(0, 600, 400), 0),
        )
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Find my phone", NotificationManager.IMPORTANCE_HIGH))
        val stop = PendingIntent.getBroadcast(
            context, 0, Intent(context, FindStopReceiver::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        nm.notify(
            NOTIF_ID,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle("Your watch is looking for this phone")
                .setContentText("Tap Stop to silence")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .addAction(0, "Stop", stop)
                .setDeleteIntent(stop)
                .build(),
        )
        handler.postDelayed({ stop(context) }, 30_000)
    }

    fun stop(context: Context) = handler.post {
        ringtone?.stop()
        ringtone = null
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator?.cancel()
        context.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
        handler.removeCallbacksAndMessages(null)
    }
}

class FindStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        PhoneFinder.stop(context)
    }
}
