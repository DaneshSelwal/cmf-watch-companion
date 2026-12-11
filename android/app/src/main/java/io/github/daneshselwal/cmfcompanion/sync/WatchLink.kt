package io.github.daneshselwal.cmfcompanion.sync

import android.content.Context
import io.github.daneshselwal.cmfcompanion.ble.WatchConnection
import io.github.daneshselwal.cmfcompanion.phone.MediaBridge
import io.github.daneshselwal.cmfcompanion.phone.PhoneFinder
import io.github.daneshselwal.cmfcompanion.protocol.Auth
import io.github.daneshselwal.cmfcompanion.protocol.Cmd
import io.github.daneshselwal.cmfcompanion.protocol.Features
import io.github.daneshselwal.cmfcompanion.protocol.Message
import io.github.daneshselwal.cmfcompanion.protocol.WeatherNow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The one connection to the watch, shared by the screen, the background service, notification
 * forwarding and music control. Operations run one at a time; the link is (re)established on demand.
 */
object WatchLink {
    private lateinit var app: Context
    private val lock = Mutex()
    private var conn: WatchConnection? = null
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected

    fun init(context: Context) {
        if (!::app.isInitialized) app = context.applicationContext
        AppLog.init(app)
    }

    /** Run [block] on a live, authenticated connection, connecting first if needed. */
    suspend fun <T> use(block: suspend (WatchConnection) -> T): T = lock.withLock {
        val c = ensure()
        try {
            c.drain()
            block(c)
        } catch (e: Exception) {
            if (!deadLink(e)) {
                if (!c.isConnected) drop()
                throw e
            }
            // Android closed the Bluetooth link under us (e.g. a Bluetooth restart) but the connection still
            // looks open. Without this, every later send reused the dead link and failed (seen 10 Dec, 17:22-20:40).
            AppLog.add("Bluetooth link closed by Android: reconnecting and trying again")
            drop()
            val fresh = ensure()
            fresh.drain()
            block(fresh)
        }
    }

    /** True when the failure means Android's Bluetooth objects are gone, not a watch error. */
    internal fun deadLink(e: Throwable?): Boolean {
        var t = e
        repeat(6) {
            if (t == null) return false
            if (t is android.os.DeadObjectException || t?.javaClass?.simpleName == "DeadObjectException") return true
            t = t?.cause
        }
        return false
    }

    /** Like [use], but only if already connected; returns false instead of connecting. */
    suspend fun useIfConnected(block: suspend (WatchConnection) -> Unit): Boolean {
        if (!_connected.value) return false
        use(block)
        return true
    }

    /** Fire-and-forget send (notifications, music, settings); logs failures. */
    fun post(label: String, connectIfNeeded: Boolean, block: suspend (WatchConnection) -> Unit) {
        scope.launch {
            try {
                if (connectIfNeeded) use(block) else useIfConnected(block)
            } catch (e: Exception) {
                AppLog.add("$label failed: ${e.message}")
            }
        }
    }

    /** Pairing needs the radio to itself: drop the live link and run [block] under the lock. */
    suspend fun <T> exclusive(block: suspend () -> T): T = lock.withLock {
        drop()
        block()
    }

    /** Adopt an already authenticated connection (used right after pairing). */
    suspend fun adopt(c: WatchConnection) {
        wire(c)
        setup(c)
        conn = c
        _connected.value = true
    }

    fun drop() {
        runCatching { conn?.close() } // closing a dead link can throw too
        conn = null
        _connected.value = false
    }

    private suspend fun ensure(): WatchConnection {
        conn?.let { if (it.isConnected) return it else it.close() }
        conn = null
        _connected.value = false
        val sync = WatchSync(app)
        val k1 = sync.key() ?: error("No watch connected yet: tap Connect watch")
        val c = WatchConnection(app, AppLog::add)
        try {
            val device = c.find(savedAddress = sync.savedAddress()) ?: error("Watch not found. Is it nearby with Bluetooth on?")
            c.connect(device)
            try {
                c.authenticate(k1)
            } catch (e: Auth.AuthException) {
                throw Auth.AuthException("The watch rejected our key. If it was reset or bound to another app, forget it and tap Connect watch.")
            }
            sync.rememberDevice(device.address, device.name)
            wire(c)
            setup(c)
        } catch (e: Exception) {
            c.close()
            throw e
        }
        conn = c
        _connected.value = true
        return c
    }

    private fun wire(c: WatchConnection) {
        c.onDisconnected = {
            _connected.value = false
            AppLog.add("watch link lost")
        }
        c.onEvent = { m -> handleEvent(m) }
        c.onBattery = { b -> WatchSync(app).saveBattery(b.level, b.charging) }
        c.onFaceList = { p -> storeFaceList(p) }
    }

    private fun handleEvent(m: Message) {
        val settings = WatchSettings(app)
        when (m.cmd) {
            Cmd.FIND_PHONE -> if (settings.findPhone) {
                if (m.payload.firstOrNull() == 1.toByte()) PhoneFinder.start(app) else PhoneFinder.stop(app)
            }
            Cmd.MUSIC_BUTTON -> when {
                !settings.musicControl -> AppLog.add("watch music button ignored: music control is off")
                else -> Features.musicButton(m.payload)?.let { MediaBridge.handle(app, it) }
                    ?: AppLog.add("watch music button with unknown code ${m.payload.joinToString("") { "%02x".format(it) }}")
            }
            Cmd.QUICK_REPLY_EVENT -> io.github.daneshselwal.cmfcompanion.phone.QuickReplyBridge.handle(app, m.payload)
            Cmd.LOCATION_REQUEST -> post("location for the watch", connectIfNeeded = false) { c ->
                val loc = io.github.daneshselwal.cmfcompanion.phone.WeatherFetcher.locationFor(app)
                if (loc == null) AppLog.add("watch asked for location: none available (${io.github.daneshselwal.cmfcompanion.phone.WeatherFetcher.lastProblem})")
                else {
                    c.send(Cmd.GPS_COORDS, Features.location(System.currentTimeMillis() / 1000, loc.latitude, loc.longitude, loc.altitude))
                    AppLog.add("watch asked for location: sent (accuracy ${loc.accuracy.toInt()} m)")
                }
            }
            else -> {}
        }
    }

    /** Everything we send after authenticating: time, monitoring, changed settings, alarms, contacts. */
    private suspend fun setup(c: WatchConnection) {
        val sync = WatchSync(app)
        c.setTime()
        sync.applyMonitoringIfNeeded(c)
        pushSettings(c, force = false)
        val fw = c.firmwareVersion()
        val b = c.battery()
        sync.saveSeen(fw, b?.level, b?.charging)
        AppLog.add("battery ${b?.level ?: "unknown"}%, firmware $fw")
        rememberFaceList(c)
        MediaBridge.push(app, force = true)
        // Always on a new link: a watch restart wipes its weather, and the face then shows no temperature
        // until the next hourly update (11 Dec: restart 10:45, last weather 10:20, face blank).
        weatherIfStale(force = true)
    }

    /** Store the watch's installed-face list (0xA055) if it sent one on this link. */
    fun rememberFaceList(c: WatchConnection) {
        c.seen["FACE_LIST"]?.let { storeFaceList(it) }
    }

    /**
     * Saves the watch's face list. Firmware 1.0.0.73 also lists faces added from a phone, so when
     * the list contains any of ours, it is the truth: faces of ours that are missing were removed.
     */
    fun storeFaceList(p: ByteArray) {
        val list = io.github.daneshselwal.cmfcompanion.protocol.FaceList.parse(p) ?: return
        val s = WatchSettings(app)
        s.faceListHex = p.joinToString("") { "%02x".format(it) }
        s.watchFaceIds = list.ids
        val ours = s.installedFaces
        if (ours.values.any { it.toLong() in list.ids }) {
            val kept = ours.filterValues { it.toLong() in list.ids }
            if (kept.size != ours.size) {
                AppLog.add("faces no longer on the watch: ${(ours - kept.keys).keys}")
                s.installedFaces = kept
            }
        }
        AppLog.add("watch faces listed: ${list.count} of capacity ${list.capacity}, ids ${list.ids}")
        faceListVersion.value++
    }

    /** Bumped when the face list changes, so screens refresh. */
    val faceListVersion = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** Send watch settings that changed (or all of them with [force]). */
    suspend fun pushSettings(c: WatchConnection, force: Boolean) {
        val s = WatchSettings(app)
        if (force || s.dirty) {
            c.send(Cmd.GOALS_SET, Features.goals(s.stepGoal))
            c.send(Cmd.UNIT_LENGTH, Features.unitLength(s.metric))
            c.send(Cmd.UNIT_TEMPERATURE, Features.unitTemperature(s.celsius))
            c.send(Cmd.TIME_FORMAT, Features.timeFormat(s.time24h))
            c.send(Cmd.WAKE_ON_WRIST_RAISE, Features.wakeOnLift(s.liftToWake))
            if (s.profileSet) {
                c.send(Cmd.USER_PROFILE, Features.profile(s.heightCm, s.weightKg, s.age, s.male))
                AppLog.add("profile sent: ${s.heightCm} cm, ${s.weightKg} kg, age ${s.age}, ${if (s.male) "male" else "female"}")
            }
            c.send(Cmd.STANDING_REMINDER_SET, Features.reminder(s.standOn, s.standMinutes, s.quietStart, s.quietEnd))
            c.send(Cmd.WATER_REMINDER_SET, Features.reminder(s.waterOn, s.waterMinutes, s.quietStart, s.quietEnd))
            c.send(Cmd.HEART_MONITORING_ALERTS, Features.heartAlerts(s.hrLow, s.hrHigh, s.spo2Low))
            c.send(Cmd.CALL_REMINDER_REQUEST, Features.callReminders(s.callAlerts))
            s.dirty = false
            AppLog.add("watch settings sent")
        }
        if (force || s.alarmsDirty) {
            c.send(Cmd.ALARMS_SET, Features.alarms(s.alarms))
            s.alarmsDirty = false
            AppLog.add("alarms sent (${s.alarms.size})")
        }
        if (force || s.contactsDirty) {
            c.send(Cmd.CONTACTS_SET, Features.contacts(s.contacts))
            s.contactsDirty = false
            AppLog.add("contacts sent (${s.contacts.size})")
        }
    }

    /** Apply changed settings now if connected (otherwise on the next connection). */
    fun settingsChanged() = post("settings", connectIfNeeded = false) { pushSettings(it, force = false) }

    /** Send weather if it is on and the last update is over an hour old (force: send now regardless). */
    fun weatherIfStale(force: Boolean = false) {
        val s = WatchSettings(app)
        if (!s.weatherEnabled) return
        val now = System.currentTimeMillis() / 1000
        // until a place is saved (needs one fetch while the app is open), don't wait the hour
        if (!force && now - s.lastWeatherSent < 3600 && io.github.daneshselwal.cmfcompanion.phone.WeatherFetcher.hasRememberedPlace(app)) return
        s.lastWeatherSent = now   // claim the slot so parallel triggers don't double up
        scope.launch {
            try {
                val w = io.github.daneshselwal.cmfcompanion.phone.WeatherFetcher.fetch(app)
                if (w == null) {
                    s.lastWeatherSent = 0
                    AppLog.add("weather not sent: " + io.github.daneshselwal.cmfcompanion.phone.WeatherFetcher.lastProblem)
                } else {
                    lastWeather = w; lastWeatherFetch = now; resends = 0
                    sendWeather(w)
                }
            } catch (e: Exception) {
                s.lastWeatherSent = 0
                AppLog.add("weather failed: ${e.message}")
            }
        }
    }

    @Volatile private var lastWeather: WeatherNow? = null
    @Volatile private var lastWeatherFetch = 0L
    @Volatile private var resends = 0

    /**
     * Every minute (boss's wish, 11 Dec): the watch forgets its weather when it restarts, and the face
     * then shows no temperature. So the last weather goes to the watch every minute (a small, silent
     * message); it is fetched fresh from the internet every 15 minutes, as the weather service updates
     * no faster than that.
     */
    suspend fun weatherTick() {
        if (!WatchSettings(app).weatherEnabled) return
        val now = System.currentTimeMillis() / 1000
        var w = lastWeather
        if (w == null || now - lastWeatherFetch >= 15 * 60) {
            val fresh = try {
                io.github.daneshselwal.cmfcompanion.phone.WeatherFetcher.fetch(app)
            } catch (e: Exception) { AppLog.add("weather failed: ${e.message}"); null }
            if (fresh != null) {
                if (w != null) AppLog.add("weather re-sent every minute: $resends times since the last fetch")
                w = fresh; lastWeather = fresh; lastWeatherFetch = now; resends = 0
                WatchSettings(app).lastWeatherSent = now
                sendWeather(fresh)
                return
            } else if (w == null) {
                AppLog.add("weather not sent: " + io.github.daneshselwal.cmfcompanion.phone.WeatherFetcher.lastProblem)
                return
            }
        }
        use { c -> c.send(Cmd.WEATHER_SET_1, Features.weather(w!!, now)) }
        resends++
    }

    suspend fun sendWeather(w: WeatherNow) = use { c ->
        c.send(Cmd.WEATHER_SET_1, Features.weather(w, System.currentTimeMillis() / 1000))
        AppLog.add("weather sent (${w.location.ifEmpty { "here" }}, ${w.tempC}°C, AQI ${w.aqi})")
    }

    suspend fun findWatch() = use { c ->
        c.send(Cmd.FIND_WATCH)
        AppLog.add("asked the watch to ring")
    }
}
