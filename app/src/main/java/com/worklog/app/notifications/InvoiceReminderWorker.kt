package com.worklog.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.worklog.app.MainActivity
import com.worklog.app.R
import com.worklog.app.WorkLogApplication
import com.worklog.app.data.repository.InvoicePaymentReminder
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.localisation.formatDate
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.localeFor
import com.worklog.app.localisation.localizedContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Local invoice payment reminders. A daily WorkManager job checks unpaid, issued invoices.
 * Overdue invoices and invoices due within three days produce one notification each.
 * Nothing leaves the device.
 */
class InvoiceReminderWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as? WorkLogApplication ?: return@withContext Result.success()
        try {
            val prefs = app.container.preferences.snapshot()
            if (!prefs.invoiceReminders) {
                InvoiceReminderNotifier.cancelReminders(applicationContext)
                return@withContext Result.success()
            }
            if (!InvoiceReminderNotifier.canNotify(applicationContext)) return@withContext Result.success()
            val reminders = app.container.repository
                .invoicesNeedingPaymentReminder(LocalDate.now().toEpochDay())
            InvoiceReminderNotifier.show(applicationContext, prefs.languageTag, reminders, hideDetails = prefs.appLock)
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Invoice reminder check failed", error)
            Result.success()
        }
    }

    companion object {
        private const val TAG = "InvoiceReminderWorker"
    }
}

object InvoiceReminderScheduler {
    const val PERIODIC_WORK_NAME = "work_log_invoice_reminders_periodic"
    const val ONE_TIME_WORK_NAME = "work_log_invoice_reminders_one_time"
    const val WORK_TAG = "work_log_invoice_reminders"

    /** Enables or cancels the daily reminder job, depending on the setting. */
    fun apply(context: Context, enabled: Boolean) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
            workManager.cancelUniqueWork(ONE_TIME_WORK_NAME)
            InvoiceReminderNotifier.cancelReminders(context)
            return
        }
        val request = PeriodicWorkRequestBuilder<InvoiceReminderWorker>(24, TimeUnit.HOURS)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
            .addTag(WORK_TAG)
            .build()
        workManager.enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Queues one immediate check, for example when the user turns reminders on. */
    fun runOneTimeCheck(context: Context) {
        val request = OneTimeWorkRequestBuilder<InvoiceReminderWorker>()
            .addTag(WORK_TAG)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(ONE_TIME_WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }
}

object InvoiceReminderNotifier {
    const val CHANNEL_ID = "invoice_reminders"
    private const val NOTIFICATION_ID_BASE = 20_000
    private const val NOTIFICATION_ID_RANGE = 1_000_000L
    private const val TAG = "InvoiceReminderNotifier"

    /** True when the app may show notifications and the reminder channel is not blocked. */
    fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val channel = context.getSystemService(NotificationManager::class.java)
            ?.getNotificationChannel(CHANNEL_ID)
        return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun notificationSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

    fun notificationId(invoiceId: Long): Int =
        NOTIFICATION_ID_BASE + (invoiceId % NOTIFICATION_ID_RANGE).toInt()

    /** Cancels only this app's reminder notifications. Other channels are not touched. */
    fun cancelReminders(context: Context) {
        val manager = NotificationManagerCompat.from(context)
        manager.activeNotifications
            .filter { it.notification.channelId == CHANNEL_ID }
            .forEach { manager.cancel(it.id) }
    }

    /** When [hideDetails] is true (app lock on), the notification does not show the client or the amount. */
    fun show(context: Context, languageTag: String, reminders: List<InvoicePaymentReminder>, hideDetails: Boolean = false) {
        val manager = NotificationManagerCompat.from(context)
        val shownIds = reminders.map { notificationId(it.invoice.id) }.toSet()
        manager.activeNotifications
            .filter { it.notification.channelId == CHANNEL_ID && it.id !in shownIds }
            .forEach { manager.cancel(it.id) }
        if (reminders.isEmpty()) return

        val lc = localizedContext(context, languageTag)
        ensureChannel(context, lc)
        val locale = localeFor(languageTag)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_OPEN_INVOICES, true)
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        reminders.forEach { reminder ->
            val invoice = reminder.invoice
            val amount = formatMoney(reminder.balanceMinor, invoice.currency, locale)
            val client = invoice.clientName.ifBlank { invoice.clientCompanyName }
            val dueDate = formatDate(invoice.dueDate, DateFormatOption.SYSTEM, locale)
            val text = if (hideDetails) {
                lc.getString(R.string.invoice_reminder_hidden_text)
            } else {
                when {
                    reminder.daysUntilDue < 0 -> lc.getString(R.string.invoice_reminder_overdue, dueDate, amount, client)
                    reminder.daysUntilDue == 0L -> lc.getString(R.string.invoice_reminder_due_today, amount, client)
                    else -> lc.getString(R.string.invoice_reminder_due_soon, dueDate, amount, client)
                }
            }
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(
                    if (hideDetails) lc.getString(R.string.invoice_reminder_hidden_title)
                    else lc.getString(R.string.invoice_reminder_title, invoice.invoiceNumber),
                )
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setVisibility(if (hideDetails) NotificationCompat.VISIBILITY_PRIVATE else NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .build()
            try {
                manager.notify(notificationId(invoice.id), notification)
            } catch (error: SecurityException) {
                Log.w(TAG, "Notification permission is missing", error)
                return
            }
        }
    }

    // minSdk is 26, so NotificationChannel is always available.
    private fun ensureChannel(context: Context, lc: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            lc.getString(R.string.invoice_reminder_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = lc.getString(R.string.invoice_reminder_channel_desc)
        }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }
}
