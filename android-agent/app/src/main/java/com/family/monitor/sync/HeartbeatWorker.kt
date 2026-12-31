package com.family.monitor.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.family.monitor.data.MonitorDatabase
import com.family.monitor.util.EventFactory

class HeartbeatWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val dao = MonitorDatabase.get(applicationContext).eventDao()
        val event = EventFactory.create(
            source = "heartbeat",
            packageName = applicationContext.packageName,
            title = "Agent heartbeat",
            content = "alive",
        )
        dao.insert(event)
        SyncScheduler.requestImmediate(applicationContext)
        return Result.success()
    }
}
