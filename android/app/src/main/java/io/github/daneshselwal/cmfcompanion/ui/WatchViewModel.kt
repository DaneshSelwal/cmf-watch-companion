package io.github.daneshselwal.cmfcompanion.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.daneshselwal.cmfcompanion.protocol.Auth
import io.github.daneshselwal.cmfcompanion.sync.AppLog
import io.github.daneshselwal.cmfcompanion.sync.WatchSync
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/** Screen state; all watch work goes through [WatchSync]. */
class WatchViewModel(app: Application) : AndroidViewModel(app) {
    val sync = WatchSync(app)
    val dao = sync.dao

    var status by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var info by mutableStateOf(sync.info())
        private set
    var keyFingerprint by mutableStateOf(sync.fingerprint())
        private set
    val paired: Boolean get() = keyFingerprint != null

    var monitorHr by mutableStateOf(sync.monitorHeartRate)
        private set
    var monitorSpo2 by mutableStateOf(sync.monitorSpo2)
        private set
    var monitorStress by mutableStateOf(sync.monitorStress)
        private set
    var autoSync by mutableStateOf(sync.autoSync)
        private set
    var stepGoal by mutableStateOf(sync.stepGoal)
        private set

    val log = AppLog.lines
    val zone: ZoneId = ZoneId.systemDefault()
    fun dayStart(d: LocalDate): Long = d.atStartOfDay(zone).toEpochSecond()

    private fun run(label: String, block: suspend () -> Int) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                val n = block()
                status = "$label done · $n new records"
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
            }
        }
    }

    fun pairNewWatch() = run("Pairing") { sync.pair { status = it } }
    fun syncNow() = run("Sync") { sync.connect(download = true) { status = it } }
    fun checkWatch() = run("Check") { sync.connect(download = false) { status = it } }

    fun forgetWatch() {
        if (busy) return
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
        status = "Monitoring settings go to the watch on the next sync"
    }

    fun updateAutoSync(on: Boolean) {
        sync.autoSync = on
        autoSync = on
    }

    fun updateStepGoal(goal: Int) {
        sync.stepGoal = goal
        stepGoal = sync.stepGoal
    }

    /** Sync when the app opens, if the watch hasn't been seen in the last 15 minutes. */
    fun syncOnOpenIfStale() {
        val last = info.seenAt ?: 0
        if (paired && sync.hasBlePermission() && System.currentTimeMillis() / 1000 - last > 15 * 60) syncNow()
    }
}
