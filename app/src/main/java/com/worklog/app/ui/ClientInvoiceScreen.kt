package com.worklog.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.R
import com.worklog.app.data.repository.ClientInvoiceInput
import com.worklog.app.domain.model.AppLanguage
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.toAppError
import com.worklog.app.domain.usecase.ClientInsightsCalculator
import com.worklog.app.localisation.formatDate
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.todayEpochDay
import com.worklog.app.ui.components.AppDateField
import com.worklog.app.ui.components.AppDropdown
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.BannerTone
import com.worklog.app.ui.components.EmptyState
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.ThinDivider
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.launch

/** One invoice for several finished jobs of the same client. All unpaid jobs are ticked at the start. */
@Composable
fun ClientInvoiceScreen(
    vm: WorkLogViewModel,
    clientId: Long,
    onBack: () -> Unit,
    onCreated: (Long) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val clients by vm.clients.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val prefs by vm.preferences.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dateFormat = DateFormatOption.fromName(settings.dateFormat)
    val client = clients.firstOrNull { it.id == clientId }
    val candidates = remember(jobs, clientId) {
        ClientInsightsCalculator.of(jobs.filter { it.job.clientId == clientId }).invoiceableJobs
    }
    // Jobs the user has unticked. Everything else is in the invoice.
    var unticked by rememberSaveable(clientId) { mutableStateOf(emptyList<Long>()) }
    val today = remember { todayEpochDay() }
    var invoiceDate by rememberSaveable(clientId) { mutableStateOf(today) }
    var dueDate by rememberSaveable(clientId) { mutableStateOf(today + settings.defaultPaymentTermsDays) }
    var languageTag by rememberSaveable(clientId) { mutableStateOf(prefs?.languageTag ?: AppLanguage.ENGLISH.tag) }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val selected = candidates.filter { it.job.id !in unticked }
    val currencies = selected.map { it.job.currency }.distinct()
    val total = selected.sumOf { it.job.totalMinor }
    val businessMissing = settings.businessName.isBlank()
    val canCreate = !saving && !businessMissing && selected.isNotEmpty() && currencies.size == 1 && dueDate >= invoiceDate

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        topBar = { AppTopBar(title = stringResource(R.string.client_invoice_title), subtitle = client?.name, onBack = onBack) },
    ) { padding ->
        if (client == null || candidates.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(
                    icon = Icons.Default.Person,
                    title = stringResource(R.string.client_invoice_none_title),
                    message = stringResource(R.string.client_invoice_none_message),
                    actionLabel = stringResource(R.string.action_back),
                    onAction = onBack,
                )
            }
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (businessMissing) {
                InfoBanner(
                    text = stringResource(R.string.invoice_business_missing),
                    tone = BannerTone.WARNING,
                    actionLabel = stringResource(R.string.invoice_open_settings),
                    onAction = onOpenSettings,
                )
            }
            SectionCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp)) {
                Text(
                    text = stringResource(R.string.client_invoice_pick),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
                candidates.forEachIndexed { index, item ->
                    if (index > 0) ThinDivider(Modifier.padding(horizontal = 16.dp))
                    val checked = item.job.id !in unticked
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Checkbox) {
                                unticked = if (checked) unticked + item.job.id else unticked - item.job.id
                            }
                            .padding(start = 4.dp, end = 16.dp, top = 2.dp, bottom = 2.dp),
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.job.description, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
                            Text(
                                text = formatDate(item.job.jobDate, dateFormat, locale),
                                style = MaterialTheme.typography.bodySmall,
                                color = extra.secondaryText,
                            )
                        }
                        Text(
                            text = formatMoney(item.job.totalMinor, item.job.currency, locale),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            SectionCard {
                AppDateField(
                    label = stringResource(R.string.invoice_date),
                    epochDay = invoiceDate,
                    onDateSelected = {
                        invoiceDate = it
                        if (dueDate < it) dueDate = it
                    },
                    dateFormat = dateFormat,
                )
                Spacer(Modifier.height(10.dp))
                AppDateField(
                    label = stringResource(R.string.invoice_due_date),
                    epochDay = dueDate,
                    onDateSelected = { dueDate = it },
                    isError = dueDate < invoiceDate,
                    supportingText = if (dueDate < invoiceDate) stringResource(R.string.error_invalid_invoice_dates) else null,
                    dateFormat = dateFormat,
                )
                Spacer(Modifier.height(10.dp))
                AppDropdown(
                    label = stringResource(R.string.invoice_language),
                    selectedText = stringResource(if (languageTag == "lt") R.string.language_lithuanian else R.string.language_english),
                    options = listOf(
                        AppLanguage.ENGLISH.tag to stringResource(R.string.language_english),
                        AppLanguage.LITHUANIAN.tag to stringResource(R.string.language_lithuanian),
                    ),
                    onSelected = { languageTag = it },
                )
            }

            if (currencies.size > 1) {
                InfoBanner(text = stringResource(R.string.client_invoice_mixed_currency), tone = BannerTone.WARNING)
            }
            errorMessage?.let { InfoBanner(text = it, tone = BannerTone.ERROR) }

            SectionCard(containerColor = extra.brandSoft) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.client_invoice_count, selected.size),
                        style = MaterialTheme.typography.bodyLarge,
                        color = extra.onBrandSoft,
                        modifier = Modifier.weight(1f),
                    )
                    if (currencies.size == 1) {
                        Text(
                            text = formatMoney(total, currencies.single(), locale),
                            style = MaterialTheme.typography.headlineSmall,
                            color = extra.onBrandSoft,
                        )
                    }
                }
            }
            PrimaryButton(
                text = stringResource(R.string.invoice_builder_create),
                enabled = canCreate,
                loading = saving,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    errorMessage = null
                    saving = true
                    scope.launch {
                        vm.createClientInvoice(
                            ClientInvoiceInput(
                                clientId = clientId,
                                jobIds = selected.map { it.job.id },
                                invoiceDate = invoiceDate,
                                dueDate = dueDate,
                                language = AppLanguage.fromTag(languageTag),
                                paymentInstructions = settings.paymentInstructions,
                            ),
                        ).onSuccess { id ->
                            onMain {
                                saving = false
                                onCreated(id)
                            }
                        }.onFailure { failure ->
                            onMain {
                                saving = false
                                errorMessage = context.getString(appErrorRes(failure.toAppError()))
                            }
                        }
                    }
                },
            )
        }
    }
}
