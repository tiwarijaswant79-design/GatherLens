package com.gatherlens.app.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

class UploadScheduler(context: Context) {
    private val appContext = context.applicationContext

    private fun buildRequest(): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
            .addTag(TAG)
            .build()

    /** Keeps any already-scheduled/running upload work, so a burst of shots isn't interrupted. */
    fun schedule() {
        WorkManager.getInstance(appContext)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, buildRequest())
    }

    /** Replaces waiting/running work so a manual retry starts immediately. */
    fun scheduleNow() {
        WorkManager.getInstance(appContext)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, buildRequest())
    }

    companion object {
        const val WORK_NAME = "blink-upload-queue"
        const val TAG = "blink-upload"
    }
}
