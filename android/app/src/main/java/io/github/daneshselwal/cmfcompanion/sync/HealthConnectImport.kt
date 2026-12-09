package io.github.daneshselwal.cmfcompanion.sync

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.records.metadata.DataOrigin
import io.github.daneshselwal.cmfcompanion.data.ActivityRow
import io.github.daneshselwal.cmfcompanion.data.HealthDb
import io.github.daneshselwal.cmfcompanion.data.HeartRateRow
import io.github.daneshselwal.cmfcompanion.data.RawRow
import io.github.daneshselwal.cmfcompanion.data.RestingHrRow
import io.github.daneshselwal.cmfcompanion.data.SleepSessionRow
import io.github.daneshselwal.cmfcompanion.data.SleepStageRow
import io.github.daneshselwal.cmfcompanion.data.Spo2Row
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.reflect.KClass

/**
 * One-off import of the history Nothing X wrote into Health Connect (before this app took over
 * syncing). Only records written by Nothing X are read, and only from before this app's own data
 * starts, so nothing is counted twice. Read-only: Health Connect is never written to.
 */
object HealthConnectImport {
    const val NOTHING_X = "com.nothing.smartcenter"

    val PERMISSIONS = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(DistanceRecord::class),
        HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(RestingHeartRateRecord::class),
        HealthPermission.getReadPermission(OxygenSaturationRecord::class),
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        // Without this Health Connect only gives the last 30 days.
        HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY,
    )

    fun available(ctx: Context) = HealthConnectClient.getSdkStatus(ctx) == HealthConnectClient.SDK_AVAILABLE

    suspend fun hasPermissions(ctx: Context): Boolean =
        HealthConnectClient.getOrCreate(ctx).permissionController.getGrantedPermissions().containsAll(PERMISSIONS)

    data class Result(val steps: Int, val heart: Int, val resting: Int, val spo2: Int, val sleep: Int, val days: Int) {
        override fun toString() =
            "$days days: $steps activity points, $heart heart-rate, $resting resting, $spo2 blood-oxygen, $sleep nights"
    }

    /** Sleep stage (Health Connect) to the watch's codes: 1 deep, 2 light, 3 REM, 0 awake. */
    fun stageCode(hc: Int): Int = when (hc) {
        SleepSessionRecord.STAGE_TYPE_DEEP -> 1
        SleepSessionRecord.STAGE_TYPE_LIGHT, SleepSessionRecord.STAGE_TYPE_SLEEPING -> 2
        SleepSessionRecord.STAGE_TYPE_REM -> 3
        else -> 0
    }

    /**
     * Activity as the watch reports it: counters that grow through the day. Each record adds to
     * its day's running totals at its end time; the day total is then the largest value.
     */
    fun cumulative(events: List<Triple<Long, Int, Triple<Int, Int, Int>>>, zone: ZoneId): List<ActivityRow> {
        val out = mutableListOf<ActivityRow>()
        var day: java.time.LocalDate? = null
        var s = 0; var d = 0; var c = 0
        for ((ts, _, add) in events.sortedBy { it.first }) {
            val today = Instant.ofEpochSecond(ts).atZone(zone).toLocalDate()
            if (today != day) { day = today; s = 0; d = 0; c = 0 }
            s += add.first; d += add.second; c += add.third
            out += ActivityRow(ts, s, d, c, "hc")
        }
        // One row per timestamp (the last one wins, it holds the most).
        return out.associateBy { it.ts }.values.sortedBy { it.ts }
    }

    private suspend fun <T : Record> readAll(client: HealthConnectClient, type: KClass<T>, from: Instant, to: Instant): List<T> {
        val all = mutableListOf<T>()
        var token: String? = null
        do {
            val res = client.readRecords(
                ReadRecordsRequest(
                    recordType = type,
                    timeRangeFilter = TimeRangeFilter.between(from, to),
                    dataOriginFilter = setOf(DataOrigin(NOTHING_X)),
                    pageSize = 1000,
                    pageToken = token,
                ),
            )
            all += res.records
            token = res.pageToken
        } while (token != null)
        return all
    }

    suspend fun run(ctx: Context, zone: ZoneId = ZoneId.systemDefault()): Result {
        val client = HealthConnectClient.getOrCreate(ctx)
        val dao = HealthDb.get(ctx).dao()
        // Stop where this app's own data begins (or now, if it has none).
        val ownStart = dao.firstOwnTimestamp() ?: (System.currentTimeMillis() / 1000)
        val to = Instant.ofEpochSecond(ownStart)
        val from = to.minusSeconds(5L * 365 * 86400)

        val steps = readAll(client, StepsRecord::class, from, to)
        val dist = readAll(client, DistanceRecord::class, from, to)
        val cal = readAll(client, TotalCaloriesBurnedRecord::class, from, to)
        val events = steps.map { Triple(it.endTime.epochSecond, 0, Triple(it.count.toInt(), 0, 0)) } +
            dist.map { Triple(it.endTime.epochSecond, 1, Triple(0, it.distance.inMeters.roundToInt(), 0)) } +
            cal.map { Triple(it.endTime.epochSecond, 2, Triple(0, 0, it.energy.inKilocalories.roundToInt())) }
        val activity = cumulative(events, zone)
        dao.activity(activity)

        val hr = readAll(client, HeartRateRecord::class, from, to).flatMap { r ->
            r.samples.map { HeartRateRow(it.time.epochSecond, "hc", it.beatsPerMinute.toInt()) }
        }
        dao.heartRate(hr)
        val resting = readAll(client, RestingHeartRateRecord::class, from, to).map { RestingHrRow(it.time.epochSecond, it.beatsPerMinute.toInt()) }
        dao.restingHr(resting)
        val spo2 = readAll(client, OxygenSaturationRecord::class, from, to).map { Spo2Row(it.time.epochSecond, it.percentage.value.roundToInt()) }
        dao.spo2(spo2)
        val sleep = readAll(client, SleepSessionRecord::class, from, to)
        for (s in sleep) {
            val start = s.startTime.epochSecond
            dao.sleepSession(SleepSessionRow(start, s.endTime.epochSecond, "hc"))
            dao.sleepStages(s.stages.map {
                SleepStageRow(it.startTime.epochSecond, start, (it.endTime.epochSecond - it.startTime.epochSecond).toInt(), stageCode(it.stage))
            })
        }
        // Workouts Nothing X recorded (runs, walks, ...), stored in the watch's own workout layout
        // so every workout screen and the Claude upload treat them the same way.
        val sessions = runCatching { readAll(client, ExerciseSessionRecord::class, from, to) }.getOrDefault(emptyList())
        val now = System.currentTimeMillis() / 1000
        if (sessions.isNotEmpty()) dao.clearHcWorkouts()
        dao.raw(sessions.map { e ->
            val a = e.startTime.epochSecond; val b = e.endTime.epochSecond
            fun inside(t: Long) = t in a..b
            val avgHr = hr.filter { inside(it.ts) && it.bpm > 0 }.map { it.bpm }.average().takeIf { !it.isNaN() }?.roundToInt()
            val metres = dist.filter { inside(it.endTime.epochSecond) }.sumOf { it.distance.inMeters }.roundToInt()
            val kcal = cal.filter { inside(it.endTime.epochSecond) }.sumOf { it.energy.inKilocalories }.roundToInt()
            val st = steps.filter { inside(it.endTime.epochSecond) }.sumOf { it.count }.toInt()
            RawRow(type = "WORKOUT_HC", hex = workoutHex(a, b, watchType(e.exerciseType), avgHr, kcal, st, metres), receivedAt = now)
        })
        val days = activity.map { Instant.ofEpochSecond(it.ts).atZone(zone).toLocalDate() }.toSet().size
        val result = Result(activity.size, hr.size, resting.size, spo2.size, sleep.size, days)
        AppLog.add("Health Connect import (Nothing X, before ${to}): $result, ${sessions.size} workouts")
        return result
    }

    /** Health Connect exercise type to the watch's workout code (see Workouts.TYPES). */
    fun watchType(t: Int): Int = when (t) {
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> 0x02
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> 0x26
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> 0x01
        ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> 0x1A
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING -> 0x05
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> 0x72
        ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> 0x0F
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING -> 0x13
        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> 0x5C
        ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> 0x18
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE -> 0x0E
        ExerciseSessionRecord.EXERCISE_TYPE_PILATES -> 0x2C
        else -> 0x10
    }

    /** The watch's workout record layout (Workouts.parse reads it back). */
    fun workoutHex(start: Long, end: Long, type: Int, avgHr: Int?, kcal: Int, steps: Int, metres: Int): String {
        val dur = (end - start).coerceIn(0, 65535).toInt()
        val pace = if (metres > 0) (dur * 1000L / metres).coerceAtMost(65535).toInt() else 0
        val b = java.nio.ByteBuffer.allocate(34).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.putInt(start.toInt()); b.putShort(dur.toShort()); b.put(type.toByte())
        b.put((avgHr ?: 0).coerceIn(0, 255).toByte()); b.putShort(kcal.coerceIn(0, 65535).toShort())
        b.putInt(steps); b.putInt(metres); b.putShort(pace.toShort())
        b.put(ByteArray(6)); b.putInt(end.toInt()); b.put(0); b.put(0)
        return b.array().joinToString("") { "%02x".format(it) }
    }
}
