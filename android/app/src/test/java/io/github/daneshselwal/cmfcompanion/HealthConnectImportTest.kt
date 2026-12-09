package io.github.daneshselwal.cmfcompanion

import io.github.daneshselwal.cmfcompanion.sync.HealthConnectImport
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

class HealthConnectImportTest {
    @Test fun activityBecomesDailyCounters() {
        val z = ZoneId.of("UTC")
        val day1 = 1_700_000_000L - 1_700_000_000L % 86400 // midnight UTC
        val rows = HealthConnectImport.cumulative(
            listOf(
                Triple(day1 + 3600, 0, Triple(100, 0, 0)),
                Triple(day1 + 3600, 1, Triple(0, 80, 0)),
                Triple(day1 + 7200, 0, Triple(50, 0, 0)),
                Triple(day1 + 7200, 2, Triple(0, 0, 9)),
                Triple(day1 + 86400 + 60, 0, Triple(7, 0, 0)), // next day starts again at 0
            ),
            z,
        )
        assertEquals(3, rows.size)
        assertEquals(100, rows[0].steps); assertEquals(80, rows[0].distance)
        assertEquals(150, rows[1].steps); assertEquals(9, rows[1].calories); assertEquals(80, rows[1].distance)
        assertEquals(7, rows[2].steps); assertEquals(0, rows[2].distance)
        assertEquals("hc", rows[0].unknownHex)
    }

    @Test fun sleepStages() {
        assertEquals(1, HealthConnectImport.stageCode(5)) // deep
        assertEquals(2, HealthConnectImport.stageCode(4)) // light
        assertEquals(3, HealthConnectImport.stageCode(6)) // REM
        assertEquals(0, HealthConnectImport.stageCode(1)) // awake
    }
}
