package io.github.daneshselwal.cmfcompanion

import io.github.daneshselwal.cmfcompanion.data.Periods
import io.github.daneshselwal.cmfcompanion.data.Span
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class PeriodsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = LocalDate.of(2026, 12, 9)   // a Wednesday
    private fun ts(d: LocalDate, h: Int = 0) = d.atStartOfDay(zone).toEpochSecond() + h * 3600L

    @Test fun dayHas24HourlyBuckets() {
        val p = Periods.of(Span.D, day, zone)
        assertEquals(24, p.buckets.size)
        assertEquals(ts(day), p.from)
        assertEquals(ts(day.plusDays(1)), p.to)
    }

    @Test fun weekStartsOnMonday() {
        val p = Periods.of(Span.W, day, zone)
        assertEquals(ts(LocalDate.of(2026, 12, 7)), p.from)
        assertEquals(7, p.buckets.size)
    }

    @Test fun monthAndYearBuckets() {
        assertEquals(31, Periods.of(Span.M, day, zone).buckets.size)
        assertEquals(12, Periods.of(Span.Y, day, zone).buckets.size)
    }

    @Test fun stepMovesWholePeriods() {
        assertEquals(LocalDate.of(2026, 11, 9), Periods.step(Span.M, day, -1))
        assertEquals(LocalDate.of(2026, 12, 16), Periods.step(Span.W, day, 1))
    }

    @Test fun incrementsUndoRunningTotalsAndDailyReset() {
        val samples = listOf(ts(day, 8) to 1000, ts(day, 9) to 1500, ts(day, 10) to 1500, ts(day.plusDays(1), 7) to 300)
        val w = Periods.of(Span.W, day, zone)
        val perDay = Periods.increments(samples, w.buckets, zone)
        assertEquals(1500, perDay[2])   // Wednesday
        assertEquals(300, perDay[3])    // Thursday restarts from zero
        val hours = Periods.increments(samples, Periods.of(Span.D, day, zone).buckets, zone)
        assertEquals(1000, hours[8]); assertEquals(500, hours[9]); assertEquals(0, hours[10])
    }

    @Test fun statsAndShares() {
        val s = Periods.stats(listOf(1L to 60f, 2L to 80f))
        assertEquals(70f, s.avg!!, 0.01f); assertEquals(60f, s.min); assertEquals(80f, s.max)
        assertEquals(listOf(0.5f, 0.5f), Periods.shares(listOf(96, 91), listOf(95..100, 90..94)))
    }

    @Test fun evenOutWeighsByTimeNotSampleCount() {
        // 60 per-second workout readings at 170 and one resting reading 20 minutes later
        val pts = (0 until 60).map { it.toLong() to 170f } + (1200L to 70f)
        val e = Periods.evenOut(pts)
        assertEquals(2, e.size)
        assertEquals(120f, Periods.stats(e).avg!!, 0.01f)
    }
}
