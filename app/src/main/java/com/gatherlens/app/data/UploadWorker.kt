package com.gatherlens.app.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.gatherlens.app.GatherLensApp
import kotlinx.coroutines.CancellationException

/**
 * WorkManager worker for the offline queue. Runs whenever the device has a network,
 * survives process death/reboots, and retries transient failures with exponential backoff.
 */
class UploadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? GatherLensApp ?: return Result.success()
        return try {
            if (app.container.uploads.processAllPending()) Result.retry() else Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
