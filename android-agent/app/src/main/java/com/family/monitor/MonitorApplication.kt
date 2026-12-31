package com.family.monitor

import android.app.Application
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.family.monitor.sync.SyncWorker
import com.family.monitor.sync.HeartbeatWorker
import java.util.concurrent.TimeUnit

class MonitorApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "family-safety-sync",
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
        val heartbeatRequest = PeriodicWorkRequestBuilder<HeartbeatWorker>(1, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "family-safety-heartbeat",
            ExistingPeriodicWorkPolicy.UPDATE,
            heartbeatRequest,
        )
    }
}
