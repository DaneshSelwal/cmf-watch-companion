package io.github.daneshselwal.cmfcompanion.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.daneshselwal.cmfcompanion.ble.WatchConnection
import io.github.daneshselwal.cmfcompanion.data.HealthDb
import io.github.daneshselwal.cmfcompanion.data.SyncLogRow
import io.github.daneshselwal.cmfcompanion.protocol.Auth
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/** Talks to the watch (pair, auth, time, battery, firmware, fetch) and exposes today's data. */
class WatchViewModel(app: Application) : AndroidViewModel(app) {
    var status by mutableStateOf("Idle")
        private set
    var busy by mutableStateOf(false)
        private set
    var watchName by mutableStateOf<String?>(null)
        private set
    var battery by mutableStateOf<Int?>(null)
        private set
    var charging by mutableStateOf(false)
        private set
    var firmware by mutableStateOf<String?>(null)
        private set
    val logLines = mutableStateListOf<String>()

    private val keyFile = File(app.filesDir, "watch_key.txt")
    private val prefs = app.getSharedPreferences("watch", android.content.Context.MODE_PRIVATE)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.ROOT)
    val dao = HealthDb.get(app).dao()

    private val zone = ZoneId.systemDefault()
    val todayStart: Long = LocalDate.now(zone).atStartOfDay(zone).toEpochSecond()
    val todayEnd: Long = todayStart + 86_400

    val today = dao.daySummary(todayStart, todayEnd)
    val hrToday = dao.hrStats(todayStart, todayEnd)
    val lastSleep = dao.lastSleep()
    val restingHr = dao.lastRestingHr()
    val lastSync = dao.lastSync()

    var keyFingerprint by mutableStateOf(readFingerprint())
        private set

    init {
        watchName = prefs.getString("name", null)
    }

    private fun readFingerprint(): String? =
        runCatching { Auth.fingerprint(Auth.parseKey(keyFile.readText())) }.getOrNull()

    val paired: Boolean get() = keyFingerprint != null

    private fun saveKey(k: ByteArray) {
        keyFile.writeText(k.joinToString("") { "%02x".format(it) } + "\n")
        keyFingerprint = readFingerprint()
    }

    /** Forget the key and the saved watch (the watch itself is not touched). */
    fun forgetWatch() {
        if (busy) return
        keyFile.delete()
        prefs.edit().clear().apply()
        keyFingerprint = null
        watchName = null; battery = null; firmware = null
        status = "Watch forgotten on this phone"
        log("key and saved watch removed from this phone")
    }

    /**
     * Bind a watch that is not bound to any app (fresh, or reset / unbound in Nothing X: it shows
     * the QR code screen). Creates and saves our own key, then sets the time and syncs.
     */
    fun pairNewWatch() {
        if (busy) return
        busy = true
        viewModelScope.launch {
            var conn = WatchConnection(getApplication(), ::log)
            try {
                status = "Looking for a CMF watch…"
                val device = conn.find(scanOnly = true) ?: error("No CMF watch found. Keep it close, screen on.")
                watchName = device.name
                status = "Connecting to ${device.name}…"
                conn.connect(device)
                status = "Pairing… confirm on the watch if it asks"
                val k1 = conn.pair()
                saveKey(k1)
                prefs.edit().putString("address", device.address).putString("name", device.name).apply()
                status = "Paired. Authenticating…"
                val authed = runCatching { conn.authenticate(k1) }
                if (authed.isFailure) {
                    log("auth in the pairing connection failed (${authed.exceptionOrNull()?.message}); reconnecting")
                    conn.close()
                    kotlinx.coroutines.delay(2_000)
                    conn = WatchConnection(getApplication(), ::log)
                    conn.connect(device)
                    conn.authenticate(k1)
                }
                afterAuth(conn)
                status = "Connected to ${device.name}"
                syncWith(conn)
            } catch (e: Exception) {
                status = "Pairing failed: ${e.message}"
                log("error: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                conn.close()
                busy = false
            }
        }
    }

    /** Save a key given as hex text (from a picked file or pasted). Stored in app-private storage only. */
    fun importKey(text: String) {
        val k = runCatching { Auth.parseKey(text) }.getOrElse {
            status = "That isn't a watch key (need 32 hex characters)"
            return
        }
        saveKey(k)
        status = "Key saved ($keyFingerprint)"
        log("key imported, fingerprint $keyFingerprint")
    }

    private fun log(line: String) {
        val entry = "${timeFmt.format(Date())}  $line"
        viewModelScope.launch {
            logLines.add(0, entry)
            if (logLines.size > 200) logLines.removeAt(logLines.lastIndex)
        }
    }

    /** Find, connect, authenticate, run [block], always disconnect. */
    private fun withWatch(label: String, block: suspend (WatchConnection) -> Unit) {
        if (busy) return
        val k1 = runCatching { Auth.parseKey(keyFile.readText()) }.getOrElse {
            status = "No watch connected yet: tap Connect watch"
            return
        }
        busy = true
        viewModelScope.launch {
            val conn = WatchConnection(getApplication(), ::log)
            try {
                status = "Looking for the watch…"
                val device = conn.find(savedAddress = prefs.getString("address", null))
                    ?: error("Watch not found. Is it nearby with Bluetooth on?")
                watchName = prefs.getString("name", null) ?: device.name
                status = "Connecting…"
                conn.connect(device)
                status = "Authenticating…"
                conn.authenticate(k1)
                if (prefs.getString("address", null) == null) {
                    prefs.edit().putString("address", device.address).putString("name", device.name).apply()
                }
                afterAuth(conn)
                block(conn)
            } catch (e: Auth.AuthException) {
                status = "The watch rejected our key. If it was reset or paired to another app, tap Connect watch."
                log("error: ${e.message}")
            } catch (e: Exception) {
                status = "$label failed: ${e.message}"
                log("error: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                conn.close()
                busy = false
            }
        }
    }

    /** After authentication: set the clock, then read firmware and battery. */
    private suspend fun afterAuth(conn: WatchConnection) {
        conn.setTime()
        firmware = conn.firmwareVersion()
        val b = conn.battery()
        battery = b?.level
        charging = b?.charging == true
        log("battery ${b?.level ?: "unknown"}%, firmware $firmware")
    }

    fun connectAndRead() = withWatch("Check") { status = "Connected and authenticated" }

    fun sync() = withWatch("Sync") { conn -> syncWith(conn) }

    private suspend fun syncWith(conn: WatchConnection) {
        val started = System.currentTimeMillis() / 1000
        status = "Downloading data…"
        val (records, since) = conn.fetchRecords { n -> status = "Downloading data… $n records" }
        dao.store(records, started)
        val counts = records.groupingBy { it.javaClass.simpleName }.eachCount()
        val note = counts.entries.joinToString(", ") { "${it.value} ${it.key}" }.ifEmpty { "no new data" }
        dao.syncLog(
            SyncLogRow(
                startedAt = started, finishedAt = System.currentTimeMillis() / 1000,
                watchSinceTs = since, records = records.size, ok = true, note = note,
            ),
        )
        status = "Synced ${records.size} records"
        log("sync: $note")
    }
}
