package io.github.daneshselwal.cmfcompanion.ai

import android.app.Activity
import android.os.Bundle
import io.github.daneshselwal.cmfcompanion.sync.AppLog

/**
 * The watch's voice-assistant button reaches the phone as Bluetooth "voice recognition"; Android
 * then opens whichever app handles VOICE_COMMAND. This invisible screen handles it and passes
 * straight on to Claude's voice mode (the Claude app itself doesn't take VOICE_COMMAND).
 * Pick "CMF Companion → Claude voice" once, with "Always", when Android asks.
 */
class VoiceToClaudeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val i = ClaudeVoice.intent(this)
        AppLog.add("watch voice assistant: opening Claude (${i?.action ?: "not installed"})")
        if (i != null) {
            ClaudeVoice.tapUntil = System.currentTimeMillis() + 8000   // let the helper press Voice Mode
            runCatching { startActivity(i) }
        }
        finish()
    }
}
