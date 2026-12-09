package io.github.daneshselwal.cmfcompanion

import io.github.daneshselwal.cmfcompanion.protocol.BatteryInfo
import io.github.daneshselwal.cmfcompanion.protocol.Cmd
import io.github.daneshselwal.cmfcompanion.records.ActivitySample
import io.github.daneshselwal.cmfcompanion.records.HeartRateSample
import io.github.daneshselwal.cmfcompanion.records.RawRecord
import io.github.daneshselwal.cmfcompanion.records.RecordException
import io.github.daneshselwal.cmfcompanion.records.RestingHeartRate
import io.github.daneshselwal.cmfcompanion.records.Records
import io.github.daneshselwal.cmfcompanion.records.SleepSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** Vectors produced by src/cmfwatch/records.py. */
class RecordsTest {
    @Test fun activity() {
        val a = Records.parse(Cmd.ACTIVITY_DATA, hex("40c33369780000005a00000007000000000102030405060708090a0b0c0d0e0f"))!!.single() as ActivitySample
        assertEquals(1765000000L, a.ts)
        assertEquals(120, a.steps)
        assertEquals(90, a.distance)
        assertEquals(7, a.calories)
        assertEquals(16, a.unknown.size)
    }

    @Test fun heartRate() {
        val hr = Records.parse(Cmd.HEART_RATE_MANUAL_AUTO, hex("7cc3336948000000b8c3336950000000"))!!.map { it as HeartRateSample }
        assertEquals(listOf(HeartRateSample(1765000060, 72, "auto"), HeartRateSample(1765000120, 80, "auto")), hr)
    }

    @Test fun sleep() {
        val s = Records.parse(Cmd.SLEEP_DATA, hex("40c33369c03334690000000000000000000040c333691e000200"))!!.single() as SleepSession
        assertEquals(1765000000L, s.start)
        assertEquals(1765028800L, s.wakeup)
        assertEquals(1, s.stages.size)
        assertEquals(30, s.stages[0].duration)
        assertEquals(2, s.stages[0].stage)
    }

    @Test fun restingHrBadLengthKeptRaw() {
        val r = Records.parse(Cmd.HEART_RATE_RESTING, byteArrayOf(1, 2, 3))!!.single()
        assertEquals("HEART_RATE_RESTING", (r as RawRecord).name)
    }

    /** Bytes decrypted from a real Nothing X <-> Pro 2 sync (2026-12-08 22:05:43, 73 bpm). */
    @Test fun restingHrRealCapture() = assertEquals(
        listOf(RestingHeartRate(1796749543, 73)),
        Records.parse(Cmd.HEART_RATE_RESTING, hex("e738186b49")),
    )

    @Test fun badLengthRejected() {
        assertThrows(RecordException::class.java) { Records.activity(ByteArray(31)) }
    }

    @Test fun nonRecordIgnored() = assertNull(Records.parse(Cmd.FIRMWARE_VERSION_RET, byteArrayOf(1)))

    /** BATTERY payload pushed by the real watch to Nothing X (capture 2026-12-08). */
    @Test fun batteryRealCapture() = assertEquals(BatteryInfo(100, false), BatteryInfo.parse(hex("6400")))

    @Test fun batteryCharging() = assertEquals(BatteryInfo(57, true), BatteryInfo.parse(hex("3901")))

    @Test fun batteryEmpty() = assertNull(BatteryInfo.parse(ByteArray(0)))

    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
