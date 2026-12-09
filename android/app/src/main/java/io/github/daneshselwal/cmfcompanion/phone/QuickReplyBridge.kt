package io.github.daneshselwal.cmfcompanion.phone

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import io.github.daneshselwal.cmfcompanion.protocol.Cmd
import io.github.daneshselwal.cmfcompanion.protocol.Extras
import io.github.daneshselwal.cmfcompanion.sync.AppLog
import io.github.daneshselwal.cmfcompanion.sync.WatchLink

/**
 * Quick replies picked on the watch. Each forwarded notification carries a time stamp; we keep
 * the app's own "Reply" action under that stamp, and when the watch sends back a reply for it we
 * answer through the app (WhatsApp, Messages, Telegram… whatever offers a reply action), so no
 * SMS permission is needed. The watch then shows "Send success" or "Send fail".
 */
object QuickReplyBridge {
    private data class Target(val title: String, val pkg: String, val action: Notification.Action)

    private val targets = LinkedHashMap<Long, Target>()

    /** A stamp for a new notification that no stored notification uses yet. */
    @Synchronized
    fun uniqueTime(sec: Long): Long {
        var t = sec
        while (targets.containsKey(t)) t++
        return t
    }

    /** The app's free-text reply action, if it has one. */
    fun replyAction(n: Notification): Notification.Action? {
        fun ok(a: Notification.Action) = a.remoteInputs?.any { it.allowFreeFormInput } == true
        return n.actions?.firstOrNull(::ok) ?: Notification.WearableExtender(n).actions.firstOrNull(::ok)
    }

    @Synchronized
    fun remember(time: Long, title: String, pkg: String, action: Notification.Action) {
        targets[time] = Target(title, pkg, action)
        while (targets.size > 100) targets.remove(targets.keys.first())
    }

    /** Handle a QUICK_REPLY_EVENT from the watch and tell it whether the reply went out. */
    fun handle(ctx: Context, payload: ByteArray) {
        val r = Extras.quickReplyEvent(payload)
        if (r == null) {
            AppLog.add("quick reply from the watch not understood: ${payload.joinToString("") { "%02x".format(it) }.take(80)}")
            return
        }
        val target = synchronized(this) {
            targets[r.notificationTime] ?: targets.values.lastOrNull { it.title == r.name }
        }
        val sent = target != null && runCatching { fire(ctx, target.action, r.text) }
            .onFailure { AppLog.add("quick reply failed: ${it.message}") }.isSuccess
        AppLog.add(
            if (sent) "quick reply sent to ${target!!.title} via ${target.pkg}"
            else "quick reply \"${r.text.take(30)}\" not sent: no reply option for that notification",
        )
        WatchLink.post("quick reply result", connectIfNeeded = false) { c ->
            c.send(Cmd.QUICK_REPLY_RESULT, Extras.quickReplyResult(sent))
        }
    }

    private fun fire(ctx: Context, action: Notification.Action, text: String) {
        val inputs = action.remoteInputs ?: error("no reply field")
        val results = Bundle()
        inputs.forEach { results.putCharSequence(it.resultKey, text) }
        val intent = Intent()
        RemoteInput.addResultsToIntent(inputs, intent, results)
        action.actionIntent.send(ctx, 0, intent)
    }
}
