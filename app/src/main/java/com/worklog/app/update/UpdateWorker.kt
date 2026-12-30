package com.worklog.app.update

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.worklog.app.BuildConfig
import com.worklog.app.WorkLogApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Background update check. It only checks GitHub and saves the result in [UpdateCacheStore].
 * It never downloads or installs an APK automatically, so the user stays in control.
 */
class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        // Google Play builds update through Google Play and never call GitHub.
        if (!BuildConfig.SELF_UPDATE_SUPPORTED) return@withContext Result.success()
        val app = applicationContext as? WorkLogApplication ?: return@withContext Result.success()
        try {
            val container = app.container
            val settings = container.repository.getSettingsOrDefault()
            val result = container.updateManager.checkForUpdates(settings.includePrereleases)
            container.updateCache.save(result.latestRelease, result.checkedAt)
            Result.success()
        } catch (error: Exception) {
            Log.w(TAG, "Background update check failed (attempt ${runAttemptCount + 1})", error)
            // Bounded retry: two retries after the first attempt, then stop quietly.
            if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
        }
    }

    companion object {
        private const val TAG = "UpdateCheckWorker"
        private const val MAX_RETRIES = 2
    }
}

object UpdateScheduler {
    const val PERIODIC_WORK_NAME = "work_log_update_check_periodic"
    const val ONE_TIME_WORK_NAME = "work_log_update_check_one_time"
    const val WORK_TAG = "work_log_update_check"

    /** Enables or cancels the unique 24-hour periodic check, depending on the setting. */
    fun apply(context: Context, autoCheckEnabled: Boolean) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        if (!BuildConfig.SELF_UPDATE_SUPPORTED || !autoCheckEnabled) {
            workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(24, TimeUnit.HOURS)
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .addTag(WORK_TAG)
            .build()
        workManager.enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /**
     * Queues one immediate background check. KEEP means an already queued or running check is
     * reused instead of stacking duplicate requests (for example on every app start).
     */
    fun runOneTimeCheck(context: Context) {
        if (!BuildConfig.SELF_UPDATE_SUPPORTED) return
        val request = OneTimeWorkRequestBuilder<UpdateCheckWorker>()
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(WORK_TAG)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(ONE_TIME_WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    private fun networkConstraints(): Constraints =
        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
}
