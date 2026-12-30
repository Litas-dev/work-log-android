package com.worklog.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.BuildConfig
import com.worklog.app.R
import com.worklog.app.domain.model.AppLanguage
import com.worklog.app.domain.model.AppTheme
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.PaymentMethod
import com.worklog.app.domain.model.SUPPORTED_CURRENCIES
import com.worklog.app.domain.model.toAppError
import com.worklog.app.localisation.currencyLabel
import com.worklog.app.localisation.moneyToInput
import com.worklog.app.localisation.parseMoneyToMinor
import com.worklog.app.notifications.InvoiceReminderNotifier
import com.worklog.app.ui.components.AppDropdown
import com.worklog.app.ui.components.AppTextField
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.ChoiceChip
import com.worklog.app.ui.components.ConfirmDialog
import com.worklog.app.ui.components.DangerButton
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.SectionHeading
import com.worklog.app.ui.components.ThinDivider
import com.worklog.app.ui.components.languageLabel
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.launch

/** Items before the business details in the Settings list: links, language, theme and reminders. */
private fun businessDetailsIndex(): Int = if (BuildConfig.SELF_UPDATE_SUPPORTED) 9 else 8

@Composable
fun SettingsScreen(
    vm: WorkLogViewModel,
    onOpenClients: () -> Unit,
    onOpenWorkers: () -> Unit,
    onOpenEarnings: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenUpdates: () -> Unit,
    onOpenTeam: () -> Unit,
) {
    val prefs by vm.preferences.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val invoices by vm.invoices.collectAsStateWithLifecycle()
    val updateState by vm.updateState.collectAsStateWithLifecycle()
    val demoLoaded by vm.demoDataLoaded.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var seeded by rememberSaveable { mutableStateOf(false) }
    var businessName by rememberSaveable { mutableStateOf("") }
    var ownerName by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var orgNumber by rememberSaveable { mutableStateOf("") }
    var bankAccount by rememberSaveable { mutableStateOf("") }
    var currency by rememberSaveable { mutableStateOf("GBP") }
    var termsText by rememberSaveable { mutableStateOf("14") }
    var paymentInstructions by rememberSaveable { mutableStateOf("") }
    var defaultRateText by rememberSaveable { mutableStateOf("") }
    var invoicePrefix by rememberSaveable { mutableStateOf("INV-") }
    var nextNumberText by rememberSaveable { mutableStateOf("1") }
    var dateFormatName by rememberSaveable { mutableStateOf(DateFormatOption.SYSTEM.name) }
    var defaultMethodName by rememberSaveable { mutableStateOf(PaymentMethod.BANK_TRANSFER.name) }
    var includeExpenses by rememberSaveable { mutableStateOf(true) }
    var autoCheckUpdates by rememberSaveable { mutableStateOf(true) }
    var includePrereleases by rememberSaveable { mutableStateOf(false) }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    var savingBusiness by remember { mutableStateOf(false) }
    var savingApp by remember { mutableStateOf(false) }
    var loadingDemo by remember { mutableStateOf(false) }
    var removingDemo by remember { mutableStateOf(false) }
    var showRemoveDemoConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(settings, seeded) {
        if (!seeded) {
            businessName = settings.businessName
            ownerName = settings.ownerName
            address = settings.address
            email = settings.email
            phone = settings.phone
            orgNumber = settings.orgNumber
            bankAccount = settings.bankAccount
            currency = settings.currency
            termsText = settings.defaultPaymentTermsDays.toString()
            paymentInstructions = settings.paymentInstructions
            defaultRateText = if (settings.defaultHourlyRateMinor > 0) moneyToInput(settings.defaultHourlyRateMinor) else ""
            invoicePrefix = settings.defaultInvoicePrefix
            nextNumberText = settings.nextInvoiceNumber.toString()
            dateFormatName = settings.dateFormat
            defaultMethodName = settings.defaultPaymentMethod
            includeExpenses = settings.includeExpensesInSplit
            autoCheckUpdates = settings.autoCheckUpdates
            includePrereleases = settings.includePrereleases
            seeded = true
        }
    }

    val listState = rememberLazyListState()
    val openBusinessDetails by vm.openBusinessDetailsRequest.collectAsStateWithLifecycle()
    LaunchedEffect(openBusinessDetails) {
        if (openBusinessDetails) {
            listState.scrollToItem(businessDetailsIndex())
            vm.consumeBusinessDetailsRequest()
        }
    }

    val currencyLocked = jobs.isNotEmpty() || invoices.isNotEmpty()
    val languageTag = prefs?.languageTag ?: AppLanguage.ENGLISH.tag
    val themeKey = prefs?.themeKey ?: AppTheme.SYSTEM.key

    fun message(text: String) {
        scope.launch { snackbar.showSnackbar(text) }
    }

    fun saveBusiness() {
        val terms = termsText.trim().toIntOrNull()
        if (terms == null) {
            message(context.getString(R.string.error_invalid_terms))
            return
        }
        val candidate = settings.copy(
            businessName = businessName,
            ownerName = ownerName,
            address = address,
            email = email,
            phone = phone,
            orgNumber = orgNumber,
            bankAccount = bankAccount,
            currency = currency,
            defaultPaymentTermsDays = terms,
            paymentInstructions = paymentInstructions,
        )
        savingBusiness = true
        scope.launch {
            vm.saveSettings(candidate)
                .onSuccess { snackbar.showSnackbar(context.getString(R.string.settings_saved)) }
                .onFailure { snackbar.showSnackbar(context.getString(appErrorRes(it.toAppError()))) }
            savingBusiness = false
        }
    }

    fun saveAppDefaults() {
        val rate = if (defaultRateText.isBlank()) 0L else parseMoneyToMinor(defaultRateText)
        if (rate == null) {
            message(context.getString(R.string.error_invalid_rate))
            return
        }
        val sequence = nextNumberText.trim().toIntOrNull()
        if (sequence == null || sequence < 1 || sequence > 999_999_999) {
            message(context.getString(R.string.error_invalid_sequence))
            return
        }
        val candidate = settings.copy(
            defaultHourlyRateMinor = rate,
            defaultInvoicePrefix = invoicePrefix,
            nextInvoiceNumber = sequence,
            dateFormat = dateFormatName,
            defaultPaymentMethod = defaultMethodName,
            includeExpensesInSplit = includeExpenses,
            autoCheckUpdates = autoCheckUpdates,
            includePrereleases = includePrereleases,
        )
        savingApp = true
        scope.launch {
            vm.saveSettings(candidate)
                .onSuccess { snackbar.showSnackbar(context.getString(R.string.settings_saved)) }
                .onFailure { snackbar.showSnackbar(context.getString(appErrorRes(it.toAppError()))) }
            savingApp = false
        }
    }

    fun loadDemo() {
        loadingDemo = true
        scope.launch {
            vm.loadDemoData()
                .onSuccess {
                    seeded = false
                    snackbar.showSnackbar(context.getString(R.string.settings_demo_loaded))
                }
                .onFailure { snackbar.showSnackbar(context.getString(appErrorRes(it.toAppError()))) }
            loadingDemo = false
        }
    }

    fun removeDemo() {
        removingDemo = true
        scope.launch {
            vm.removeDemoData()
                .onSuccess {
                    seeded = false
                    snackbar.showSnackbar(context.getString(R.string.settings_demo_removed))
                }
                .onFailure { snackbar.showSnackbar(context.getString(appErrorRes(it.toAppError()))) }
            removingDemo = false
        }
    }

    var notificationRefresh by remember { mutableStateOf(0) }
    val notificationsAllowed = remember(notificationRefresh) { InvoiceReminderNotifier.canNotify(context) }
    val remindersEnabled = (prefs?.invoiceReminders ?: true) && notificationsAllowed
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationRefresh++
        if (granted) {
            scope.launch { vm.setInvoiceReminders(true) }
        } else {
            message(context.getString(R.string.settings_reminders_permission_denied))
        }
    }
    val notificationSettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        notificationRefresh++
        if (InvoiceReminderNotifier.canNotify(context)) scope.launch { vm.setInvoiceReminders(true) }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { AppTopBar(title = stringResource(R.string.settings_title)) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SettingsNavCard(
                    icon = Icons.Default.Person,
                    title = stringResource(R.string.clients_title),
                    subtitle = stringResource(R.string.settings_clients_desc),
                    onClick = onOpenClients,
                )
            }
            item {
                SettingsNavCard(
                    icon = Icons.Default.Build,
                    title = stringResource(R.string.workers_title),
                    subtitle = stringResource(R.string.settings_workers_desc),
                    onClick = onOpenWorkers,
                )
            }
            item {
                SettingsNavCard(
                    icon = Icons.Default.List,
                    title = stringResource(R.string.earnings_title),
                    subtitle = stringResource(R.string.settings_earnings_desc),
                    onClick = onOpenEarnings,
                )
            }
            item {
                SettingsNavCard(
                    icon = Icons.Default.Share,
                    title = stringResource(R.string.team_title),
                    subtitle = stringResource(R.string.settings_team_desc),
                    onClick = onOpenTeam,
                )
            }
            item {
                SettingsNavCard(
                    icon = Icons.Default.Refresh,
                    title = stringResource(R.string.backup_title),
                    subtitle = stringResource(R.string.settings_backup_desc),
                    onClick = onOpenBackup,
                )
            }
            if (BuildConfig.SELF_UPDATE_SUPPORTED) {
                item {
                    SettingsNavCard(
                        icon = Icons.Default.Info,
                        title = stringResource(R.string.update_title),
                        subtitle = if (updateState.isUpdateAvailable && updateState.latestRelease != null) {
                            stringResource(R.string.settings_update_available, updateState.latestRelease!!.versionName)
                        } else {
                            stringResource(R.string.settings_updates_desc)
                        },
                        onClick = onOpenUpdates,
                    )
                }
            }
            item {
                SectionCard {
                    AppDropdown(
                        label = stringResource(R.string.settings_language_title),
                        selectedText = languageLabel(languageTag),
                        options = AppLanguage.entries.map { it.tag to languageLabel(it.tag) },
                        onSelected = { vm.setLanguage(it) },
                        supportingText = stringResource(R.string.settings_language_desc),
                    )
                }
            }
            item {
                SectionCard {
                    Text(stringResource(R.string.settings_theme_title), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        AppTheme.entries.forEach { theme ->
                            ChoiceChip(
                                label = stringResource(
                                    when (theme) {
                                        AppTheme.SYSTEM -> R.string.theme_system
                                        AppTheme.LIGHT -> R.string.theme_light
                                        AppTheme.DARK -> R.string.theme_dark
                                    },
                                ),
                                selected = themeKey == theme.key,
                                onClick = { vm.setTheme(theme.key) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            item {
                SectionCard {
                    SwitchRow(
                        title = stringResource(R.string.settings_reminders_title),
                        subtitle = stringResource(R.string.settings_reminders_desc),
                        checked = remindersEnabled,
                        onCheckedChange = { checked ->
                            when {
                                !checked -> scope.launch { vm.setInvoiceReminders(false) }
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                                    PackageManager.PERMISSION_GRANTED ->
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                !InvoiceReminderNotifier.canNotify(context) -> runCatching {
                                    notificationSettingsLauncher.launch(
                                        InvoiceReminderNotifier.notificationSettingsIntent(context),
                                    )
                                }.onFailure {
                                    message(context.getString(R.string.settings_reminders_permission_denied))
                                }
                                else -> {
                                    notificationRefresh++
                                    scope.launch { vm.setInvoiceReminders(true) }
                                }
                            }
                        },
                    )
                    ThinDivider()
                    AppLockSwitch(
                        enabled = prefs?.appLock == true,
                        onChange = { vm.setAppLock(it) },
                        onUnavailable = { message(context.getString(R.string.app_lock_needs_screen_lock)) },
                    )
                }
            }

            item { SectionHeading(text = stringResource(R.string.settings_business_title)) }
            item {
                SectionCard {
                    AppTextField(label = stringResource(R.string.settings_business_name), value = businessName, onValueChange = { businessName = it })
                    Spacer(Modifier.height(10.dp))
                    AppTextField(label = stringResource(R.string.settings_owner_name), value = ownerName, onValueChange = { ownerName = it })
                    Spacer(Modifier.height(10.dp))
                    AppTextField(
                        label = stringResource(R.string.settings_address),
                        value = address,
                        onValueChange = { address = it },
                        singleLine = false,
                        minLines = 2,
                        maxLines = 4,
                    )
                    Spacer(Modifier.height(10.dp))
                    AppTextField(
                        label = stringResource(R.string.settings_email),
                        value = email,
                        onValueChange = { email = it },
                        keyboardType = KeyboardType.Email,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        AppTextField(
                            label = stringResource(R.string.settings_phone),
                            value = phone,
                            onValueChange = { phone = it },
                            keyboardType = KeyboardType.Phone,
                            modifier = Modifier.weight(1f),
                        )
                        AppTextField(
                            label = stringResource(R.string.settings_org_number),
                            value = orgNumber,
                            onValueChange = { orgNumber = it },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    AppTextField(
                        label = stringResource(R.string.settings_bank_account),
                        value = bankAccount,
                        onValueChange = { bankAccount = it },
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        AppDropdown(
                            label = stringResource(R.string.settings_currency),
                            selectedText = currencyLabel(currency, locale),
                            options = SUPPORTED_CURRENCIES.map { it to currencyLabel(it, locale) },
                            onSelected = { currency = it },
                            enabled = !currencyLocked,
                            supportingText = if (currencyLocked) stringResource(R.string.settings_currency_locked) else null,
                            modifier = Modifier.weight(1f),
                        )
                        AppTextField(
                            label = stringResource(R.string.settings_payment_terms),
                            value = termsText,
                            onValueChange = { termsText = it },
                            keyboardType = KeyboardType.Number,
                            supportingText = stringResource(R.string.settings_payment_terms_hint),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    AppTextField(
                        label = stringResource(R.string.settings_payment_instructions),
                        value = paymentInstructions,
                        onValueChange = { paymentInstructions = it },
                        singleLine = false,
                        minLines = 2,
                        maxLines = 4,
                        supportingText = stringResource(R.string.settings_payment_instructions_hint),
                    )
                    Spacer(Modifier.height(12.dp))
                    PrimaryButton(
                        text = stringResource(R.string.settings_save_business),
                        onClick = { saveBusiness() },
                        loading = savingBusiness,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            item { SectionHeading(text = stringResource(R.string.tax_title)) }
            item { TaxSettingsCard(vm = vm, onMessage = { message(it) }) }

            item { SectionHeading(text = stringResource(R.string.settings_defaults_title)) }
            item {
                SectionCard {
                    AppTextField(
                        label = stringResource(R.string.jobs_hourly_rate_currency, currency),
                        value = defaultRateText,
                        onValueChange = { defaultRateText = it },
                        keyboardType = KeyboardType.Decimal,
                        supportingText = stringResource(R.string.settings_default_rate_hint),
                    )
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton(
                        text = stringResource(if (showAdvanced) R.string.common_fewer_options else R.string.settings_advanced_toggle),
                        onClick = { showAdvanced = !showAdvanced },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (showAdvanced) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.settings_advanced_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = extra.secondaryText,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            AppTextField(
                                label = stringResource(R.string.settings_invoice_prefix),
                                value = invoicePrefix,
                                onValueChange = { invoicePrefix = it },
                                supportingText = stringResource(R.string.settings_invoice_prefix_hint),
                                modifier = Modifier.weight(1f),
                            )
                            AppTextField(
                                label = stringResource(R.string.settings_next_invoice_number),
                                value = nextNumberText,
                                onValueChange = { nextNumberText = it },
                                keyboardType = KeyboardType.Number,
                                supportingText = stringResource(R.string.settings_next_invoice_number_hint, invoicePrefix, nextNumberText.trim().toIntOrNull()?.toString()?.padStart(3, '0') ?: "?"),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        AppDropdown(
                            label = stringResource(R.string.settings_date_format),
                            selectedText = dateFormatLabel(dateFormatName),
                            options = DateFormatOption.entries.map { it.name to dateFormatLabel(it.name) },
                            onSelected = { dateFormatName = it },
                        )
                        Spacer(Modifier.height(10.dp))
                        AppDropdown(
                            label = stringResource(R.string.settings_default_payment_method),
                            selectedText = stringResource(paymentMethodRes(defaultMethodName)),
                            options = PaymentMethod.entries.map { it.name to stringResource(paymentMethodRes(it)) },
                            onSelected = { defaultMethodName = it },
                        )
                        Spacer(Modifier.height(12.dp))
                        SwitchRow(
                            title = stringResource(R.string.settings_include_expenses),
                            subtitle = stringResource(R.string.settings_include_expenses_hint),
                            checked = includeExpenses,
                            onCheckedChange = { includeExpenses = it },
                        )
                        if (BuildConfig.SELF_UPDATE_SUPPORTED) {
                            ThinDivider()
                            SwitchRow(
                                title = stringResource(R.string.settings_auto_updates),
                                subtitle = stringResource(R.string.settings_auto_updates_hint),
                                checked = autoCheckUpdates,
                                onCheckedChange = { autoCheckUpdates = it },
                            )
                            ThinDivider()
                            SwitchRow(
                                title = stringResource(R.string.settings_prereleases),
                                subtitle = stringResource(R.string.settings_prereleases_hint),
                                checked = includePrereleases,
                                onCheckedChange = { includePrereleases = it },
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    PrimaryButton(
                        text = stringResource(R.string.settings_save_defaults),
                        onClick = { saveAppDefaults() },
                        loading = savingApp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            item { SectionHeading(text = stringResource(R.string.settings_demo_title)) }
            item {
                SectionCard {
                    Text(
                        text = stringResource(R.string.settings_demo_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = extra.secondaryText,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(
                            if (demoLoaded) R.string.settings_demo_status_loaded else R.string.settings_demo_status_none,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(12.dp))
                    PrimaryButton(
                        text = stringResource(R.string.settings_demo_load),
                        onClick = { loadDemo() },
                        enabled = !demoLoaded && !removingDemo,
                        loading = loadingDemo,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    DangerButton(
                        text = stringResource(R.string.settings_demo_remove),
                        onClick = { showRemoveDemoConfirm = true },
                        enabled = demoLoaded && !loadingDemo && !removingDemo,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            item {
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.settings_about_title), style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = stringResource(R.string.settings_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                                style = MaterialTheme.typography.bodySmall,
                                color = extra.secondaryText,
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.settings_about_text),
                        style = MaterialTheme.typography.bodyMedium,
                        color = extra.secondaryText,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.settings_about_credit),
                        style = MaterialTheme.typography.bodyMedium,
                        color = extra.secondaryText,
                    )
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton(
                        text = stringResource(R.string.settings_privacy_policy),
                        onClick = {
                            runCatching { uriHandler.openUri(PRIVACY_POLICY_URL) }
                                .onFailure { message(context.getString(R.string.error_unknown)) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }

    if (showRemoveDemoConfirm) {
        ConfirmDialog(
            title = stringResource(R.string.settings_demo_remove_confirm_title),
            text = stringResource(R.string.settings_demo_remove_confirm_message),
            confirmLabel = stringResource(R.string.settings_demo_remove_confirm_button),
            destructive = true,
            onDismiss = { showRemoveDemoConfirm = false },
            onConfirm = {
                showRemoveDemoConfirm = false
                removeDemo()
            },
        )
    }
}

@Composable
internal fun SwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val extra = LocalWorkLogColors.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
        }
        Spacer(Modifier.width(10.dp))
        androidx.compose.material3.Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingsNavCard(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    val extra = LocalWorkLogColors.current
    SectionCard(onClick = onClick, contentPadding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Surface(shape = RoundedCornerShape(12.dp), color = extra.accentSoft) {
                Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(10.dp).size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
            }
        }
    }
}

@Composable
private fun dateFormatLabel(name: String): String = stringResource(
    when (DateFormatOption.fromName(name)) {
        DateFormatOption.SYSTEM -> R.string.date_format_system
        DateFormatOption.DMY -> R.string.date_format_dmy
        DateFormatOption.YMD -> R.string.date_format_ymd
        DateFormatOption.DOT -> R.string.date_format_dot
    },
)
