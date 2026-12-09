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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** App-wide log shown on the Watch tab (also written to by background work). */
object AppLog {
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.ROOT)
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines

    private var file: File? = null

    /** Keeps the log across app restarts (filesDir/app_log.txt, last 1500 lines). Never holds keys. */
    fun init(ctx: Context) = synchronized(this) {
        if (file != null) return
        val f = File(ctx.filesDir, "app_log.txt")
        file = f
        val old = runCatching { f.readLines().takeLast(1500) }.getOrDefault(emptyList())
        _lines.value = (old.reversed() + _lines.value).take(300)
        if (old.size >= 1500) runCatching { f.writeText(old.joinToString("\n", postfix = "\n")) }
    }

    /** The whole saved log, oldest first. */
    fun saved(): List<String> = runCatching { file?.readLines() }.getOrNull() ?: _lines.value.reversed()

    fun add(line: String) {
        val entry = "${SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT).format(Date())}  $line"
        synchronized(this) {
            _lines.value = (listOf(entry) + _lines.value).take(300)
            runCatching { file?.appendText(entry + "\n") }
        }
    }
}

data class WatchInfo(val name: String?, val battery: Int?, val charging: Boolean, val firmware: String?, val seenAt: Long?)

/** Key, saved watch, health monitoring switches, pairing and data download. */
class WatchSync(context: Context) {
    private val app = context.applicationContext
    private val legacyKeyFile = File(app.filesDir, "watch_key.txt")
    private val keyFile = File(app.filesDir, "watch_key.enc")
    private val prefs = app.getSharedPreferences("watch", Context.MODE_PRIVATE)
    val dao = HealthDb.get(app).dao()

    init {
        WatchLink.init(app)
    }

    /** The watch key, kept encrypted by a key that never leaves Android Keystore. */
    fun key(): ByteArray? {
        if (!keyFile.exists() && legacyKeyFile.exists()) {
            // Move an old plain-text key into encrypted storage.
            runCatching { Auth.parseKey(legacyKeyFile.readText()) }.getOrNull()?.let { saveKey(it) }
            legacyKeyFile.delete()
        }
        cached?.let { if (keyFile.exists()) return it.copyOf() }
        return runCatching { KeyVault.decrypt(keyFile.readBytes()) }.getOrNull()?.takeIf { it.size == 16 }?.also { cached = it.copyOf() }
    }
    fun fingerprint(): String? = key()?.let { Auth.fingerprint(it) }

    fun saveKey(k: ByteArray) {
        keyFile.writeBytes(KeyVault.encrypt(k))
        cached = null
        legacyKeyFile.delete()
    }

    fun savedAddress(): String? = prefs.getString("address", null)

    fun rememberDevice(address: String, name: String?) {
        if (prefs.getString("address", null) != address) prefs.edit().putString("address", address).putString("name", name).apply()
    }

    fun saveBattery(level: Int, charging: Boolean) {
        prefs.edit().putInt("battery", level).putBoolean("charging", charging).apply()
    }

    fun saveSeen(firmware: String, level: Int?, charging: Boolean?) {
        val e = prefs.edit().putString("firmware", firmware).putLong("seenAt", System.currentTimeMillis() / 1000)
        if (level != null) e.putInt("battery", level).putBoolean("charging", charging == true)
        e.apply()
    }

    fun forget() {
        WatchLink.drop()
        keyFile.delete()
        legacyKeyFile.delete()
        cached = null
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

    suspend fun applyMonitoringIfNeeded(c: WatchConnection) {
        if (!prefs.getBoolean("monitoringApplied", false)) {
            c.setMonitoring(monitorHeartRate, monitorSpo2, monitorStress)
            prefs.edit().putBoolean("monitoringApplied", true).apply()
        }
    }

    fun hasBlePermission(): Boolean = listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        .all { ContextCompat.checkSelfPermission(app, it) == PackageManager.PERMISSION_GRANTED }

    /** Bind an unbound watch (fresh or reset): new key, saved at once; then the normal setup and a sync. */
    suspend fun pair(status: (String) -> Unit): Int = WatchLink.exclusive {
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
            WatchSettings(app).apply { dirty = true; alarmsDirty = alarms.isNotEmpty(); contactsDirty = contacts.isNotEmpty() }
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
            WatchLink.adopt(conn)
            fetch(conn, status)
        } catch (e: Exception) {
            conn.close()
            throw e
        }
    }

    /** Connect (or reuse the live link), optionally download new records. Returns how many. */
    suspend fun connect(download: Boolean, status: (String) -> Unit): Int {
        status(if (WatchLink.connected.value) "Talking to the watch…" else "Connecting…")
        val n = WatchLink.use { c -> if (download) fetch(c, status) else 0 }
        if (!WatchSettings(app).keepConnected) WatchLink.drop()
        return n
    }

    suspend fun fetch(conn: WatchConnection, status: (String) -> Unit = {}): Int {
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
        prefs.edit().putLong("lastFetch", System.currentTimeMillis() / 1000).apply()
        AppLog.add("sync: $note")
        if (io.github.daneshselwal.cmfcompanion.ai.ClaudeLink.isLinked(app)) {
            kotlinx.coroutines.withTimeoutOrNull(45_000) { io.github.daneshselwal.cmfcompanion.ai.ClaudeLink.upload(app, dao) }
        }
        return records.size
    }

    fun lastFetch(): Long = prefs.getLong("lastFetch", 0)

    companion object {
        @Volatile private var cached: ByteArray? = null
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

/** AES-256-GCM with a non-exportable key in Android Keystore. Output: 12-byte IV + ciphertext. */
object KeyVault {
    private const val ALIAS = "cmf_watch_key_wrap"

    private fun secret(): javax.crypto.SecretKey {
        val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? java.security.KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = javax.crypto.KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                ALIAS, android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
            ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build(),
        )
        return gen.generateKey()
    }

    fun encrypt(plain: ByteArray): ByteArray {
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        c.init(javax.crypto.Cipher.ENCRYPT_MODE, secret())
        return c.iv + c.doFinal(plain)
    }

    fun decrypt(blob: ByteArray): ByteArray {
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        c.init(javax.crypto.Cipher.DECRYPT_MODE, secret(), javax.crypto.spec.GCMParameterSpec(128, blob, 0, 12))
        return c.doFinal(blob, 12, blob.size - 12)
    }
}
