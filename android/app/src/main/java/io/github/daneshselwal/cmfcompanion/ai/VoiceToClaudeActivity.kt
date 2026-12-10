package io.github.daneshselwal.cmfcompanion.ai

import android.app.Activity
import android.app.KeyguardManager
import android.os.Bundle
import io.github.daneshselwal.cmfcompanion.sync.AppLog

/**
 * The watch's voice-assistant button reaches the phone as Bluetooth "voice recognition"; Android
 * then opens whichever app handles VOICE_COMMAND. This invisible screen handles it and passes
 * straight on to Claude's voice mode (the Claude app itself doesn't take VOICE_COMMAND).
 * On the lock screen it first asks to unlock (Claude doesn't run over the lock screen).
 */
class VoiceToClaudeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val km = getSystemService(KeyguardManager::class.java)
        if (km.isKeyguardLocked) {
            AppLog.add("watch voice assistant: phone locked, asking to unlock")
            km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = open()
                override fun onDismissCancelled() { AppLog.add("watch voice assistant: unlock cancelled"); finish() }
                override fun onDismissError() { AppLog.add("watch voice assistant: unlock failed"); finish() }
            })
        } else open()
    }

    private fun open() {
        val i = ClaudeVoice.intent(this)
        AppLog.add("watch voice assistant: opening Claude (${i?.action ?: "not installed"})")
        if (i != null) {
            ClaudeVoice.routeToWatch(this)
            ClaudeVoice.tapUntil = System.currentTimeMillis() + 8000   // let the helper press Voice Mode
            runCatching { startActivity(i) }
        }
        finish()
    }
}
