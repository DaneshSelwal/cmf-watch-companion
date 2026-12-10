package io.github.daneshselwal.cmfcompanion.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import io.github.daneshselwal.cmfcompanion.protocol.BatteryInfo
import io.github.daneshselwal.cmfcompanion.protocol.Auth
import io.github.daneshselwal.cmfcompanion.protocol.Cmd
import io.github.daneshselwal.cmfcompanion.protocol.Frame
import io.github.daneshselwal.cmfcompanion.protocol.FrameDecoder
import io.github.daneshselwal.cmfcompanion.protocol.Message
import io.github.daneshselwal.cmfcompanion.records.RawRecord
import io.github.daneshselwal.cmfcompanion.records.Record
import io.github.daneshselwal.cmfcompanion.records.RecordException
import io.github.daneshselwal.cmfcompanion.records.Records
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.UUID
import kotlin.coroutines.resume

private fun uuid(s: String): UUID = UUID.fromString(s)

object Uuids {
    val CMD_SERVICE = uuid("0000fff0-0000-1000-8000-00805f9b34fb")
    val CMD_READ = uuid("0000fff1-0000-1000-8000-00805f9b34fb")
    val CMD_WRITE = uuid("0000fff2-0000-1000-8000-00805f9b34fb")
    val DATA_SERVICE = uuid("02f00000-0000-0000-0000-00000000ffe0")
    val DATA_WRITE = uuid("02f00000-0000-0000-0000-00000000ffe1")
    val DATA_READ = uuid("02f00000-0000-0000-0000-00000000ffe2")
    val FIRMWARE_WRITE = uuid("02f00000-0000-0000-0000-00000000ff01") // never written
    val BATTERY_SERVICE = uuid("0000180f-0000-1000-8000-00805f9b34fb")
    val BATTERY_LEVEL = uuid("00002a19-0000-1000-8000-00805f9b34fb")
    val SHELL_SERVICE = uuid("77d4e67c-2fe2-2334-0d35-9ccd078f529c")
    val SHELL_WRITE = uuid("77d4ff01-2fe2-2334-0d35-9ccd078f529c")
    val SHELL_READ = uuid("77d4ff02-2fe2-2334-0d35-9ccd078f529c")
    val CCCD = uuid("00002902-0000-1000-8000-00805f9b34fb")
}

/**
 * One BLE connection to the watch. Every GATT operation is serialized and awaited
 * (Android allows only one outstanding operation per connection).
 * Callers must hold BLUETOOTH_SCAN / BLUETOOTH_CONNECT permissions.
 */
@SuppressLint("MissingPermission")
class WatchConnection(private val context: Context, private val log: (String) -> Unit) {
    private val adapter = context.getSystemService(BluetoothManager::class.java).adapter
    private var gatt: BluetoothGatt? = null
    private var mtu = Frame.DEFAULT_MTU
    private val opMutex = Mutex()
    private var pending: CompletableDeferred<Any?>? = null
    private var connected: CompletableDeferred<Unit>? = null
    private val incoming = Channel<Message>(Channel.UNLIMITED)
    private val cmdDecoder = FrameDecoder(log = log)
    private val dataDecoder = FrameDecoder(log = log)
    private val watchBattery = CompletableDeferred<BatteryInfo>()
    private var latestBattery: BatteryInfo? = null
    private val shellBuffer = Channel<ByteArray>(Channel.UNLIMITED)

    /** True between a successful connect and the link dropping. */
    @Volatile var isConnected = false
        private set

    /** Called once when the link drops (not on [close]). */
    var onDisconnected: (() -> Unit)? = null

    /** Messages the watch sends on its own (find phone, music buttons) go here, not into the queue. */
    var onEvent: ((Message) -> Unit)? = null

    /** Latest payload of every message type the watch sent on this link (for the report and face list). */
    val seen = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    /** The installed-face list (0xA055) whenever the watch sends it (after auth and after face changes). */
    var onFaceList: ((ByteArray) -> Unit)? = null

    /** Sees every decoded message (channel name, message) before routing. Used by the watch report. */
    var onAnyMessage: ((String, Message) -> Unit)? = null

    /** Battery pushes from the watch. */
    var onBattery: ((BatteryInfo) -> Unit)? = null

    /** Bluetooth address of the connected watch (to reconnect to the same one later). */
    val address: String? get() = gatt?.device?.address

    private var key: ByteArray? = null
        set(value) {
            field = value
            cmdDecoder.key = value
            dataDecoder.key = value
        }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                isConnected = true
                connected?.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val wasConnected = isConnected
                isConnected = false
                log("disconnected (status $status)")
                incoming.close(IllegalStateException("watch disconnected"))
                if (wasConnected) onDisconnected?.invoke()
                connected?.completeExceptionally(IllegalStateException("disconnected, status $status"))
                pending?.completeExceptionally(IllegalStateException("disconnected"))
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = done(status, null)
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) = done(status, mtu)
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = done(status, null)
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = done(status, null)
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) =
            done(status, value)

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (c.uuid == Uuids.SHELL_READ) {
                // Carries the pairing secret: never log the content.
                shellBuffer.trySend(value)
                return
            }
            val decoder = when (c.uuid) {
                Uuids.CMD_READ -> cmdDecoder
                Uuids.DATA_READ -> dataDecoder
                else -> return
            }
            decoder.feed(value).forEach { m ->
                seen[m.name] = m.payload
                if (m.cmd1 == 0xffff && m.cmd2 == 0xa055) onFaceList?.invoke(m.payload)
                onAnyMessage?.invoke(if (c.uuid == Uuids.CMD_READ) "cmd" else "data", m)
                // The watch pushes BATTERY (level, charging) on its own; keep the latest, don't queue it.
                when (m.cmd) {
                    Cmd.BATTERY -> BatteryInfo.parse(m.payload)?.let { b ->
                        log("watch battery ${b.level}%${if (b.charging) ", charging" else ""}")
                        watchBattery.complete(b)
                        latestBattery = b
                        onBattery?.invoke(b)
                    }
                    Cmd.FIND_PHONE, Cmd.MUSIC_BUTTON, Cmd.MUSIC_INFO_ACK, Cmd.QUICK_REPLY_EVENT, Cmd.LOCATION_REQUEST -> onEvent?.invoke(m)
                    else -> incoming.trySend(m)
                }
            }
        }

        private fun done(status: Int, value: Any?) {
            val p = pending ?: return
            if (status == BluetoothGatt.GATT_SUCCESS) p.complete(value)
            else p.completeExceptionally(IllegalStateException("GATT status $status"))
        }
    }

    /** Find the watch: first among bonded devices, then by scanning (it only advertises when not connected). */
    suspend fun find(savedAddress: String? = null, scanOnly: Boolean = false, timeoutMs: Long = 15_000): BluetoothDevice? {
        if (!scanOnly) {
            if (savedAddress != null && BluetoothAdapter.checkBluetoothAddress(savedAddress)) {
                log("using saved watch $savedAddress")
                return adapter.getRemoteDevice(savedAddress)
            }
            adapter.bondedDevices.firstOrNull { it.name?.startsWith(WATCH_NAME_PREFIX) == true }?.let {
                log("found bonded ${it.name}")
                return it
            }
        }
        log("scanning…")
        val scanner = adapter.bluetoothLeScanner ?: return null
        return try {
            withTimeout(timeoutMs) {
                suspendCancellableCoroutine { cont ->
                    val cb = object : ScanCallback() {
                        override fun onScanResult(type: Int, result: ScanResult) {
                            val name = result.scanRecord?.deviceName ?: result.device.name ?: return
                            if (name.startsWith(WATCH_NAME_PREFIX) && cont.isActive) {
                                scanner.stopScan(this)
                                log("found $name (rssi ${result.rssi})")
                                cont.resume(result.device)
                            }
                        }
                    }
                    scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
                    cont.invokeOnCancellation { scanner.stopScan(cb) }
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun connect(device: BluetoothDevice) {
        connected = CompletableDeferred()
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        withTimeout(20_000) { connected!!.await() }
        log("connected")
        mtu = (op { gatt!!.requestMtu(247) } as? Int) ?: Frame.DEFAULT_MTU
        log("MTU $mtu")
        op { gatt!!.discoverServices() }
        enableNotify(Uuids.CMD_SERVICE, Uuids.CMD_READ)
        enableNotify(Uuids.DATA_SERVICE, Uuids.DATA_READ)
        if (gatt!!.getService(Uuids.SHELL_SERVICE) != null) enableNotify(Uuids.SHELL_SERVICE, Uuids.SHELL_READ)
    }

    private suspend fun enableNotify(service: UUID, char: UUID) {
        val c = characteristic(service, char)
        gatt!!.setCharacteristicNotification(c, true)
        val d = c.getDescriptor(Uuids.CCCD) ?: error("no CCCD on $char")
        op { gatt!!.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS }
    }

    private fun characteristic(service: UUID, char: UUID): BluetoothGattCharacteristic =
        gatt?.getService(service)?.getCharacteristic(char) ?: error("characteristic $char not found")

    /** Run one GATT operation and wait for its callback. */
    private suspend fun op(start: () -> Boolean): Any? = opMutex.withLock {
        val p = CompletableDeferred<Any?>()
        pending = p
        if (!start()) error("GATT operation refused")
        withTimeout(10_000) { p.await() }
    }

    suspend fun send(cmd: Cmd, payload: ByteArray = ByteArray(0)) {
        val c = characteristic(Uuids.CMD_SERVICE, Uuids.CMD_WRITE)
        check(c.uuid != Uuids.FIRMWARE_WRITE)
        for (frame in Frame.encode(cmd, payload, key, mtu)) {
            // The watch only reacts to write-without-response (Android's default for these characteristics).
            op { gatt!!.writeCharacteristic(c, frame, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothStatusCodes.SUCCESS }
        }
    }

    /** Send on the data characteristic (watch-face transfer). */
    suspend fun sendData(cmd: Cmd, payload: ByteArray = ByteArray(0), mtuCap: Int = 512) {
        val c = characteristic(Uuids.DATA_SERVICE, Uuids.DATA_WRITE)
        for (frame in Frame.encode(cmd, payload, key, minOf(mtu, mtuCap))) {
            op { gatt!!.writeCharacteristic(c, frame, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothStatusCodes.SUCCESS }
        }
    }

    /** Send [cmd] and wait for the first of [replies] (read-first feature screens). */
    suspend fun request(cmd: Cmd, payload: ByteArray, vararg replies: Cmd, timeoutMs: Long = 5_000): Message {
        drain()
        send(cmd, payload)
        return waitFor(*replies, timeoutMs = timeoutMs)
    }

    /**
     * Send list data for a paged command ([Cmd.PAGED]) as "set" pages, one page per write, waiting
     * for the watch's answer after each page as its handler sends one. True if every page was accepted.
     */
    suspend fun sendPaged(cmd: Cmd, ack: Cmd, data: ByteArray): Boolean {
        require(cmd in Cmd.PAGED)
        val c = characteristic(Uuids.CMD_SERVICE, Uuids.CMD_WRITE)
        drain()
        var ok = true
        for (frame in Frame.encode(cmd, data, key, mtu, pageOp = 1)) {
            op { gatt!!.writeCharacteristic(c, frame, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothStatusCodes.SUCCESS }
            ok = waitFor(ack, timeoutMs = 5_000).payload.firstOrNull() == 0.toByte() && ok
        }
        return ok
    }

    /** Drop queued messages nobody asked for (between operations on a long-lived link). */
    fun drain() {
        while (incoming.tryReceive().isSuccess) { /* discard */ }
    }

    /**
     * Install (or with newId = 0, delete) a watch face, Watch Pro 2 flow as verified on hardware by
     * cmf-watch-utils: INIT_1(a5) → 01, INSTALL(03, oldId, newId, size; little-endian) → 01, then the
     * watch pulls chunks (offset u32 BE, length u32 BE, progress u8) until FINISH_ACK_1, answered
     * with FINISH_ACK_2(a5). Returns the finish code: 1 = installed and shown, 0x0A = stored but not
     * activated (all slots full, or that name/id is already on the watch).
     */
    suspend fun installWatchface(file: ByteArray, newId: Int, oldId: Int = 0, progress: (Int) -> Unit): Int {
        require(newId >= 0) { "watch-face id must be below 0x80000000" }
        drain()
        sendData(Cmd.DATA_TRANSFER_WATCHFACE_INIT_1_REQUEST, byteArrayOf(Auth.A5))
        val r1 = waitFor(Cmd.DATA_TRANSFER_WATCHFACE_INIT_1_REPLY, timeoutMs = 30_000)
        if (r1.payload.firstOrNull() != 0x01.toByte()) error("watch refused the watch face (init 1: ${r1.payload.joinToString("") { "%02x".format(it) }})")
        val init2 = java.nio.ByteBuffer.allocate(13).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put(3).putInt(oldId).putInt(newId).putInt(file.size).array()
        sendData(Cmd.WATCHFACE_INSTALL_REQUEST, init2)
        val r2 = waitFor(Cmd.WATCHFACE_INSTALL_REPLY, timeoutMs = 30_000)
        val c2 = r2.payload.firstOrNull()?.toInt()?.and(0xFF)
        if (c2 != 1) error(if (c2 == 0x0A) "watch said no free slot (or unknown face)" else "watch refused the watch face (code $c2)")
        log("watch face transfer started (${file.size} bytes, id $newId)")
        while (true) {
            val m = withTimeout(30_000) { incoming.receive() }
            when (m.cmd) {
                Cmd.DATA_CHUNK_REQUEST_WATCHFACE -> {
                    val b = java.nio.ByteBuffer.wrap(m.payload)
                    val offset = b.int
                    val length = b.int
                    val pct = if (b.hasRemaining()) b.get().toInt() and 0xFF else 0
                    if (offset < 0 || length <= 0 || offset + length > file.size) error("watch asked for bytes outside the file")
                    // Same frame size as the reference uploader (160-byte plaintext pieces).
                    sendData(Cmd.DATA_CHUNK_WRITE_WATCHFACE, file.copyOfRange(offset, offset + length), mtuCap = 180)
                    progress(pct)
                }
                Cmd.DATA_TRANSFER_WATCHFACE_FINISH_ACK_1 -> {
                    sendData(Cmd.DATA_TRANSFER_WATCHFACE_FINISH_ACK_2, byteArrayOf(Auth.A5))
                    val code = m.payload.firstOrNull()?.toInt()?.and(0xFF) ?: -1
                    log("watch face finished, code $code")
                    if (code == 1) progress(100)
                    return code
                }
                Cmd.AUTH_FAILED -> throw Auth.AuthException("watch replied AUTH_FAILED during upload")
                else -> log("(ignored ${m.name} during upload)")
            }
        }
    }

    suspend fun waitFor(vararg cmds: Cmd, timeoutMs: Long = 10_000): Message = withTimeout(timeoutMs) {
        var result: Message? = null
        while (result == null) {
            val m = incoming.receive()
            if (m.cmd == Cmd.AUTH_FAILED && Cmd.AUTH_FAILED !in cmds) {
                throw Auth.AuthException("watch replied AUTH_FAILED (${String(m.payload)})")
            }
            if (m.cmd in cmds) result = m else log("(ignored ${m.name}, ${m.payload.size} B)")
        }
        result
    }

    suspend fun authenticate(k1: ByteArray, phoneName: String = "CMF Companion") {
        key = k1
        send(Cmd.AUTH_PHONE_NAME, Auth.phoneNamePayload(phoneName))
        waitFor(Cmd.AUTH_WATCH_MAC)
        send(Cmd.AUTH_NONCE_REQUEST, byteArrayOf(Auth.A5))
        val nonce = waitFor(Cmd.AUTH_NONCE_REPLY)
        key = Auth.sessionKey(nonce.payload, k1)
        send(Cmd.AUTHENTICATED_CONFIRM_REQUEST, byteArrayOf(Auth.A5))
        waitFor(Cmd.AUTHENTICATED_CONFIRM_REPLY)
        log("authenticated")
    }

    /**
     * Bind this phone to the watch and return the new long-term key K1 (Gadgetbridge's flow,
     * same as Nothing X's): shell "AT GETSECRET" → S; AUTH_PAIR_REQUEST R1‖SHA256(R1‖S);
     * AUTH_PAIR_REPLY R2‖SHA256(R2‖S); K1 = SHA256(R1‖R2‖S)[:16]. Replaces any earlier binding.
     * The caller must save K1 at once, then authenticate (same connection, or a new one).
     */
    suspend fun pair(): ByteArray {
        while (shellBuffer.tryReceive().isSuccess) { /* drop stale shell output */ }
        val shell = characteristic(Uuids.SHELL_SERVICE, Uuids.SHELL_WRITE)
        op { gatt!!.writeCharacteristic(shell, Auth.GETSECRET_REQUEST, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothStatusCodes.SUCCESS }
        val reply = java.io.ByteArrayOutputStream()
        withTimeout(10_000) {
            while (!String(reply.toByteArray(), Charsets.US_ASCII).let { it.contains(",OK") || it.contains("ERR", ignoreCase = true) }) {
                reply.write(shellBuffer.receive())
            }
        }
        val secret = Auth.parseGetSecret(reply.toByteArray())
        log("got pairing secret from watch")
        key = null
        val (r1, request) = Auth.pairRequest(secret)
        send(Cmd.AUTH_PAIR_REQUEST, request)
        log("pair request sent, waiting for the watch (confirm on the watch if it asks)…")
        val pairReply = waitFor(Cmd.AUTH_PAIR_REPLY, timeoutMs = 60_000)
        val k1 = Auth.pairReplyToK1(pairReply.payload, r1, secret)
        log("paired, new key ${Auth.fingerprint(k1)}")
        return k1
    }

    /** Set the watch clock from the phone (Nothing X and Gadgetbridge do this on every connect). */
    suspend fun setTime() {
        val now = System.currentTimeMillis()
        val offset = java.util.TimeZone.getDefault().getOffset(now)
        send(Cmd.TIME, Auth.timePayload(now / 1000, offset))
        log("watch time set (UTC${if (offset >= 0) "+" else "-"}${java.time.Duration.ofMillis(kotlin.math.abs(offset.toLong())).let { "%d:%02d".format(it.toHours(), it.toMinutesPart()) }})")
    }

    /**
     * Turn the watch's all-day monitoring on or off (Gadgetbridge's HEART_MONITORING_ENABLED_SET:
     * [what, on/off] with what = 01 heart rate, 02 SpO2, 04 stress).
     */
    suspend fun setMonitoring(heartRate: Boolean, spo2: Boolean, stress: Boolean) {
        fun b(v: Boolean): Byte = if (v) 1 else 0
        send(Cmd.HEART_MONITORING_ENABLED_SET, byteArrayOf(0x01, b(heartRate)))
        send(Cmd.HEART_MONITORING_ENABLED_SET, byteArrayOf(0x02, b(spo2)))
        send(Cmd.HEART_MONITORING_ENABLED_SET, byteArrayOf(0x04, b(stress)))
        log("monitoring set: heart rate ${if (heartRate) "on" else "off"}, SpO2 ${if (spo2) "on" else "off"}, stress ${if (stress) "on" else "off"}")
    }

    suspend fun firmwareVersion(): String {
        send(Cmd.FIRMWARE_VERSION_GET, byteArrayOf(Auth.A5))
        return waitFor(Cmd.FIRMWARE_VERSION_RET).payload.joinToString(".") { (it.toInt() and 0xFF).toString() }
    }

    /**
     * Download recorded data (Gadgetbridge's flow): FETCH_1 → ACK_1(01) → FETCH_2 → ACK_2(since) →
     * record messages → ACK_1(02). Read-only: the watch gets no per-record acknowledgement from us.
     * Returns the records plus the "since" timestamp the watch reported.
     */
    suspend fun fetchRecords(onProgress: (Int) -> Unit = {}): Pair<List<Record>, Long?> {
        val records = mutableListOf<Record>()
        var since: Long? = null
        send(Cmd.ACTIVITY_FETCH_1, byteArrayOf(Auth.A5))
        val ack = waitFor(Cmd.ACTIVITY_FETCH_ACK_1)
        if (ack.payload.firstOrNull() == 0x02.toByte()) {
            log("watch: nothing to fetch")
            return records to null
        }
        send(Cmd.ACTIVITY_FETCH_2, byteArrayOf(Auth.A5))
        // The stream can be long; give up only after 30 s of silence.
        while (true) {
            val m = try {
                withTimeout(30_000) { incoming.receive() }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                log("fetch: no data for 30 s, stopping")
                break
            }
            when (m.cmd) {
                Cmd.ACTIVITY_FETCH_ACK_2 -> {
                    since = runCatching { Records.fetchSince(m.payload).sinceTs }.getOrNull()
                    log("watch sends data since $since")
                }
                Cmd.ACTIVITY_FETCH_ACK_1 -> if (m.payload.firstOrNull() == 0x02.toByte()) {
                    log("fetch finished")
                    break
                }
                Cmd.AUTH_FAILED -> throw Auth.AuthException("watch replied AUTH_FAILED during fetch")
                else -> {
                    val parsed = try {
                        Records.parse(m.cmd, m.payload)
                    } catch (e: RecordException) {
                        log("could not parse ${m.name}: ${e.message}; kept raw")
                        listOf(RawRecord(m.name, m.payload))
                    }
                    if (parsed == null) {
                        // Unknown message inside the data stream: keep it raw (the watch may not send it twice).
                        log("(kept raw ${m.name}, ${m.payload.size} B)")
                        if (m.payload.size >= 8) records += RawRecord(m.name, m.payload)
                    } else {
                        records += parsed
                        onProgress(records.size)
                    }
                }
            }
        }
        return records to since
    }

    /**
     * Battery as the watch reports it in its own protocol (what Nothing X shows). Nothing X sends
     * TRIGGER_SYNC (005c/0002, payload 00) and the watch answers with BATTERY (005c/0001).
     * The standard GATT battery characteristic is only a fallback: on this watch it can be stale.
     */
    suspend fun battery(): BatteryInfo? {
        latestBattery?.let { return it }
        send(Cmd.TRIGGER_SYNC, byteArrayOf(0x00))
        val b = withTimeoutOrNull(4_000) { watchBattery.await() }
        if (b != null) return b
        val gatt = runCatching { gattBatteryLevel() }.getOrNull()
        log("no BATTERY reply from watch; standard Bluetooth value is ${gatt ?: "unavailable"}% (may be stale)")
        return null
    }

    private suspend fun gattBatteryLevel(): Int {
        val c = characteristic(Uuids.BATTERY_SERVICE, Uuids.BATTERY_LEVEL)
        val v = op { gatt!!.readCharacteristic(c) } as ByteArray
        return v[0].toInt() and 0xFF
    }

    /** Services and characteristics with their properties (no values). For the watch report. */
    fun gattMap(): String {
        val g = gatt ?: return "(not connected)"
        val sb = StringBuilder()
        for (svc in g.services) {
            sb.append("service ").append(svc.uuid).append('\n')
            for (c in svc.characteristics) {
                val p = c.properties
                val props = listOfNotNull(
                    "read".takeIf { p and BluetoothGattCharacteristic.PROPERTY_READ != 0 },
                    "write".takeIf { p and BluetoothGattCharacteristic.PROPERTY_WRITE != 0 },
                    "write-no-resp".takeIf { p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0 },
                    "notify".takeIf { p and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 },
                    "indicate".takeIf { p and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0 },
                )
                sb.append("  char ").append(c.uuid).append("  [").append(props.joinToString(",")).append("]\n")
            }
        }
        return sb.toString()
    }

    /**
     * Reads a characteristic, only from the standard Generic Access (1800) and Device Information
     * (180A) services, which hold public names and version strings. Never the pairing service.
     */
    suspend fun readStandard(service: UUID, char: UUID): ByteArray? {
        val ok = service.toString().startsWith("00001800-") || service.toString().startsWith("0000180a-")
        if (!ok) return null
        val c = gatt?.getService(service)?.getCharacteristic(char) ?: return null
        if (c.properties and BluetoothGattCharacteristic.PROPERTY_READ == 0) return null
        return withTimeoutOrNull(5_000) { op { gatt!!.readCharacteristic(c) } as? ByteArray }
    }

    /** Sends a read-only query and collects everything that arrives for [waitMs]. */
    suspend fun probe(cmd: Cmd, payload: ByteArray, waitMs: Long = 2_500): List<Message> {
        require(cmd !in Cmd.BLOCKED)
        drain()
        send(cmd, payload)
        val out = mutableListOf<Message>()
        withTimeoutOrNull(waitMs) { while (true) out += incoming.receive() }
        return out
    }

    fun close() {
        isConnected = false
        onDisconnected = null
        gatt?.disconnect()
        gatt?.close()
        gatt = null
    }

    companion object {
        const val WATCH_NAME_PREFIX = "CMF Watch Pro"
    }
}
