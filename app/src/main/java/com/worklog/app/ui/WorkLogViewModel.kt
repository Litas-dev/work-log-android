package com.worklog.app.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.worklog.app.BuildConfig
import com.worklog.app.MainActivity
import com.worklog.app.WorkLogApplication
import com.worklog.app.backup.CsvExporter
import com.worklog.app.backup.RestoredBackup
import com.worklog.app.data.database.BusinessSettingsEntity
import com.worklog.app.data.database.ClientEntity
import com.worklog.app.data.database.JobPhotoEntity
import com.worklog.app.data.database.JobSeriesEntity
import com.worklog.app.data.database.PaymentEntity
import com.worklog.app.data.database.WorkerEntity
import com.worklog.app.data.repository.AppPreferences
import com.worklog.app.data.repository.ClientInput
import com.worklog.app.data.repository.ClientInvoiceInput
import com.worklog.app.data.repository.InvoicePaymentInput
import com.worklog.app.data.repository.DemoDataLoadResult
import com.worklog.app.data.repository.DemoDataRemoval
import com.worklog.app.data.repository.DemoDataService
import com.worklog.app.data.repository.InvoiceEditInput
import com.worklog.app.data.repository.InvoiceInput
import com.worklog.app.data.repository.JobInput
import com.worklog.app.data.repository.PaymentInput
import com.worklog.app.data.repository.WorkerInput
import com.worklog.app.domain.calculator.FinancialCalculator
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.AppException
import com.worklog.app.domain.model.AppLanguage
import com.worklog.app.domain.model.DateRange
import com.worklog.app.domain.model.DateRangeFilter
import com.worklog.app.domain.model.EarningsReport
import com.worklog.app.domain.model.InvoiceBaseStatus
import com.worklog.app.domain.model.InvoiceItem
import com.worklog.app.domain.model.JobItem
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.PeriodPreset
import com.worklog.app.domain.model.toAppError
import com.worklog.app.domain.usecase.BuildEarningsReportUseCase
import com.worklog.app.domain.usecase.NextStep
import com.worklog.app.domain.usecase.NextSteps
import com.worklog.app.notifications.InvoiceReminderScheduler
import com.worklog.app.notifications.TeamAlertPrefs
import com.worklog.app.notifications.TeamJobAlerts
import com.worklog.app.team.TeamError
import com.worklog.app.team.TeamException
import com.worklog.app.team.TeamJobDetails
import com.worklog.app.team.TeamJobItem
import com.worklog.app.team.TeamJobStatus
import com.worklog.app.data.database.TeamDayOffEntity
import com.worklog.app.data.database.TeamPaymentEntity
import com.worklog.app.team.TeamMemberDto
import com.worklog.app.team.TeamPaymentMethod
import com.worklog.app.team.TeamSession
import com.worklog.app.team.TeamSyncScheduler
import com.worklog.app.team.TeamWorkTimer
import com.worklog.app.update.CachedUpdate
import com.worklog.app.update.ReleaseInfo
import com.worklog.app.update.ReleaseSelector
import com.worklog.app.update.UpdateScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.Locale

data class PaymentWithJob(val payment: PaymentEntity, val job: JobItem?)

data class DashboardData(
    val range: DateRange,
    val loaded: Boolean = false,
    val currency: String,
    val jobsCount: Int = 0,
    val totalJobValueMinor: Long = 0,
    val myEarningsMinor: Long = 0,
    val colleagueEarningsMinor: Long = 0,
    val receivedMinor: Long = 0,
    val outstandingMinor: Long = 0,
    val unpaidInvoicesCount: Int = 0,
    /** Everything clients still owe, for all dates. */
    val totalOwedMinor: Long = 0,
    val unpaidJobsCount: Int = 0,
    val nextSteps: List<NextStep> = emptyList(),
    val recentJobs: List<JobItem> = emptyList(),
    val recentPayments: List<PaymentWithJob> = emptyList(),
)

enum class UpdatePhase { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, READY_TO_INSTALL, INSTALLER_OPENED, ERROR }

data class UpdateUiState(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val currentVersionName: String = BuildConfig.VERSION_NAME,
    val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    val latestRelease: ReleaseInfo? = null,
    val isUpdateAvailable: Boolean = false,
    val progress: Float = 0f,
    val error: AppError? = null,
    val checkedAt: Long? = null,
    val canInstallPackages: Boolean = false,
)

class WorkLogViewModel(application: Application) : AndroidViewModel(application) {
    private val app: WorkLogApplication = application as WorkLogApplication
    private val container = app.container
    private val repo = container.repository
    private val prefsRepo = container.preferences
    private val teamRepo = container.teamRepository
    private val teamBridge = container.teamJobBridge
    private val demoDataService = DemoDataService(repo)

    private val _initialized = MutableStateFlow(false)
    val initialized: StateFlow<Boolean> = _initialized

    val preferences: StateFlow<AppPreferences?> = prefsRepo.preferences
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val demoDataLoaded: StateFlow<Boolean> = prefsRepo.demoRecordKeys
        .map { it.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _openBusinessDetailsRequest = MutableStateFlow(false)
    /** Settings scrolls to the business details once when this is true. */
    val openBusinessDetailsRequest: StateFlow<Boolean> = _openBusinessDetailsRequest

    fun requestBusinessDetails() {
        _openBusinessDetailsRequest.value = true
    }

    fun consumeBusinessDetailsRequest() {
        _openBusinessDetailsRequest.value = false
    }

    private val _openInvoicesRequest = MutableStateFlow(false)
    val openInvoicesRequest: StateFlow<Boolean> = _openInvoicesRequest

    // ---------------------------------------------------------------------
    // Team sharing state (separate from private jobs, payments and invoices)
    // ---------------------------------------------------------------------

    val teamSession: StateFlow<TeamSession?> = teamRepo.session
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Email of a signed-in account without a team; the Team start screen offers account deletion. */
    val teamlessAccountEmail: StateFlow<String?> = teamRepo.teamlessEmail

    private val _teamMembers = MutableStateFlow<List<TeamMemberDto>>(emptyList())
    val teamMembers: StateFlow<List<TeamMemberDto>> = _teamMembers

    private val _teamSyncing = MutableStateFlow(false)
    val teamSyncing: StateFlow<Boolean> = _teamSyncing

    private val _teamSyncError = MutableStateFlow<TeamError?>(null)
    val teamSyncError: StateFlow<TeamError?> = _teamSyncError

    @OptIn(ExperimentalCoroutinesApi::class)
    val teamJobs: StateFlow<List<TeamJobItem>> = teamRepo.session
        .flatMapLatest { session ->
            if (session == null) {
                flowOf(emptyList())
            } else {
                combine(teamRepo.observeJobs(session.teamId), teamRepo.observeEntries(session.teamId)) { jobs, entries ->
                    val entriesByJob = entries.groupBy { it.jobId }
                    jobs.map { job ->
                        TeamJobItem(
                            job = job,
                            entries = entriesByJob[job.id].orEmpty().sortedWith(
                                compareByDescending<com.worklog.app.data.database.TeamWorkEntryEntity> { it.workDate }
                                    .thenByDescending { it.updatedAt },
                            ),
                        )
                    }.sortedWith(
                        compareByDescending<TeamJobItem> { it.job.workDate }.thenByDescending { it.job.updatedAt },
                    )
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val teamPayments: StateFlow<List<TeamPaymentEntity>> = teamRepo.session
        .flatMapLatest { session ->
            if (session == null) flowOf(emptyList()) else teamRepo.observePayments(session.teamId)
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val teamDaysOff: StateFlow<List<TeamDayOffEntity>> = teamRepo.session
        .flatMapLatest { session ->
            if (session == null) flowOf(emptyList()) else teamRepo.observeDaysOff(session.teamId)
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val settings: StateFlow<BusinessSettingsEntity> = repo.observeSettings()
        .stateIn(viewModelScope, SharingStarted.Eagerly, BusinessSettingsEntity())

    val clients: StateFlow<List<ClientEntity>> = repo.observeClients()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val workers: StateFlow<List<WorkerEntity>> = repo.observeWorkers()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Null until the database has answered, so Home does not show "No jobs yet" while it loads. */
    private val loadedJobs: StateFlow<List<JobItem>?> = repo.observeJobItems()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val jobs: StateFlow<List<JobItem>> = loadedJobs
        .map { it.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val payments: StateFlow<List<PaymentEntity>> = repo.observePayments()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val invoices: StateFlow<List<InvoiceItem>> = repo.observeInvoiceItems()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val dashboardFilter = MutableStateFlow(DateRangeFilter(PeriodPreset.THIS_MONTH))

    val dashboard: StateFlow<DashboardData> =
        combine(loadedJobs, payments, invoices, dashboardFilter, settings) { jobItems, paymentRows, invoiceRows, filter, appSettings ->
            buildDashboard(jobItems.orEmpty(), paymentRows, invoiceRows, filter, appSettings).copy(loaded = jobItems != null)
        }.stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            DashboardData(
                range = DateRangeFilter(PeriodPreset.THIS_MONTH).resolve(),
                currency = "GBP",
            ),
        )

    val earningsFilter = MutableStateFlow(DateRangeFilter(PeriodPreset.THIS_MONTH))

    val earningsReport: StateFlow<EarningsReport> =
        combine(jobs, earningsFilter, settings) { jobItems, filter, appSettings ->
            BuildEarningsReportUseCase.build(
                filter.resolve(),
                jobItems,
                appSettings.currency,
                mileageRateMinor = appSettings.mileageRateMinor,
                distanceUnit = appSettings.distanceUnit,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            BuildEarningsReportUseCase.build(
                DateRangeFilter(PeriodPreset.THIS_MONTH).resolve(),
                emptyList(),
                "GBP",
            ),
        )

    private val _updateState = MutableStateFlow(
        UpdateUiState(canInstallPackages = container.updateManager.canInstallPackages()),
    )
    val updateState: StateFlow<UpdateUiState> = _updateState

    init {
        viewModelScope.launch {
            runCatching { repo.initialize() }
            // Makes the next planned visits of repeating jobs (up to two weeks ahead).
            runCatching { repo.ensureRepeats() }
            _initialized.value = true
            // The owner sees new members and finished jobs without opening the Team tab.
            launch { syncTeam(silent = true) }
            if (BuildConfig.SELF_UPDATE_SUPPORTED) {
                val current = repo.getSettingsOrDefault()
                UpdateScheduler.apply(app, current.autoCheckUpdates)
                if (current.autoCheckUpdates) checkForUpdates(userInitiated = false)
            }
        }
        if (BuildConfig.SELF_UPDATE_SUPPORTED) {
            viewModelScope.launch {
                container.updateCache.cached.collect { cached ->
                    if (cached != null) applyCachedUpdate(cached)
                }
            }
        }
    }

    private fun buildDashboard(
        jobItems: List<JobItem>,
        paymentRows: List<PaymentEntity>,
        invoiceRows: List<InvoiceItem>,
        filter: DateRangeFilter,
        appSettings: BusinessSettingsEntity,
    ): DashboardData {
        val currency = appSettings.currency
        val unpaidJobs = jobItems.filter {
            it.job.status == JobStatus.COMPLETED.name && it.job.currency == currency && it.paymentSummary.outstandingMinor > 0
        }
        val range = filter.resolve()
        val completedInRange = jobItems.filter { it.job.status == JobStatus.COMPLETED.name && it.job.jobDate in range }
        val jobsById = jobItems.associateBy { it.job.id }
        val received = paymentRows
            .filter { it.date in range && jobsById[it.jobId]?.job?.status == JobStatus.COMPLETED.name }
            .sumOf { it.amountMinor }
        val unpaidInvoices = invoiceRows.count { row ->
            row.invoice.baseStatus != InvoiceBaseStatus.DRAFT.name &&
                row.invoice.invoiceDate in range &&
                row.financials.balanceMinor > 0
        }
        val recentPayments = paymentRows
            .sortedWith(compareByDescending<PaymentEntity> { it.date }.thenByDescending { it.id })
            .take(5)
            .map { PaymentWithJob(it, jobsById[it.jobId]) }
        return DashboardData(
            range = range,
            currency = currency,
            jobsCount = completedInRange.size,
            totalJobValueMinor = completedInRange.sumOf { it.job.totalMinor },
            myEarningsMinor = completedInRange.flatMap { it.workers }.filter { it.isOwner }.sumOf { it.earningsMinor },
            colleagueEarningsMinor = completedInRange.flatMap { it.workers }.filterNot { it.isOwner }.sumOf { it.earningsMinor },
            receivedMinor = received,
            outstandingMinor = completedInRange.sumOf { it.paymentSummary.outstandingMinor },
            unpaidInvoicesCount = unpaidInvoices,
            totalOwedMinor = unpaidJobs.sumOf { it.paymentSummary.outstandingMinor },
            unpaidJobsCount = unpaidJobs.size,
            nextSteps = NextSteps.build(jobItems, invoiceRows, appSettings.businessName, LocalDate.now().toEpochDay()),
            recentJobs = jobItems.sortedWith(compareByDescending<JobItem> { it.job.jobDate }.thenByDescending { it.job.id }).take(5),
            recentPayments = recentPayments,
        )
    }

    // ---------------------------------------------------------------------
    // Preferences and onboarding
    // ---------------------------------------------------------------------

    fun completeOnboarding(languageTag: String) {
        viewModelScope.launch { prefsRepo.completeOnboarding(languageTag) }
    }

    fun setLanguage(languageTag: String) {
        viewModelScope.launch { prefsRepo.setLanguage(languageTag) }
    }

    fun setTheme(themeKey: String) {
        viewModelScope.launch { prefsRepo.setTheme(themeKey) }
    }

    fun setAppLock(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setAppLock(enabled) }
    }

    fun setJobsView(view: String) {
        viewModelScope.launch { prefsRepo.setJobsView(view) }
    }

    fun setInvoiceReminders(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setInvoiceReminders(enabled)
            InvoiceReminderScheduler.apply(app, enabled)
            if (enabled) InvoiceReminderScheduler.runOneTimeCheck(app)
        }
    }

    /** Opens the Invoices tab when the user taps an invoice reminder notification. */
    fun handleNotificationIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(MainActivity.EXTRA_OPEN_INVOICES, false) == true) {
            intent.removeExtra(MainActivity.EXTRA_OPEN_INVOICES)
            _openInvoicesRequest.value = true
        }
    }

    fun consumeOpenInvoicesRequest() {
        _openInvoicesRequest.value = false
    }

    // ---------------------------------------------------------------------
    // Team sharing actions
    // ---------------------------------------------------------------------

    private suspend fun <T> teamResult(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (error: CancellationException) {
        throw error
    } catch (error: TeamException) {
        Result.failure(error)
    } catch (error: Exception) {
        Result.failure(TeamException(TeamError.NETWORK, error))
    }

    private suspend fun syncTeamInternal(silent: Boolean = false) {
        if (!silent) _teamSyncing.value = true
        try {
            val result = teamRepo.sync()
            _teamMembers.value = result.members
            _teamSyncError.value = null
            if (teamBridge.afterSync(result.members)) teamRepo.sync()
            val session = teamRepo.session.first()
            if (session != null && !session.pending) {
                val prefs = preferences.value
                TeamJobAlerts.afterSync(
                    context = app,
                    session = session,
                    result = result,
                    jobs = container.database.workLogDao().getAllTeamJobs(session.teamId),
                    languageTag = prefs?.languageTag ?: AppLanguage.ENGLISH.tag,
                    hideDetails = prefs?.appLock ?: false,
                )
            }
        } catch (error: TeamException) {
            _teamSyncError.value = error.error
            if (error.error == TeamError.UNAUTHORIZED || error.error == TeamError.REQUEST_DECLINED) {
                _teamMembers.value = emptyList()
            }
        } finally {
            if (!silent) _teamSyncing.value = false
        }
    }

    suspend fun syncTeam(silent: Boolean = false) {
        if (teamRepo.hasSession()) syncTeamInternal(silent)
    }

    suspend fun createTeam(teamName: String, ownerName: String): Result<TeamSession> = teamResult {
        val session = teamRepo.createTeam(teamName, ownerName)
        TeamSyncScheduler.apply(app, true)
        _teamMembers.value = listOf(TeamMemberDto(session.memberId, session.memberName, session.role))
        _teamSyncError.value = null
        session
    }

    suspend fun joinTeam(inviteCode: String, memberName: String): Result<TeamSession> = teamResult {
        _teamSyncError.value = null
        val session = teamRepo.joinTeam(inviteCode, memberName)
        TeamSyncScheduler.apply(app, true)
        _teamMembers.value = if (session.pending) emptyList() else listOf(TeamMemberDto(session.memberId, session.memberName, session.role))
        session
    }

    suspend fun leaveTeam(): Result<Unit> = teamResult {
        teamRepo.leaveTeam()
        TeamWorkTimer.clearAll(app)
        TeamSyncScheduler.apply(app, false)
        _teamMembers.value = emptyList()
        _teamSyncError.value = null
    }

    /** Owner deletes the team and all team data on the server. Private data stays on this phone. */
    suspend fun deleteTeam(): Result<Unit> = teamResult {
        teamRepo.deleteTeam()
        TeamWorkTimer.clearAll(app)
        TeamSyncScheduler.apply(app, false)
        _teamMembers.value = emptyList()
        _teamSyncError.value = null
    }

    /**
     * Deletes the Firebase account: an owner's team and all team data, or a worker's own
     * membership and join request, plus the account pointer and the sign-in. Private data stays
     * on this phone. A linked email account must send its password.
     */
    suspend fun deleteTeamAccount(password: String? = null): Result<Unit> = teamResult {
        teamRepo.deleteAccount(password)
        TeamWorkTimer.clearAll(app)
        TeamSyncScheduler.apply(app, false)
        _teamMembers.value = emptyList()
        _teamSyncError.value = null
    }

    suspend fun rotateTeamInvite(): Result<String> = teamResult { teamRepo.rotateInvite() }

    suspend fun removeTeamMember(memberId: String): Result<Unit> = teamResult {
        teamRepo.removeMember(memberId)
        syncTeamInternal()
    }

    /** Owner accepts a join request. */
    suspend fun acceptTeamMember(memberId: String): Result<Unit> = teamResult {
        teamRepo.acceptMember(memberId)
        syncTeamInternal()
    }

    /** Owner declines a join request. */
    suspend fun declineTeamMember(memberId: String): Result<Unit> = teamResult {
        teamRepo.declineMember(memberId)
        syncTeamInternal()
    }

    suspend fun saveTeamJob(
        jobId: String?,
        title: String,
        description: String,
        address: String,
        workDate: Long,
        currency: String,
        assignedUids: List<String> = emptyList(),
        startMinute: Int = -1,
        endMinute: Int = -1,
        contactName: String = "",
        contactPhone: String = "",
        amountToCollectMinor: Long = 0,
        status: String = TeamJobStatus.PLANNED,
    ): Result<String> = teamResult {
        val id = teamRepo.saveJob(
            jobId, title, description, address, workDate, currency,
            assignedUids, startMinute, endMinute, contactName, contactPhone, amountToCollectMinor, status,
        )
        viewModelScope.launch { syncTeamInternal() }
        id
    }

    /** Worker marks a day when they cannot work (offline first; syncs at once when possible). */
    suspend fun markTeamDayOff(workDate: Long): Result<Unit> = teamResult {
        teamRepo.markDayOff(workDate)
        viewModelScope.launch { syncTeamInternal() }
    }

    /** Worker removes a day off, for example when plans change. */
    suspend fun unmarkTeamDayOff(workDate: Long): Result<Unit> = teamResult {
        teamRepo.unmarkDayOff(workDate)
        viewModelScope.launch { syncTeamInternal() }
    }

    /** Worker starts an assigned job (offline first; syncs at once when possible). */
    suspend fun startTeamJob(jobId: String): Result<Unit> = teamResult {
        teamRepo.startJob(jobId)
        TeamWorkTimer.start(app, jobId)
        viewModelScope.launch { syncTeamInternal() }
    }

    /** Worker finishes a job and saves the hours and the collected money together. */
    suspend fun completeTeamJob(
        jobId: String,
        workDate: Long,
        minutes: Int,
        paymentMinor: Long,
        method: String,
    ): Result<Unit> = teamResult {
        teamRepo.completeJob(jobId, workDate, minutes, paymentMinor, method)
        TeamWorkTimer.clear(app, jobId)
        viewModelScope.launch { syncTeamInternal() }
    }

    /** When this phone started the job, or 0. */
    fun teamJobStartedAt(jobId: String): Long = TeamWorkTimer.startedAt(app, jobId)

    fun teamReminderMinutes(): Int = TeamAlertPrefs.reminderMinutes(app)

    fun setTeamReminderMinutes(minutes: Int) = TeamAlertPrefs.setReminderMinutes(app, minutes)

    suspend fun deleteTeamJob(jobId: String): Result<Unit> = teamResult {
        teamRepo.deleteJob(jobId)
        viewModelScope.launch { syncTeamInternal() }
    }

    suspend fun saveTeamEntry(
        entryId: String?,
        jobId: String,
        workDate: Long,
        minutes: Int,
        expenseMinor: Long,
        note: String,
    ): Result<String> = teamResult {
        val id = teamRepo.saveEntry(entryId, jobId, workDate, minutes, expenseMinor, note)
        viewModelScope.launch { syncTeamInternal() }
        id
    }

    suspend fun deleteTeamEntry(entryId: String): Result<Unit> = teamResult {
        teamRepo.deleteEntry(entryId)
        viewModelScope.launch { syncTeamInternal() }
    }

    /** Links an email and password to the current team account (same user id). */
    suspend fun linkTeamEmail(email: String, password: String): Result<String> = teamResult {
        teamRepo.linkEmail(email, password)
    }

    /** Sends an email with a link to set a new password. */
    suspend fun sendTeamPasswordReset(email: String): Result<Unit> = teamResult { teamRepo.sendPasswordReset(email) }

    /** Signs in with email and password on a new phone and restores the team session. */
    suspend fun signInTeamEmail(email: String, password: String): Result<TeamSession> = teamResult {
        val session = teamRepo.signInWithEmail(email, password)
        TeamSyncScheduler.apply(app, true)
        _teamMembers.value = if (session.pending) emptyList() else listOf(TeamMemberDto(session.memberId, session.memberName, session.role))
        _teamSyncError.value = null
        session
    }

    /** Worker records money collected for a job (offline first; write-once). */
    suspend fun recordTeamPayment(
        jobId: String,
        amountMinor: Long,
        method: String = TeamPaymentMethod.CASH,
        note: String = "",
    ): Result<String> = teamResult {
        val id = teamRepo.recordPayment(jobId, amountMinor, method, note)
        viewModelScope.launch { syncTeamInternal() }
        id
    }

    /** Worker corrects an earlier payment with a negative record. */
    suspend fun correctTeamPayment(originalId: String, amountMinor: Long, note: String = ""): Result<String> = teamResult {
        val id = teamRepo.correctPayment(originalId, amountMinor, note)
        viewModelScope.launch { syncTeamInternal() }
        id
    }

    /** Owner marks a payment as cash handed over. */
    suspend fun markTeamPaymentHandedOver(paymentId: String): Result<Unit> = teamResult {
        teamRepo.markPaymentHandedOver(paymentId)
    }

    /** Owner links a team payment to a private payment record (local only). */
    suspend fun linkTeamPaymentToPrivate(paymentId: String, privatePaymentId: Long?): Result<Unit> = teamResult {
        teamRepo.linkPaymentToPrivate(paymentId, privatePaymentId)
    }

    /** Local team changes not yet on the server (for the leave warning). */
    suspend fun teamUnsyncedCount(): Int = teamRepo.unsyncedCount()

    // ---------------------------------------------------------------------
    // Small result wrapper: AppException becomes a typed failure, never a crash.
    // ---------------------------------------------------------------------

    private suspend fun <T> result(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (error: CancellationException) {
        throw error
    } catch (error: AppException) {
        Result.failure(error)
    } catch (error: Exception) {
        Result.failure(AppException(AppError.UNKNOWN, error))
    }

    // ---------------------------------------------------------------------
    // Clients, workers, jobs, payments, invoices
    // ---------------------------------------------------------------------

    suspend fun saveClient(input: ClientInput, clientId: Long?): Result<Long> = result { repo.saveClient(input, clientId) }
    suspend fun setClientArchived(clientId: Long, archived: Boolean): Result<Unit> = result { repo.setClientArchived(clientId, archived) }
    suspend fun deleteClient(clientId: Long): Result<Unit> = result { repo.deleteClient(clientId) }

    suspend fun saveWorker(input: WorkerInput, workerId: Long?): Result<Long> = result { repo.saveWorker(input, workerId) }
    suspend fun setWorkerArchived(workerId: Long, archived: Boolean): Result<Unit> = result { repo.setWorkerArchived(workerId, archived) }
    suspend fun deleteWorker(workerId: Long): Result<Unit> = result { repo.deleteWorker(workerId) }

    /**
     * Changes the owner's own jobs and keeps the shared copies for the workers equal. A problem
     * with the team never blocks the owner's own work; the next sync tries again.
     */
    private suspend fun <T> jobChange(details: TeamJobDetails? = null, publishId: (T) -> Long? = { null }, block: suspend () -> T): Result<T> {
        val before = teamBridge.linkedIds()
        val outcome = result(block)
        outcome.onSuccess { value ->
            val sent = teamResult {
                val published = publishId(value)?.let { teamBridge.publish(it, details) } ?: false
                teamBridge.removeOrphans(before) || published
            }
            sent.onFailure { _teamSyncError.value = (it as? TeamException)?.error ?: TeamError.NETWORK }
            // Also sends new copies of repeating and duplicated jobs.
            viewModelScope.launch { syncTeam(silent = true) }
        }
        return outcome
    }

    suspend fun saveJob(input: JobInput, jobId: Long?, team: TeamJobDetails? = null): Result<Long> =
        jobChange(team, { it }) { repo.saveJob(input, jobId) }

    suspend fun updateJobStatus(jobId: Long, status: JobStatus): Result<Unit> =
        jobChange(publishId = { jobId }) { repo.updateJobStatus(jobId, status) }

    suspend fun duplicateJob(jobId: Long): Result<Long> = jobChange(publishId = { it }) { repo.duplicateJob(jobId) }
    suspend fun deleteJob(jobId: Long): Result<Unit> = jobChange { repo.deleteJob(jobId) }
    suspend fun stopRepeating(jobId: Long): Result<Unit> = jobChange { repo.stopRepeating(jobId) }

    val series: StateFlow<List<JobSeriesEntity>> = repo.observeSeries()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    suspend fun createClientInvoice(input: ClientInvoiceInput): Result<Long> = result { repo.createClientInvoice(input) }
    suspend fun recordInvoicePayment(input: InvoicePaymentInput): Result<List<Long>> = result { repo.recordInvoicePayment(input) }

    fun photos(jobId: Long): Flow<List<JobPhotoEntity>> = repo.observePhotos(jobId)
    fun photoFile(photo: JobPhotoEntity): File? = repo.photoFile(photo)
    suspend fun deletePhoto(photoId: Long): Result<Unit> = result { repo.deletePhoto(photoId) }

    /** A temporary file for the camera app to write into. */
    fun newCameraFile(): File {
        val dir = File(app.cacheDir, "camera").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        return File(dir, "photo_${System.currentTimeMillis()}.jpg")
    }

    /**
     * Copies a picture into the private photo folder, made smaller (longest side 1600 px) so
     * photos do not fill the phone, and links it to the job.
     */
    suspend fun addPhoto(jobId: Long, source: Uri): Result<Long> = result {
        val dir = container.photosDir
        val name = "job${jobId}_${System.currentTimeMillis()}.jpg"
        val target = File(dir, name)
        withContext(Dispatchers.IO) {
            val resolver = app.contentResolver
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(source)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
                ?: throw AppException(AppError.PHOTO_FAILED)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw AppException(AppError.PHOTO_FAILED)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1600) sample *= 2
            val decoded = resolver.openInputStream(source)?.use {
                android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: throw AppException(AppError.PHOTO_FAILED)
            val rotation = runCatching {
                resolver.openInputStream(source)?.use { stream ->
                    when (androidx.exifinterface.media.ExifInterface(stream).getAttributeInt(
                        androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                        androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL,
                    )) {
                        androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                        androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                        androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                        else -> 0f
                    }
                } ?: 0f
            }.getOrDefault(0f)
            val scale = minOf(1f, 1600f / maxOf(decoded.width, decoded.height))
            val matrix = android.graphics.Matrix().apply {
                postScale(scale, scale)
                postRotate(rotation)
            }
            val output = android.graphics.Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            target.outputStream().use { out ->
                if (!output.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out)) throw AppException(AppError.PHOTO_FAILED)
            }
        }
        try {
            repo.addPhoto(jobId, name)
        } catch (error: Exception) {
            target.delete()
            throw error
        }
    }

    suspend fun savePayment(input: PaymentInput, paymentId: Long? = null, allowDuplicate: Boolean = false): Result<Long> =
        result { repo.savePayment(input, paymentId, allowDuplicate) }

    suspend fun deletePayment(paymentId: Long): Result<Unit> = result { repo.deletePayment(paymentId) }

    suspend fun createInvoice(input: InvoiceInput): Result<Long> = result { repo.createInvoice(input) }
    suspend fun updateInvoice(invoiceId: Long, input: InvoiceEditInput): Result<Unit> =
        result { repo.updateInvoice(invoiceId, input) }
    suspend fun updateInvoiceStatus(invoiceId: Long, newStatus: InvoiceBaseStatus): Result<Unit> =
        result { repo.updateInvoiceStatus(invoiceId, newStatus) }
    suspend fun deleteInvoice(invoiceId: Long): Result<Unit> = result { repo.deleteInvoice(invoiceId) }

    suspend fun loadDemoData(): Result<DemoDataLoadResult> = result {
        val loaded = demoDataService.load()
        prefsRepo.addDemoRecordKeys(loaded.keys)
        loaded
    }

    suspend fun removeDemoData(): Result<DemoDataRemoval> = result {
        val keys = prefsRepo.demoRecordKeys.first()
        val removal = repo.removeDemoData(keys)
        prefsRepo.clearDemoRecordKeys()
        removal
    }

    suspend fun saveSettings(candidate: BusinessSettingsEntity): Result<Unit> = result {
        val before = repo.getSettingsOrDefault()
        repo.saveSettings(candidate)
        val after = repo.getSettingsOrDefault()
        if (BuildConfig.SELF_UPDATE_SUPPORTED) {
            UpdateScheduler.apply(app, after.autoCheckUpdates)
            if (after.autoCheckUpdates && !before.autoCheckUpdates) UpdateScheduler.runOneTimeCheck(app)
        }
    }

    // ---------------------------------------------------------------------
    // Dashboard and earnings filters
    // ---------------------------------------------------------------------

    fun setDashboardPreset(preset: PeriodPreset) {
        dashboardFilter.update { current ->
            if (preset == PeriodPreset.CUSTOM) current.copy(preset = preset) else DateRangeFilter(preset)
        }
    }

    fun setDashboardCustomRange(from: Long, to: Long) {
        dashboardFilter.value = DateRangeFilter(
            preset = PeriodPreset.CUSTOM,
            customFrom = minOf(from, to),
            customTo = maxOf(from, to),
        )
    }

    fun setEarningsPreset(preset: PeriodPreset) {
        earningsFilter.update { current ->
            if (preset == PeriodPreset.CUSTOM) current.copy(preset = preset) else DateRangeFilter(preset)
        }
    }

    fun setEarningsCustomRange(from: Long, to: Long) {
        earningsFilter.value = DateRangeFilter(
            preset = PeriodPreset.CUSTOM,
            customFrom = minOf(from, to),
            customTo = maxOf(from, to),
        )
    }

    fun setEarningsDateRange(range: DateRangeFilter) {
        earningsFilter.value = range
    }

    // ---------------------------------------------------------------------
    // PDF, email attachment file, print bytes
    // ---------------------------------------------------------------------

    suspend fun generateInvoicePdf(invoiceId: Long): Result<ByteArray> = result {
        withContext(Dispatchers.Default) {
            container.invoicePdfGenerator.generate(repo.getInvoiceForPdf(invoiceId))
        }
    }

    suspend fun prepareInvoicePdfFile(invoiceId: Long): Result<File> = result {
        val item = repo.getInvoiceForPdf(invoiceId)
        val bytes = withContext(Dispatchers.Default) { container.invoicePdfGenerator.generate(item) }
        withContext(Dispatchers.IO) {
            val dir = File(app.cacheDir, "invoices").apply { mkdirs() }
            val safeName = item.invoice.invoiceNumber.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "invoice" }
            val file = File(dir, "$safeName.pdf")
            file.writeBytes(bytes)
            file
        }
    }

    suspend fun saveInvoicePdfToUri(invoiceId: Long, uri: Uri): Result<Unit> = result {
        val bytes = withContext(Dispatchers.Default) {
            container.invoicePdfGenerator.generate(repo.getInvoiceForPdf(invoiceId))
        }
        writeUri(uri, bytes)
    }

    // ---------------------------------------------------------------------
    // Backup, restore and report exports
    // ---------------------------------------------------------------------

    suspend fun exportBackup(uri: Uri): Result<Unit> = result {
        val json = container.backupService.exportBackupJson(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        writeUri(uri, json.toByteArray(Charsets.UTF_8))
    }

    suspend fun restoreBackup(uri: Uri): Result<RestoredBackup> = result {
        val text = withContext(Dispatchers.IO) {
            val bytes = readUriWithLimit(uri, MAX_BACKUP_BYTES)
            String(bytes, Charsets.UTF_8)
        }
        val restored = container.backupService.restoreBackupJson(text)
        restored
    }

    fun backupFileName(): String {
        val date = LocalDate.now().toString().replace("-", "")
        return "work-log-backup-$date.json"
    }

    suspend fun exportEarningsCsv(uri: Uri): Result<Unit> = result {
        val languageTag = preferences.value?.languageTag ?: AppLanguage.ENGLISH.tag
        val csv = CsvExporter.earningsCsv(app, earningsReport.value, languageTag)
        writeUri(uri, csv.toByteArray(Charsets.UTF_8))
    }

    suspend fun exportEarningsPdf(uri: Uri): Result<Unit> = result {
        val languageTag = preferences.value?.languageTag ?: AppLanguage.ENGLISH.tag
        val report = earningsReport.value
        val bytes = withContext(Dispatchers.Default) { container.reportPdfGenerator.generate(report, languageTag) }
        writeUri(uri, bytes)
    }

    private suspend fun writeUri(uri: Uri, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val stream = runCatching { app.contentResolver.openOutputStream(uri, "wt") }.getOrNull()
            ?: throw AppException(AppError.IO_ERROR)
        stream.use { output ->
            output.write(bytes)
            output.flush()
        }
    }

    private fun readUriWithLimit(uri: Uri, limit: Int): ByteArray {
        val input = app.contentResolver.openInputStream(uri) ?: throw AppException(AppError.IO_ERROR)
        input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                total += read
                if (total > limit) throw AppException(AppError.BACKUP_INVALID)
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }
    }

    // ---------------------------------------------------------------------
    // GitHub updates
    // ---------------------------------------------------------------------

    private fun applyCachedUpdate(cached: CachedUpdate) {
        if (!BuildConfig.SELF_UPDATE_SUPPORTED) return
        val current = _updateState.value
        if (current.phase == UpdatePhase.CHECKING || current.phase == UpdatePhase.DOWNLOADING) return
        if ((current.checkedAt ?: 0L) > cached.checkedAt) return
        val release = cached.release
        val available = release != null && isNewer(release.versionName, BuildConfig.VERSION_NAME)
        val cachedApk = container.updateManager.cachedApkFile()
        val phase = when {
            !available -> if (cached.checkedAt > 0) UpdatePhase.UP_TO_DATE else UpdatePhase.IDLE
            cachedApk != null -> UpdatePhase.READY_TO_INSTALL
            else -> UpdatePhase.AVAILABLE
        }
        _updateState.value = UpdateUiState(
            phase = phase,
            latestRelease = release,
            isUpdateAvailable = available,
            progress = if (phase == UpdatePhase.READY_TO_INSTALL) 1f else 0f,
            error = null,
            checkedAt = cached.checkedAt,
            canInstallPackages = container.updateManager.canInstallPackages(),
        )
    }

    private fun isNewer(candidate: String, current: String): Boolean =
        runCatching { ReleaseSelector.isNewer(candidate, current) }.getOrDefault(false)

    fun checkForUpdates(userInitiated: Boolean = true) {
        if (!BuildConfig.SELF_UPDATE_SUPPORTED) return
        val current = _updateState.value
        if (current.phase == UpdatePhase.CHECKING || current.phase == UpdatePhase.DOWNLOADING) return
        viewModelScope.launch {
            val previous = _updateState.value
            if (userInitiated) _updateState.value = previous.copy(phase = UpdatePhase.CHECKING, error = null)
            try {
                val includePrereleases = settings.value.includePrereleases
                val result = container.updateManager.checkForUpdates(includePrereleases)
                runCatching { container.updateCache.save(result.latestRelease, result.checkedAt) }
                val manager = container.updateManager
                val cachedApk = manager.cachedApkFile()
                val phase = when {
                    !result.isUpdateAvailable -> UpdatePhase.UP_TO_DATE
                    cachedApk != null &&
                        previous.latestRelease?.versionName == result.latestRelease?.versionName &&
                        previous.phase in setOf(UpdatePhase.READY_TO_INSTALL, UpdatePhase.INSTALLER_OPENED) -> previous.phase
                    cachedApk != null -> UpdatePhase.READY_TO_INSTALL
                    else -> UpdatePhase.AVAILABLE
                }
                _updateState.value = UpdateUiState(
                    phase = phase,
                    latestRelease = result.latestRelease,
                    isUpdateAvailable = result.isUpdateAvailable,
                    progress = if (phase == UpdatePhase.READY_TO_INSTALL || phase == UpdatePhase.INSTALLER_OPENED) 1f else 0f,
                    error = null,
                    checkedAt = result.checkedAt,
                    canInstallPackages = manager.canInstallPackages(),
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (userInitiated) {
                    _updateState.value = previous.copy(phase = UpdatePhase.ERROR, error = error.toAppError())
                }
            }
        }
    }

    fun downloadAndInstallUpdate() {
        val current = _updateState.value
        val release = current.latestRelease
        if (!current.isUpdateAvailable || release == null) return
        if (current.phase == UpdatePhase.DOWNLOADING) return
        viewModelScope.launch {
            _updateState.value = current.copy(phase = UpdatePhase.DOWNLOADING, progress = 0f, error = null)
            try {
                container.updateManager.downloadAndVerify(release) { progress ->
                    _updateState.update { state -> state.copy(progress = progress.coerceIn(0f, 1f)) }
                }
                _updateState.update { state ->
                    state.copy(
                        phase = UpdatePhase.READY_TO_INSTALL,
                        progress = 1f,
                        error = null,
                        canInstallPackages = container.updateManager.canInstallPackages(),
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _updateState.update { state ->
                    state.copy(
                        phase = UpdatePhase.ERROR,
                        progress = 0f,
                        error = error.toAppError(),
                        canInstallPackages = container.updateManager.canInstallPackages(),
                    )
                }
            }
        }
    }

    fun installUpdate() {
        val current = _updateState.value
        val apk = container.updateManager.cachedApkFile()
        if (apk == null) {
            _updateState.update { it.copy(phase = UpdatePhase.ERROR, error = AppError.INSTALLER_UNAVAILABLE) }
            return
        }
        try {
            container.updateManager.openInstaller(apk)
            _updateState.update {
                it.copy(phase = UpdatePhase.INSTALLER_OPENED, error = null, canInstallPackages = true)
            }
        } catch (error: AppException) {
            val code = error.error
            _updateState.update {
                it.copy(
                    phase = if (code == AppError.INSTALL_PERMISSION_REQUIRED) UpdatePhase.READY_TO_INSTALL else UpdatePhase.ERROR,
                    error = code,
                    canInstallPackages = container.updateManager.canInstallPackages(),
                )
            }
        } catch (error: Exception) {
            _updateState.update {
                it.copy(phase = UpdatePhase.ERROR, error = AppError.INSTALLER_UNAVAILABLE)
            }
        }
    }

    fun openInstallPermissionSettings() {
        try {
            app.startActivity(container.updateManager.openInstallPermissionSettingsIntent())
        } catch (error: Exception) {
            _updateState.update { it.copy(phase = UpdatePhase.ERROR, error = AppError.INSTALLER_UNAVAILABLE) }
        }
    }

    /** Call when the Update screen resumes, for example after the user grants install permission. */
    fun refreshUpdateEnvironment() {
        val canInstall = container.updateManager.canInstallPackages()
        _updateState.update { state ->
            val permissionFixed = state.error == AppError.INSTALL_PERMISSION_REQUIRED && canInstall
            val apkExists = container.updateManager.cachedApkFile() != null
            val phase = when {
                state.phase == UpdatePhase.READY_TO_INSTALL && !apkExists -> UpdatePhase.AVAILABLE
                else -> state.phase
            }
            state.copy(
                phase = phase,
                error = if (permissionFixed) null else state.error,
                canInstallPackages = canInstall,
                progress = if (phase == UpdatePhase.AVAILABLE) 0f else state.progress,
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
    }

    companion object {
        private const val MAX_BACKUP_BYTES = 25 * 1024 * 1024
    }
}

fun Double.toDisplayLocale(): Locale = Locale.getDefault()
