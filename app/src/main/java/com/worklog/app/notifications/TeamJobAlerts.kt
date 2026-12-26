package com.worklog.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.worklog.app.MainActivity
import com.worklog.app.R
import com.worklog.app.data.database.TeamJobEntity
import com.worklog.app.localisation.localizedContext
import com.worklog.app.team.TeamJobDto
import com.worklog.app.team.TeamJobStatus
import com.worklog.app.team.TeamSession
import com.worklog.app.team.TeamSyncResult
import com.worklog.app.team.assignedList
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Small local settings for team notifications (reminder lead time). */
object TeamAlertPrefs {
    private const val NAME = "team_alerts"
    private const val KEY_REMINDER_MINUTES = "reminder_minutes"
    private const val KEY_REMINDER_NAMES = "reminder_names"

    val LEAD_CHOICES = listOf(15, 30, 60)

    fun reminderMinutes(context: Context): Int {
        val prefs = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_REMINDER_MINUTES, 30).takeIf { it in LEAD_CHOICES } ?: 30
    }

    fun setReminderMinutes(context: Context, minutes: Int) {
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_REMINDER_MINUTES, minutes)
            .apply()
    }

    fun reminderNames(context: Context): Set<String> =
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_REMINDER_NAMES, emptySet())
            .orEmpty()
            .toSet()

    fun setReminderNames(context: Context, names: Set<String>) {
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_REMINDER_NAMES, names)
            .apply()
    }
}

/** Local notifications for team jobs: new, changed, cancelled, and reminders before a job. */
object TeamJobNotifier {
    const val CHANNEL_JOBS = "team_jobs"
    const val CHANNEL_REMINDERS = "job_reminders"
    private const val TAG = "TeamJobNotifier"
    private const val BASE_ID = 40_000

    fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val channel = context.getSystemService(NotificationManager::class.java)?.getNotificationChannel(CHANNEL_JOBS)
        return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun notificationId(tag: String): Int = BASE_ID + (tag.hashCode() and 0x3FFF)

    private fun ensureChannel(context: Context, id: String, name: String, description: String) {
        val channel = NotificationChannel(id, name, NotificationManager.IMPORTANCE_DEFAULT).apply {
            this.description = description
        }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun contentIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun post(context: Context, channel: String, id: Int, title: String, text: String, hideDetails: Boolean, language: String) {
        if (!canNotify(context)) return
        val lc = localizedContext(context, language)
        ensureChannel(
            context,
            channel,
            lc.getString(if (channel == CHANNEL_REMINDERS) R.string.team_notify_channel_reminders else R.string.team_notify_channel_jobs),
            lc.getString(R.string.team_notify_channel_desc),
        )
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(if (hideDetails) lc.getString(R.string.team_notify_hidden_title) else title)
            .setContentText(if (hideDetails) lc.getString(R.string.team_notify_hidden_text) else text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (hideDetails) lc.getString(R.string.team_notify_hidden_text) else text))
            .setVisibility(if (hideDetails) NotificationCompat.VISIBILITY_PRIVATE else NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(contentIntent(context))
            .setAutoCancel(true)
            .setCategory(if (channel == CHANNEL_REMINDERS) NotificationCompat.CATEGORY_REMINDER else NotificationCompat.CATEGORY_EVENT)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (error: SecurityException) {
            Log.w(TAG, "Notification permission is missing", error)
        }
    }

    fun showJobChange(context: Context, language: String, kind: String, job: TeamJobDto, hideDetails: Boolean) {
        val lc = localizedContext(context, language)
        val whenText = TeamJobTime.text(lc, job.workDate, job.startMinute)
        val where = listOf(whenText, job.address).filter { it.isNotBlank() }.joinToString(" · ")
        val title = when (kind) {
            "new" -> lc.getString(R.string.team_notify_new_title, job.title)
            "cancelled" -> lc.getString(R.string.team_notify_cancelled_title, job.title)
            else -> lc.getString(R.string.team_notify_changed_title, job.title)
        }
        post(context, CHANNEL_JOBS, notificationId("job_${job.id}_$kind"), title, where, hideDetails, language)
    }

    fun showReminder(context: Context, language: String, jobTitle: String, timeText: String, address: String, hideDetails: Boolean) {
        val lc = localizedContext(context, language)
        val title = lc.getString(R.string.team_reminder_title, timeText)
        val text = if (address.isBlank()) jobTitle else lc.getString(R.string.team_reminder_text, jobTitle, address)
        post(context, CHANNEL_REMINDERS, notificationId("rem_$jobTitle$timeText"), title, text, hideDetails, language)
    }
}

/** Small shared time formatting for notifications (no Compose here). */
object TeamJobTime {
    fun text(lc: Context, workDate: Long, startMinute: Int): String {
        val date = com.worklog.app.localisation.formatDate(
            workDate,
            com.worklog.app.domain.model.DateFormatOption.SYSTEM,
            lc.resources.configuration.locales[0],
        )
        if (startMinute < 0) return date
        return "$date ${clock(startMinute)}"
    }

    fun clock(minute: Int): String = "%02d:%02d".format(minute / 60, minute % 60)
}

/**
 * One-time reminder before a job. Scheduled at start minus the lead time (15/30/60 min).
 * WorkManager runs it offline. Without push, a job changed while the phone is offline is
 * only seen at the next sync.
 */
class JobReminderWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val title = inputData.getString(KEY_TITLE).orEmpty()
        if (title.isBlank()) return Result.success()
        val language = inputData.getString(KEY_LANGUAGE) ?: "en"
        val hideDetails = inputData.getBoolean(KEY_HIDE, false)
        TeamJobNotifier.showReminder(
            applicationContext,
            language,
            title,
            inputData.getString(KEY_TIME).orEmpty(),
            inputData.getString(KEY_ADDRESS).orEmpty(),
            hideDetails,
        )
        return Result.success()
    }

    companion object {
        const val KEY_TITLE = "title"
        const val KEY_TIME = "time"
        const val KEY_ADDRESS = "address"
        const val KEY_LANGUAGE = "language"
        const val KEY_HIDE = "hide"
    }
}

object TeamReminderScheduler {
    private const val PREFIX = "job_reminder_"

    /**
     * Schedules a reminder for every upcoming assigned job of this worker and cancels
     * reminders that are no longer needed (job removed, cancelled, started, or time passed).
     */
    fun apply(
        context: Context,
        teamId: String,
        memberId: String,
        languageTag: String,
        hideDetails: Boolean,
        jobs: List<TeamJobEntity>,
    ) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        val leadMinutes = TeamAlertPrefs.reminderMinutes(context)
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val wanted = linkedSetOf<String>()
        for (job in jobs) {
            if (job.teamId != teamId || job.deleted) continue
            if (memberId !in job.assignedList()) continue
            if (job.status != TeamJobStatus.PLANNED && job.status != TeamJobStatus.STARTED) continue
            if (job.startMinute < 0) continue
            val start = LocalDate.ofEpochDay(job.workDate).atStartOfDay(zone)
                .plusMinutes(job.startMinute.toLong())
                .toInstant()
                .toEpochMilli()
            val triggerAt = start - leadMinutes * 60_000L
            val delay = triggerAt - now
            if (delay <= 0L) continue
            val name = "$PREFIX${job.id}_${job.workDate}_${job.startMinute}"
            wanted += name
            val data = Data.Builder()
                .putString(JobReminderWorker.KEY_TITLE, job.title)
                .putString(JobReminderWorker.KEY_TIME, TeamJobTime.clock(job.startMinute))
                .putString(JobReminderWorker.KEY_ADDRESS, job.address)
                .putString(JobReminderWorker.KEY_LANGUAGE, languageTag)
                .putBoolean(JobReminderWorker.KEY_HIDE, hideDetails)
                .build()
            val request = OneTimeWorkRequestBuilder<JobReminderWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(data)
                .build()
            workManager.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, request)
        }
        val previous = TeamAlertPrefs.reminderNames(context)
        for (old in previous - wanted) {
            workManager.cancelUniqueWork(old)
        }
        if (previous != wanted) TeamAlertPrefs.setReminderNames(context, wanted)
    }
}

/** Called after every team sync (foreground and background) to raise job alerts. */
object TeamJobAlerts {
    fun afterSync(
        context: Context,
        session: TeamSession,
        result: TeamSyncResult,
        jobs: List<TeamJobEntity>,
        languageTag: String,
        hideDetails: Boolean,
    ) {
        if (session.isOwner) return
        TeamReminderScheduler.apply(context, session.teamId, session.memberId, languageTag, hideDetails, jobs)
        if (!TeamJobNotifier.canNotify(context)) return
        for (job in result.newJobs) TeamJobNotifier.showJobChange(context, languageTag, "new", job, hideDetails)
        for (job in result.changedJobs) {
            val kind = if (job.status == TeamJobStatus.CANCELLED) "cancelled" else "changed"
            TeamJobNotifier.showJobChange(context, languageTag, kind, job, hideDetails)
        }
        for (job in result.cancelledJobs) TeamJobNotifier.showJobChange(context, languageTag, "cancelled", job, hideDetails)
    }
}
