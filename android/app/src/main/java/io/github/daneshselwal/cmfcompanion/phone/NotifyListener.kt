package io.github.daneshselwal.cmfcompanion.phone

import android.app.Notification
import android.content.ComponentName
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import io.github.daneshselwal.cmfcompanion.protocol.Cmd
import io.github.daneshselwal.cmfcompanion.protocol.Features
import io.github.daneshselwal.cmfcompanion.sync.AppLog
import io.github.daneshselwal.cmfcompanion.sync.WatchLink
import io.github.daneshselwal.cmfcompanion.sync.WatchSettings
import io.github.daneshselwal.cmfcompanion.sync.WatchSync

/**
 * Forwards phone notifications (messages, calls, email…) to the watch. Android only lets this run
 * after the user enables "Notification access" for the app. Also gives access to media sessions
 * for music control.
 */
class NotifyListener : NotificationListenerService() {
    private val lastSent = HashMap<String, Pair<Int, Long>>()

    override fun onListenerConnected() {
        WatchSync(this) // initialises WatchLink
        MediaBridge.attach(this, ComponentName(this, NotifyListener::class.java))
    }

    override fun onListenerDisconnected() {
        MediaBridge.detach()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val s = WatchSettings(this)
        if (!s.forwardNotifications || WatchSync(this).key() == null) return
        val pkg = sbn.packageName
        if (pkg == packageName || pkg in s.mutedApps || pkg == "android" || pkg == "com.android.systemui") return
        val n = sbn.notification
        val isCall = n.category == Notification.CATEGORY_CALL
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (sbn.isOngoing && !isCall) return
        val category = n.category
        if (category != null && category in SKIP_CATEGORIES) return
        if (s.forwardOnlyWhenScreenOff && getSystemService(PowerManager::class.java).isInteractive) return

        val ex = n.extras
        val title = (ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: ex.getCharSequence(Notification.EXTRA_TITLE))?.toString()?.trim().orEmpty()
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return

        // Apps re-post the same notification often (progress, edits); send each content once.
        val hash = (title + "\u0000" + text).hashCode()
        val now = System.currentTimeMillis()
        val prev = lastSent[sbn.key]
        if (prev != null && prev.first == hash && now - prev.second < (if (isCall) 30_000 else 10 * 60_000)) return
        lastSent[sbn.key] = hash to now
        if (lastSent.size > 200) lastSent.entries.removeAll { now - it.value.second > 3600_000 }

        val appName = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        val shownTitle = when {
            isCall -> title.ifEmpty { "Incoming call" }
            title.isEmpty() -> appName
            else -> title
        }
        val body = if (isCall) (text.ifEmpty { "Incoming call" }) else text
        val payload = Features.notification(Features.iconFor(pkg, isCall), n.`when`.takeIf { it > 0 }?.div(1000) ?: (now / 1000), shownTitle, body)
        WatchLink.post("notification", connectIfNeeded = s.keepConnected) { c ->
            c.send(Cmd.APP_NOTIFICATION, payload)
            AppLog.add("notification sent ($appName)")
        }
    }

    companion object {
        private val SKIP_CATEGORIES = setOf(
            Notification.CATEGORY_PROGRESS, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_SYSTEM, Notification.CATEGORY_NAVIGATION, Notification.CATEGORY_STATUS,
        )
    }
}
