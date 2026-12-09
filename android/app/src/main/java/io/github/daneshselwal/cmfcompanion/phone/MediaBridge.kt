package io.github.daneshselwal.cmfcompanion.phone

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import io.github.daneshselwal.cmfcompanion.protocol.Cmd
import io.github.daneshselwal.cmfcompanion.protocol.Features
import io.github.daneshselwal.cmfcompanion.protocol.MusicButton
import io.github.daneshselwal.cmfcompanion.sync.WatchLink
import io.github.daneshselwal.cmfcompanion.sync.WatchSettings

/** Shows what's playing on the watch and lets the watch's music buttons control the phone. */
object MediaBridge {
    private var manager: MediaSessionManager? = null
    private var controller: MediaController? = null
    private var appContext: Context? = null
    private var lastSentKey: String? = null
    private var component: ComponentName? = null

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list -> pick(list) }

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) { appContext?.let { push(it) } }
        override fun onPlaybackStateChanged(state: PlaybackState?) { appContext?.let { push(it) } }
        override fun onSessionDestroyed() { controller = null; appContext?.let { push(it) } }
    }

    fun attach(context: Context, component: ComponentName) {
        appContext = context.applicationContext
        val m = context.getSystemService(MediaSessionManager::class.java)
        manager = m
        this.component = component
        runCatching {
            m.addOnActiveSessionsChangedListener(sessionsListener, component)
            pick(m.getActiveSessions(component))
        }
    }

    fun detach() {
        runCatching { manager?.removeOnActiveSessionsChangedListener(sessionsListener) }
        controller?.unregisterCallback(callback)
        controller = null
    }

    private fun pick(list: List<MediaController>?) {
        val next = list?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list?.firstOrNull()
        if (next?.sessionToken == controller?.sessionToken) return
        controller?.unregisterCallback(callback)
        controller = next
        next?.registerCallback(callback)
        appContext?.let { push(it) }
    }

    /** Send the current track to the watch if connected (never connects just for this). */
    fun push(context: Context, force: Boolean = false) {
        if (!WatchSettings(context).musicControl) return
        if (force) lastSentKey = null
        val c = controller
        val md = c?.metadata
        val state = when (c?.playbackState?.state) {
            null -> 0
            PlaybackState.STATE_PLAYING -> 2
            else -> 1
        }
        val audio = context.getSystemService(AudioManager::class.java)
        val vol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val track = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        val key = "$state|$vol|$track|$artist"
        if (key == lastSentKey) return
        lastSentKey = key
        val payload = Features.music(state, vol, max, track, artist)
        WatchLink.post("music info", connectIfNeeded = false) { it.send(Cmd.MUSIC_INFO_SET, payload) }
    }

    /** Re-read the phone's media sessions now (the listener can miss a player that started later). */
    private fun refresh() {
        val m = manager ?: return
        val comp = component ?: return
        runCatching { pick(m.getActiveSessions(comp)) }
    }

    fun handle(context: Context, button: MusicButton) {
        refresh()
        val c = controller
        val t = c?.transportControls
        val playing = c?.playbackState?.state == PlaybackState.STATE_PLAYING
        io.github.daneshselwal.cmfcompanion.sync.AppLog.add(
            "watch music button $button" + when {
                manager == null -> " (notification access not active: music control needs it)"
                t == null && button != MusicButton.VOLUME_UP && button != MusicButton.VOLUME_DOWN -> " (no music app is open on the phone)"
                else -> " → ${c?.packageName}, ${if (playing) "playing" else "paused"}"
            },
        )
        val audio = context.getSystemService(AudioManager::class.java)
        when (button) {
            // The watch's play/pause button can be out of step with the phone: act on the real state.
            MusicButton.PLAY, MusicButton.PAUSE -> if (playing) t?.pause() else t?.play()
            MusicButton.NEXT -> t?.skipToNext()
            MusicButton.PREVIOUS -> t?.skipToPrevious()
            MusicButton.VOLUME_UP -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
            MusicButton.VOLUME_DOWN -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
        }
        lastSentKey = null
        push(context)
    }
}
