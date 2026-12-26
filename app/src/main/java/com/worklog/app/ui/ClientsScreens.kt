@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.worklog.app.ui

import android.content.Context
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import com.worklog.app.domain.usecase.ClientInsightsCalculator
import com.worklog.app.ui.components.InitialAvatar
import com.worklog.app.ui.components.ThinDivider
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.R
import com.worklog.app.data.database.ClientEntity
import com.worklog.app.data.repository.ClientInput
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.toAppError
import com.worklog.app.localisation.formatDate
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.moneyToInput
import com.worklog.app.localisation.parseMoneyToMinor
import com.worklog.app.ui.components.AppTextField
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.ConfirmDialog
import com.worklog.app.ui.components.DangerButton
import com.worklog.app.ui.components.EmptyState
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.InvoiceStatusBadge
import com.worklog.app.ui.components.JobSummaryCard
import com.worklog.app.ui.components.KeyValueRow
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.SectionHeading
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.launch

private fun Throwable.clientErrorText(context: Context): String = context.getString(appErrorRes(this.toAppError()))

@Composable
fun ClientsScreen(
    vm: WorkLogViewModel,
    onBack: () -> Unit,
    onOpenClient: (Long) -> Unit,
    onNewClient: () -> Unit,
) {
    val clients by vm.clients.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    var search by rememberSaveable { mutableStateOf("") }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    val filtered = remember(clients, search, showArchived, locale) {
        val query = search.trim().lowercase(locale)
        clients.filter { client ->
            (showArchived || !client.archived) && (
                query.isEmpty() ||
                    client.name.lowercase(locale).contains(query) ||
                    client.companyName.lowercase(locale).contains(query) ||
                    client.contactPerson.lowercase(locale).contains(query) ||
                    client.email.lowercase(locale).contains(query)
                )
        }
    }
    val jobCounts = remember(jobs) { jobs.groupingBy { it.job.clientId }.eachCount() }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        topBar = { AppTopBar(title = stringResource(R.string.clients_title), onBack = onBack) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNewClient,
                containerColor = extra.accent,
                contentColor = extra.onAccent,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.clients_add), fontWeight = FontWeight.SemiBold) },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                AppTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = stringResource(R.string.clients_search),
                    placeholder = stringResource(R.string.clients_search_hint),
                )
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SecondaryButton(
                        text = if (showArchived) stringResource(R.string.clients_hide_archived) else stringResource(R.string.clients_show_archived),
                        onClick = { showArchived = !showArchived },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (filtered.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Default.Person,
                        title = if (clients.isEmpty()) stringResource(R.string.clients_empty_title) else stringResource(R.string.clients_no_matches_title),
                        message = if (clients.isEmpty()) stringResource(R.string.clients_empty_message) else stringResource(R.string.clients_no_matches_message),
                        actionLabel = if (clients.isEmpty()) stringResource(R.string.clients_add) else null,
                        onAction = if (clients.isEmpty()) onNewClient else null,
                    )
                }
            } else {
                items(filtered, key = { "client:${it.id}" }) { client ->
                    SectionCard(onClick = { onOpenClient(client.id) }) {
                        Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(client.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (client.companyName.isNotBlank()) {
                                    Text(client.companyName, style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                val contact = listOf(client.contactPerson, client.phone, client.email).filter { it.isNotBlank() }
                                if (contact.isNotEmpty()) {
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = contact.joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extra.secondaryText,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                if (client.archived) {
                                    InfoBanner(text = stringResource(R.string.clients_archived_badge), modifier = Modifier.fillMaxWidth(0.4f))
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            if (client.defaultHourlyRateMinor != null) {
                                Text(
                                    text = stringResource(
                                        R.string.clients_default_rate_value,
                                        formatMoney(client.defaultHourlyRateMinor, settings.currency, locale),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extra.secondaryText,
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                            Text(
                                text = stringResource(R.string.clients_job_count, jobCounts[client.id] ?: 0),
                                style = MaterialTheme.typography.bodySmall,
                                color = extra.secondaryText,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ClientDetailScreen(
    vm: WorkLogViewModel,
    clientId: Long,
    onBack: () -> Unit,
    onEdit: (Long) -> Unit,
    onNewJob: (Long) -> Unit,
    onOpenJob: (Long) -> Unit,
    onOpenInvoice: (Long) -> Unit,
    onMakeInvoice: (Long) -> Unit = {},
) {
    val clients by vm.clients.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val invoices by vm.invoices.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val client = clients.firstOrNull { it.id == clientId }
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val dateFormat = DateFormatOption.fromName(settings.dateFormat)
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showArchiveOffer by remember { mutableStateOf(false) }

    val clientJobs = remember(jobs, clientId) { jobs.filter { it.job.clientId == clientId } }
    val insights = remember(clientJobs) { ClientInsightsCalculator.of(clientJobs) }
    val clientInvoices = invoices.filter { it.invoice.clientId == clientId }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        topBar = {
            AppTopBar(
                title = stringResource(R.string.client_detail_title),
                onBack = onBack,
                actions = {
                    if (client != null) {
                        IconButton(onClick = { onEdit(client.id) }) {
                            Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.action_edit))
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (client == null) {
            Column(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(
                    icon = Icons.Default.Person,
                    title = stringResource(R.string.client_not_found_title),
                    message = stringResource(R.string.client_not_found_message),
                    actionLabel = stringResource(R.string.action_back),
                    onAction = onBack,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    SectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            InitialAvatar(client.name, modifier = Modifier.size(56.dp))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(client.name, style = MaterialTheme.typography.titleLarge)
                                if (client.companyName.isNotBlank()) {
                                    Text(client.companyName, style = MaterialTheme.typography.titleSmall, color = extra.secondaryText)
                                }
                                if (client.archived) {
                                    Text(
                                        stringResource(R.string.clients_archived_badge),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = extra.onWarningContainer,
                                    )
                                }
                            }
                        }
                        val phone = client.phone.trim()
                        val email = client.email.trim()
                        val address = client.billingAddress.trim()
                        if (phone.isNotEmpty() || email.isNotEmpty() || address.isNotEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            // Buttons keep their natural width and wrap to a new line on narrow screens.
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                if (phone.isNotEmpty()) {
                                    ContactAction(Icons.Default.Call, stringResource(R.string.client_action_call), Modifier.widthIn(min = 76.dp)) {
                                        openIntent(context, Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null)))
                                    }
                                    ContactAction(Icons.AutoMirrored.Filled.Send, stringResource(R.string.client_action_text), Modifier.widthIn(min = 76.dp)) {
                                        openIntent(context, Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", phone, null)))
                                    }
                                }
                                if (email.isNotEmpty()) {
                                    ContactAction(Icons.Default.Email, stringResource(R.string.client_action_email), Modifier.widthIn(min = 76.dp)) {
                                        openIntent(context, Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", email, null)))
                                    }
                                }
                                if (address.isNotEmpty()) {
                                    ContactAction(Icons.Default.Place, stringResource(R.string.client_action_directions), Modifier.widthIn(min = 76.dp)) {
                                        openIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(address))))
                                    }
                                }
                            }
                        }
                        val details = listOfNotNull(
                            client.contactPerson.takeIf { it.isNotBlank() }?.let { stringResource(R.string.clients_contact_person) to it },
                            phone.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.clients_phone) to it },
                            email.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.clients_email) to it },
                            address.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.clients_billing_address) to it },
                            client.orgNumber.takeIf { it.isNotBlank() }?.let { stringResource(R.string.clients_org_number) to it },
                        )
                        if (details.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            details.forEach { (label, value) -> KeyValueRow(label, value) }
                        }
                        if (client.notes.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(stringResource(R.string.common_notes), style = MaterialTheme.typography.titleSmall)
                            Text(client.notes, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }

                item {
                    SectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    stringResource(R.string.client_owed_now),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = extra.secondaryText,
                                )
                                Text(
                                    formatMoney(insights.owedMinor, settings.currency, locale),
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = if (insights.owedMinor > 0) extra.onWarningContainer else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    stringResource(R.string.client_total_paid),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = extra.secondaryText,
                                )
                                Text(
                                    formatMoney(insights.paidMinor, settings.currency, locale),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = extra.success,
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        ThinDivider()
                        Spacer(Modifier.height(4.dp))
                        KeyValueRow(stringResource(R.string.client_jobs_completed), insights.completedJobs.toString())
                        (insights.usualRateMinor ?: client.defaultHourlyRateMinor)?.let {
                            KeyValueRow(stringResource(R.string.client_usual_rate), formatMoney(it, settings.currency, locale))
                        }
                        insights.typicalPayDays?.let { days ->
                            KeyValueRow(
                                stringResource(R.string.client_pays_label),
                                if (days == 0) {
                                    stringResource(R.string.client_pays_same_day)
                                } else {
                                    pluralStringResource(R.plurals.client_pays_days, days, days)
                                },
                            )
                        }
                        if (insights.invoiceableJobs.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            SecondaryButton(
                                text = stringResource(R.string.client_make_invoice, insights.invoiceableJobs.size),
                                onClick = { onMakeInvoice(client.id) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                item {
                    PrimaryButton(text = stringResource(R.string.clients_new_job), onClick = { onNewJob(client.id) })
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        SecondaryButton(
                            text = if (client.archived) stringResource(R.string.action_restore) else stringResource(R.string.action_archive),
                            onClick = {
                                scope.launch {
                                    vm.setClientArchived(client.id, !client.archived).onFailure { error ->
                                        snackbar.showSnackbar(error.clientErrorText(context))
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        DangerButton(
                            text = stringResource(R.string.action_delete),
                            onClick = { showDeleteConfirm = true },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                item { SectionHeading(text = stringResource(R.string.client_job_history)) }
                if (clientJobs.isEmpty()) {
                    item {
                        Text(stringResource(R.string.client_no_jobs), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                    }
                } else {
                    items(clientJobs, key = { "clientJob:${it.job.id}" }) { jobItem ->
                        JobSummaryCard(
                            item = jobItem,
                            dateFormat = dateFormat,
                            locale = locale,
                            onClick = { onOpenJob(jobItem.job.id) },
                        )
                    }
                }

                item { SectionHeading(text = stringResource(R.string.client_invoice_history)) }
                if (clientInvoices.isEmpty()) {
                    item {
                        Text(stringResource(R.string.client_no_invoices), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                    }
                } else {
                    items(clientInvoices, key = { "clientInvoice:${it.invoice.id}" }) { invoiceItem ->
                        SectionCard(onClick = { onOpenInvoice(invoiceItem.invoice.id) }) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f)) {
                                    Text(invoiceItem.invoice.invoiceNumber, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = stringResource(R.string.invoice_dated, formatDate(invoiceItem.invoice.invoiceDate, dateFormat, locale)),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extra.secondaryText,
                                    )
                                }
                                InvoiceStatusBadge(invoiceItem.financials.displayStatus)
                            }
                            Spacer(Modifier.height(6.dp))
                            KeyValueRow(
                                stringResource(R.string.invoice_balance_due),
                                formatMoney(invoiceItem.financials.balanceMinor, invoiceItem.invoice.currency, locale),
                                bold = true,
                            )
                        }
                    }
                }
            }
        }
    }

    if (client != null && showDeleteConfirm) {
        ConfirmDialog(
            title = stringResource(R.string.clients_delete_title),
            text = stringResource(R.string.clients_delete_message, client.name),
            confirmLabel = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { showDeleteConfirm = false },
            onConfirm = {
                showDeleteConfirm = false
                scope.launch {
                    vm.deleteClient(client.id)
                        .onSuccess { onBack() }
                        .onFailure { error ->
                            if (error.toAppError() == AppError.CLIENT_HAS_RECORDS) {
                                showArchiveOffer = true
                            } else {
                                snackbar.showSnackbar(error.clientErrorText(context))
                            }
                        }
                }
            },
        )
    }
    if (client != null && showArchiveOffer) {
        ConfirmDialog(
            title = stringResource(R.string.clients_has_records_title),
            text = stringResource(R.string.clients_has_records_message),
            confirmLabel = stringResource(R.string.action_archive),
            onDismiss = { showArchiveOffer = false },
            onConfirm = {
                showArchiveOffer = false
                scope.launch {
                    vm.setClientArchived(client.id, true)
                        .onSuccess { snackbar.showSnackbar(context.getString(R.string.clients_archived_done)) }
                        .onFailure { error -> snackbar.showSnackbar(error.clientErrorText(context)) }
                }
            },
        )
    }
}

@Composable
fun ClientFormScreen(
    vm: WorkLogViewModel,
    clientId: Long?,
    onBack: () -> Unit,
    onSaved: (Long) -> Unit,
) {
    val clients by vm.clients.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val existing = if (clientId != null) clients.firstOrNull { it.id == clientId } else null
    if (clientId != null && existing == null) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = extra.background,
            topBar = { AppTopBar(title = stringResource(R.string.clients_edit_title), onBack = onBack) },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(
                    icon = Icons.Default.Person,
                    title = stringResource(R.string.client_not_found_title),
                    message = stringResource(R.string.client_not_found_message),
                    actionLabel = stringResource(R.string.action_back),
                    onAction = onBack,
                )
            }
        }
    } else {
        ClientFormContent(vm, existing, onBack, onSaved)
    }
}

@Composable
private fun ClientFormContent(
    vm: WorkLogViewModel,
    existing: ClientEntity?,
    onBack: () -> Unit,
    onSaved: (Long) -> Unit,
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val currency = settings.currency

    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var companyName by rememberSaveable { mutableStateOf(existing?.companyName ?: "") }
    var contactPerson by rememberSaveable { mutableStateOf(existing?.contactPerson ?: "") }
    var email by rememberSaveable { mutableStateOf(existing?.email ?: "") }
    var phone by rememberSaveable { mutableStateOf(existing?.phone ?: "") }
    var billingAddress by rememberSaveable { mutableStateOf(existing?.billingAddress ?: "") }
    var orgNumber by rememberSaveable { mutableStateOf(existing?.orgNumber ?: "") }
    var rateText by rememberSaveable { mutableStateOf(existing?.defaultHourlyRateMinor?.let { moneyToInput(it) } ?: "") }
    var notes by rememberSaveable { mutableStateOf(existing?.notes ?: "") }
    var saving by remember { mutableStateOf(false) }

    fun save() {
        if (name.isBlank()) {
            scope.launch { snackbar.showSnackbar(context.getString(R.string.error_name_required)) }
            return
        }
        val rateMinor: Long? = if (rateText.isBlank()) null else parseMoneyToMinor(rateText)
        if (rateText.isNotBlank() && rateMinor == null) {
            scope.launch { snackbar.showSnackbar(context.getString(R.string.error_invalid_rate)) }
            return
        }
        val input = ClientInput(
            name = name,
            companyName = companyName,
            contactPerson = contactPerson,
            email = email,
            phone = phone,
            billingAddress = billingAddress,
            orgNumber = orgNumber,
            defaultHourlyRateMinor = rateMinor,
            notes = notes,
        )
        saving = true
        scope.launch {
            vm.saveClient(input, existing?.id)
                .onSuccess { id ->
                    onMain {
                        saving = false
                        onSaved(id)
                    }
                }
                .onFailure { error ->
                    onMain { saving = false }
                    snackbar.showSnackbar(error.clientErrorText(context))
                }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        topBar = {
            AppTopBar(
                title = stringResource(if (existing == null) R.string.clients_add_title else R.string.clients_edit_title),
                onBack = onBack,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard {
                Text(stringResource(R.string.client_section_info), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                AppTextField(label = stringResource(R.string.clients_name) + " *", value = name, onValueChange = { name = it })
                Spacer(Modifier.height(10.dp))
                AppTextField(label = stringResource(R.string.clients_company), value = companyName, onValueChange = { companyName = it })
                Spacer(Modifier.height(10.dp))
                AppTextField(label = stringResource(R.string.clients_contact_person), value = contactPerson, onValueChange = { contactPerson = it })
            }
            SectionCard {
                Text(stringResource(R.string.client_section_contact), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                AppTextField(
                    label = stringResource(R.string.clients_email),
                    value = email,
                    onValueChange = { email = it },
                    keyboardType = KeyboardType.Email,
                )
                Spacer(Modifier.height(10.dp))
                AppTextField(
                    label = stringResource(R.string.clients_phone),
                    value = phone,
                    onValueChange = { phone = it },
                    keyboardType = KeyboardType.Phone,
                )
                Spacer(Modifier.height(10.dp))
                AppTextField(
                    label = stringResource(R.string.clients_billing_address),
                    value = billingAddress,
                    onValueChange = { billingAddress = it },
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                )
                Spacer(Modifier.height(10.dp))
                AppTextField(label = stringResource(R.string.clients_org_number), value = orgNumber, onValueChange = { orgNumber = it })
            }
            SectionCard {
                AppTextField(
                    label = stringResource(R.string.clients_default_rate_currency, currency),
                    value = rateText,
                    onValueChange = { rateText = it },
                    keyboardType = KeyboardType.Decimal,
                )
                Spacer(Modifier.height(10.dp))
                AppTextField(
                    label = stringResource(R.string.common_notes),
                    value = notes,
                    onValueChange = { notes = it },
                    singleLine = false,
                    minLines = 2,
                    maxLines = 5,
                )
            }
            PrimaryButton(text = stringResource(R.string.clients_save), onClick = { save() }, loading = saving)
            SecondaryButton(text = stringResource(R.string.action_cancel), onClick = onBack, enabled = !saving)
        }
    }
}

@Composable
private fun ContactAction(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val extra = LocalWorkLogColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = extra.brandSoft,
        contentColor = extra.onBrandSoft,
        modifier = modifier.heightIn(min = 60.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.height(4.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun openIntent(context: Context, intent: Intent) {
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.client_action_no_app, Toast.LENGTH_SHORT).show()
    }
}
