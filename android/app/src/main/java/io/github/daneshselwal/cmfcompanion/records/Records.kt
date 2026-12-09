package io.github.daneshselwal.cmfcompanion.records

import io.github.daneshselwal.cmfcompanion.protocol.Cmd
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Parsers for records the watch streams after ACTIVITY_FETCH. Port of src/cmfwatch/records.py
 * (layouts from Gadgetbridge CmfActivitySync.java). Little-endian, timestamps in unix seconds.
 * Fields nobody has decoded yet are kept as raw bytes so nothing is lost.
 */
class RecordException(message: String) : Exception(message)

sealed interface Record

data class ActivitySample(val ts: Long, val steps: Int, val distance: Int, val calories: Int, val unknown: ByteArray) : Record
data class RestingHeartRate(val ts: Long, val bpm: Int) : Record
data class HeartRateSample(val ts: Long, val bpm: Int, val kind: String) : Record
data class StressSample(val ts: Long, val stress: Int) : Record
data class Spo2Sample(val ts: Long, val spo2: Int) : Record
data class SleepStage(val ts: Long, val duration: Int, val stage: Int)
data class SleepSession(val start: Long, val wakeup: Long, val metadata: ByteArray, val stages: List<SleepStage>) : Record
data class WorkoutSummary(val raw: ByteArray, val version: Int) : Record
data class GpsPoint(val ts: Long, val lonRaw: Int, val latRaw: Int) : Record
data class RawRecord(val name: String, val raw: ByteArray) : Record
data class FetchSince(val sinceTs: Long, val flags: ByteArray)

object Records {
    private fun le(p: ByteArray, offset: Int = 0, len: Int = p.size - offset): ByteBuffer =
        ByteBuffer.wrap(p, offset, len).order(ByteOrder.LITTLE_ENDIAN)

    private fun u32(b: ByteBuffer): Long = b.int.toLong() and 0xFFFFFFFFL

    private fun fixed(p: ByteArray, size: Int, name: String) {
        if (p.size % size != 0) throw RecordException("$name: ${p.size} bytes is not a multiple of $size")
    }

    fun activity(p: ByteArray): List<ActivitySample> {
        fixed(p, 32, "activity")
        return (p.indices step 32).map { o ->
            val b = le(p, o, 32)
            ActivitySample(u32(b), b.int, b.int, b.int, p.copyOfRange(o + 16, o + 32))
        }
    }

    private fun pairs(p: ByteArray, name: String): List<Pair<Long, Int>> {
        fixed(p, 8, name)
        return (p.indices step 8).map { o -> le(p, o, 8).let { u32(it) to it.int } }
    }

    fun heartRate(p: ByteArray, kind: String) = pairs(p, "heart rate").map { HeartRateSample(it.first, it.second, kind) }
    /** u32le ts + u8 bpm. Decoded from a real Pro 2 capture (2026-12-08); Gadgetbridge doesn't decode it. */
    fun restingHeartRate(p: ByteArray): List<Record> {
        if (p.isEmpty() || p.size % 5 != 0) return listOf(RawRecord(Cmd.HEART_RATE_RESTING.name, p))
        return (p.indices step 5).map { o -> RestingHeartRate(u32(le(p, o, 4)), p[o + 4].toInt() and 0xFF) }
    }

    fun stress(p: ByteArray) = pairs(p, "stress").map { StressSample(it.first, it.second) }
    fun spo2(p: ByteArray) = pairs(p, "spo2").map { Spo2Sample(it.first, it.second) }

    fun sleep(p: ByteArray): SleepSession {
        if (p.size < 18 || (p.size - 18) % 8 != 0) throw RecordException("sleep: unexpected length ${p.size}")
        val h = le(p, 0, 8)
        val start = u32(h)
        val wake = u32(h)
        val stages = (18 until p.size step 8).map { o ->
            val b = le(p, o, 8)
            SleepStage(u32(b), b.short.toInt() and 0xFFFF, b.short.toInt() and 0xFFFF)
        }
        return SleepSession(start, wake, p.copyOfRange(8, 18), stages)
    }

    fun workoutSummary(p: ByteArray, version: Int): List<WorkoutSummary> {
        if (version == 3) return listOf(WorkoutSummary(p, 3))
        val size = when {
            p.size % 32 == 0 -> 32
            p.size % 54 == 0 -> 54
            else -> throw RecordException("workout summary: ${p.size} bytes not a multiple of 32 or 54")
        }
        return (p.indices step size).map { WorkoutSummary(p.copyOfRange(it, it + size), version) }
    }

    fun gps(p: ByteArray): List<GpsPoint> {
        fixed(p, 12, "gps")
        return (p.indices step 12).map { o -> le(p, o, 12).let { GpsPoint(u32(it), it.int, it.int) } }
    }

    fun fetchSince(p: ByteArray): FetchSince {
        if (p.size < 8) throw RecordException("fetch ack 2 too short")
        return FetchSince(u32(le(p, 0, 4)), p.copyOfRange(4, 8))
    }

    /** Parse a data message. Returns null for commands that aren't records. */
    fun parse(cmd: Cmd?, p: ByteArray): List<Record>? = when (cmd) {
        Cmd.ACTIVITY_DATA -> activity(p)
        Cmd.HEART_RATE_MANUAL_AUTO -> heartRate(p, "auto")
        Cmd.HEART_RATE_WORKOUT -> heartRate(p, "workout")
        Cmd.HEART_RATE_RESTING -> restingHeartRate(p)
        Cmd.STRESS -> stress(p)
        Cmd.SPO2 -> spo2(p)
        Cmd.SLEEP_DATA -> listOf(sleep(p))
        Cmd.WORKOUT_SUMMARY -> workoutSummary(p, 1)
        Cmd.WORKOUT_SUMMARY_V3 -> workoutSummary(p, 3)
        Cmd.WORKOUT_GPS -> gps(p)
        else -> null
    }
}
