package io.github.daneshselwal.cmfcompanion.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** Hourly background sync: connect to the saved watch, set time, download new records. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val s = WatchSync(applicationContext)
        if (s.key() == null || !s.autoSync || !s.hasBlePermission()) return Result.success()
        return try {
            val n = s.connect(download = true) {}
            AppLog.add("background sync: $n records")
            Result.success()
        } catch (e: WatchSync.BusyException) {
            Result.success()
        } catch (e: Exception) {
            AppLog.add("background sync failed: ${e.message}")
            Result.success() // try again next hour rather than hammering the watch
        }
    }
}
