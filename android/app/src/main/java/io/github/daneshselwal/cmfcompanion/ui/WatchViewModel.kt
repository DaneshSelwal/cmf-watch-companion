package io.github.daneshselwal.cmfcompanion.ui

import android.app.Application
import android.content.ComponentName
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.daneshselwal.cmfcompanion.phone.NotifyListener
import io.github.daneshselwal.cmfcompanion.phone.WeatherFetcher
import io.github.daneshselwal.cmfcompanion.protocol.Auth
import io.github.daneshselwal.cmfcompanion.protocol.Features
import io.github.daneshselwal.cmfcompanion.sync.AppLog
import io.github.daneshselwal.cmfcompanion.sync.WatchLink
import io.github.daneshselwal.cmfcompanion.sync.WatchService
import io.github.daneshselwal.cmfcompanion.sync.WatchSettings
import io.github.daneshselwal.cmfcompanion.sync.WatchSync
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/** Screen state; all watch work goes through [WatchSync] / [WatchLink]. */
class WatchViewModel(app: Application) : AndroidViewModel(app) {
    val sync = WatchSync(app)
    val settings = WatchSettings(app)
    val dao = sync.dao
    val connected = WatchLink.connected

    var status by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var info by mutableStateOf(sync.info())
        private set
    var keyFingerprint by mutableStateOf(sync.fingerprint())
        private set
    val paired: Boolean get() = keyFingerprint != null

    /** Bumped on every settings change so Compose re-reads [settings]. */
    var settingsVersion by mutableIntStateOf(0)
        private set

    var monitorHr by mutableStateOf(sync.monitorHeartRate)
        private set
    var monitorSpo2 by mutableStateOf(sync.monitorSpo2)
        private set
    var monitorStress by mutableStateOf(sync.monitorStress)
        private set
    var autoSync by mutableStateOf(sync.autoSync)
        private set
    val stepGoal: Int get() = settings.stepGoal.also { settingsVersion }

    var faceProgress by mutableStateOf<Int?>(null)
        private set

    val log = AppLog.lines
    val zone: ZoneId = ZoneId.systemDefault()
    fun dayStart(d: LocalDate): Long = d.atStartOfDay(zone).toEpochSecond()

    private fun run(label: String, block: suspend () -> Int?) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                val n = block()
                status = if (n == null) "$label done" else "$label done · $n new records"
            } catch (e: Auth.AuthException) {
                status = e.message ?: "Key rejected"
                AppLog.add("error: ${e.message}")
            } catch (e: Exception) {
                status = "$label failed: ${e.message}"
                AppLog.add("error: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                info = sync.info()
                keyFingerprint = sync.fingerprint()
                busy = false
                WatchSync.schedule(getApplication())
                WatchService.start(getApplication())
            }
        }
    }

    fun pairNewWatch() = run("Pairing") { sync.pair { status = it } }
    fun syncNow() = run("Sync") { sync.connect(download = true) { status = it } }
    fun checkWatch() = run("Check") { sync.connect(download = false) { status = it } }
    fun findWatch() = run("Find watch") { WatchLink.findWatch(); null }
    fun resendSettings() = run("Settings") { WatchLink.use { WatchLink.pushSettings(it, force = true) }; null }

    fun sendWeatherNow() = run("Weather") {
        val w = WeatherFetcher.fetch(getApplication()) ?: error("no location yet (open a maps app once) or no internet")
        WatchLink.sendWeather(w)
        null
    }

    /** Validate and upload a watch-face file. Returns an error message for an invalid file. */
    fun uploadWatchface(bytes: ByteArray): String? {
        val face = Features.checkWatchface(bytes) ?: return "This isn't a CMF watch-face file (checks failed), so nothing was sent."
        run("Watch face \"${face.name}\"") {
            faceProgress = 0
            try {
                WatchLink.use { it.uploadWatchface(bytes) { p -> faceProgress = p } }
            } finally {
                faceProgress = null
            }
            null
        }
        return null
    }

    fun forgetWatch() {
        if (busy) return
        WatchService.stop(getApplication())
        sync.forget()
        keyFingerprint = null
        info = sync.info()
        status = "Watch forgotten on this phone"
        WatchSync.schedule(getApplication())
    }

    fun importKey(text: String) {
        val k = runCatching { Auth.parseKey(text) }.getOrElse {
            status = "That isn't a watch key (need 32 hex characters)"
            return
        }
        sync.saveKey(k)
        keyFingerprint = sync.fingerprint()
        status = "Key saved ($keyFingerprint)"
        AppLog.add("key imported, fingerprint $keyFingerprint")
    }

    fun setMonitoring(hr: Boolean = monitorHr, spo2: Boolean = monitorSpo2, stress: Boolean = monitorStress) {
        sync.monitorHeartRate = hr
        sync.monitorSpo2 = spo2
        sync.monitorStress = stress
        monitorHr = hr
        monitorSpo2 = spo2
        monitorStress = stress
        WatchLink.post("monitoring", connectIfNeeded = false) { sync.applyMonitoringIfNeeded(it) }
        status = "Monitoring settings sent (or sent on the next connection)"
    }

    /** Change a setting; watch settings are pushed right away if connected. */
    fun change(watchSetting: Boolean = true, block: WatchSettings.() -> Unit) {
        settings.block()
        settingsVersion++
        if (watchSetting) WatchLink.settingsChanged()
    }

    fun setKeepConnected(on: Boolean) {
        change(false) { keepConnected = on }
        if (on) WatchService.start(getApplication()) else {
            WatchService.stop(getApplication())
            WatchLink.drop()
        }
    }

    fun updateAutoSync(on: Boolean) {
        sync.autoSync = on
        autoSync = on
    }

    fun updateStepGoal(goal: Int) = change { stepGoal = goal }

    fun notificationAccessGranted(): Boolean {
        val ctx = getApplication<Application>()
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(ctx, NotifyListener::class.java).flattenToString()
        return flat.split(":").any { it == me }
    }

    /** On app open: start the stay-connected service, or sync if the watch hasn't been seen for 15 min. */
    fun onOpen() {
        if (!paired || !sync.hasBlePermission()) return
        WatchService.start(getApplication())
        val last = info.seenAt ?: 0
        if (!settings.keepConnected && System.currentTimeMillis() / 1000 - last > 15 * 60) syncNow()
    }

    fun refreshInfo() {
        info = sync.info()
    }
}
