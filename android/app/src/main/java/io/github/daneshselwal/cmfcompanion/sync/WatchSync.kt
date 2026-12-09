package io.github.daneshselwal.cmfcompanion.sync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import io.github.daneshselwal.cmfcompanion.ble.WatchConnection
import io.github.daneshselwal.cmfcompanion.data.HealthDb
import io.github.daneshselwal.cmfcompanion.data.SyncLogRow
import io.github.daneshselwal.cmfcompanion.protocol.Auth
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** App-wide log shown on the Watch tab (also written to by background sync). */
object AppLog {
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.ROOT)
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines

    fun add(line: String) {
        val entry = "${fmt.format(Date())}  $line"
        synchronized(this) { _lines.value = (listOf(entry) + _lines.value).take(300) }
    }
}

data class WatchInfo(val name: String?, val battery: Int?, val charging: Boolean, val firmware: String?, val seenAt: Long?)

/**
 * Everything that talks to the watch: pairing, checking and syncing. Used by the screen and by
 * [SyncWorker]; a single lock makes sure only one connection runs at a time.
 */
class WatchSync(context: Context) {
    private val app = context.applicationContext
    private val keyFile = File(app.filesDir, "watch_key.txt")
    private val prefs = app.getSharedPreferences("watch", Context.MODE_PRIVATE)
    val dao = HealthDb.get(app).dao()

    class BusyException : Exception("Another sync is already running")

    fun key(): ByteArray? = runCatching { Auth.parseKey(keyFile.readText()) }.getOrNull()
    fun fingerprint(): String? = key()?.let { Auth.fingerprint(it) }

    fun saveKey(k: ByteArray) {
        keyFile.writeText(k.joinToString("") { "%02x".format(it) } + "\n")
    }

    fun forget() {
        keyFile.delete()
        prefs.edit().remove("address").remove("name").remove("battery").remove("charging").remove("firmware")
            .remove("seenAt").putBoolean("monitoringApplied", false).apply()
        AppLog.add("key and saved watch removed from this phone")
    }

    fun info(): WatchInfo = WatchInfo(
        prefs.getString("name", null),
        prefs.getInt("battery", -1).takeIf { it >= 0 },
        prefs.getBoolean("charging", false),
        prefs.getString("firmware", null),
        prefs.getLong("seenAt", 0).takeIf { it > 0 },
    )

    var monitorHeartRate: Boolean
        get() = prefs.getBoolean("monHr", true)
        set(v) { prefs.edit().putBoolean("monHr", v).putBoolean("monitoringApplied", false).apply() }
    var monitorSpo2: Boolean
        get() = prefs.getBoolean("monSpo2", true)
        set(v) { prefs.edit().putBoolean("monSpo2", v).putBoolean("monitoringApplied", false).apply() }
    var monitorStress: Boolean
        get() = prefs.getBoolean("monStress", true)
        set(v) { prefs.edit().putBoolean("monStress", v).putBoolean("monitoringApplied", false).apply() }
    var autoSync: Boolean
        get() = prefs.getBoolean("autoSync", true)
        set(v) { prefs.edit().putBoolean("autoSync", v).apply(); schedule(app) }
    var stepGoal: Int
        get() = prefs.getInt("stepGoal", 8000)
        set(v) { prefs.edit().putInt("stepGoal", v.coerceIn(1000, 50000)).apply() }

    fun hasBlePermission(): Boolean = listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        .all { ContextCompat.checkSelfPermission(app, it) == PackageManager.PERMISSION_GRANTED }

    private suspend fun <T> locked(block: suspend () -> T): T {
        if (!lock.tryLock()) throw BusyException()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    /** Bind an unbound watch (fresh or reset): new key, saved at once; then time, settings, sync. */
    suspend fun pair(status: (String) -> Unit): Int = locked {
        var conn = WatchConnection(app, AppLog::add)
        try {
            status("Looking for a CMF watch…")
            val device = conn.find(scanOnly = true) ?: error("No CMF watch found. Keep it close, screen on.")
            status("Connecting to ${device.name}…")
            conn.connect(device)
            status("Pairing… confirm on the watch if it asks")
            val k1 = conn.pair()
            saveKey(k1)
            prefs.edit().putString("address", device.address).putString("name", device.name)
                .putBoolean("monitoringApplied", false).apply()
            status("Paired. Authenticating…")
            val authed = runCatching { conn.authenticate(k1) }
            if (authed.isFailure) {
                AppLog.add("auth in the pairing connection failed (${authed.exceptionOrNull()?.message}); reconnecting")
                conn.close()
                delay(2_000)
                conn = WatchConnection(app, AppLog::add)
                conn.connect(device)
                conn.authenticate(k1)
            }
            afterAuth(conn)
            fetch(conn, status)
        } finally {
            conn.close()
        }
    }

    /** Connect with the saved key; set time and settings; optionally download data. Returns new records. */
    suspend fun connect(download: Boolean, status: (String) -> Unit): Int = locked {
        val k1 = key() ?: error("No watch connected yet: tap Connect watch")
        val conn = WatchConnection(app, AppLog::add)
        try {
            status("Looking for the watch…")
            val device = conn.find(savedAddress = prefs.getString("address", null))
                ?: error("Watch not found. Is it nearby with Bluetooth on?")
            status("Connecting…")
            conn.connect(device)
            status("Authenticating…")
            try {
                conn.authenticate(k1)
            } catch (e: Auth.AuthException) {
                throw Auth.AuthException("The watch rejected our key. If it was reset or bound to another app, forget it and tap Connect watch.")
            }
            if (prefs.getString("address", null) == null) {
                prefs.edit().putString("address", device.address).putString("name", device.name).apply()
            }
            afterAuth(conn)
            if (download) fetch(conn, status) else 0
        } finally {
            conn.close()
        }
    }

    private suspend fun afterAuth(conn: WatchConnection) {
        conn.setTime()
        if (!prefs.getBoolean("monitoringApplied", false)) {
            conn.setMonitoring(monitorHeartRate, monitorSpo2, monitorStress)
            prefs.edit().putBoolean("monitoringApplied", true).apply()
        }
        val fw = conn.firmwareVersion()
        val b = conn.battery()
        val e = prefs.edit().putString("firmware", fw).putLong("seenAt", System.currentTimeMillis() / 1000)
        if (b != null) e.putInt("battery", b.level).putBoolean("charging", b.charging)
        e.apply()
        AppLog.add("battery ${b?.level ?: "unknown"}%, firmware $fw")
    }

    private suspend fun fetch(conn: WatchConnection, status: (String) -> Unit): Int {
        val started = System.currentTimeMillis() / 1000
        status("Downloading data…")
        val (records, since) = conn.fetchRecords { n -> status("Downloading data… $n records") }
        dao.store(records, started)
        val counts = records.groupingBy { it.javaClass.simpleName }.eachCount()
        val note = counts.entries.joinToString(", ") { "${it.value} ${it.key}" }.ifEmpty { "no new data" }
        dao.syncLog(
            SyncLogRow(
                startedAt = started, finishedAt = System.currentTimeMillis() / 1000,
                watchSinceTs = since, records = records.size, ok = true, note = note,
            ),
        )
        AppLog.add("sync: $note")
        return records.size
    }

    companion object {
        private val lock = Mutex()
        private const val WORK_NAME = "hourly-watch-sync"

        /** Schedule (or cancel) the hourly background sync to match the auto-sync setting. */
        fun schedule(context: Context) {
            val wm = WorkManager.getInstance(context)
            val s = WatchSync(context)
            if (!s.autoSync || s.key() == null) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val req = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}
