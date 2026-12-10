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
        AppLog.add("notification access active")
        MediaBridge.attach(this, ComponentName(this, NotifyListener::class.java))
    }

    override fun onListenerDisconnected() {
        MediaBridge.detach()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val s = WatchSettings(this)
        val pkg = sbn.packageName
        if (pkg == packageName || pkg == "android" || pkg == "com.android.systemui") return
        val n = sbn.notification
        val isCall = n.category == Notification.CATEGORY_CALL
        val category = n.category
        val skip = when {
            !s.forwardNotifications -> "forwarding is off"
            WatchSync(this).key() == null -> "no watch connected"
            pkg in s.mutedApps -> "app muted"
            n.flags and Notification.FLAG_GROUP_SUMMARY != 0 -> "group summary"
            sbn.isOngoing && !isCall -> "ongoing"
            category != null && category in SKIP_CATEGORIES -> "category $category"
            // A ringing call turns the screen on, so this filter must never apply to calls.
            // "In use" = screen on AND unlocked. A new message lights up the lock screen, so screen-on alone
            // blocked every message while the phone was locked (10 Dec).
            !isCall && s.forwardOnlyWhenScreenOff && phoneInUse() -> "phone unlocked and in use"
            else -> null
        }
        if (skip != null) {
            if (skip != "ongoing" && skip != "group summary") AppLog.add("notification from $pkg not sent: $skip")
            return
        }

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
        if (isCall) AppLog.add("incoming call from $pkg: sending alert to watch")
        // The time stamp also identifies the notification when the watch sends a quick reply.
        val stamp = QuickReplyBridge.uniqueTime(n.`when`.takeIf { it > 0 }?.div(1000) ?: (now / 1000))
        if (!isCall) QuickReplyBridge.replyAction(n)?.let { QuickReplyBridge.remember(stamp, shownTitle, pkg, it) }
        val payload = Features.notification(Features.iconFor(pkg, isCall), stamp, shownTitle, body)
        send(payload, appName)
    }

    private fun send(payload: ByteArray, appName: String) {
        WatchLink.post("notification ($appName)", connectIfNeeded = true) { c ->
            c.send(Cmd.APP_NOTIFICATION, payload)
            AppLog.add("notification sent to watch ($appName)")
        }
    }

    companion object {
        /** Ask Android to (re)connect our listener; it sometimes stays unbound after an update. */
        fun rebind(ctx: android.content.Context) {
            runCatching { requestRebind(ComponentName(ctx, NotifyListener::class.java)) }
        }

        /** Send a test notification straight to the watch. */
        suspend fun sendTest() = WatchLink.use { c ->
            c.send(Cmd.APP_NOTIFICATION, Features.notification(255, System.currentTimeMillis() / 1000, "Everything X", "Test notification: if you can read this, alerts work."))
            AppLog.add("test notification sent to watch")
        }

        private val SKIP_CATEGORIES = setOf(
            Notification.CATEGORY_PROGRESS, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_SYSTEM, Notification.CATEGORY_NAVIGATION, Notification.CATEGORY_STATUS,
        )
    }

    private fun phoneInUse(): Boolean =
        getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
}
