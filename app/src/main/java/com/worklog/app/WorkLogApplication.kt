package com.worklog.app

import android.app.Application
import com.worklog.app.notifications.InvoiceReminderScheduler
import com.worklog.app.team.TeamSyncScheduler
import com.worklog.app.update.UpdateScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class WorkLogApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        appScope.launch {
            runCatching {
                container.repository.initialize()
                val settings = container.repository.getSettingsOrDefault()
                UpdateScheduler.apply(this@WorkLogApplication, settings.autoCheckUpdates)
                val prefs = container.preferences.snapshot()
                InvoiceReminderScheduler.apply(this@WorkLogApplication, prefs.invoiceReminders)
                TeamSyncScheduler.apply(this@WorkLogApplication, container.teamRepository.hasSession())
            }
        }
    }
}
