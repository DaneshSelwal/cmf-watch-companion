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

    private var resultMessage: String? = null

    private fun run(label: String, block: suspend () -> Int?) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                resultMessage = null
                val n = block()
                status = resultMessage ?: if (n == null) "$label done" else "$label done · $n new records"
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

    /** Set after pairing so the app opens the permissions walk-through. */
    var askSetup by mutableStateOf(false)

    var theme by mutableStateOf(settings.theme)
        private set

    fun chooseTheme(mode: String) {
        settings.theme = mode
        theme = mode
    }

    fun pairNewWatch() = run("Pairing") {
        val n = sync.pair { status = it }
        askSetup = true
        n
    }

    fun testNotification() = run("Test notification") {
        io.github.daneshselwal.cmfcompanion.phone.NotifyListener.sendTest()
        resultMessage = "Test sent. Check the watch."
        null
    }
    fun syncNow() = run("Sync") { sync.connect(download = true) { status = it } }
    fun checkWatch() = run("Check") { sync.connect(download = false) { status = it } }
    /** Read-only watch report saved to Downloads (for sharing with the developer). */
    fun createReport() = run("Watch report") {
        val text = io.github.daneshselwal.cmfcompanion.sync.WatchReport(getApplication(), dao).build { status = it }
        val name = io.github.daneshselwal.cmfcompanion.sync.WatchReport.saveToDownloads(getApplication(), text)
        resultMessage = "Report saved to Downloads: $name"
        AppLog.add("watch report saved: $name (${text.length} chars)")
        null
    }
    fun findWatch() = run("Find watch") { WatchLink.findWatch(); null }
    fun resendSettings() = run("Settings") { WatchLink.use { WatchLink.pushSettings(it, force = true) }; null }

    fun sendWeatherNow() = run("Weather") {
        val w = WeatherFetcher.fetch(getApplication()) ?: error("no location yet (open a maps app once) or no internet")
        WatchLink.sendWeather(w)
        null
    }

    /** Validate and install a watch-face file. Returns an error message for an invalid file. */
    fun uploadWatchface(bytes: ByteArray): String? {
        val face = Features.checkWatchface(bytes) ?: return "This isn't a CMF watch-face file (checks failed), so nothing was sent."
        run("Watch face \"${face.name}\"") {
            faceProgress = 0
            try {
                val dir = java.io.File(getApplication<Application>().filesDir, "faces").apply { mkdirs() }
                WatchLink.use { c ->
                    // The watch refuses a face with an id it already has: remove our old copy first.
                    if (face.name in settings.installedFaces) {
                        AppLog.add("removing the old \"${face.name}\" first")
                        val old = java.io.File(dir, "${face.id}.bin").takeIf { it.exists() }?.readBytes() ?: bytes
                        c.installWatchface(old, newId = 0, oldId = face.id) {}
                        change(false) { installedFaces = installedFaces - face.name }
                    }
                    AppLog.add("face upload: \"${face.name}\" id ${face.id}, ${bytes.size} B; watch list ${settings.faceListHex.ifEmpty { "unknown" }}, app-installed ${settings.installedFaces}")
                    val code = c.installWatchface(bytes, newId = face.id) { p -> faceProgress = p }
                    AppLog.add("face upload finished with code $code")
                    WatchLink.rememberFaceList(c)
                    if (code == 0x0A) error("the watch kept the file but did not add it. Usually all face slots are full: delete a face on the watch (press and hold the face → delete) or here, then try again")
                    if (code != 1) error("watch reported failure (code $code)")
                    java.io.File(dir, "${face.id}.bin").writeBytes(bytes)
                    change(false) { installedFaces = installedFaces + (face.name to face.id) }
                    resultMessage = "\"${face.name}\" installed. If the watch still shows the old face, press and hold the watch face and pick it."
                }
            } finally {
                faceProgress = null
            }
            null
        }
        return null
    }

    fun deleteWatchface(name: String) {
        val id = settings.installedFaces[name] ?: return
        run("Delete \"$name\"") {
            val f = java.io.File(getApplication<Application>().filesDir, "faces/$id.bin")
            val bytes = if (f.exists()) f.readBytes() else error("the original file is gone; can't delete from the app")
            val code = WatchLink.use { it.installWatchface(bytes, newId = 0, oldId = id) {} }
            AppLog.add("face delete \"$name\" id $id finished with code $code")
            if (code == 0x0A) resultMessage = "\"$name\" was not on the watch any more; removed it from the list"
            else if (code != 1) error("watch said code $code")
            f.delete()
            change(false) { installedFaces = installedFaces - name }
            null
        }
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
    /** Called every time the app comes to the front: sync if it's been a few minutes. */
    fun onOpen() {
        if (!paired || !sync.hasBlePermission()) return
        WatchService.start(getApplication())
        val now = System.currentTimeMillis() / 1000
        if (!busy && now - sync.lastFetch() > 5 * 60) {
            syncNow() // also uploads to the Claude connector when linked
        } else if (io.github.daneshselwal.cmfcompanion.ai.ClaudeLink.isLinked(getApplication()) &&
            now - io.github.daneshselwal.cmfcompanion.ai.ClaudeLink.lastUpload(getApplication()) > 30 * 60
        ) {
            viewModelScope.launch { io.github.daneshselwal.cmfcompanion.ai.ClaudeLink.upload(getApplication(), dao) }
        }
    }

    fun refreshInfo() {
        info = sync.info()
    }
}
