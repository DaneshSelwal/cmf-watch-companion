package io.github.daneshselwal.cmfcompanion.ai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothHeadset
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import io.github.daneshselwal.cmfcompanion.sync.AppLog

/**
 * The watch's voice button (Nothing X's "ChatGPT voice"), pointed at Claude instead.
 *
 * Firmware strings show the button talks to the phone over the hands-free (HFP) link: it sends a
 * vendor command "AT+XNTSF=..." and then treats the conversation like a call. Android hands
 * vendor AT commands to apps as ACTION_VENDOR_SPECIFIC_HEADSET_EVENT, filtered by company id, so
 * we listen for every company id, log what arrives (so the exact command can be confirmed on the
 * real watch) and open Claude's voice mode when the button's command comes in.
 */
object ClaudeVoice {
    const val CLAUDE = "com.anthropic.claude"
    private const val CHANNEL = "claude_voice"
    private var receiver: BroadcastReceiver? = null
    private var lastLaunch = 0L

    /** Until this time ClaudeVoiceTapper may press Claude's "Voice Mode" button (set by a watch press). */
    @Volatile var tapUntil = 0L

    fun listen(ctx: Context) {
        if (receiver != null) return
        val app = ctx.applicationContext
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    BluetoothHeadset.ACTION_VENDOR_SPECIFIC_HEADSET_EVENT -> {
                        val cmd = i.getStringExtra(BluetoothHeadset.EXTRA_VENDOR_SPECIFIC_HEADSET_EVENT_CMD) ?: ""
                        @Suppress("DEPRECATION")
                        val args = i.extras?.get(BluetoothHeadset.EXTRA_VENDOR_SPECIFIC_HEADSET_EVENT_ARGS)
                        val shown = (args as? Array<*>)?.joinToString(",") ?: args?.toString() ?: ""
                        AppLog.add("watch voice: headset command $cmd=$shown")
                        if (cmd.contains("XNTSF", ignoreCase = true)) launch(c, "watch button")
                    }
                    BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED ->
                        AppLog.add("watch voice: headset audio state ${i.getIntExtra(BluetoothHeadset.EXTRA_STATE, -1)}")
                }
            }
        }
        val f = IntentFilter().apply {
            addAction(BluetoothHeadset.ACTION_VENDOR_SPECIFIC_HEADSET_EVENT)
            addAction(BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED)
            // Vendor events carry a company-id category; accept them all (Bluetooth SIG ids are below 0x1000).
            for (id in 0 until 0x1000) addCategory("${BluetoothHeadset.VENDOR_SPECIFIC_HEADSET_EVENT_COMPANY_ID_CATEGORY}.$id")
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_EXPORTED) else app.registerReceiver(r, f)
            receiver = r
        } catch (e: Exception) {
            AppLog.add("watch voice: could not listen for the button: ${e.message}")
        }
    }

    /**
     * Ask Android to play call-type audio (Claude's voice mode) on the watch, the Bluetooth hands-free
     * device, instead of the phone. Held by this app's long-running process; cleared after 15 minutes.
     */
    fun routeToWatch(ctx: Context) {
        val am = ctx.applicationContext.getSystemService(android.media.AudioManager::class.java)
        val bt = am.availableCommunicationDevices.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
        if (bt == null) { AppLog.add("watch voice: no Bluetooth hands-free device to play Claude on"); return }
        val ok = runCatching { am.setCommunicationDevice(bt) }.getOrDefault(false)
        AppLog.add("watch voice: Claude audio to ${bt.productName} ${if (ok) "requested" else "refused"}")
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ runCatching { am.clearCommunicationDevice() } }, 15 * 60_000L)
    }

    fun stop(ctx: Context) {
        receiver?.let { runCatching { ctx.applicationContext.unregisterReceiver(it) } }
        receiver = null
    }

    /** The best way into Claude's voice mode the installed app offers, else the app itself. */
    fun intent(ctx: Context): Intent? {
        val pm = ctx.packageManager
        val tries = listOf(
            Intent("android.intent.action.VOICE_ASSIST").setPackage(CLAUDE),
            Intent(Intent.ACTION_ASSIST).setPackage(CLAUDE),
        )
        // Name the exact screen: with Claude also in a work profile, a bare intent shows a chooser.
        val found = tries.firstNotNullOfOrNull { t ->
            pm.queryIntentActivities(t, 0).firstOrNull()?.activityInfo?.let { Intent(t).setClassName(it.packageName, it.name) }
        } ?: pm.getLaunchIntentForPackage(CLAUDE)
        return found?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun launch(ctx: Context, why: String) {
        val now = System.currentTimeMillis()
        if (now - lastLaunch < 3000) return
        lastLaunch = now
        val i = intent(ctx) ?: run { AppLog.add("watch voice: the Claude app is not installed"); return }
        AppLog.add("watch voice: opening Claude ($why, ${i.action ?: "app"})")
        // From the background Android allows this only with "display over other apps"; otherwise
        // show a notification that opens Claude when tapped.
        if (Settings.canDrawOverlays(ctx) && runCatching { ctx.startActivity(i) }.isSuccess) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Claude voice", NotificationManager.IMPORTANCE_HIGH))
        val pi = PendingIntent.getActivity(ctx, 7, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(
            7007,
            NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Talk to Claude")
                .setContentText("Your watch's voice button was pressed. Tap to open Claude.")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build(),
        )
    }
}
