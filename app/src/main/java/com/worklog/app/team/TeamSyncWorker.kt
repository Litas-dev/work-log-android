package com.worklog.app.team

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.worklog.app.WorkLogApplication
import com.worklog.app.notifications.TeamJobAlerts
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class TeamSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? WorkLogApplication ?: return Result.success()
        val repository = app.container.teamRepository
        return try {
            val session = repository.session.first()
            if (session != null) {
                val result = repository.sync()
                if (app.container.teamJobBridge.afterSync(result.members)) repository.sync()
                // No job alerts while the request still waits for the owner. An accepted member
                // has an active session after the sync and gets the alerts normally.
                val current = repository.session.first()
                if (current != null && !current.pending) {
                    val prefs = app.container.preferences.snapshot()
                    TeamJobAlerts.afterSync(
                        context = applicationContext,
                        session = current,
                        result = result,
                        jobs = app.container.database.workLogDao().getAllTeamJobs(current.teamId),
                        languageTag = prefs.languageTag,
                        hideDetails = prefs.appLock,
                    )
                }
            }
            Result.success()
        } catch (error: TeamException) {
            // A rejected membership clears the local session in sync(); stop the periodic work too.
            if (!repository.hasSession()) TeamSyncScheduler.apply(applicationContext, false)
            when (error.error) {
                TeamError.NETWORK, TeamError.SERVER -> Result.retry()
                else -> Result.success()
            }
        } catch (error: Exception) {
            Result.retry()
        }
    }
}

object TeamSyncScheduler {
    private const val UNIQUE_NAME = "team_sync"

    fun apply(context: Context, hasTeam: Boolean) {
        val workManager = WorkManager.getInstance(context)
        if (!hasTeam) {
            workManager.cancelUniqueWork(UNIQUE_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<TeamSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        workManager.enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }
}
