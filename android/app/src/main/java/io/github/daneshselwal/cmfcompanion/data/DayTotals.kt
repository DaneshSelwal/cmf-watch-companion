package io.github.daneshselwal.cmfcompanion.data

/**
 * Day totals from the watch's running counters. The watch counts steps, calories and distance up from
 * midnight, so normally the day total is the largest value. But when the watch restarts its counters go
 * back to zero (seen 11 Dec, 07:40 and 10:01), and "largest value" would drop everything before the
 * restart. Here every fall in a counter starts a new stretch, and the stretches are added up.
 * Health Connect history (unknownHex "hc") is totalled on its own; the larger of the two totals wins.
 */
object DayTotals {
    fun of(rows: List<ActivityRow>): DaySummary {
        if (rows.isEmpty()) return DaySummary(null, null, null)
        val (hc, watch) = rows.partition { it.unknownHex == "hc" }
        fun total(list: List<ActivityRow>, pick: (ActivityRow) -> Int): Int {
            var done = 0
            var stretch = 0
            for (r in list.sortedBy { it.ts }) {
                val v = pick(r)
                if (v < stretch) { done += stretch; stretch = v } else stretch = v
            }
            return done + stretch
        }
        fun best(pick: (ActivityRow) -> Int) = maxOf(total(watch, pick), hc.maxOfOrNull(pick) ?: 0)
        return DaySummary(best { it.steps }, best { it.calories }, best { it.distance })
    }
}
