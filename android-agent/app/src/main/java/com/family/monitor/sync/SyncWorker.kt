package com.family.monitor.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.family.monitor.config.PrefsManager
import com.family.monitor.data.MonitorDatabase
import java.time.Instant
import java.time.temporal.ChronoUnit

class SyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val prefs = PrefsManager(applicationContext)
        if (!prefs.isConfigured()) return Result.success()

        val dao = MonitorDatabase.get(applicationContext).eventDao()
        val pending = dao.unsynced(100)
        if (pending.isEmpty()) return Result.success()

        return try {
            val response = ApiClient(prefs.baseUrl).send(
                prefs.deviceId,
                prefs.deviceToken,
                pending,
            )
            if (response.isSuccessful) {
                dao.markSynced(pending.map { it.eventId })
                prefs.lastSuccessfulSync = System.currentTimeMillis()
                val cutoff = Instant.now().minus(24, ChronoUnit.HOURS).toString()
                dao.deleteSyncedBefore(cutoff)
                Result.success()
            } else {
                Result.retry()
            }
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
