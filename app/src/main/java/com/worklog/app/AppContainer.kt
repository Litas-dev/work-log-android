package com.worklog.app

import android.content.Context
import com.worklog.app.backup.BackupService
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.data.repository.PreferencesRepository
import com.worklog.app.data.repository.WorkLogRepository
import com.worklog.app.pdf.EarningsReportPdfGenerator
import com.worklog.app.pdf.InvoicePdfGenerator
import com.worklog.app.team.PreferencesTeamSessionStore
import com.worklog.app.team.TeamBackends
import com.worklog.app.team.TeamJobBridge
import com.worklog.app.team.TeamRepository
import com.worklog.app.team.firebaseClientHeaders
import com.worklog.app.update.UpdateCacheStore
import com.worklog.app.update.UpdateManager

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    init {
        TeamBackends.clientHeaders = firebaseClientHeaders(appContext)
    }

    val database: WorkLogDatabase = WorkLogDatabase.create(appContext)
    val photosDir: java.io.File = java.io.File(appContext.filesDir, "job_photos").apply { mkdirs() }
    val repository: WorkLogRepository = WorkLogRepository(database).also { it.photosDir = photosDir }
    val preferences: PreferencesRepository = PreferencesRepository(appContext)
    val backupService: BackupService = BackupService(database, preferences)
    val invoicePdfGenerator: InvoicePdfGenerator = InvoicePdfGenerator(appContext)
    val reportPdfGenerator: EarningsReportPdfGenerator = EarningsReportPdfGenerator(appContext)
    val updateManager: UpdateManager = UpdateManager(appContext)
    val updateCache: UpdateCacheStore = UpdateCacheStore(appContext)
    val teamRepository: TeamRepository = TeamRepository(
        database = database,
        store = PreferencesTeamSessionStore(preferences),
        projectId = BuildConfig.FIREBASE_PROJECT_ID,
        apiKey = BuildConfig.FIREBASE_API_KEY,
    )
    val teamJobBridge: TeamJobBridge = TeamJobBridge(database, teamRepository)
}
