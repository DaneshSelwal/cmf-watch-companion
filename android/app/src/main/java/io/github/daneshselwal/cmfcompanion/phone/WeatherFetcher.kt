package io.github.daneshselwal.cmfcompanion.phone

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import io.github.daneshselwal.cmfcompanion.protocol.Features
import io.github.daneshselwal.cmfcompanion.protocol.WeatherDay
import io.github.daneshselwal.cmfcompanion.protocol.WeatherNow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Weather for the watch from Open-Meteo (free, no account). Only a coarse position (rounded to
 * about 1 km) is sent to Open-Meteo; nothing else about the user. Off unless switched on.
 */
object WeatherFetcher {

    fun hasLocationPermission(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Why the last [fetch] returned nothing (for the log). */
    @Volatile var lastProblem = ""

    /** The phone's position for the watch (same sources as weather). */
    suspend fun locationFor(context: Context): Location? = location(context)

    /** A saved position under 6 hours old, else a fresh one from the network/GPS (up to 20 s). */
    @Suppress("MissingPermission")
    private suspend fun location(context: Context): Location? {
        if (!hasLocationPermission(context)) { lastProblem = "location permission not given"; return remembered(context) }
        val lm = context.getSystemService(LocationManager::class.java)
        if (!lm.isLocationEnabled) { lastProblem = "phone location is switched off"; return remembered(context) }
        val saved = lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        if (saved != null && System.currentTimeMillis() - saved.time < 6 * 3600_000) return saved
        val providers = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        for (provider in providers) {
            val fresh = kotlinx.coroutines.withTimeoutOrNull(20_000) {
                kotlinx.coroutines.suspendCancellableCoroutine<Location?> { cont ->
                    val cancel = android.os.CancellationSignal()
                    cont.invokeOnCancellation { cancel.cancel() }
                    runCatching {
                        lm.getCurrentLocation(provider, cancel, context.mainExecutor) { l -> if (cont.isActive) cont.resumeWith(Result.success(l)) }
                    }.onFailure { if (cont.isActive) cont.resumeWith(Result.success(null)) }
                }
            }
            if (fresh != null) return fresh
        }
        if (saved != null) return saved
        // Android hides the location from apps in the background: use the last place that worked,
        // so the watch keeps its temperature overnight instead of going blank.
        remembered(context)?.let { return it }
        lastProblem = "the phone could not find its location"
        return null
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("weather_place", Context.MODE_PRIVATE)

    private fun remember(context: Context, loc: Location) =
        prefs(context).edit().putFloat("lat", loc.latitude.toFloat()).putFloat("lon", loc.longitude.toFloat()).apply()

    fun hasRememberedPlace(context: Context) = prefs(context).contains("lat")

    private fun remembered(context: Context): Location? {
        val p = prefs(context)
        if (!p.contains("lat")) return null
        return Location("saved").apply { latitude = p.getFloat("lat", 0f).toDouble(); longitude = p.getFloat("lon", 0f).toDouble(); time = 0 }
    }

    suspend fun fetch(context: Context): WeatherNow? = withContext(Dispatchers.IO) {
        lastProblem = ""
        val loc = location(context) ?: return@withContext null
        if (loc.provider != "saved") remember(context, loc)
        val lat = "%.2f".format(Locale.US, loc.latitude)
        val lon = "%.2f".format(Locale.US, loc.longitude)
        val url = URL(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m,is_day" +
                "&hourly=temperature_2m,weather_code,is_day" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,uv_index_max" +
                "&timezone=auto&forecast_days=7&timeformat=unixtime",
        )
        val json = (url.openConnection() as HttpURLConnection).run {
            connectTimeout = 10_000
            readTimeout = 10_000
            try {
                if (responseCode != 200) { lastProblem = "weather service answered $responseCode"; return@withContext null }
                inputStream.bufferedReader().readText()
            } finally {
                disconnect()
            }
        }
        val o = JSONObject(json)
        val cur = o.getJSONObject("current")
        val daily = o.getJSONObject("daily")
        val hourly = o.getJSONObject("hourly")
        val isDay = cur.optInt("is_day", 1) == 1
        val days = (0 until daily.getJSONArray("time").length()).map { i ->
            WeatherDay(
                condition = Features.wmoToCmf(daily.getJSONArray("weather_code").getInt(i)),
                maxC = daily.getJSONArray("temperature_2m_max").getDouble(i).roundToInt(),
                minC = daily.getJSONArray("temperature_2m_min").getDouble(i).roundToInt(),
                uv = daily.getJSONArray("uv_index_max").optDouble(i, 0.0).roundToInt(),
                sunrise = daily.getJSONArray("sunrise").getLong(i),
                sunset = daily.getJSONArray("sunset").getLong(i),
            )
        }
        val hours = (0 until hourly.getJSONArray("time").length()).map { i ->
            Triple(
                hourly.getJSONArray("time").getLong(i),
                hourly.getJSONArray("temperature_2m").getDouble(i).roundToInt(),
                Features.wmoToCmf(hourly.getJSONArray("weather_code").getInt(i), hourly.getJSONArray("is_day").optInt(i, 1) == 1),
            )
        }
        // Air quality (US AQI) from Open-Meteo's air-quality service: now, and each day's highest.
        val air = runCatching { airQuality(lat, lon) }.onFailure { lastProblem = "air quality: ${it.message}" }.getOrNull()
        val dayAqi = air?.second.orEmpty()
        val days2 = days.mapIndexed { i, d ->
            val start = daily.getJSONArray("time").getLong(i)
            d.copy(aqi = dayAqi.filter { it.first in start until start + 86400 }.maxOfOrNull { it.second } ?: 0)
        }
        @Suppress("DEPRECATION")
        val place = runCatching {
            if (Geocoder.isPresent()) Geocoder(context).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()?.locality else null
        }.getOrNull().orEmpty()
        WeatherNow(
            location = place,
            tempC = cur.getDouble("temperature_2m").roundToInt(),
            humidity = cur.optInt("relative_humidity_2m", 0),
            windKmh = cur.optDouble("wind_speed_10m", 0.0).roundToInt(),
            isDay = isDay,
            condition = Features.wmoToCmf(cur.getInt("weather_code"), isDay),
            days = days2,
            hourly = hours,
            aqi = air?.first ?: 0,
        )
    }

    /** (current US AQI, hourly (unix seconds, US AQI)) for 5 days. */
    private fun airQuality(lat: String, lon: String): Pair<Int, List<Pair<Long, Int>>> {
        val url = URL(
            "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon" +
                "&current=us_aqi&hourly=us_aqi&forecast_days=5&timezone=auto&timeformat=unixtime",
        )
        val json = (url.openConnection() as HttpURLConnection).run {
            connectTimeout = 10_000
            readTimeout = 10_000
            try {
                if (responseCode != 200) error("service answered $responseCode")
                inputStream.bufferedReader().readText()
            } finally {
                disconnect()
            }
        }
        val o = JSONObject(json)
        val now = o.getJSONObject("current").optDouble("us_aqi", 0.0).roundToInt()
        val h = o.getJSONObject("hourly")
        val t = h.getJSONArray("time")
        val v = h.getJSONArray("us_aqi")
        val list = (0 until t.length()).mapNotNull { i -> if (v.isNull(i)) null else t.getLong(i) to v.getDouble(i).roundToInt() }
        return now to list
    }
}
