package io.github.daneshselwal.cmfcompanion.sync

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import io.github.daneshselwal.cmfcompanion.data.HealthDao
import io.github.daneshselwal.cmfcompanion.data.TableStat
import io.github.daneshselwal.cmfcompanion.protocol.Auth
import io.github.daneshselwal.cmfcompanion.protocol.Cmd
import io.github.daneshselwal.cmfcompanion.protocol.Message
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Builds a Markdown "watch report": what the watch exposes over Bluetooth, raw replies to its
 * read-only queries, traffic it sends on its own, and statistics on everything the app has
 * stored (including records nobody has decoded yet). It only reads: it never sends a setting,
 * firmware, reset or watch-face command. Phone numbers in contact replies are masked, and the
 * watch key / pairing secret are never included.
 */
class WatchReport(private val ctx: Context, private val dao: HealthDao) {
    private val sb = StringBuilder()
    private val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
    private val traffic = mutableListOf<String>()
    private val started = System.currentTimeMillis()

    private fun line(s: String = "") = sb.append(s).append('\n')
    private fun hex(b: ByteArray, max: Int = 600): String {
        val h = b.take(max).joinToString(" ") { "%02x".format(it) }
        return if (b.size > max) "$h … (+${b.size - max} B)" else h
    }
    private fun ascii(b: ByteArray) = b.take(300).map { val c = it.toInt() and 0xFF; if (c in 32..126) c.toChar() else '.' }.joinToString("")
    private fun time(sec: Long?) = sec?.let { ts.format(Date(it * 1000)) } ?: "—"

    /** Contacts carry phone numbers: mask ASCII digits. */
    private fun safe(m: Message): ByteArray =
        if (m.cmd1 == 0x00d5) m.payload.map { if (it in 0x30..0x39) '#'.code.toByte() else it }.toByteArray() else m.payload

    private fun describe(m: Message): String {
        val p = safe(m)
        return "${m.name} (%04x/%04x) ${p.size} B\n    hex:   ${hex(p)}\n    ascii: ${ascii(p)}".format(m.cmd1, m.cmd2)
    }

    suspend fun build(status: (String) -> Unit): String {
        line("# CMF Watch report")
        line()
        line("Generated ${ts.format(Date())} by CMF Companion ${runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"}. Read-only: no settings, firmware, reset or watch-face commands were sent.")
        line()
        line("## Phone")
        line("- ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        line()

        status("Report: talking to the watch…")
        val live = runCatching { WatchLink.use { c -> probeWatch(c, status) } }
        if (live.isFailure) {
            line("## Watch (live)")
            line("Could not reach the watch: ${live.exceptionOrNull()?.message}. Stored data below is still included.")
            line()
        }

        status("Report: reading stored data…")
        storedData()
        appState()

        line("## All watch traffic during the report (${traffic.size} messages)")
        line("```")
        traffic.forEach { line(it) }
        line("```")
        line()
        line("## App log (saved across restarts, last 800 lines, newest last)")
        line("```")
        AppLog.saved().takeLast(800).forEach { line(it) }
        line("```")
        return sb.toString()
    }

    private suspend fun probeWatch(c: io.github.daneshselwal.cmfcompanion.ble.WatchConnection, status: (String) -> Unit) {
        c.onAnyMessage = { ch, m -> synchronized(traffic) { traffic += "+%6.1fs [%s] %s".format((System.currentTimeMillis() - started) / 1000.0, ch, describe(m)) } }
        try {
            line("## Watch (live)")
            line("Connected: ${c.isConnected}")
            line()
            line("### Bluetooth services")
            line("```")
            line(c.gattMap().trimEnd())
            line("```")
            line()

            line("### Standard device information")
            val std = listOf(
                "00001800" to "00002a00" to "Device name", "00001800" to "00002a01" to "Appearance",
                "0000180a" to "00002a29" to "Manufacturer", "0000180a" to "00002a24" to "Model number",
                "0000180a" to "00002a25" to "Serial number", "0000180a" to "00002a27" to "Hardware revision",
                "0000180a" to "00002a26" to "Firmware revision", "0000180a" to "00002a28" to "Software revision",
                "0000180a" to "00002a23" to "System ID", "0000180a" to "00002a50" to "PnP ID",
            )
            for ((ids, label) in std) {
                val u = { s: String -> UUID.fromString("$s-0000-1000-8000-00805f9b34fb") }
                val v = runCatching { c.readStandard(u(ids.first), u(ids.second)) }.getOrNull()
                line("- $label: " + if (v == null) "not available" else "`${ascii(v)}` (hex ${hex(v)})")
            }
            line()

            line("### Replies to read-only queries")
            line("Each query lists every message that arrived in the next 2.5 s.")
            line()
            val probes = listOf(
                Triple(Cmd.FIRMWARE_VERSION_GET, listOf(byteArrayOf(Auth.A5)), "Firmware version"),
                Triple(Cmd.SERIAL_NUMBER_GET, listOf(byteArrayOf(0x00)), "Serial number"),
                Triple(Cmd.TRIGGER_SYNC, listOf(byteArrayOf(0x00)), "Battery / status (what Nothing X sends)"),
                Triple(Cmd.HEART_MONITORING_ENABLED_GET, listOf(byteArrayOf(Auth.A5), byteArrayOf(0x00), ByteArray(0)), "Health monitoring switches"),
                Triple(Cmd.ALARMS_GET, listOf(byteArrayOf(Auth.A5), byteArrayOf(0x00), ByteArray(0)), "Alarms"),
                Triple(Cmd.CONTACTS_GET, listOf(byteArrayOf(Auth.A5), byteArrayOf(0x00), ByteArray(0)), "Contacts (digits masked)"),
                Triple(Cmd.STANDING_REMINDER_GET, listOf(byteArrayOf(Auth.A5), byteArrayOf(0x00), ByteArray(0)), "Stand reminder"),
                Triple(Cmd.WATER_REMINDER_GET, listOf(byteArrayOf(Auth.A5), byteArrayOf(0x00), ByteArray(0)), "Water reminder"),
                // Read-only gets decoded from firmware 1.0.0.73 ([00] = get).
                Triple(Cmd.DO_NOT_DISTURB_GET, listOf(ByteArray(0)), "Do not disturb"),
                Triple(Cmd.SPORTS_GET, listOf(ByteArray(0)), "Workout list"),
                Triple(Cmd.VITALITY, listOf(byteArrayOf(0x00)), "Vitality"),
                Triple(Cmd.SPORT_DETECT, listOf(byteArrayOf(0x00)), "Workout detection"),
                Triple(Cmd.SLEEP_TARGET, listOf(byteArrayOf(0x00)), "Sleep goal"),
                Triple(Cmd.WORLD_CLOCK, listOf(byteArrayOf(0x00)), "World clock"),
                Triple(Cmd.CARDS, listOf(byteArrayOf(0x00)), "Cards"),
                Triple(Cmd.WOMEN_HEALTH, listOf(byteArrayOf(0x00)), "Women's health"),
                Triple(Cmd.TODO, listOf(byteArrayOf(0x00)), "To-do list"),
                Triple(Cmd.QUICK_REPLIES, listOf(byteArrayOf(0x00)), "Quick replies"),
                Triple(Cmd.CAMERA, listOf(byteArrayOf(0x00)), "Camera state"),
            )
            for ((cmd, payloads, label) in probes) {
                status("Report: asking for $label…")
                line("#### $label: ${cmd.name} (%04x/%04x)".format(cmd.cmd1, cmd.cmd2))
                for (p in payloads) {
                    val replies = runCatching { c.probe(cmd, p) }
                    line("- sent payload `${hex(p).ifEmpty { "(empty)" }}` → " + replies.fold({ "${it.size} message(s)" }, { "error: ${it.message}" }))
                    replies.getOrNull()?.forEach { line("  - " + describe(it).replace("\n", "\n    ")) }
                    if (replies.getOrNull()?.isNotEmpty() == true) break // got an answer; don't try other payloads
                }
                line()
            }

            line("### Messages the watch sent on this connection (latest of each type)")
            line("Includes messages sent at connect time, before the report started (for example the face list a055).")
            line("```")
            c.seen.toSortedMap().forEach { (name, p) ->
                val shown = if (name.startsWith("CONTACTS")) p.map { if (it in 0x30..0x39) '#'.code.toByte() else it }.toByteArray() else p
                line("$name ${shown.size} B: ${hex(shown)}")
                if (name == "FACE_LIST") io.github.daneshselwal.cmfcompanion.protocol.FaceList.parse(p)?.let {
                    line("  → face list: ${it.count} listed, capacity ${it.capacity}, ids ${it.ids}")
                }
            }
            line("```")
            line()

            status("Report: listening to the watch for 20 s…")
            line("### Unprompted messages (20 s of listening, nothing sent)")
            line("Tip: press buttons or open apps on the watch during this time; what it sends shows up in the traffic list.")
            val before = synchronized(traffic) { traffic.size }
            c.drain()
            delay(20_000)
            c.drain()
            line("${synchronized(traffic) { traffic.size } - before} message(s) arrived; see the traffic list below.")
            line()
        } finally {
            c.onAnyMessage = null
        }
    }

    private fun stat(name: String, s: TableStat) = line("| $name | ${s.n} | ${time(s.first)} | ${time(s.last)} |")

    private suspend fun storedData() {
        line("## Stored data")
        line("| Table | Rows | First | Last |")
        line("|---|---|---|---|")
        stat("activity", dao.statActivity()); stat("heart_rate", dao.statHeart()); stat("resting_hr", dao.statResting())
        stat("stress", dao.statStress()); stat("spo2", dao.statSpo2()); stat("sleep_session", dao.statSleep()); stat("gps", dao.statGps())
        line()
        line("Heart-rate kinds: " + dao.heartKinds().joinToString { "${it.kind} ×${it.n}" }.ifEmpty { "none" })
        line()

        line("### Activity samples (newest 30; unknownHex = bytes not decoded yet)")
        line("```")
        dao.activityRecent(30).forEach { line("${time(it.ts)}  steps=${it.steps} dist=${it.distance} cal=${it.calories} unknown=${it.unknownHex}") }
        line("```")
        line("Most common undecoded activity bytes:")
        line("```")
        dao.activityUnknown().forEach { line("${it.kind}  ×${it.n}") }
        line("```")
        line()

        line("### Sleep")
        line("Stage codes (count, sum of the raw duration field):")
        line("```")
        dao.stageStats().forEach { line("stage ${it.stage}: ${it.n} entries, duration sum ${it.total}") }
        line("```")
        for (s in dao.sleepRecent(5)) {
            line("- ${time(s.start)} → ${time(s.wakeup)} (${(s.wakeup - s.start) / 60} min), metadata `${s.metadataHex}`")
            val stages = dao.sleepStages(s.start)
            line("  ```")
            stages.forEachIndexed { i, st ->
                val gap = (stages.getOrNull(i + 1)?.ts ?: s.wakeup) - st.ts
                line("  ${time(st.ts)} stage=${st.stage} durationField=${st.duration} gapToNext=${gap}s")
            }
            line("  ```")
        }
        line()

        line("### Undecoded records (workouts and others), newest 10 per type")
        val kinds = dao.rawKinds()
        if (kinds.isEmpty()) line("None.")
        for (k in kinds) {
            line("#### ${k.kind} (${k.n} stored)")
            line("```")
            dao.rawOfType(k.kind, 10).forEach { line("${time(it.receivedAt)}  ${it.hex}") }
            line("```")
        }
        line()

        line("### Sync history")
        line("```")
        dao.syncHistory().first().forEach {
            line("${time(it.startedAt)} ok=${it.ok} records=${it.records} since=${time(it.watchSinceTs)} ${it.note}")
        }
        line("```")
        line()
    }

    private fun appState() {
        line("## App settings (contacts omitted)")
        line("```")
        ctx.getSharedPreferences("watch_settings", Context.MODE_PRIVATE).all.toSortedMap()
            .filterKeys { !it.contains("contact", ignoreCase = true) }
            .forEach { (k, v) -> line("$k = $v") }
        ctx.getSharedPreferences("watch", Context.MODE_PRIVATE).all.toSortedMap().forEach { (k, v) ->
            val value = if (k.contains("address", true) && v is String && v.length > 8) v.take(8) + "xx:xx:xx" else v
            line("watch.$k = $value")
        }
        line("```")
        val faces = File(ctx.filesDir, "faces").listFiles()?.joinToString { "${it.name} (${it.length()} B)" } ?: "none"
        line("Watch-face files kept on the phone: $faces")
        line()
    }

    companion object {
        /** Saves the report to Downloads. Returns the file name. */
        suspend fun saveToDownloads(ctx: Context, text: String): String = withContext(Dispatchers.IO) {
            val name = "cmf-watch-report-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date()) + ".md"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/markdown")
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = ctx.contentResolver
            val uri: Uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("could not create the file")
            resolver.openOutputStream(uri)?.use { it.write(text.encodeToByteArray()) } ?: error("could not write the file")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            name
        }
    }
}
