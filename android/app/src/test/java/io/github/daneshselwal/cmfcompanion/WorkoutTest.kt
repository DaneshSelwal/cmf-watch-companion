package io.github.daneshselwal.cmfcompanion

import io.github.daneshselwal.cmfcompanion.records.Workouts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Workout layout from Gadgetbridge's CmfWorkoutSummaryParser (synthetic 54-byte Pro 2 record). */
class WorkoutTest {
    private val run = "f0d6186b08070296400194110000881300006801000000000000f8dd186b01007800360132005802020005000f0006000200d8530100"

    @Test fun parsesProTwoRun() {
        val w = Workouts.parseHex(run)!!
        assertEquals(1796790000L, w.start)
        assertEquals(1796791800L, w.end)
        assertEquals(1800, w.durationSec)
        assertEquals("Outdoor run", w.typeName)
        assertTrue(w.isRun)
        assertEquals(150, w.avgHr)
        assertEquals(320, w.calories)
        assertEquals(4500, w.steps)
        assertEquals(5000, w.distanceM)
        assertEquals(360, w.paceSecPerKm)
        assertTrue(w.hasGps)
        assertEquals(120, w.trainingLoad)
        assertEquals(3.1f, w.aerobicEffect!!, 0.001f)
        assertEquals(600, w.recoveryMin)
        assertEquals(listOf(2, 5, 15, 6, 2), w.zoneMinutes)
        assertEquals(87, w.score)
    }

    @Test fun shortV1RecordHasNoTrainingData() {
        val w = Workouts.parseHex(run.substring(0, 64))!!
        assertEquals(5000, w.distanceM)
        assertNull(w.trainingLoad)
    }

    @Test fun sleepStageNames() {
        assertEquals("Deep", Workouts.sleepStageName(1))
        assertEquals("REM", Workouts.sleepStageName(3))
    }
}
