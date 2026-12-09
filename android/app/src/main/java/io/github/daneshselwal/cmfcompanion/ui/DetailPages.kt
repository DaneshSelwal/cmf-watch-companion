package io.github.daneshselwal.cmfcompanion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.daneshselwal.cmfcompanion.data.Periods
import io.github.daneshselwal.cmfcompanion.data.SleepSessionRow
import io.github.daneshselwal.cmfcompanion.data.SleepStageRow
import io.github.daneshselwal.cmfcompanion.data.Span
import java.time.LocalDate

// Detail pages laid out like Nothing X's: serif title, D / W / M / Y switch, the period with arrows,
// a big dot-matrix value, the chart, then Highest / Lowest rows and level bands.

/** Which vital a [MetricPage] shows. */
enum class Vital(val title: String, val unit: String) { HEART("Heart rate", "BPM"), SPO2("Blood oxygen", "%"), STRESS("Stress", "") }

@Composable
fun PageTitle(title: String) = Text(title, fontSize = 32.sp, fontFamily = FontFamily.Serif)

/** The black-pill D / W / M / Y switch. */
@Composable
fun SpanSwitch(span: Span, onSpan: (Span) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Palette.CardHi).padding(3.dp),
    ) {
        Span.entries.forEach { s ->
            val on = s == span
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                    .background(if (on) Palette.Text else Color.Transparent)
                    .clickable { onSpan(s) }.padding(vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) { Text(s.name, color = if (on) Palette.Bg else Palette.Dim, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
        }
    }
}

@Composable
private fun PeriodStepper(title: String, canNext: Boolean, onStep: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("‹", fontSize = 26.sp, modifier = Modifier.clickable { onStep(-1) }.padding(horizontal = 12.dp))
        Text(title, Modifier.weight(1f), fontSize = 14.sp, color = Palette.Dim, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text("›", fontSize = 26.sp, color = if (canNext) Palette.Text else Palette.Line,
            modifier = Modifier.clickable(enabled = canNext) { onStep(1) }.padding(horizontal = 12.dp))
    }
}

/** A Nothing X row: label on the left, value on the right, inside a white card. */
@Composable
private fun RowsCard(rows: List<Triple<String, String, String>>) {
    Panel {
        rows.forEachIndexed { i, (glyph, label, value) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(glyph, Modifier.width(26.dp), fontSize = 15.sp)
                Text(label, Modifier.weight(1f), fontSize = 15.sp)
                Text(value, fontSize = 15.sp, color = Palette.Dim)
            }
            if (i < rows.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        }
    }
}

@Composable
private fun BandsCard(title: String, bands: List<Triple<String, String, Color>>, shares: List<Float>) {
    Panel {
        SectionTitle(title)
        bands.forEachIndexed { i, (name, range, color) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                Text("  $name", Modifier.weight(1f), fontSize = 14.sp)
                Text(range, color = Palette.Dim, fontSize = 12.sp)
                Text("  ${(shares.getOrElse(i) { 0f } * 100).toInt()} %", fontSize = 14.sp, modifier = Modifier.width(56.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.End)
            }
        }
    }
}

private fun fmt(v: Float?) = v?.let { Math.round(it).toString() } ?: "—"

/** Shared state of a detail page: span, anchor day and the period they give. */
@Composable
private fun rememberPeriod(vm: WatchViewModel): Triple<Span, LocalDate, Pair<(Span) -> Unit, (Int) -> Unit>> {
    var span by rememberSaveable { mutableStateOf(Span.D) }
    var day by rememberSaveable { mutableStateOf(LocalDate.now(vm.zone).toString()) }
    val d = LocalDate.parse(day)
    return Triple(span, d, Pair({ s: Span -> span = s }, { dir: Int -> day = Periods.step(span, d, dir).toString() }))
}

@Composable
fun MetricPage(vm: WatchViewModel, vital: Vital) {
    val (span, day, actions) = rememberPeriod(vm)
    val period = remember(span, day) { Periods.of(span, day, vm.zone) }
    val canNext = period.to <= vm.dayStart(LocalDate.now(vm.zone)) + 86_400 - 1 && period.to < System.currentTimeMillis() / 1000
    var points by remember { mutableStateOf<List<Pair<Long, Float>>>(emptyList()) }
    var resting by remember { mutableStateOf<List<Pair<Long, Float>>>(emptyList()) }
    LaunchedEffect(period, vital) {
        points = when (vital) {
            Vital.HEART -> vm.dao.heartRateList(period.from, period.to).filter { it.bpm > 0 }.map { it.ts to it.bpm.toFloat() }
            Vital.SPO2 -> vm.dao.spo2List(period.from, period.to).filter { it.spo2 > 0 }.map { it.ts to it.spo2.toFloat() }
            Vital.STRESS -> vm.dao.stressList(period.from, period.to).filter { it.stress > 0 }.map { it.ts to it.stress.toFloat() }
        }
        resting = if (vital == Vital.HEART) vm.dao.restingHrList(period.from, period.to).map { it.ts to it.bpm.toFloat() } else emptyList()
    }
    val color = when (vital) { Vital.HEART -> Palette.Heart; Vital.SPO2 -> Palette.Spo2; Vital.STRESS -> Palette.Stress }
    val even = remember(points) { Periods.evenOut(points) }
    val raw = Periods.stats(points)
    val stats = Periods.stats(even).copy(min = raw.min, max = raw.max, count = raw.count)   // average by time, extremes from every reading

    ScreenColumn {
        PageTitle(vital.title)
        SpanSwitch(span, actions.first)
        PeriodStepper(if (span == Span.D && day == LocalDate.now(vm.zone)) "Today" else period.title, canNext, actions.second)
        Panel {
            Text(
                when (vital) { Vital.HEART -> "Average heart rate"; Vital.SPO2 -> "Average blood oxygen"; Vital.STRESS -> "Average stress" },
                color = Palette.Dim, fontSize = 13.sp,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(when (vital) { Vital.HEART -> "♥"; Vital.SPO2 -> "💧︎"; Vital.STRESS -> "☺" }, color = Palette.Text, fontSize = 26.sp)
                Spacer(Modifier.width(8.dp))
                BigValue(fmt(stats.avg).takeIf { stats.avg != null } ?: "--", vital.unit, size = 40.sp)
            }
            val (lo, hi) = when (vital) { Vital.HEART -> 40f to 180f; Vital.SPO2 -> 80f to 100f; Vital.STRESS -> 0f to 100f }
            if (span == Span.D) {
                TimeChart(points, period.from, period.to, color, yMin = lo, yMax = hi, gapSec = 2 * 3600)
            } else {
                Bars(Periods.bucketAverages(even, period.buckets).map { it ?: 0f }, period.buckets.map { it.label }, color)
            }
        }
        RowsCard(
            buildList {
                if (vital == Vital.HEART) add(Triple("⇢", "Resting", resting.lastOrNull()?.let { "${fmt(it.second)} bpm" } ?: "—"))
                add(Triple("↑", "Highest", stats.max?.let { "${fmt(it)} ${vital.unit.lowercase()}".trim() } ?: "—"))
                add(Triple("↓", "Lowest", stats.min?.let { "${fmt(it)} ${vital.unit.lowercase()}".trim() } ?: "—"))
            },
        )
        val values = even.map { Math.round(it.second) }
        when (vital) {
            Vital.SPO2 -> BandsCard(
                "Understand your blood oxygen level (SpO₂)",
                listOf(Triple("Active", "≥ 95 %", Palette.Text), Triple("Resting", "90–94 %", Palette.Dim), Triple("Needs attention", "< 90 %", Palette.Accent)),
                Periods.shares(values, listOf(95..100, 90..94, 0..89)),
            )
            Vital.STRESS -> BandsCard(
                "Stress level",
                listOf(Triple("High", "80–99", Palette.Accent), Triple("Medium", "60–79", Palette.Stress), Triple("Normal", "30–59", Palette.Dim), Triple("Relaxed", "1–29", Palette.Steps)),
                Periods.shares(values, listOf(80..99, 60..79, 30..59, 1..29)),
            )
            Vital.HEART -> BandsCard(
                "Heart rate zones",
                listOf(Triple("High", "≥ 140", Palette.Accent), Triple("Elevated", "100–139", Palette.Stress), Triple("Normal", "60–99", Palette.Dim), Triple("Low", "< 60", Palette.Spo2)),
                Periods.shares(values, listOf(140..250, 100..139, 60..99, 1..59)),
            )
        }
        Text("${stats.count} readings", color = Palette.Dim, fontSize = 12.sp)
        Disclaimer()
    }
}

// ---------------------------------------------------------------- sleep

private fun asleepSec(stages: List<SleepStageRow>, s: SleepSessionRow) =
    stages.filter { it.stage in 1..3 }.sumOf { it.duration.toLong() }.takeIf { it > 0 } ?: (s.wakeup - s.start)

@Composable
fun SleepPage(vm: WatchViewModel) {
    val (span, day, actions) = rememberPeriod(vm)
    val period = remember(span, day) { Periods.of(span, day, vm.zone) }
    var nights by remember { mutableStateOf<List<Pair<SleepSessionRow, List<SleepStageRow>>>>(emptyList()) }
    LaunchedEffect(period) {
        // a night belongs to the day it ends on (wake-up time)
        nights = vm.dao.sleepSessions(period.from - 86_400, period.to)
            .filter { it.wakeup >= period.from && it.wakeup < period.to }
            .map { it to vm.dao.sleepStages(it.start) }
    }
    val extras by vm.extras.collectAsState()
    val goalSec = (extras.sleepTarget ?: 480) * 60L

    ScreenColumn {
        PageTitle("Sleep")
        SpanSwitch(span, actions.first)
        PeriodStepper(if (span == Span.D && day == LocalDate.now(vm.zone)) "Today" else period.title, true, actions.second)
        if (nights.isEmpty()) {
            Panel { Text("No sleep recorded in this period", color = Palette.Dim) }
        } else if (span == Span.D) {
            // the longest sleep ending that day is the night; shorter ones are naps
            val (s, stages) = nights.maxBy { it.first.wakeup - it.first.start }
            val naps = nights.filter { it.first.start != s.start }
            val asleep = asleepSec(stages, s)
            Panel {
                Text("Total time asleep", color = Palette.Dim, fontSize = 13.sp)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("☾ ", fontSize = 26.sp)
                    BigValue("${asleep / 3600}", "HR", size = 40.sp)
                    Spacer(Modifier.width(6.dp))
                    BigValue("${asleep % 3600 / 60}", "MIN", size = 40.sp)
                }
                Hypnogram(stages, s.start, s.wakeup, Modifier.fillMaxWidth().height(150.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(vm.time(s.start), color = Palette.Dim, fontSize = 11.sp)
                    Text(vm.time(s.wakeup), color = Palette.Dim, fontSize = 11.sp)
                }
            }
            // Night sleep distribution: one stacked bar, then the stage list
            val by = stages.groupBy { it.stage }.mapValues { e -> e.value.sumOf { it.duration.toLong() } }
            val deep = by[1] ?: 0; val light = by[2] ?: 0; val rem = by[3] ?: 0; val awakeN = stages.count { it.stage == 0 }
            val total = (deep + light + rem).coerceAtLeast(1)
            Panel {
                SectionTitle("Night sleep distribution")
                Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(3.dp))) {
                    listOf(deep to Palette.Accent, light to Palette.Text, rem to Palette.Dim).forEach { (v, c) ->
                        if (v > 0) Box(Modifier.weight(v.toFloat()).height(14.dp).background(c))
                    }
                }
                listOf(Triple("Deep", deep, Palette.Accent), Triple("Core", light, Palette.Text), Triple("REM", rem, Palette.Dim)).forEach { (n, v, c) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).background(c)); Text("  $n", Modifier.weight(1f), fontSize = 14.sp)
                        Text(duration(v), fontSize = 14.sp, color = Palette.Dim)
                    }
                }
            }
            // Night sleep analysis with Nothing X's reference ranges
            fun pct(v: Long) = (v * 100 / total).toInt()
            fun verdict(ok: Boolean) = if (ok) "Normal" else "Check"
            Panel {
                SectionTitle("Night sleep analysis")
                AnalysisRow("Night sleep", duration(asleep), "Reference: 6–10 hr", verdict(asleep in 6 * 3600..10 * 3600))
                AnalysisRow("Deep sleep ratio", "${pct(deep)} %", "Reference: 20–60 %", verdict(pct(deep) in 20..60))
                AnalysisRow("Core sleep ratio", "${pct(light)} %", "Reference: < 55 %", verdict(pct(light) < 55))
                AnalysisRow("Rapid eye movement ratio", "${pct(rem)} %", "Reference: 10–30 %", verdict(pct(rem) in 10..30))
                AnalysisRow("Awake", "$awakeN times", "Reference: 0–1 times", verdict(awakeN <= 1))
            }
            if (naps.isNotEmpty()) Panel {
                SectionTitle("Nap distribution")
                naps.forEach { (n, _) -> KeyValue("${vm.time(n.start)} – ${vm.time(n.wakeup)}", duration(n.wakeup - n.start)) }
            }
            Panel {
                SectionTitle("Sleep goal")
                val f = (asleep / goalSec.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(3.dp)).background(Palette.CardHi)) {
                    Box(Modifier.fillMaxWidth(f).height(14.dp).background(Palette.Accent))
                }
                Text(
                    if (asleep >= goalSec) "You reached your sleep goal of ${duration(goalSec)}." else "${duration(goalSec - asleep)} short of your ${duration(goalSec)} goal.",
                    color = Palette.Dim, fontSize = 13.sp,
                )
            }
        } else {
            val perBucket = period.buckets.map { b ->
                val inside = nights.filter { it.first.wakeup >= b.from && it.first.wakeup < b.to }
                if (inside.isEmpty()) 0f else inside.map { asleepSec(it.second, it.first) / 3600f }.average().toFloat()
            }
            val avg = nights.map { asleepSec(it.second, it.first) }.average().toLong()
            Panel {
                Text("Average time asleep", color = Palette.Dim, fontSize = 13.sp)
                Row(verticalAlignment = Alignment.Bottom) {
                    BigValue("${avg / 3600}", "HR", size = 40.sp); Spacer(Modifier.width(6.dp)); BigValue("${avg % 3600 / 60}", "MIN", size = 40.sp)
                }
                Bars(perBucket, period.buckets.map { it.label }, Palette.Text, goal = goalSec / 3600f)
            }
            RowsCard(
                listOf(
                    Triple("☾", "Nights recorded", "${nights.size}"),
                    Triple("↑", "Longest", duration(nights.maxOf { asleepSec(it.second, it.first) })),
                    Triple("↓", "Shortest", duration(nights.minOf { asleepSec(it.second, it.first) })),
                    Triple("✓", "Goal reached", "${nights.count { asleepSec(it.second, it.first) >= goalSec }} nights"),
                ),
            )
        }
        Disclaimer()
    }
}

@Composable
private fun AnalysisRow(title: String, value: String, ref: String, verdict: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp)
            Text(value, fontSize = 13.sp, color = Palette.Dim)
            Text(ref, fontSize = 11.sp, color = Palette.Dim)
        }
        Text(verdict, fontSize = 13.sp, color = if (verdict == "Normal") Palette.Text else Palette.Accent)
    }
}

// ---------------------------------------------------------------- activity

@Composable
fun ActivityDetailsPage(vm: WatchViewModel, onWorkouts: () -> Unit) {
    val (span, day, actions) = rememberPeriod(vm)
    val period = remember(span, day) { Periods.of(span, day, vm.zone) }
    var rows by remember { mutableStateOf<List<io.github.daneshselwal.cmfcompanion.data.ActivityRow>>(emptyList()) }
    LaunchedEffect(period) { rows = vm.dao.activityBetween(period.from, period.to) }
    val steps = Periods.increments(rows.map { it.ts to it.steps }, period.buckets, vm.zone)
    val kcal = Periods.increments(rows.map { it.ts to it.calories }, period.buckets, vm.zone)
    val metres = Periods.increments(rows.map { it.ts to it.distance }, period.buckets, vm.zone)
    val days = when (span) { Span.D -> 1; Span.W -> 7; Span.M -> period.buckets.size; Span.Y -> 365 }

    ScreenColumn {
        PageTitle("Activity details")
        SpanSwitch(span, actions.first)
        PeriodStepper(if (span == Span.D && day == LocalDate.now(vm.zone)) "Today" else period.title, true, actions.second)
        listOf(
            Triple("Steps", steps, vm.stepGoal * days),
            Triple("Calories (kcal)", kcal, CALORIE_GOAL * days),
            Triple("Distance (m)", metres, DISTANCE_GOAL_M * days),
        ).forEach { (name, series, goal) ->
            Panel {
                Text(name, color = Palette.Dim, fontSize = 13.sp)
                Row(verticalAlignment = Alignment.Bottom) {
                    BigValue("${series.sum()}", size = 34.sp)
                    Text(" / $goal", color = Palette.Dim, fontSize = 14.sp, modifier = Modifier.padding(bottom = 4.dp))
                }
                Text(if (series.sum() >= goal) "Goal reached" else "In progress", color = Palette.Dim, fontSize = 12.sp)
                Bars(series.map { it.toFloat() }, period.buckets.map { it.label }, if (name == "Steps") Palette.Accent else Palette.Text)
            }
        }
        Panel(Modifier.clickable(onClick = onWorkouts)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Workouts", Modifier.weight(1f), fontSize = 15.sp)
                Text("›", fontSize = 20.sp, color = Palette.Dim)
            }
        }
        Disclaimer()
    }
}
