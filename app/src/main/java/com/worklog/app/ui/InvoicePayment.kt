package com.worklog.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.R
import com.worklog.app.data.repository.InvoicePaymentInput
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.InvoiceItem
import com.worklog.app.domain.model.PaymentMethod
import com.worklog.app.domain.model.toAppError
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.moneyToInput
import com.worklog.app.localisation.parseMoneyToMinor
import com.worklog.app.localisation.todayEpochDay
import com.worklog.app.ui.components.AppDateField
import com.worklog.app.ui.components.AppDropdown
import com.worklog.app.ui.components.AppTextField
import com.worklog.app.ui.components.BannerTone
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.launch

/** Records money received for a whole invoice. The app shares it out over the invoice's jobs. */
@Composable
fun InvoicePaymentDialog(
    vm: WorkLogViewModel,
    item: InvoiceItem,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dateFormat = DateFormatOption.fromName(settings.dateFormat)
    val invoice = item.invoice
    val balance = item.financials.balanceMinor.coerceAtLeast(0L)

    var date by rememberSaveable { mutableStateOf(todayEpochDay()) }
    var amountText by rememberSaveable { mutableStateOf(if (balance > 0) moneyToInput(balance) else "") }
    var methodName by rememberSaveable { mutableStateOf(settings.defaultPaymentMethod) }
    var reference by rememberSaveable { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun submit() {
        errorMessage = null
        val amount = parseMoneyToMinor(amountText)
        if (amount == null || amount <= 0L) {
            errorMessage = context.getString(R.string.error_invalid_payment_amount)
            return
        }
        saving = true
        scope.launch {
            vm.recordInvoicePayment(
                InvoicePaymentInput(
                    invoiceId = invoice.id,
                    date = date,
                    amountMinor = amount,
                    method = PaymentMethod.entries.firstOrNull { it.name == methodName } ?: PaymentMethod.OTHER,
                    reference = reference,
                ),
            ).onSuccess {
                onMain {
                    saving = false
                    onSaved()
                }
            }.onFailure { error ->
                onMain {
                    saving = false
                    errorMessage = context.getString(appErrorRes(error.toAppError()))
                }
            }
        }
    }

    Dialog(onDismissRequest = { if (!saving) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            shape = RoundedCornerShape(20.dp),
            color = extra.card,
        ) {
            Column(
                modifier = Modifier.imePadding().verticalScroll(rememberScrollState()).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(R.string.payments_add_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    text = stringResource(
                        R.string.invoice_payment_for,
                        invoice.invoiceNumber,
                        formatMoney(balance, invoice.currency, locale),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = extra.secondaryText,
                )
                AppTextField(
                    label = stringResource(R.string.payments_amount_currency, invoice.currency),
                    value = amountText,
                    onValueChange = { amountText = it },
                    keyboardType = KeyboardType.Decimal,
                )
                AppDateField(
                    label = stringResource(R.string.payments_date),
                    epochDay = date,
                    onDateSelected = { date = it },
                    dateFormat = dateFormat,
                )
                AppDropdown(
                    label = stringResource(R.string.payments_method),
                    selectedText = stringResource(paymentMethodRes(methodName)),
                    options = PaymentMethod.entries.map { it to stringResource(paymentMethodRes(it)) },
                    onSelected = { methodName = it.name },
                )
                AppTextField(
                    label = stringResource(R.string.payments_reference),
                    value = reference,
                    onValueChange = { reference = it },
                )
                errorMessage?.let { InfoBanner(text = it, tone = BannerTone.ERROR) }
                PrimaryButton(
                    text = stringResource(R.string.payments_save_new),
                    onClick = { submit() },
                    loading = saving,
                    modifier = Modifier.fillMaxWidth(),
                )
                SecondaryButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = onDismiss,
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
