package io.github.daneshselwal.cmfcompanion.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** Nothing X's D / W / M / Y switch. */
enum class Span { D, W, M, Y }

/** One slice of time on a detail page: [from, to) in unix seconds, plus the chart buckets inside it. */
data class Period(val from: Long, val to: Long, val title: String, val buckets: List<Bucket>)

data class Bucket(val from: Long, val to: Long, val label: String)

/** Summary of a series over a period (the "Highest / Lowest" rows and the big average). */
data class SeriesStats(val avg: Float?, val min: Float?, val max: Float?, val count: Int)

object Periods {
    private val loc = Locale.getDefault()

    /** The period of [span] that contains [day]. Weeks start on Monday, like Nothing X. */
    fun of(span: Span, day: LocalDate, zone: ZoneId): Period {
        fun ts(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond()
        return when (span) {
            Span.D -> {
                val hours = (0 until 24).map { h ->
                    val a = ts(day) + h * 3600L
                    Bucket(a, a + 3600, if (h % 6 == 0) "%02d".format(h) else "")
                }
                Period(ts(day), ts(day.plusDays(1)), day.toString(), hours)
            }
            Span.W -> {
                val mon = day.with(DayOfWeek.MONDAY)
                val days = (0 until 7).map { i ->
                    val d = mon.plusDays(i.toLong())
                    Bucket(ts(d), ts(d.plusDays(1)), d.dayOfWeek.getDisplayName(TextStyle.NARROW, loc))
                }
                Period(ts(mon), ts(mon.plusDays(7)), "$mon – ${mon.plusDays(6)}", days)
            }
            Span.M -> {
                val first = day.withDayOfMonth(1)
                val n = first.lengthOfMonth()
                val days = (0 until n).map { i ->
                    val d = first.plusDays(i.toLong())
                    Bucket(ts(d), ts(d.plusDays(1)), if (i % 7 == 0) "${i + 1}" else "")
                }
                Period(ts(first), ts(first.plusMonths(1)), "${first.month.getDisplayName(TextStyle.FULL, loc)} ${first.year}", days)
            }
            Span.Y -> {
                val jan = day.withDayOfYear(1)
                val months = (0 until 12).map { i ->
                    val m = jan.plusMonths(i.toLong())
                    Bucket(ts(m), ts(m.plusMonths(1)), m.month.getDisplayName(TextStyle.NARROW, loc))
                }
                Period(ts(jan), ts(jan.plusYears(1)), "${jan.year}", months)
            }
        }
    }

    /** Move the anchor day one period back (-1) or forward (+1). */
    fun step(span: Span, day: LocalDate, dir: Int): LocalDate = when (span) {
        Span.D -> day.plusDays(dir.toLong())
        Span.W -> day.plusWeeks(dir.toLong())
        Span.M -> day.plusMonths(dir.toLong())
        Span.Y -> day.plusYears(dir.toLong())
    }

    /**
     * One value per [binSec] (the average inside each bin). Workouts are logged every second, the
     * rest of the day every few minutes; without this a 30-minute run outweighs the whole day.
     */
    fun evenOut(points: List<Pair<Long, Float>>, binSec: Long = 600): List<Pair<Long, Float>> =
        points.groupBy { it.first / binSec }.map { (bin, ps) -> bin * binSec to ps.map { it.second }.average().toFloat() }.sortedBy { it.first }

    fun stats(points: List<Pair<Long, Float>>): SeriesStats =
        if (points.isEmpty()) SeriesStats(null, null, null, 0)
        else SeriesStats(points.map { it.second }.average().toFloat(), points.minOf { it.second }, points.maxOf { it.second }, points.size)

    /** Average of the points falling in each bucket (null when a bucket is empty). */
    fun bucketAverages(points: List<Pair<Long, Float>>, buckets: List<Bucket>): List<Float?> =
        buckets.map { b ->
            val inside = points.filter { it.first >= b.from && it.first < b.to }
            if (inside.isEmpty()) null else inside.map { it.second }.average().toFloat()
        }

    /**
     * The watch reports steps / calories / distance as running totals that restart each day.
     * Returns how much was added in each bucket (hours for D, days for W / M, months for Y).
     */
    fun increments(samples: List<Pair<Long, Int>>, buckets: List<Bucket>, zone: ZoneId): List<Int> {
        if (samples.isEmpty()) return buckets.map { 0 }
        val sorted = samples.sortedBy { it.first }
        // per-sample increment: difference to the previous sample of the same day (first of a day = its value)
        val inc = ArrayList<Pair<Long, Int>>(sorted.size)
        var prevDay: LocalDate? = null
        var prev = 0
        for ((t, v) in sorted) {
            val d = java.time.Instant.ofEpochSecond(t).atZone(zone).toLocalDate()
            val base = if (d == prevDay) prev else 0
            inc += t to (v - base).coerceAtLeast(0)
            prevDay = d
            prev = maxOf(v, base)
        }
        return buckets.map { b -> inc.filter { it.first >= b.from && it.first < b.to }.sumOf { it.second } }
    }

    /** Share (0..1) of [values] falling in each of [bands] (inclusive ranges). */
    fun shares(values: List<Int>, bands: List<IntRange>): List<Float> =
        if (values.isEmpty()) bands.map { 0f } else bands.map { r -> values.count { it in r } / values.size.toFloat() }
}
