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
        val w = WeatherFetcher.fetch(getApplication()) ?: error(WeatherFetcher.lastProblem.ifEmpty { "no internet" })
        WatchLink.sendWeather(w)
        null
    }

    /** One face on the watch: ours (with a name) or one the watch listed (built-in / Nothing X). */
    data class FaceOnWatch(val id: Long, val name: String, val ours: Boolean) {
        /** Ids 1..6 are firmware built-ins (special-cased by the firmware); never delete them. */
        val deletable get() = ours || id > 6
    }

    fun facesOnWatch(): List<FaceOnWatch> {
        val names = settings.installedFaces.entries.associate { it.value.toLong() to it.key }
        val ids = settings.watchFaceIds
        // The watch's own list includes our faces on this firmware: then show exactly what it has.
        if (ids.isNotEmpty() && names.keys.any { it in ids }) {
            return ids.map { FaceOnWatch(it, names[it] ?: "Watch face #$it", it in names) }
        }
        val ours = settings.installedFaces.map { (n, id) -> FaceOnWatch(id.toLong(), n, true) }
        val ourIds = ours.map { it.id }.toSet()
        return ours + settings.watchFaceIds.filter { it !in ourIds }.map { FaceOnWatch(it, "Watch face #$it", false) }
    }

    /** A file to send as filler when deleting (the watch ignores the content but runs the transfer). */
    private fun fillerFor(id: Long, fallback: ByteArray?): ByteArray {
        val app = getApplication<Application>()
        java.io.File(app.filesDir, "faces/$id.bin").takeIf { it.exists() }?.let { return it.readBytes() }
        fallback?.let { return it }
        val asset = app.assets.list("faces")?.firstOrNull { it.endsWith(".bin") } ?: error("no file to send")
        return app.assets.open("faces/$asset").use { it.readBytes() }
    }

    /** Delete face [id] on an open link. Returns true if the watch removed it (or it was already gone). */
    private suspend fun deleteOnLink(c: io.github.daneshselwal.cmfcompanion.ble.WatchConnection, id: Long, filler: ByteArray?): Boolean {
        val code = c.installWatchface(fillerFor(id, filler), newId = 0, oldId = id.toInt()) {}
        AppLog.add("face delete id $id finished with code $code")
        val ours = settings.installedFaces.entries.firstOrNull { it.value.toLong() == id }
        if (code == 1 || (code == 0x0A && ours != null)) {
            change(false) {
                installedFaces = installedFaces.filterValues { it.toLong() != id }
                watchFaceIds = watchFaceIds - id
                if (lastFaceId == id) lastFaceId = 0
            }
            java.io.File(getApplication<Application>().filesDir, "faces/$id.bin").delete()
            return true
        }
        return false
    }

    /**
     * Validate and install a watch-face file. With [replaceId], that face is deleted first (the
     * watch has no "replace": delete + add is the reliable way). Returns an error for an invalid file.
     */
    fun uploadWatchface(bytes: ByteArray, replaceId: Long? = null): String? {
        val face = Features.checkWatchface(bytes) ?: return "This isn't a CMF watch-face file (checks failed), so nothing was sent."
        run("Watch face \"${face.name}\"") {
            faceProgress = 0
            try {
                val dir = java.io.File(getApplication<Application>().filesDir, "faces").apply { mkdirs() }
                WatchLink.use { c ->
                    AppLog.add("face upload: \"${face.name}\" id ${face.id}, ${bytes.size} B, replace $replaceId; watch list ${settings.watchFaceIds}, app-installed ${settings.installedFaces}")
                    if (replaceId != null && replaceId != face.id.toLong()) {
                        status = "Removing the old face…"
                        if (!deleteOnLink(c, replaceId, null)) error("the watch didn't remove face #$replaceId, so nothing new was added")
                    }
                    // The watch refuses a face with an id it already has: remove our old copy first.
                    if (face.name in settings.installedFaces) {
                        status = "Removing the old copy…"
                        deleteOnLink(c, face.id.toLong(), bytes)
                    }
                    status = "Sending the new face…"
                    val code = c.installWatchface(bytes, newId = face.id) { p -> faceProgress = p }
                    AppLog.add("face upload finished with code $code")
                    if (code == 0x0A) error("the watch kept the file but did not add it. Usually all face slots are full: replace a face instead")
                    if (code != 1) error("watch reported failure (code $code)")
                    java.io.File(dir, "${face.id}.bin").writeBytes(bytes)
                    change(false) {
                        installedFaces = installedFaces + (face.name to face.id)
                        // Keep our copy of the watch's list current until it sends a fresh one.
                        watchFaceIds = (watchFaceIds + face.id.toLong()).distinct()
                        lastFaceId = face.id.toLong()
                    }
                    resultMessage = "\"${face.name}\" installed. If the watch still shows the old face, press and hold the watch face and pick it."
                }
            } finally {
                faceProgress = null
            }
            null
        }
        return null
    }

    fun deleteFace(f: FaceOnWatch) {
        if (!f.deletable) return
        run("Delete \"${f.name}\"") {
            val ok = WatchLink.use { deleteOnLink(it, f.id, null) }
            if (!ok) error("the watch didn't remove it (it may already be gone; reconnect to refresh the list)")
            resultMessage = "\"${f.name}\" removed from the watch"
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

    // ---------------- extra watch features (read first, write on change) ----------------

    val extras = io.github.daneshselwal.cmfcompanion.sync.ExtrasSync.state.also {
        io.github.daneshselwal.cmfcompanion.sync.ExtrasSync.load(app)
    }

    /** Read everything from the watch. Pages call this when they open and the last reading is old. */
    fun readExtras(quiet: Boolean = false) {
        if (busy) return
        run("Reading the watch") {
            io.github.daneshselwal.cmfcompanion.sync.ExtrasSync.read(getApplication())
            resultMessage = if (quiet) "" else "Read from the watch"
            null
        }
    }

    /** Read automatically if connected and the last reading is over [maxAgeSec] old. */
    fun readExtrasIfStale(maxAgeSec: Long = 300) {
        val age = System.currentTimeMillis() / 1000 - extras.value.readAt
        if (connected.value && age > maxAgeSec) readExtras(quiet = true)
    }

    /** Run one extra-feature change; failures show in the status line. */
    fun extra(label: String, block: suspend android.content.Context.() -> Unit) = run(label) {
        getApplication<Application>().block()
        resultMessage = "$label: saved on the watch"
        null
    }

    /** Copy the history Nothing X saved in Health Connect into this app (read-only, no duplicates). */
    fun importHealthConnect() = run("Nothing X history") {
        val r = io.github.daneshselwal.cmfcompanion.sync.HealthConnectImport.run(getApplication())
        resultMessage = "Imported from Health Connect: $r"
        null
    }

    fun openCameraRemote(open: () -> Unit) = run("Camera remote") {
        open()
        io.github.daneshselwal.cmfcompanion.sync.ExtrasSync.cameraOpened()
        resultMessage = "Camera open: press the shutter on the watch"
        null
    }

    fun setFaceOrder(ids: List<Long>, showIndex: Int) = run("Face order") {
        io.github.daneshselwal.cmfcompanion.sync.ExtrasSync.setFaceOrder(getApplication(), ids, showIndex)
        resultMessage = "Face order saved on the watch"
        null
    }
}
