package com.scrollguard.nearby

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Parent-side background sync for nearby children (every ~15 min, WorkManager's floor): pushes
 * pending policy changes and decisions and collects usage whenever a local link is reachable, so
 * changes made while apart apply after reconnection. No internet constraint — it is local-only.
 */
class NearbySyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val stores = NearbyParentStore.all(applicationContext)
        if (stores.isEmpty()) { cancel(applicationContext); return Result.success() }
        stores.forEach { store ->
            val r = NearbyParentClient.sync(applicationContext, store)
            Log.i("NearbySyncWorker", "${store.familyId}: $r")
        }
        return Result.success()
    }

    companion object {
        private const val NAME = "mm_nearby_parent_sync"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<NearbySyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun cancel(context: Context) = WorkManager.getInstance(context).cancelUniqueWork(NAME)
    }
}
