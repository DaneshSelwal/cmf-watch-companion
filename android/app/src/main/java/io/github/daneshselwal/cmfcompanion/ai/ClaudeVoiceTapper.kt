package io.github.daneshselwal.cmfcompanion.ai

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import io.github.daneshselwal.cmfcompanion.sync.AppLog

/**
 * Claude opens its voice sheet only from inside its own app, so after the watch's mic opens
 * Claude (VoiceToClaudeActivity) this taps the "Voice Mode" button once. It acts only on the
 * Claude app and only within a few seconds of a watch press; otherwise it does nothing.
 */
class ClaudeVoiceTapper : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (System.currentTimeMillis() > ClaudeVoice.tapUntil) return
        if (event?.packageName?.toString() != ClaudeVoice.CLAUDE) return
        val root = rootInActiveWindow ?: return
        val button = find(root) ?: return
        var n: AccessibilityNodeInfo? = button
        while (n != null && !n.isClickable) n = n.parent
        if (n?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
            ClaudeVoice.tapUntil = 0
            AppLog.add("watch voice assistant: Claude voice mode started")
        }
    }

    private fun find(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (n.contentDescription?.toString().equals("Voice Mode", ignoreCase = true)) return n
        for (i in 0 until n.childCount) n.getChild(i)?.let { c -> find(c)?.let { return it } }
        return null
    }

    override fun onInterrupt() {}
}
