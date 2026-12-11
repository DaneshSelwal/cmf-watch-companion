package io.github.daneshselwal.cmfcompanion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.daneshselwal.cmfcompanion.data.GpsRow
import io.github.daneshselwal.cmfcompanion.data.HeartRateRow
import io.github.daneshselwal.cmfcompanion.data.SleepSessionRow
import io.github.daneshselwal.cmfcompanion.data.SleepStageRow
import io.github.daneshselwal.cmfcompanion.records.WorkoutInfo
import io.github.daneshselwal.cmfcompanion.records.Workouts
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

// ---------- formatting ----------

/** Goals for the activity tracks next to the step goal (Nothing X uses fixed goals the same way). */
const val CALORIE_GOAL = 500
const val DISTANCE_GOAL_M = 5000

private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())
private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
private val dowFmt = DateTimeFormatter.ofPattern("EEEEE", Locale.getDefault())

fun WatchViewModel.time(ts: Long): String = timeFmt.format(Instant.ofEpochSecond(ts).atZone(zone))
fun WatchViewModel.day(ts: Long): String = dayFmt.format(Instant.ofEpochSecond(ts).atZone(zone))
fun WatchViewModel.dateOf(ts: Long): LocalDate = Instant.ofEpochSecond(ts).atZone(zone).toLocalDate()

fun duration(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "${h}h ${m}m" else if (m > 0) "${m}m ${s}s" else "${s}s"
}

fun km(m: Int?): String = if (m == null) "—" else "%.2f".format(Locale.US, m / 1000.0)
fun pace(secPerKm: Int?): String = if (secPerKm == null || secPerKm <= 0) "—" else "%d'%02d\"".format(secPerKm / 60, secPerKm % 60)

// ---------- Today ----------

@Composable
fun TodayScreen(vm: WatchViewModel, onConnect: () -> Unit, onSync: () -> Unit, onSetup: () -> Unit, openWorkout: (WorkoutInfo) -> Unit, open: (String) -> Unit = {}) {
    val today = LocalDate.now(vm.zone)
    val start = vm.dayStart(today)
    val end = start + 86_400
    val weekStart = vm.dayStart(today.minusDays(6))
    val summary by remember(start) { vm.dao.daySummary(start, end) }.collectAsState(initial = null)
    val hr by remember(start) { vm.dao.heartRateBetween(start, end) }.collectAsState(initial = emptyList())
    val lastHr by vm.dao.lastHeartRate().collectAsState(initial = null)
    val resting by vm.dao.lastRestingHr().collectAsState(initial = null)
    val spo2 by vm.dao.lastSpo2().collectAsState(initial = null)
    val stress by vm.dao.lastStress().collectAsState(initial = null)
    val week by remember(weekStart) { vm.dao.activityFlow(weekStart, end) }.collectAsState(initial = emptyList())
    val sleep by remember { vm.dao.recentSleep(1).map { it.firstOrNull() } }.collectAsState(initial = null)
    val workouts by remember { vm.dao.workoutRows() }.collectAsState(initial = emptyList())
    val lastWorkout = remember(workouts) { workouts.firstNotNullOfOrNull { Workouts.parseHex(it.hex) } }

    ScreenColumn {
        StatusLine(vm)                                   // the "My devices / Health" tabs are the header
        if (!vm.paired) ConnectCard(vm, onConnect)
        val ctx = androidx.compose.ui.platform.LocalContext.current
        if (vm.paired && !Perms.allEssential(ctx)) SetupBanner(onSetup)

        // Nothing X's "Today's activities": oval running-track rings with a goal row for each.
        val steps = summary?.steps ?: 0
        val kcal = summary?.calories ?: 0
        val metres = summary?.distance ?: 0
        Panel(Modifier.clickable { open("activity") }) {
            Text("Today’s activities", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            TrackRings(
                listOf(
                    steps / vm.stepGoal.toFloat() to Palette.Heart,
                    kcal / CALORIE_GOAL.toFloat() to Palette.Text,
                    metres / DISTANCE_GOAL_M.toFloat() to Palette.Dim,
                ),
            )
            TrackLegend(Palette.Heart, "Steps", "$steps", "${vm.stepGoal}")
            TrackLegend(Palette.Text, "Calories (kcal)", "$kcal", "$CALORIE_GOAL")
            TrackLegend(Palette.Dim, "Distance (km)", km(metres), "%.0f".format(DISTANCE_GOAL_M / 1000.0))
        }

        val spo2Today by remember(start) { vm.dao.spo2Between(start, end) }.collectAsState(initial = emptyList())
        val stressToday by remember(start) { vm.dao.stressBetween(start, end) }.collectAsState(initial = emptyList())
        val stages by produceState(emptyList<io.github.daneshselwal.cmfcompanion.data.SleepStageRow>(), sleep) {
            value = sleep?.let { vm.dao.sleepStages(it.start) }.orEmpty()
        }
        val mini = Modifier.fillMaxWidth().height(64.dp)
        Panel(Modifier.clickable { open("activity") }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Steps", fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text("$steps/${vm.stepGoal}", fontSize = 15.sp)
            }
        }
        // Nothing X's Health tab: Exercise, Recent exercise, Heart rate, Blood oxygen, Sleep, Stress
        val tiles = listOf("exercise", "recent", "heart", "spo2", "sleep", "stress")
        TileGrid(tiles) { t, mod ->
            when (t) {
                "exercise" -> GridTile("Exercise", mod, sub = "${workouts.size} workouts", glyph = "▲", height = 170.dp, onClick = { open("workouts") })
                "recent" -> GridTile("Recent exercise", mod, sub = lastWorkout?.let { vm.day(it.start) } ?: "None yet", height = 170.dp,
                    onClick = { lastWorkout?.let(openWorkout) ?: open("activity") }) {
                    lastWorkout?.let { w ->
                        Text(km(w.distanceM) + " km", fontSize = 20.sp)
                        Text(duration(w.durationSec.toLong()), color = Palette.Dim, fontSize = 12.sp)
                    }
                }
                "heart" -> GridTile("Heart rate", mod, sub = lastHr?.let { "♥ ${it.bpm} bpm" + (resting?.let { r -> " · rest ${r.bpm}" } ?: "") } ?: "No data", height = 170.dp, onClick = { open("heart") }) {
                    TimeChart(hr.filter { it.bpm > 0 }.map { it.ts to it.bpm.toFloat() }, start, end, Palette.Heart, mini)
                }
                "spo2" -> GridTile("Blood oxygen", mod, sub = spo2?.let { "${it.spo2} % · ${vm.time(it.ts)}" } ?: "No data", height = 170.dp, onClick = { open("spo2") }) {
                    TimeChart(spo2Today.map { it.ts to it.spo2.toFloat() }, start, end, Palette.Spo2, mini, yMin = 80f, yMax = 100f)
                }
                "sleep" -> GridTile("Sleep", mod, sub = sleep?.let { duration(it.wakeup - it.start) } ?: "No data", height = 170.dp, onClick = { open("sleep") }) {
                    sleep?.let { s -> Hypnogram(stages, s.start, s.wakeup, mini) }
                }
                else -> GridTile("Stress", mod, sub = stress?.let { "${it.stress} · ${vm.time(it.ts)}" } ?: "No data", height = 170.dp, onClick = { open("stress") }) {
                    TimeChart(stressToday.map { it.ts to it.stress.toFloat() }, start, end, Palette.Stress, mini, yMin = 0f, yMax = 100f)
                }
            }
        }

        lastWorkout?.let { w ->
            Panel(Modifier.clickable { openWorkout(w) }) {
                SectionTitle("Latest workout")
                WorkoutRow(vm, w)
            }
        }

        Panel {
            SectionTitle("Steps this week")
            val days = (6 downTo 0).map { today.minusDays(it.toLong()) }
            val byDay = week.groupBy { vm.dateOf(it.ts) }.mapValues { e -> io.github.daneshselwal.cmfcompanion.data.DayTotals.of(e.value).steps ?: 0 }
            Bars(days.map { (byDay[it] ?: 0).toFloat() }, days.map { dowFmt.format(it) }, Palette.Steps, goal = vm.stepGoal.toFloat())
        }
        Disclaimer()
    }
}

// ---------- Activity ----------

@Composable
fun ActivityScreen(vm: WatchViewModel, selected: WorkoutInfo?, onSelect: (WorkoutInfo?) -> Unit, onSync: () -> Unit) {
    if (selected != null) {
        WorkoutDetail(vm, selected) { onSelect(null) }
        return
    }
    val rows by remember { vm.dao.workoutRows() }.collectAsState(initial = emptyList())
    val workouts = remember(rows) { rows.mapNotNull { Workouts.parseHex(it.hex) }.distinctBy { it.start }.sortedByDescending { it.start } }
    ScreenColumn {
        Header("Activity", "${workouts.size} workouts", vm, onSync)
        if (workouts.isEmpty()) {
            Panel {
                Text("No workouts yet", fontWeight = FontWeight.Bold)
                Text("Start a run or any workout on the watch. When you finish, sync and it appears here with distance, pace, heart-rate zones and your route.", color = Palette.Dim, fontSize = 13.sp)
            }
        }
        val totalKm = workouts.sumOf { it.distanceM ?: 0 }
        if (workouts.isNotEmpty()) {
            Panel {
                SectionTitle("All time")
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Stat("Workouts", "${workouts.size}", "")
                    Stat("Distance", km(totalKm), "km")
                    Stat("Time", duration(workouts.sumOf { it.durationSec.toLong() }), "")
                }
            }
        }
        workouts.forEach { w -> Panel(Modifier.clickable { onSelect(w) }) { WorkoutRow(vm, w) } }
    }
}

@Composable
private fun WorkoutRow(vm: WatchViewModel, w: WorkoutInfo) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(Palette.Accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Text(if (w.isRun) "R" else w.typeName.take(1), color = Palette.Accent, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(w.typeName, fontWeight = FontWeight.Bold)
            Text("${vm.day(w.start)} · ${vm.time(w.start)}", color = Palette.Dim, fontSize = 12.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(if ((w.distanceM ?: 0) > 0) "${km(w.distanceM)} km" else duration(w.durationSec.toLong()), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            Text(listOfNotNull(duration(w.durationSec.toLong()).takeIf { (w.distanceM ?: 0) > 0 }, w.avgHr?.let { "$it bpm" }).joinToString(" · "), color = Palette.Dim, fontSize = 12.sp)
        }
    }
}

@Composable
private fun WorkoutDetail(vm: WatchViewModel, w: WorkoutInfo, onBack: () -> Unit) {
    var hr by remember(w.start) { mutableStateOf<List<HeartRateRow>>(emptyList()) }
    var gps by remember(w.start) { mutableStateOf<List<GpsRow>>(emptyList()) }
    LaunchedEffect(w.start) {
        hr = vm.dao.heartRateList(w.start, w.end + 1)
        gps = vm.dao.gpsBetween(w.start - 60, w.end + 60)
    }
    ScreenColumn {
        TextButton(onClick = onBack) { Text("‹ All workouts") }
        Text(w.typeName, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("${vm.day(w.start)} · ${vm.time(w.start)} – ${vm.time(w.end)}", color = Palette.Dim)

        Panel {
            Row(Modifier.fillMaxWidth()) {
                Stat("Distance", km(w.distanceM), "km", Modifier.weight(1f))
                Stat("Time", duration(w.durationSec.toLong()), "", Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth()) {
                Stat("Avg pace", pace(w.paceSecPerKm), "/km", Modifier.weight(1f))
                Stat("Avg heart rate", w.avgHr?.toString() ?: "—", "bpm", Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth()) {
                Stat("Calories", w.calories?.toString() ?: "—", "kcal", Modifier.weight(1f))
                Stat("Steps", w.steps?.toString() ?: "—", "", Modifier.weight(1f))
            }
            if ((w.steps ?: 0) > 0 && w.durationSec > 0) {
                Row(Modifier.fillMaxWidth()) {
                    Stat("Cadence", "${(w.steps!! * 60L / w.durationSec)}", "spm", Modifier.weight(1f))
                    val stride = if ((w.distanceM ?: 0) > 0) "%.2f".format(Locale.US, w.distanceM!!.toDouble() / w.steps!!) else "—"
                    Stat("Stride", stride, "m", Modifier.weight(1f))
                }
            }
        }

        if (w.hasGps || gps.isNotEmpty()) {
            Panel {
                SectionTitle("Route")
                RouteMap(gps.map { it.latRaw / 1e7 to it.lonRaw / 1e7 }, Palette.Accent)
                Text("Green = start, red = finish. Drawn on the phone, no map service.", color = Palette.Dim, fontSize = 11.sp)
            }
        }

        Panel {
            SectionTitle("Heart rate")
            TimeChart(hr.filter { it.bpm > 0 }.map { it.ts to it.bpm.toFloat() }, w.start, w.end, Palette.Heart, gapSec = 600)
            if (hr.isNotEmpty()) KeyValue("Max", "${hr.maxOf { it.bpm }} bpm")
        }

        if (w.zoneMinutes.sum() > 0) {
            Panel {
                SectionTitle("Heart-rate zones")
                val total = w.zoneMinutes.sum().toFloat()
                w.zoneMinutes.forEachIndexed { i, m ->
                    ShareBar(Workouts.ZONE_NAMES[i], "$m min", m / total, Palette.Zones[i])
                }
            }
        }

        if (w.trainingLoad != null) {
            Panel {
                SectionTitle("Training")
                KeyValue("Training load", "${w.trainingLoad}")
                KeyValue("Aerobic effect", "%.1f".format(Locale.US, w.aerobicEffect ?: 0f))
                KeyValue("Anaerobic effect", "%.1f".format(Locale.US, w.anaerobicEffect ?: 0f))
                KeyValue("Recovery time", w.recoveryMin?.let { duration(it * 60L) } ?: "—")
                w.score?.let { KeyValue("Activity score", "$it") }
            }
        }
        Disclaimer()
    }
}

// ---------- Sleep ----------

@Composable
fun SleepScreen(vm: WatchViewModel, onSync: () -> Unit) {
    val sessions by remember { vm.dao.recentSleep(30) }.collectAsState(initial = emptyList())
    var index by remember { mutableStateOf(0) }
    val s: SleepSessionRow? = sessions.getOrNull(index)
    var stages by remember { mutableStateOf<List<SleepStageRow>>(emptyList()) }
    LaunchedEffect(s?.start) { stages = s?.let { vm.dao.sleepStages(it.start) } ?: emptyList() }

    ScreenColumn {
        Header("Sleep", s?.let { vm.day(it.wakeup) } ?: "", vm, onSync)
        if (s == null) {
            Panel {
                Text("No sleep recorded yet", fontWeight = FontWeight.Bold)
                Text("Wear the watch to bed, then sync in the morning.", color = Palette.Dim, fontSize = 13.sp)
            }
        } else {
            SleepDetail(vm, s, stages, index, sessions.lastIndex) { index = it }
        }
        Disclaimer()
    }
}

@Composable
private fun SleepDetail(vm: WatchViewModel, s: SleepSessionRow, stages: List<SleepStageRow>, index: Int, lastIndex: Int, setIndex: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(enabled = index < lastIndex, onClick = { setIndex(index + 1) }) { Text("‹ Older") }
            TextButton(enabled = index > 0, onClick = { setIndex(index - 1) }) { Text("Newer ›") }
        }
        Panel {
            SectionTitle("Time asleep")
            val asleep = stages.filter { it.stage in 1..3 }.sumOf { it.duration.toLong() }.takeIf { it > 0 } ?: (s.wakeup - s.start)
            BigValue(duration(asleep), color = Palette.Light)
            Text("${vm.time(s.start)} → ${vm.time(s.wakeup)} · in bed ${duration(s.wakeup - s.start)}", color = Palette.Dim, fontSize = 13.sp)
            Hypnogram(stages, s.start, s.wakeup)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(vm.time(s.start), color = Palette.Dim, fontSize = 11.sp)
                Text(vm.time(s.wakeup), color = Palette.Dim, fontSize = 11.sp)
            }
        }
        if (stages.isNotEmpty()) {
            Panel {
                SectionTitle("Stages")
                val total = stages.sumOf { it.duration.toLong() }.coerceAtLeast(1).toFloat()
                listOf(1, 2, 3, 0).forEach { code ->
                    val sec = stages.filter { if (code == 0) it.stage !in 1..3 else it.stage == code }.sumOf { it.duration.toLong() }
                    ShareBar(Workouts.sleepStageName(code), "${duration(sec)} · ${(sec * 100 / total).toInt()}%", sec / total, stageColor(code))
                }
            }
        }
    }
}

// ---------- Health ----------

@Composable
fun HealthScreen(vm: WatchViewModel, onSync: () -> Unit) {
    var date by remember { mutableStateOf(LocalDate.now(vm.zone)) }
    val start = vm.dayStart(date)
    val end = start + 86_400
    val hr by remember(start) { vm.dao.heartRateBetween(start, end) }.collectAsState(initial = emptyList())
    val spo2 by remember(start) { vm.dao.spo2Between(start, end) }.collectAsState(initial = emptyList())
    val stress by remember(start) { vm.dao.stressBetween(start, end) }.collectAsState(initial = emptyList())
    val stats by remember(start) { vm.dao.hrStats(start, end) }.collectAsState(initial = null)

    ScreenColumn {
        Header("Health", dayFmt.format(date), vm, onSync)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { date = date.minusDays(1) }) { Text("‹ Previous day") }
            TextButton(enabled = date < LocalDate.now(vm.zone), onClick = { date = date.plusDays(1) }) { Text("Next day ›") }
        }
        Panel {
            SectionTitle("Heart rate")
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Stat("Min", stats?.minBpm?.toString() ?: "—", "bpm")
                Stat("Avg", stats?.avgBpm?.toInt()?.toString() ?: "—", "bpm")
                Stat("Max", stats?.maxBpm?.toString() ?: "—", "bpm")
            }
            TimeChart(hr.filter { it.bpm > 0 }.map { it.ts to it.bpm.toFloat() }, start, end, Palette.Heart)
        }
        Panel {
            SectionTitle("Blood oxygen (SpO₂)")
            TimeChart(spo2.map { it.ts to it.spo2.toFloat() }, start, end, Palette.Spo2, yMin = 85f, yMax = 100f)
        }
        Panel {
            SectionTitle("Stress")
            TimeChart(stress.map { it.ts to it.stress.toFloat() }, start, end, Palette.Stress, yMin = 0f, yMax = 100f)
        }
        Disclaimer()
    }
}

// ---------- shared pieces ----------

@Composable
fun ScreenColumn(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** Sync progress and the last status message, for screens whose header is the tab bar. */
@Composable
fun StatusLine(vm: WatchViewModel) {
    if (vm.paired && vm.busy) Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(16.dp), color = Palette.Accent, strokeWidth = 2.dp)
        Text("  Syncing…", color = Palette.Dim, fontSize = 12.sp)
    }
    if (vm.status.isNotEmpty()) Text(vm.status, color = Palette.Dim, fontSize = 12.sp)
}

@Composable
fun Header(title: String, subtitle: String, vm: WatchViewModel, onSync: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            // Nothing X page titles: large serif, regular weight
            Text(title, fontSize = 30.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Serif)
            Text(subtitle, color = Palette.Dim, fontSize = 13.sp)
        }
        // Syncing is automatic (on open and in the background), so there is no button, only progress.
        if (vm.paired && vm.busy) {
            CircularProgressIndicator(Modifier.size(28.dp), color = Palette.Accent, strokeWidth = 3.dp)
        }
    }
    if (vm.status.isNotEmpty()) Text(vm.status, color = Palette.Dim, fontSize = 12.sp)
}

@Composable
fun ConnectCard(vm: WatchViewModel, onConnect: () -> Unit) {
    Panel {
        Text("Connect your watch", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(
            "1. Phone Settings → Bluetooth: if \"CMF Watch Pro 2\" is listed, Forget it.\n" +
                "2. The watch must be unbound (it shows a QR code after a reset).\n" +
                "3. Keep it next to the phone, screen on, and tap Connect. Confirm on the watch if asked.",
            color = Palette.Dim, fontSize = 13.sp,
        )
        Button(enabled = !vm.busy, onClick = onConnect) { Text("Connect watch") }
    }
}

@Composable
fun Stat(label: String, value: String, unit: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, color = Palette.Dim, fontSize = 12.sp)
        BigValue(value, unit, size = 22.sp)
    }
}

@Composable
fun Tile(modifier: Modifier, label: String, value: String, unit: String, color: Color, sub: String?) {
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).background(Palette.Card).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(6.dp))
            Text(label, color = Palette.Dim, fontSize = 12.sp)
        }
        BigValue(value, unit, size = 24.sp)
        Text(sub ?: " ", color = Palette.Dim, fontSize = 11.sp)
    }
}

@Composable
fun Disclaimer() {
    Spacer(Modifier.height(4.dp))
    Text("Wellness tool, not a medical device.", color = Palette.Dim, fontSize = 11.sp, modifier = Modifier.padding(bottom = 16.dp))
}
