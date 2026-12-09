package io.github.daneshselwal.cmfcompanion.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import io.github.daneshselwal.cmfcompanion.records.ActivitySample
import io.github.daneshselwal.cmfcompanion.records.GpsPoint
import io.github.daneshselwal.cmfcompanion.records.HeartRateSample
import io.github.daneshselwal.cmfcompanion.records.RawRecord
import io.github.daneshselwal.cmfcompanion.records.RestingHeartRate
import io.github.daneshselwal.cmfcompanion.records.Record
import io.github.daneshselwal.cmfcompanion.records.SleepSession
import io.github.daneshselwal.cmfcompanion.records.Spo2Sample
import io.github.daneshselwal.cmfcompanion.records.StressSample
import io.github.daneshselwal.cmfcompanion.records.WorkoutSummary
import kotlinx.coroutines.flow.Flow

// Primary keys are the watch timestamps, so fetching the same data twice never duplicates it.

@Entity(tableName = "activity")
data class ActivityRow(@PrimaryKey val ts: Long, val steps: Int, val distance: Int, val calories: Int, val unknownHex: String)

@Entity(tableName = "heart_rate", primaryKeys = ["ts", "kind"])
data class HeartRateRow(val ts: Long, val kind: String, val bpm: Int)

@Entity(tableName = "resting_hr")
data class RestingHrRow(@PrimaryKey val ts: Long, val bpm: Int)

@Entity(tableName = "stress")
data class StressRow(@PrimaryKey val ts: Long, val stress: Int)

@Entity(tableName = "spo2")
data class Spo2Row(@PrimaryKey val ts: Long, val spo2: Int)

@Entity(tableName = "sleep_session")
data class SleepSessionRow(@PrimaryKey val start: Long, val wakeup: Long, val metadataHex: String)

@Entity(tableName = "sleep_stage")
data class SleepStageRow(@PrimaryKey val ts: Long, val sessionStart: Long, val duration: Int, val stage: Int)

@Entity(tableName = "gps")
data class GpsRow(@PrimaryKey val ts: Long, val lonRaw: Int, val latRaw: Int)

/** Records nobody has decoded yet (workouts, resting HR). Kept verbatim; unique on content. */
@Entity(tableName = "raw_record", indices = [Index(value = ["type", "hex"], unique = true)])
data class RawRow(@PrimaryKey(autoGenerate = true) val id: Long = 0, val type: String, val hex: String, val receivedAt: Long)

@Entity(tableName = "sync_log")
data class SyncLogRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val finishedAt: Long,
    val watchSinceTs: Long?,
    val records: Int,
    val ok: Boolean,
    val note: String,
)

data class TableStat(val n: Int, val first: Long?, val last: Long?)
data class KindCount(val kind: String, val n: Int)
data class StageStat(val stage: Int, val n: Int, val total: Long)

data class DaySummary(val steps: Int?, val calories: Int?, val distance: Int?)
data class HrStats(val minBpm: Int?, val maxBpm: Int?, val avgBpm: Double?, val samples: Int)

@Dao
abstract class HealthDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun activity(rows: List<ActivityRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun heartRate(rows: List<HeartRateRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun restingHr(rows: List<RestingHrRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun stress(rows: List<StressRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun spo2(rows: List<Spo2Row>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun sleepSession(row: SleepSessionRow)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun sleepStages(rows: List<SleepStageRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun gps(rows: List<GpsRow>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun raw(rows: List<RawRow>)
    @Insert abstract suspend fun syncLog(row: SyncLogRow)

    // The watch's step / calorie / distance counters are cumulative for the day (Gadgetbridge
    // converts them with convertCumulativeSteps), so the day total is the largest value.
    @Query("SELECT MAX(steps) AS steps, MAX(calories) AS calories, MAX(distance) AS distance FROM activity WHERE ts >= :from AND ts < :to")
    abstract fun daySummary(from: Long, to: Long): Flow<DaySummary>

    @Query("SELECT MIN(bpm) AS minBpm, MAX(bpm) AS maxBpm, AVG(bpm) AS avgBpm, COUNT(*) AS samples FROM heart_rate WHERE ts >= :from AND ts < :to AND bpm > 0")
    abstract fun hrStats(from: Long, to: Long): Flow<HrStats>

    @Query("SELECT * FROM heart_rate WHERE ts >= :from AND ts < :to ORDER BY ts")
    abstract fun heartRateBetween(from: Long, to: Long): Flow<List<HeartRateRow>>

    @Query("SELECT * FROM stress WHERE ts >= :from AND ts < :to ORDER BY ts")
    abstract fun stressBetween(from: Long, to: Long): Flow<List<StressRow>>

    @Query("SELECT * FROM spo2 WHERE ts >= :from AND ts < :to ORDER BY ts")
    abstract fun spo2Between(from: Long, to: Long): Flow<List<Spo2Row>>

    @Query("SELECT * FROM activity WHERE ts >= :from AND ts < :to ORDER BY ts")
    abstract suspend fun activityBetween(from: Long, to: Long): List<ActivityRow>

    @Query("SELECT * FROM heart_rate WHERE ts >= :from AND ts < :to ORDER BY ts")
    abstract suspend fun heartRateList(from: Long, to: Long): List<HeartRateRow>

    @Query("SELECT * FROM stress WHERE ts >= :from AND ts < :to ORDER BY ts")
    abstract suspend fun stressList(from: Long, to: Long): List<StressRow>

    @Query("SELECT * FROM spo2 WHERE ts >= :from AND ts < :to ORDER BY ts")
    abstract suspend fun spo2List(from: Long, to: Long): List<Spo2Row>

    @Query("SELECT * FROM sleep_session WHERE wakeup >= :from AND start < :to ORDER BY start")
    abstract suspend fun sleepSessions(from: Long, to: Long): List<SleepSessionRow>

    @Query("SELECT * FROM sleep_stage WHERE sessionStart = :start ORDER BY ts")
    abstract suspend fun sleepStages(start: Long): List<SleepStageRow>

    @Query("SELECT * FROM resting_hr ORDER BY ts DESC LIMIT 1")
    abstract fun lastRestingHr(): Flow<RestingHrRow?>

    @Query("SELECT * FROM resting_hr WHERE ts >= :from AND ts < :to ORDER BY ts")
    abstract suspend fun restingHrList(from: Long, to: Long): List<RestingHrRow>

    @Query("SELECT * FROM sleep_session ORDER BY start DESC LIMIT 1")
    abstract fun lastSleep(): Flow<SleepSessionRow?>

    @Query("SELECT * FROM sync_log ORDER BY id DESC LIMIT 1")
    abstract fun lastSync(): Flow<SyncLogRow?>

    @Query("SELECT COUNT(*) FROM raw_record") abstract fun rawCount(): Flow<Int>

    @Query("SELECT * FROM raw_record WHERE type LIKE 'WORKOUT_V%' OR type = 'WORKOUT_HC' ORDER BY id DESC")
    abstract fun workoutRows(): Flow<List<RawRow>>

    @Query("SELECT * FROM raw_record WHERE type LIKE 'WORKOUT_V%' OR type = 'WORKOUT_HC'")
    abstract suspend fun workoutList(): List<RawRow>

    /** Health Connect workouts are re-read on every import; clear the old copies first. */
    @Query("DELETE FROM raw_record WHERE type = 'WORKOUT_HC'")
    abstract suspend fun clearHcWorkouts()

    @Query("SELECT * FROM gps WHERE ts >= :from AND ts <= :to ORDER BY ts")
    abstract suspend fun gpsBetween(from: Long, to: Long): List<GpsRow>

    @Query("SELECT * FROM activity WHERE ts >= :from AND ts < :to ORDER BY ts")
    abstract fun activityFlow(from: Long, to: Long): Flow<List<ActivityRow>>

    @Query("SELECT * FROM spo2 ORDER BY ts DESC LIMIT 1")
    abstract fun lastSpo2(): Flow<Spo2Row?>

    @Query("SELECT * FROM stress ORDER BY ts DESC LIMIT 1")
    abstract fun lastStress(): Flow<StressRow?>

    @Query("SELECT * FROM heart_rate WHERE bpm > 0 ORDER BY ts DESC LIMIT 1")
    abstract fun lastHeartRate(): Flow<HeartRateRow?>

    @Query("SELECT * FROM sleep_session ORDER BY start DESC LIMIT :n")
    abstract fun recentSleep(n: Int): Flow<List<SleepSessionRow>>

    @Query("SELECT * FROM sync_log ORDER BY id DESC LIMIT 20")
    abstract fun syncHistory(): Flow<List<SyncLogRow>>

    /** Earliest record this app fetched from the watch itself (Health Connect imports are tagged "hc"). */
    @Query("SELECT MIN(ts) FROM activity WHERE unknownHex != 'hc'") abstract suspend fun firstOwnTimestamp(): Long?

    // ---- Watch report (read-only statistics) ----
    @Query("SELECT COUNT(*) AS n, MIN(ts) AS first, MAX(ts) AS last FROM activity") abstract suspend fun statActivity(): TableStat
    @Query("SELECT COUNT(*) AS n, MIN(ts) AS first, MAX(ts) AS last FROM heart_rate") abstract suspend fun statHeart(): TableStat
    @Query("SELECT COUNT(*) AS n, MIN(ts) AS first, MAX(ts) AS last FROM resting_hr") abstract suspend fun statResting(): TableStat
    @Query("SELECT COUNT(*) AS n, MIN(ts) AS first, MAX(ts) AS last FROM stress") abstract suspend fun statStress(): TableStat
    @Query("SELECT COUNT(*) AS n, MIN(ts) AS first, MAX(ts) AS last FROM spo2") abstract suspend fun statSpo2(): TableStat
    @Query("SELECT COUNT(*) AS n, MIN(start) AS first, MAX(start) AS last FROM sleep_session") abstract suspend fun statSleep(): TableStat
    @Query("SELECT COUNT(*) AS n, MIN(ts) AS first, MAX(ts) AS last FROM gps") abstract suspend fun statGps(): TableStat
    @Query("SELECT kind, COUNT(*) AS n FROM heart_rate GROUP BY kind") abstract suspend fun heartKinds(): List<KindCount>
    @Query("SELECT type AS kind, COUNT(*) AS n FROM raw_record GROUP BY type") abstract suspend fun rawKinds(): List<KindCount>
    @Query("SELECT * FROM raw_record WHERE type = :type ORDER BY id DESC LIMIT :n") abstract suspend fun rawOfType(type: String, n: Int): List<RawRow>
    @Query("SELECT stage, COUNT(*) AS n, SUM(duration) AS total FROM sleep_stage GROUP BY stage") abstract suspend fun stageStats(): List<StageStat>
    @Query("SELECT * FROM sleep_session ORDER BY start DESC LIMIT :n") abstract suspend fun sleepRecent(n: Int): List<SleepSessionRow>
    @Query("SELECT * FROM activity ORDER BY ts DESC LIMIT :n") abstract suspend fun activityRecent(n: Int): List<ActivityRow>
    @Query("SELECT unknownHex AS kind, COUNT(*) AS n FROM activity GROUP BY unknownHex ORDER BY n DESC LIMIT 30") abstract suspend fun activityUnknown(): List<KindCount>

    @Transaction
    open suspend fun store(records: List<Record>, now: Long) {
        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        activity(records.filterIsInstance<ActivitySample>().map { ActivityRow(it.ts, it.steps, it.distance, it.calories, hex(it.unknown)) })
        heartRate(records.filterIsInstance<HeartRateSample>().map { HeartRateRow(it.ts, it.kind, it.bpm) })
        restingHr(records.filterIsInstance<RestingHeartRate>().map { RestingHrRow(it.ts, it.bpm) })
        stress(records.filterIsInstance<StressSample>().map { StressRow(it.ts, it.stress) })
        spo2(records.filterIsInstance<Spo2Sample>().map { Spo2Row(it.ts, it.spo2) })
        gps(records.filterIsInstance<GpsPoint>().map { GpsRow(it.ts, it.lonRaw, it.latRaw) })
        for (s in records.filterIsInstance<SleepSession>()) {
            sleepSession(SleepSessionRow(s.start, s.wakeup, hex(s.metadata)))
            sleepStages(s.stages.map { SleepStageRow(it.ts, s.start, it.duration, it.stage) })
        }
        raw(
            records.filterIsInstance<WorkoutSummary>().map { RawRow(type = "WORKOUT_V${it.version}", hex = hex(it.raw), receivedAt = now) } +
                records.filterIsInstance<RawRecord>().map { RawRow(type = it.name, hex = hex(it.raw), receivedAt = now) },
        )
    }
}

@Database(
    entities = [
        ActivityRow::class, HeartRateRow::class, RestingHrRow::class, StressRow::class, Spo2Row::class, SleepSessionRow::class,
        SleepStageRow::class, GpsRow::class, RawRow::class, SyncLogRow::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class HealthDb : RoomDatabase() {
    abstract fun dao(): HealthDao

    companion object {
        @Volatile private var instance: HealthDb? = null
        fun get(context: Context): HealthDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, HealthDb::class.java, "health.db").build().also { instance = it }
        }
    }
}
