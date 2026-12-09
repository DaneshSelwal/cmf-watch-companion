package io.github.daneshselwal.cmfcompanion.ai

import io.github.daneshselwal.cmfcompanion.data.HealthDao
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Builds a plain-Markdown health summary that Claude (or a person) can read.
 * Only aggregates leave the phone, never raw minute data, and only when the user shares it.
 */
class SummaryBuilder(private val dao: HealthDao, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val day = DateTimeFormatter.ofPattern("EEE d MMM")
    private val time = DateTimeFormatter.ofPattern("HH:mm")

    private fun fmt(ts: Long, f: DateTimeFormatter) = Instant.ofEpochSecond(ts).atZone(zone).format(f)

    suspend fun build(days: Int = 7): String {
        val today = LocalDate.now(zone)
        val sb = StringBuilder()
        sb.appendLine("# Health summary from my CMF Watch Pro 2")
        sb.appendLine()
        sb.appendLine("Last $days days, up to ${today.format(day)}. Exported by CMF Companion (open source, a wellness tool, not a medical device).")
        sb.appendLine("Units for distance and calories are as the watch reports them and are not yet confirmed.")
        sb.appendLine()
        sb.appendLine("| Day | Steps | Calories | Heart rate (min–max, avg) | Resting HR | Stress avg | SpO2 avg |")
        sb.appendLine("|---|---|---|---|---|---|---|")
        for (i in days - 1 downTo 0) {
            val d = today.minusDays(i.toLong())
            val from = d.atStartOfDay(zone).toEpochSecond()
            val to = from + 86_400
            val act = dao.activityBetween(from, to)
            val hr = dao.heartRateList(from, to).map { it.bpm }.filter { it > 0 }
            val resting = dao.restingHrList(from, to).lastOrNull()?.bpm?.toString() ?: "—"
            val stress = dao.stressList(from, to).map { it.stress }.filter { it > 0 }
            val spo2 = dao.spo2List(from, to).map { it.spo2 }.filter { it > 0 }
            val hrText = if (hr.isEmpty()) "—" else "${hr.min()}–${hr.max()}, ${hr.average().toInt()}"
            sb.appendLine(
                "| ${d.format(day)} | ${if (act.isEmpty()) "—" else act.sumOf { it.steps }} | " +
                    "${if (act.isEmpty()) "—" else act.sumOf { it.calories }} | $hrText | $resting | " +
                    "${stress.avgOrDash()} | ${spo2.avgOrDash()} |",
            )
        }

        val from = today.minusDays(days.toLong()).atStartOfDay(zone).toEpochSecond()
        val sessions = dao.sleepSessions(from, Long.MAX_VALUE)
        sb.appendLine()
        sb.appendLine("## Sleep")
        if (sessions.isEmpty()) sb.appendLine("No sleep recorded in this period.")
        for (s in sessions) {
            val hours = (s.wakeup - s.start) / 3600.0
            val stages = dao.sleepStages(s.start).groupBy { it.stage }.mapValues { e -> e.value.sumOf { it.duration } }
            sb.appendLine(
                "- ${fmt(s.start, day)} ${fmt(s.start, time)} → ${fmt(s.wakeup, time)} " +
                    "(%.1f h); stage codes → total duration: %s".format(hours, stages.entries.joinToString { "${it.key}: ${it.value}" }),
            )
        }
        sb.appendLine()
        sb.appendLine("Sleep stage codes are raw watch values; their meaning (light/deep/REM/awake) isn't confirmed yet.")
        sb.appendLine()
        sb.appendLine("Please look for trends and give me practical, non-medical suggestions. Say if the data is too thin to conclude anything.")
        return sb.toString()
    }

    private fun List<Int>.avgOrDash() = if (isEmpty()) "—" else average().toInt().toString()
}
