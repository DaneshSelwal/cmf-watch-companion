package io.github.daneshselwal.cmfcompanion.sync

import android.content.Context
import android.text.format.DateFormat
import io.github.daneshselwal.cmfcompanion.protocol.WatchAlarm
import io.github.daneshselwal.cmfcompanion.protocol.WatchContact
import org.json.JSONArray
import org.json.JSONObject

/** Everything the user sets for the watch. Changing a watch setting marks it to be sent. */
class WatchSettings(context: Context) {
    private val app = context.applicationContext
    private val p = app.getSharedPreferences("watch_settings", Context.MODE_PRIVATE)

    private fun bool(k: String, d: Boolean) = p.getBoolean(k, d)
    private fun int(k: String, d: Int) = p.getInt(k, d)
    private fun put(k: String, v: Any, watch: Boolean = true) {
        val e = p.edit()
        when (v) {
            is Boolean -> e.putBoolean(k, v)
            is Int -> e.putInt(k, v)
            is String -> e.putString(k, v)
        }
        if (watch) e.putBoolean("dirty", true)
        e.apply()
    }

    /** True when some watch setting changed and has not been sent yet. */
    var dirty: Boolean
        get() = p.getBoolean("dirty", true)
        set(v) { p.edit().putBoolean("dirty", v).apply() }

    // App behaviour (not sent to the watch)
    var theme: String get() = p.getString("theme", "light") ?: "light"; set(v) = put("theme", v, false)
    var keepConnected: Boolean get() = bool("keepConnected", true); set(v) = put("keepConnected", v, false)
    var forwardNotifications: Boolean get() = bool("forwardNotifications", true); set(v) = put("forwardNotifications", v, false)
    var forwardOnlyWhenScreenOff: Boolean get() = bool("notifScreenOff", false); set(v) = put("notifScreenOff", v, false)
    var mutedApps: Set<String>
        get() = p.getStringSet("mutedApps", emptySet()) ?: emptySet()
        set(v) { p.edit().putStringSet("mutedApps", v).apply() }
    var weatherEnabled: Boolean get() = bool("weather", true); set(v) = put("weather", v, false)
    var lastWeatherSent: Long get() = p.getLong("weatherSentAt", 0); set(v) { p.edit().putLong("weatherSentAt", v).apply() }
    var musicControl: Boolean get() = bool("music", true); set(v) = put("music", v, false)
    var findPhone: Boolean get() = bool("findPhone", true); set(v) = put("findPhone", v, false)

    // Watch settings
    var stepGoal: Int get() = int("stepGoal", 8000); set(v) = put("stepGoal", v.coerceIn(1000, 50000))
    var metric: Boolean get() = bool("metric", true); set(v) = put("metric", v)
    var celsius: Boolean get() = bool("celsius", true); set(v) = put("celsius", v)
    var time24h: Boolean get() = bool("time24h", DateFormat.is24HourFormat(app)); set(v) = put("time24h", v)
    // Your profile (for calories and distance); sent only once you've saved it
    var profileSet: Boolean get() = bool("profileSet", false); set(v) = put("profileSet", v)
    var heightCm: Int get() = int("heightCm", 170); set(v) = put("heightCm", v.coerceIn(120, 254))
    var weightKg: Int get() = int("weightKg", 70); set(v) = put("weightKg", v.coerceIn(30, 254))
    var birthYear: Int get() = int("birthYear", 2000); set(v) = put("birthYear", v.coerceIn(1920, 2020))
    var male: Boolean get() = bool("male", true); set(v) = put("male", v)
    val age: Int get() = java.time.Year.now().value - birthYear
    var liftToWake: Boolean get() = bool("liftToWake", true); set(v) = put("liftToWake", v)
    var standOn: Boolean get() = bool("standOn", false); set(v) = put("standOn", v)
    var standMinutes: Int get() = int("standMinutes", 60); set(v) = put("standMinutes", v.coerceIn(30, 180))
    var waterOn: Boolean get() = bool("waterOn", false); set(v) = put("waterOn", v)
    var waterMinutes: Int get() = int("waterMinutes", 60); set(v) = put("waterMinutes", v.coerceIn(30, 180))
    /** Quiet hours for stand / water reminders, minutes of day. */
    var quietStart: Int get() = int("quietStart", 22 * 60); set(v) = put("quietStart", v)
    var quietEnd: Int get() = int("quietEnd", 8 * 60); set(v) = put("quietEnd", v)
    var hrHigh: Int get() = int("hrHigh", 0); set(v) = put("hrHigh", v)
    var hrLow: Int get() = int("hrLow", 0); set(v) = put("hrLow", v)
    var spo2Low: Int get() = int("spo2Low", 0); set(v) = put("spo2Low", v)
    var callAlerts: Boolean get() = bool("callAlerts", true); set(v) = put("callAlerts", v)

    var alarms: List<WatchAlarm>
        get() = runCatching {
            val a = JSONArray(p.getString("alarms", "[]"))
            (0 until a.length()).map { i ->
                a.getJSONObject(i).let { WatchAlarm(it.getInt("h"), it.getInt("m"), it.getBoolean("on"), it.getInt("r")) }
            }
        }.getOrDefault(emptyList())
        set(v) {
            val a = JSONArray()
            v.forEach { a.put(JSONObject().put("h", it.hour).put("m", it.minute).put("on", it.enabled).put("r", it.repeat)) }
            p.edit().putString("alarms", a.toString()).putBoolean("alarmsDirty", true).apply()
        }
    var alarmsDirty: Boolean
        get() = p.getBoolean("alarmsDirty", false)
        set(v) { p.edit().putBoolean("alarmsDirty", v).apply() }

    var contacts: List<WatchContact>
        get() = runCatching {
            val a = JSONArray(p.getString("contacts", "[]"))
            (0 until a.length()).map { i -> a.getJSONObject(i).let { WatchContact(it.getString("n"), it.getString("p")) } }
        }.getOrDefault(emptyList())
        set(v) {
            val a = JSONArray()
            v.forEach { a.put(JSONObject().put("n", it.name).put("p", it.number)) }
            p.edit().putString("contacts", a.toString()).putBoolean("contactsDirty", true).apply()
        }
    /** Watch faces we installed: name → id (the watch doesn't list side-loaded faces). */
    /** Last 0xA055 list from the watch, as hex ("" if never seen). */
    var faceListHex: String get() = p.getString("faceListHex", "") ?: ""; set(v) = put("faceListHex", v, false)

    /** Face ids the watch listed in its last 0xA055 (built-in and Nothing X faces; not ones added from a phone). */
    var watchFaceIds: List<Long>
        get() = (p.getString("watchFaceIds", "") ?: "").split(',').mapNotNull { it.trim().toLongOrNull() }
        set(v) { p.edit().putString("watchFaceIds", v.joinToString(",")).apply() }

    /** Id of the face this app installed most recently (the one the watch switched to). */
    var lastFaceId: Long get() = p.getLong("lastFaceId", 0); set(v) { p.edit().putLong("lastFaceId", v).apply() }

    var installedFaces: Map<String, Int>
        get() = runCatching {
            val o = JSONObject(p.getString("faces", "{}"))
            o.keys().asSequence().associateWith { o.getInt(it) }
        }.getOrDefault(emptyMap())
        set(v) {
            val o = JSONObject()
            v.forEach { (k, id) -> o.put(k, id) }
            p.edit().putString("faces", o.toString()).apply()
        }

    var contactsDirty: Boolean
        get() = p.getBoolean("contactsDirty", false)
        set(v) { p.edit().putBoolean("contactsDirty", v).apply() }
}
