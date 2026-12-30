package com.worklog.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import androidx.compose.material.icons.filled.Lock
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.worklog.app.BuildConfig
import com.worklog.app.R
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.input.pointer.pointerInput
import androidx.activity.compose.BackHandler
import com.worklog.app.domain.model.AppLanguage
import com.worklog.app.team.TeamError
import com.worklog.app.ui.components.AppDropdown
import com.worklog.app.ui.components.LoadingScreen
import com.worklog.app.ui.components.languageLabel
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SectionHeading
import com.worklog.app.ui.theme.LocalWorkLogColors
import com.worklog.app.ui.theme.WorkLogTheme

object Routes {
    const val DASHBOARD = "dashboard"
    const val JOBS_ROUTE = "jobs?status={status}&clientId={clientId}&from={from}&to={to}"
    const val PAYMENTS_ROUTE = "payments?jobId={jobId}&from={from}&to={to}"
    const val INVOICES_ROUTE = "invoices?filter={filter}&from={from}&to={to}"
    const val EARNINGS_ROUTE = "earnings?from={from}&to={to}"
    const val SETTINGS = "settings"
    const val CLIENTS = "clients"
    const val WORKERS = "workers"
    const val BACKUP = "backup"
    const val UPDATE = "update"
    const val TEAM = "team"
    const val JOB_DETAIL_ROUTE = "job/{jobId}"
    const val JOB_FORM_ROUTE = "jobForm?jobId={jobId}&clientId={clientId}&date={date}"
    const val CLIENT_DETAIL_ROUTE = "client/{clientId}"
    const val CLIENT_FORM_ROUTE = "clientForm?clientId={clientId}"
    const val WORKER_DETAIL_ROUTE = "worker/{workerId}"
    const val WORKER_FORM_ROUTE = "workerForm?workerId={workerId}"
    const val INVOICE_BUILDER_ROUTE = "invoiceBuilder/{jobId}"
    const val INVOICE_DETAIL_ROUTE = "invoice/{invoiceId}"
    const val INVOICE_EDIT_ROUTE = "invoiceEdit/{invoiceId}"
    const val CLIENT_INVOICE_ROUTE = "clientInvoice/{clientId}"

    fun jobs(status: String? = null, clientId: Long? = null, from: Long? = null, to: Long? = null): String =
        "jobs?status=${status ?: "all"}&clientId=${clientId ?: -1L}&from=${from ?: -1L}&to=${to ?: -1L}"

    fun payments(jobId: Long? = null, from: Long? = null, to: Long? = null): String =
        "payments?jobId=${jobId ?: -1L}&from=${from ?: -1L}&to=${to ?: -1L}"

    fun invoices(filter: String? = null, from: Long? = null, to: Long? = null): String =
        "invoices?filter=${filter ?: "all"}&from=${from ?: -1L}&to=${to ?: -1L}"

    fun earnings(from: Long? = null, to: Long? = null): String =
        "earnings?from=${from ?: -1L}&to=${to ?: -1L}"

    fun jobDetail(id: Long): String = "job/$id"
    fun jobForm(jobId: Long? = null, clientId: Long? = null, date: Long? = null): String =
        "jobForm?jobId=${jobId ?: -1L}&clientId=${clientId ?: -1L}&date=${date ?: Long.MIN_VALUE}"

    fun clientDetail(id: Long): String = "client/$id"
    fun clientForm(clientId: Long? = null): String = "clientForm?clientId=${clientId ?: -1L}"
    fun workerDetail(id: Long): String = "worker/$id"
    fun workerForm(workerId: Long? = null): String = "workerForm?workerId=${workerId ?: -1L}"
    fun invoiceBuilder(jobId: Long): String = "invoiceBuilder/$jobId"
    fun invoiceDetail(id: Long): String = "invoice/$id"
    fun invoiceEdit(id: Long): String = "invoiceEdit/$id"
    fun clientInvoice(clientId: Long): String = "clientInvoice/$clientId"
}

private fun isTopLevelRoute(route: String?): Boolean = route == Routes.DASHBOARD ||
    route == Routes.JOBS_ROUTE ||
    route == Routes.PAYMENTS_ROUTE ||
    route == Routes.INVOICES_ROUTE ||
    route == Routes.TEAM ||
    route == Routes.SETTINGS

private data class BottomItem(
    val pattern: String,
    val labelRes: Int,
    val icon: Painter,
    val route: String,
)

@Composable
fun WorkLogApp(vm: WorkLogViewModel, lockRequired: Boolean = false, onUnlock: () -> Unit = {}) {
    val prefs by vm.preferences.collectAsStateWithLifecycle()
    val initialized by vm.initialized.collectAsStateWithLifecycle()
    if (prefs == null || !initialized) {
        LoadingScreen()
        return
    }
    val currentPrefs = prefs ?: return
    val locales = LocaleListCompat.forLanguageTags(currentPrefs.languageTag)
    LaunchedEffect(currentPrefs.languageTag) {
        val current = AppCompatDelegate.getApplicationLocales()
        if (current.isEmpty || current.toLanguageTags() != locales.toLanguageTags()) {
            AppCompatDelegate.setApplicationLocales(locales)
        }
    }
    WorkLogTheme(themeKey = currentPrefs.themeKey) {
        val locked = currentPrefs.appLock && lockRequired
        Box(Modifier.fillMaxSize()) {
            // The app stays underneath the lock, so the user comes back to the same place.
            Box(if (locked) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()) {
                if (!currentPrefs.onboardingComplete) {
                    OnboardingScreen(onSelect = vm::completeOnboarding)
                } else {
                    val teamSession by vm.teamSession.collectAsStateWithLifecycle()
                    val session = teamSession
                    if (session != null && session.pending) {
                        // Waiting for the team owner to accept the join request.
                        TeamScreen(vm = vm)
                    } else if (session != null && !session.isOwner) {
                        WorkerTeamApp(vm)
                    } else {
                        MainScaffold(vm)
                    }
                }
            }
            if (locked) LockScreen(onUnlock = onUnlock)
        }
    }
}

/** Covers the app until the user unlocks it with fingerprint, face or the phone PIN. */
@Composable
private fun LockScreen(onUnlock: () -> Unit) {
    val extra = LocalWorkLogColors.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val activity = LocalContext.current as? android.app.Activity
    LaunchedEffect(Unit) {
        // Ask straight away, once the screen is in front.
        lifecycleOwner.lifecycle.withResumed { onUnlock() }
    }
    BackHandler { activity?.moveTaskToBack(true) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(extra.background)
            // Stop taps from reaching the app underneath.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(shape = RoundedCornerShape(24.dp), color = extra.topBar) {
                Icon(
                    imageVector = androidx.compose.material.icons.Icons.Default.Lock,
                    contentDescription = null,
                    tint = extra.heroAccent,
                    modifier = Modifier.padding(20.dp).size(40.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.app_lock_locked_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(24.dp))
            PrimaryButton(
                text = stringResource(R.string.app_lock_unlock),
                onClick = onUnlock,
                modifier = Modifier.fillMaxWidth(0.7f),
            )
        }
    }
}

@Composable
private fun OnboardingScreen(onSelect: (String) -> Unit) {
    val extra = LocalWorkLogColors.current
    var selectedTag by rememberSaveable { mutableStateOf(AppLanguage.ENGLISH.tag) }
    Box(
        modifier = Modifier.fillMaxSize().background(extra.background),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(shape = RoundedCornerShape(24.dp), color = extra.topBar) {
                Icon(
                    painter = painterResource(R.drawable.ic_work),
                    contentDescription = null,
                    tint = extra.heroAccent,
                    modifier = Modifier.padding(20.dp).size(40.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.onboarding_title),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.onboarding_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = extra.secondaryText,
            )
            Spacer(Modifier.height(24.dp))
            Text(
                text = stringResource(R.string.onboarding_choose),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(8.dp))
            AppDropdown(
                label = stringResource(R.string.onboarding_choose),
                selectedText = languageLabel(selectedTag),
                options = AppLanguage.entries.map { it.tag to languageLabel(it.tag) },
                onSelected = { selectedTag = it },
            )
            Spacer(Modifier.height(16.dp))
            PrimaryButton(
                text = stringResource(R.string.onboarding_continue),
                onClick = { onSelect(selectedTag) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(18.dp))
            Text(
                text = stringResource(R.string.onboarding_footer),
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                color = extra.secondaryText,
            )
        }
    }
}

@Composable
private fun MainScaffold(vm: WorkLogViewModel) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    // The first frame has no entry yet. Home is always the start, so show the bottom bar at once.
    val currentRoute = backStackEntry?.destination?.route ?: Routes.DASHBOARD
    val extra = LocalWorkLogColors.current
    val topLevel = isTopLevelRoute(currentRoute)
    val openInvoicesRequest by vm.openInvoicesRequest.collectAsStateWithLifecycle()
    val teamSyncError by vm.teamSyncError.collectAsStateWithLifecycle()

    // A declined join request leaves the waiting screen. Open the Team tab, where the join form
    // shows the owner's answer, instead of dropping the person on an unrelated Home screen.
    LaunchedEffect(teamSyncError) {
        if (teamSyncError == TeamError.REQUEST_DECLINED) {
            navController.navigate(Routes.TEAM) {
                popUpTo(Routes.DASHBOARD)
                launchSingleTop = true
            }
        }
    }

    LaunchedEffect(openInvoicesRequest) {
        if (openInvoicesRequest) {
            navController.navigate(Routes.INVOICES_ROUTE) {
                popUpTo(Routes.DASHBOARD)
                launchSingleTop = true
            }
            vm.consumeOpenInvoicesRequest()
        }
    }

    // Top-level navigation always resets to a clean stack. Saved-state restore could bring a
    // previous tab (for example Settings) back when Dashboard was tapped after a long flow.
    fun navigateTopLevel(route: String) {
        if (route == Routes.DASHBOARD) {
            // Always reset to a single Dashboard entry. Do not skip this when the current
            // route looks like Dashboard: that value can be stale in a bottom-bar lambda.
            navController.navigate(Routes.DASHBOARD) {
                popUpTo(navController.graph.id) { inclusive = true }
                launchSingleTop = true
            }
        } else {
            navController.navigate(route) {
                popUpTo(Routes.DASHBOARD)
                launchSingleTop = true
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (topLevel) {
                AppBottomBar(currentRoute = currentRoute, onNavigate = ::navigateTopLevel)
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.DASHBOARD,
            modifier = Modifier.fillMaxSize().padding(innerPadding),
        ) {
            composable(Routes.DASHBOARD) {
                DashboardScreen(
                    vm = vm,
                    onOpenJobs = { status, clientId, from, to ->
                        navController.navigate(Routes.jobs(status, clientId, from, to))
                    },
                    onOpenPayments = { jobId, from, to -> navController.navigate(Routes.payments(jobId, from, to)) },
                    onOpenInvoices = { filter, from, to -> navController.navigate(Routes.invoices(filter, from, to)) },
                    onOpenEarnings = { from, to -> navController.navigate(Routes.earnings(from, to)) },
                    onOpenJob = { navController.navigate(Routes.jobDetail(it)) },
                    onOpenInvoice = { navController.navigate(Routes.invoiceDetail(it)) },
                    onNewJob = { navController.navigate(Routes.jobForm()) },
                    onOpenBusinessDetails = {
                        vm.requestBusinessDetails()
                        navigateTopLevel(Routes.SETTINGS)
                    },
                )
            }

            composable(
                route = Routes.JOBS_ROUTE,
                arguments = listOf(
                    navArgument("status") { type = NavType.StringType; defaultValue = "all" },
                    navArgument("clientId") { type = NavType.LongType; defaultValue = -1L },
                    navArgument("from") { type = NavType.LongType; defaultValue = -1L },
                    navArgument("to") { type = NavType.LongType; defaultValue = -1L },
                ),
            ) { entry ->
                val status = entry.arguments?.getString("status")?.takeIf { it != "all" }
                val clientId = entry.arguments?.getLong("clientId")?.takeIf { it > 0L }
                val from = entry.arguments?.getLong("from")?.takeIf { it >= 0L }
                val to = entry.arguments?.getLong("to")?.takeIf { it >= 0L }
                JobsScreen(
                    vm = vm,
                    initialStatus = status,
                    initialClientId = clientId,
                    initialFrom = from,
                    initialTo = to,
                    onOpenJob = { navController.navigate(Routes.jobDetail(it)) },
                    onNewJob = { navController.navigate(Routes.jobForm()) },
                    onNewJobOn = { day -> navController.navigate(Routes.jobForm(date = day)) },
                )
            }

            composable(
                route = Routes.PAYMENTS_ROUTE,
                arguments = listOf(
                    navArgument("jobId") { type = NavType.LongType; defaultValue = -1L },
                    navArgument("from") { type = NavType.LongType; defaultValue = -1L },
                    navArgument("to") { type = NavType.LongType; defaultValue = -1L },
                ),
            ) { entry ->
                val jobId = entry.arguments?.getLong("jobId")?.takeIf { it > 0L }
                val from = entry.arguments?.getLong("from")?.takeIf { it >= 0L }
                val to = entry.arguments?.getLong("to")?.takeIf { it >= 0L }
                PaymentsScreen(
                    vm = vm,
                    initialJobId = jobId,
                    initialFrom = from,
                    initialTo = to,
                    onOpenJob = { navController.navigate(Routes.jobDetail(it)) },
                )
            }

            composable(
                route = Routes.INVOICES_ROUTE,
                arguments = listOf(
                    navArgument("filter") { type = NavType.StringType; defaultValue = "all" },
                    navArgument("from") { type = NavType.LongType; defaultValue = -1L },
                    navArgument("to") { type = NavType.LongType; defaultValue = -1L },
                ),
            ) { entry ->
                val filter = entry.arguments?.getString("filter")?.takeIf { it != "all" }
                val from = entry.arguments?.getLong("from")?.takeIf { it >= 0L }
                val to = entry.arguments?.getLong("to")?.takeIf { it >= 0L }
                InvoicesScreen(
                    vm = vm,
                    initialFilter = filter,
                    initialFrom = from,
                    initialTo = to,
                    onOpenInvoice = { navController.navigate(Routes.invoiceDetail(it)) },
                    onOpenJobs = { navController.navigate(Routes.jobs()) },
                )
            }

            composable(Routes.SETTINGS) {
                SettingsScreen(
                    vm = vm,
                    onOpenClients = { navController.navigate(Routes.CLIENTS) },
                    onOpenWorkers = { navController.navigate(Routes.WORKERS) },
                    onOpenEarnings = { navController.navigate(Routes.earnings()) },
                    onOpenBackup = { navController.navigate(Routes.BACKUP) },
                    onOpenUpdates = { navController.navigate(Routes.UPDATE) },
                    onOpenTeam = { navController.navigate(Routes.TEAM) },
                )
            }

            composable(Routes.CLIENTS) {
                ClientsScreen(
                    vm = vm,
                    onBack = { navController.popBackStack() },
                    onOpenClient = { navController.navigate(Routes.clientDetail(it)) },
                    onNewClient = { navController.navigate(Routes.clientForm()) },
                )
            }

            composable(
                route = Routes.CLIENT_DETAIL_ROUTE,
                arguments = listOf(navArgument("clientId") { type = NavType.LongType }),
            ) { entry ->
                val clientId = entry.arguments?.getLong("clientId") ?: 0L
                ClientDetailScreen(
                    vm = vm,
                    clientId = clientId,
                    onBack = { navController.popBackStack() },
                    onEdit = { navController.navigate(Routes.clientForm(it)) },
                    onNewJob = { navController.navigate(Routes.jobForm(clientId = it)) },
                    onOpenJob = { navController.navigate(Routes.jobDetail(it)) },
                    onOpenInvoice = { navController.navigate(Routes.invoiceDetail(it)) },
                    onMakeInvoice = { navController.navigate(Routes.clientInvoice(it)) },
                )
            }

            composable(
                route = Routes.CLIENT_INVOICE_ROUTE,
                arguments = listOf(navArgument("clientId") { type = NavType.LongType }),
            ) { entry ->
                val clientId = entry.arguments?.getLong("clientId") ?: 0L
                ClientInvoiceScreen(
                    vm = vm,
                    clientId = clientId,
                    onBack = { navController.popBackStack() },
                    onCreated = { invoiceId ->
                        navController.navigate(Routes.invoiceDetail(invoiceId)) {
                            popUpTo(Routes.CLIENT_INVOICE_ROUTE) { inclusive = true }
                        }
                    },
                    onOpenSettings = {
                        navController.navigate(Routes.SETTINGS) {
                            popUpTo(Routes.DASHBOARD)
                            launchSingleTop = true
                        }
                    },
                )
            }

            composable(
                route = Routes.CLIENT_FORM_ROUTE,
                arguments = listOf(navArgument("clientId") { type = NavType.LongType; defaultValue = -1L }),
            ) { entry ->
                val clientId = entry.arguments?.getLong("clientId")?.takeIf { it > 0L }
                ClientFormScreen(
                    vm = vm,
                    clientId = clientId,
                    onBack = { navController.popBackStack() },
                    onSaved = { navController.popBackStack() },
                )
            }

            composable(Routes.WORKERS) {
                WorkersScreen(
                    vm = vm,
                    onBack = { navController.popBackStack() },
                    onOpenWorker = { navController.navigate(Routes.workerDetail(it)) },
                    onOpenTeam = { navigateTopLevel(Routes.TEAM) },
                )
            }

            composable(
                route = Routes.WORKER_DETAIL_ROUTE,
                arguments = listOf(navArgument("workerId") { type = NavType.LongType }),
            ) { entry ->
                val workerId = entry.arguments?.getLong("workerId") ?: 0L
                WorkerDetailScreen(
                    vm = vm,
                    workerId = workerId,
                    onBack = { navController.popBackStack() },
                    onEdit = { navController.navigate(Routes.workerForm(it)) },
                    onOpenJob = { navController.navigate(Routes.jobDetail(it)) },
                )
            }

            composable(
                route = Routes.WORKER_FORM_ROUTE,
                arguments = listOf(navArgument("workerId") { type = NavType.LongType; defaultValue = -1L }),
            ) { entry ->
                val workerId = entry.arguments?.getLong("workerId")?.takeIf { it > 0L }
                WorkerFormScreen(
                    vm = vm,
                    workerId = workerId,
                    onBack = { navController.popBackStack() },
                    onSaved = { navController.popBackStack() },
                )
            }

            composable(
                route = Routes.JOB_DETAIL_ROUTE,
                arguments = listOf(navArgument("jobId") { type = NavType.LongType }),
            ) { entry ->
                val jobId = entry.arguments?.getLong("jobId") ?: 0L
                JobDetailScreen(
                    vm = vm,
                    jobId = jobId,
                    onBack = { navController.popBackStack() },
                    onEditJob = { navController.navigate(Routes.jobForm(jobId = it)) },
                    onDuplicateCreated = { newId ->
                        navController.navigate(Routes.jobDetail(newId)) {
                            popUpTo(Routes.JOB_DETAIL_ROUTE) { inclusive = true }
                        }
                    },
                    onOpenInvoice = { navController.navigate(Routes.invoiceDetail(it)) },
                    onOpenInvoiceBuilder = { navController.navigate(Routes.invoiceBuilder(it)) },
                )
            }

            composable(
                route = Routes.JOB_FORM_ROUTE,
                arguments = listOf(
                    navArgument("jobId") { type = NavType.LongType; defaultValue = -1L },
                    navArgument("clientId") { type = NavType.LongType; defaultValue = -1L },
                    navArgument("date") { type = NavType.LongType; defaultValue = Long.MIN_VALUE },
                ),
            ) { entry ->
                val jobId = entry.arguments?.getLong("jobId")?.takeIf { it > 0L }
                val clientId = entry.arguments?.getLong("clientId")?.takeIf { it > 0L }
                val date = entry.arguments?.getLong("date")?.takeIf { it != Long.MIN_VALUE }
                JobFormScreen(
                    vm = vm,
                    jobId = jobId,
                    presetClientId = clientId,
                    presetDate = date,
                    onOpenTeam = { navController.navigate(Routes.TEAM) },
                    onBack = { navController.popBackStack() },
                    onSaved = { savedId ->
                        if (jobId == null) {
                            navController.navigate(Routes.jobDetail(savedId)) {
                                popUpTo(Routes.JOB_FORM_ROUTE) { inclusive = true }
                            }
                        } else {
                            navController.popBackStack()
                        }
                    },
                )
            }

            composable(
                route = Routes.INVOICE_BUILDER_ROUTE,
                arguments = listOf(navArgument("jobId") { type = NavType.LongType }),
            ) { entry ->
                val jobId = entry.arguments?.getLong("jobId") ?: 0L
                InvoiceBuilderScreen(
                    vm = vm,
                    jobId = jobId,
                    onBack = { navController.popBackStack() },
                    onCreated = { invoiceId ->
                        navController.navigate(Routes.invoiceDetail(invoiceId)) {
                            popUpTo(Routes.INVOICE_BUILDER_ROUTE) { inclusive = true }
                        }
                    },
                    onOpenInvoice = { navController.navigate(Routes.invoiceDetail(it)) },
                    onOpenSettings = {
                        navController.navigate(Routes.SETTINGS) {
                            popUpTo(Routes.DASHBOARD)
                            launchSingleTop = true
                        }
                    },
                )
            }

            composable(
                route = Routes.INVOICE_DETAIL_ROUTE,
                arguments = listOf(navArgument("invoiceId") { type = NavType.LongType }),
            ) { entry ->
                val invoiceId = entry.arguments?.getLong("invoiceId") ?: 0L
                InvoiceDetailScreen(
                    vm = vm,
                    invoiceId = invoiceId,
                    onBack = { navController.popBackStack() },
                    onEdit = { navController.navigate(Routes.invoiceEdit(it)) },
                )
            }

            composable(
                route = Routes.INVOICE_EDIT_ROUTE,
                arguments = listOf(navArgument("invoiceId") { type = NavType.LongType }),
            ) { entry ->
                val invoiceId = entry.arguments?.getLong("invoiceId") ?: 0L
                InvoiceEditScreen(
                    vm = vm,
                    invoiceId = invoiceId,
                    onBack = { navController.popBackStack() },
                    onSaved = { navController.popBackStack() },
                )
            }

            composable(
                route = Routes.EARNINGS_ROUTE,
                arguments = listOf(
                    navArgument("from") { type = NavType.LongType; defaultValue = -1L },
                    navArgument("to") { type = NavType.LongType; defaultValue = -1L },
                ),
            ) { entry ->
                val from = entry.arguments?.getLong("from")?.takeIf { it >= 0L }
                val to = entry.arguments?.getLong("to")?.takeIf { it >= 0L }
                EarningsScreen(
                    vm = vm,
                    initialFrom = from,
                    initialTo = to,
                    onBack = { navController.popBackStack() },
                    onOpenJob = { navController.navigate(Routes.jobDetail(it)) },
                )
            }

            composable(Routes.BACKUP) {
                BackupScreen(vm = vm, onBack = { navController.popBackStack() })
            }

            if (BuildConfig.SELF_UPDATE_SUPPORTED) {
                composable(Routes.UPDATE) {
                    UpdateScreen(vm = vm, onBack = { navController.popBackStack() })
                }
            }

            composable(Routes.TEAM) {
                TeamScreen(
                    vm = vm,
                    onBack = null,
                    onNewJob = { navController.navigate(Routes.jobForm()) },
                    onEditOwnJob = { navController.navigate(Routes.jobForm(jobId = it)) },
                )
            }
        }
    }
}

@Composable
private fun AppBottomBar(currentRoute: String?, onNavigate: (String) -> Unit) {
    val extra = LocalWorkLogColors.current
    val items = listOf(
        BottomItem(Routes.DASHBOARD, R.string.nav_dashboard, rememberVectorPainter(Icons.Default.Home), Routes.DASHBOARD),
        BottomItem(Routes.JOBS_ROUTE, R.string.nav_jobs, painterResource(R.drawable.ic_work), Routes.jobs()),
        BottomItem(Routes.PAYMENTS_ROUTE, R.string.nav_payments, painterResource(R.drawable.ic_wallet), Routes.payments()),
        BottomItem(Routes.INVOICES_ROUTE, R.string.nav_invoices, painterResource(R.drawable.ic_receipt), Routes.invoices()),
        BottomItem(Routes.TEAM, R.string.nav_team, rememberVectorPainter(Icons.Default.Person), Routes.TEAM),
        BottomItem(Routes.SETTINGS, R.string.nav_settings, rememberVectorPainter(Icons.Default.Settings), Routes.SETTINGS),
    )
    NavigationBar(containerColor = extra.card, tonalElevation = 0.dp) {
        items.forEach { item ->
            val selected = currentRoute == item.pattern
            val label = stringResource(item.labelRes)
            NavigationBarItem(
                selected = selected,
                onClick = { onNavigate(item.route) },
                icon = { Icon(painter = item.icon, contentDescription = label, modifier = Modifier.size(24.dp)) },
                label = {
                    Text(
                        text = label,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = extra.onBrandSoft,
                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                    indicatorColor = extra.brandSoft,
                    unselectedIconColor = extra.secondaryText,
                    unselectedTextColor = extra.secondaryText,
                ),
            )
        }
    }
}
