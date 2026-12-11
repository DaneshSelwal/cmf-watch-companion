package io.github.daneshselwal.cmfcompanion

import io.github.daneshselwal.cmfcompanion.data.ActivityRow
import io.github.daneshselwal.cmfcompanion.data.DayTotals
import org.junit.Assert.assertEquals
import org.junit.Test

class DayTotalsTest {
    private fun r(ts: Long, steps: Int, kcal: Int = 0, hex: String = "01") = ActivityRow(ts, steps, steps * 7 / 10, kcal, hex)

    @Test fun normalDayIsTheLargestValue() =
        assertEquals(2319, DayTotals.of(listOf(r(1, 100), r(2, 2194), r(3, 2319))).steps)

    @Test fun watchRestartKeepsStepsFromBefore() =
        // 11 Dec: 2319 steps, the watch restarted at 10:01 and counted from zero again
        assertEquals(2319 + 400, DayTotals.of(listOf(r(1, 2194), r(2, 2319), r(3, 0), r(4, 400))).steps)

    @Test fun twoRestarts() =
        assertEquals(300 + 50 + 20, DayTotals.of(listOf(r(1, 300), r(2, 10), r(3, 50), r(4, 0), r(5, 20))).steps)

    @Test fun caloriesCountedOnTheirOwn() =
        assertEquals(3 + 89, DayTotals.of(listOf(r(1, 0, 3), r(2, 0, 1), r(3, 2319, 89))).calories)

    @Test fun healthConnectHistoryNotMixedIn() =
        assertEquals(2113, DayTotals.of(listOf(r(1, 2113, hex = "hc"), r(2, 2070), r(3, 46, hex = "hc"))).steps)

    @Test fun emptyDay() = assertEquals(null, DayTotals.of(emptyList()).steps)
}
