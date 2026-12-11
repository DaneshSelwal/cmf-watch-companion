package io.github.daneshselwal.cmfcompanion.ai

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.daneshselwal.cmfcompanion.data.HealthDao
import io.github.daneshselwal.cmfcompanion.sync.AppLog
import io.github.daneshselwal.cmfcompanion.sync.KeyVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Link to the user's own Claude connector (see /connector). The app uploads daily aggregates
 * (totals, hourly averages, sleep sessions) over HTTPS with a per-phone token; Claude reads
 * them through the connector after the user signs in with Google. No raw samples or GPS leave
 * the phone. The token is stored encrypted with the Android Keystore.
 */
object ClaudeLink {
    private const val PREFS = "claude_link"
    private const val TOKEN_FILE = "claude_token.enc"
    private val TOKEN_RE = Regex("^cmf_[0-9a-f]{64}$")

    /** Bumped on every change so Compose screens refresh. */
    var version by mutableStateOf(0)
        private set

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun server(ctx: Context): String = prefs(ctx).getString("server", "") ?: ""
    fun lastUpload(ctx: Context): Long = prefs(ctx).getLong("lastUpload", 0)
    fun lastResult(ctx: Context): String = prefs(ctx).getString("lastResult", "") ?: ""

    fun isLinked(ctx: Context) = server(ctx).isNotEmpty() && token(ctx) != null

    private fun token(ctx: Context): String? {
        val f = File(ctx.applicationContext.filesDir, TOKEN_FILE)
        if (!f.exists()) return null
        return runCatching { KeyVault.decrypt(f.readBytes()).decodeToString() }.getOrNull()?.takeIf { TOKEN_RE.matches(it) }
    }

    /** Normalises a server address: https only (http allowed for localhost testing), no path. */
    fun normaliseServer(raw: String): String? {
        val s = raw.trim().trimEnd('/').let { if ("://" in it) it else "https://$it" }
        val u = runCatching { Uri.parse(s) }.getOrNull() ?: return null
        val host = u.host ?: return null
        val local = host == "localhost" || host == "10.0.2.2" || host == "127.0.0.1"
        if (u.scheme != "https" && !(u.scheme == "http" && local)) return null
        return "${u.scheme}://${u.encodedAuthority}"
    }

    fun saveServer(ctx: Context, raw: String): String? {
        val s = normaliseServer(raw) ?: return null
        prefs(ctx).edit().putString("server", s).apply()
        version++
        return s
    }

    fun save(ctx: Context, serverRaw: String, token: String): Boolean {
        val s = normaliseServer(serverRaw) ?: return false
        val t = token.trim()
        if (!TOKEN_RE.matches(t)) return false
        File(ctx.applicationContext.filesDir, TOKEN_FILE).writeBytes(KeyVault.encrypt(t.encodeToByteArray()))
        prefs(ctx).edit().putString("server", s).putString("lastResult", "Linked").apply()
        AppLog.add("claude: linked to $s")
        version++
        return true
    }

    fun unlink(ctx: Context) {
        File(ctx.applicationContext.filesDir, TOKEN_FILE).delete()
        prefs(ctx).edit().remove("lastUpload").putString("lastResult", "").apply()
        AppLog.add("claude: unlinked")
        version++
    }

    /** Handles cmfcompanion://link?server=…&token=… from the connector's link page. */
    fun handleLink(ctx: Context, uri: Uri?): Boolean {
        if (uri == null || uri.scheme != "cmfcompanion" || uri.host != "link") return false
        val server = uri.getQueryParameter("server") ?: return false
        val token = uri.getQueryParameter("token") ?: return false
        return save(ctx, server, token)
    }

    fun mcpUrl(ctx: Context) = server(ctx).let { if (it.isEmpty()) "" else "$it/mcp" }
    fun linkPage(ctx: Context) = server(ctx).let { if (it.isEmpty()) "" else "$it/link" }

    /** Uploads the last [days] days. Returns a short status line. Safe to call often. */
    suspend fun upload(ctx: Context, dao: HealthDao, days: Int = 14): Result<String> = withContext(Dispatchers.IO) {
        val server = server(ctx)
        val token = token(ctx) ?: return@withContext Result.failure(IllegalStateException("Not linked"))
        val result = runCatching {
            val payload = buildPayload(dao, days)
            val count = payload.getJSONArray("days").length()
            if (count == 0) return@runCatching "Nothing to upload yet"
            val conn = (URL("$server/ingest").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $token")
            }
            try {
                conn.outputStream.use { it.write(payload.toString().encodeToByteArray()) }
                val code = conn.responseCode
                if (code == 401) error("Token rejected; link the app again")
                if (code !in 200..299) error("Server answered $code")
                "Uploaded $count days"
            } finally {
                conn.disconnect()
            }
        }
        val now = System.currentTimeMillis() / 1000
        prefs(ctx).edit().apply {
            if (result.isSuccess) putLong("lastUpload", now)
            putString("lastResult", result.fold({ it }, { "Upload failed: ${it.message}" }))
        }.apply()
        AppLog.add("claude: " + result.fold({ it }, { "upload failed: ${it.message}" }))
        withContext(Dispatchers.Main) { version++ }
        result
    }

    /** Builds the upload body. Each day is local midnight to midnight. */
    suspend fun buildPayload(dao: HealthDao, days: Int, zone: ZoneId = ZoneId.systemDefault()): JSONObject {
        val today = LocalDate.now(zone)
        val out = JSONArray()
        for (i in days - 1 downTo 0) {
            val d = today.minusDays(i.toLong())
            val from = d.atStartOfDay(zone).toEpochSecond()
            val to = d.plusDays(1).atStartOfDay(zone).toEpochSecond()
            val day = buildDay(dao, d, from, to, zone) ?: continue
            out.put(day)
        }
        return JSONObject().put("device", "CMF Watch Pro 2").put("days", out)
    }

    private fun hourOf(ts: Long, zone: ZoneId) = Instant.ofEpochSecond(ts).atZone(zone).hour

    private fun hourly(samples: List<Pair<Long, Int>>, zone: ZoneId): JSONArray {
        val arr = JSONArray()
        samples.groupBy { hourOf(it.first, zone) }.toSortedMap().forEach { (h, v) ->
            arr.put(JSONArray().put(h).put(Math.round(v.map { it.second }.average() * 10) / 10.0))
        }
        return arr
    }

    private fun avg(v: List<Int>): Any = if (v.isEmpty()) JSONObject.NULL else Math.round(v.average() * 10) / 10.0

    private suspend fun buildDay(dao: HealthDao, d: LocalDate, from: Long, to: Long, zone: ZoneId): JSONObject? {
        val act = dao.activityBetween(from, to)
        val hr = dao.heartRateList(from, to).filter { it.bpm > 0 }
        val resting = dao.restingHrList(from, to).lastOrNull()?.bpm
        val stress = dao.stressList(from, to).filter { it.stress > 0 }
        val spo2 = dao.spo2List(from, to).filter { it.spo2 > 0 }
        // A night belongs to the day you wake up on.
        val sleeps = dao.sleepSessions(from, to).filter { it.wakeup in from until to }
        val workouts = dao.workoutList().mapNotNull { io.github.daneshselwal.cmfcompanion.records.Workouts.parseHex(it.hex) }
            .filter { it.start in from until to }.distinctBy { it.start }.sortedBy { it.start }
        if (act.isEmpty() && hr.isEmpty() && stress.isEmpty() && spo2.isEmpty() && sleeps.isEmpty() && resting == null && workouts.isEmpty()) return null

        val o = JSONObject().put("date", d.toString()).put("timezone", zone.id)
        if (act.isNotEmpty()) {
            val t = io.github.daneshselwal.cmfcompanion.data.DayTotals.of(act)   // survives watch restarts
            o.put("steps", t.steps ?: 0).put("calories", t.calories ?: 0).put("distance", t.distance ?: 0)
        }
        if (hr.isNotEmpty() || resting != null) {
            val b = hr.map { it.bpm }
            o.put(
                "heart",
                JSONObject()
                    .put("min", b.minOrNull() ?: JSONObject.NULL).put("max", b.maxOrNull() ?: JSONObject.NULL)
                    .put("avg", avg(b)).put("samples", b.size).put("resting", resting ?: JSONObject.NULL)
                    .put("hourly", hourly(hr.map { it.ts to it.bpm }, zone)),
            )
        }
        if (stress.isNotEmpty()) {
            val v = stress.map { it.stress }
            o.put("stress", JSONObject().put("avg", avg(v)).put("max", v.max()).put("hourly", hourly(stress.map { it.ts to it.stress }, zone)))
        }
        if (spo2.isNotEmpty()) {
            val v = spo2.map { it.spo2 }
            o.put("spo2", JSONObject().put("avg", avg(v)).put("min", v.min()).put("hourly", hourly(spo2.map { it.ts to it.spo2 }, zone)))
        }
        if (sleeps.isNotEmpty()) {
            val arr = JSONArray()
            for (s in sleeps.take(10)) {
                // Stage lengths from the gaps between stage timestamps (units of the raw duration field are unconfirmed).
                val stages = dao.sleepStages(s.start)
                val minutes = mutableMapOf<String, Double>()
                stages.forEachIndexed { i, st ->
                    val end = stages.getOrNull(i + 1)?.ts ?: s.wakeup
                    if (end > st.ts) minutes.merge(st.stage.toString(), (end - st.ts) / 60.0, Double::plus)
                }
                arr.put(
                    JSONObject()
                        .put("start", Instant.ofEpochSecond(s.start).atZone(zone).toLocalDateTime().toString())
                        .put("end", Instant.ofEpochSecond(s.wakeup).atZone(zone).toLocalDateTime().toString())
                        .put("hours", Math.round((s.wakeup - s.start) / 360.0) / 10.0)
                        .put("stageMinutes", JSONObject(minutes.mapValues { Math.round(it.value).toInt() } as Map<*, *>)),
                )
            }
            o.put("sleep", arr)
        }
        if (workouts.isNotEmpty()) {
            fun t(ts: Long) = Instant.ofEpochSecond(ts).atZone(zone).toLocalDateTime().toString()
            val arr = JSONArray()
            for (w in workouts.take(20)) {
                val j = JSONObject().put("type", w.typeName).put("start", t(w.start)).put("end", t(w.end))
                    .put("minutes", Math.round(w.durationSec / 6.0) / 10.0)
                w.distanceM?.takeIf { it > 0 }?.let { j.put("distanceKm", Math.round(it / 10.0) / 100.0) }
                w.calories?.let { j.put("calories", it) }
                w.steps?.takeIf { it > 0 }?.let { j.put("steps", it) }
                w.avgHr?.let { j.put("avgHr", it) }
                w.paceSecPerKm?.let { j.put("pacePerKm", "%d:%02d".format(it / 60, it % 60)) }
                if (w.zoneMinutes.isNotEmpty()) j.put("zoneMinutes", JSONArray(w.zoneMinutes))
                w.trainingLoad?.let { j.put("trainingLoad", it) }
                arr.put(j)
            }
            o.put("workouts", workouts.size).put("workoutList", arr)
        }
        return o
    }
}
