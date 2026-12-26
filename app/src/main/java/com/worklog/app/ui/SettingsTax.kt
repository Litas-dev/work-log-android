package com.worklog.app.ui

import androidx.biometric.BiometricManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.R
import com.worklog.app.domain.model.DistanceUnit
import com.worklog.app.domain.model.toAppError
import com.worklog.app.localisation.decimalToInput
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.moneyToInput
import com.worklog.app.localisation.parseDecimalInput
import com.worklog.app.localisation.parseMoneyToMinor
import com.worklog.app.ui.components.AppTextField
import com.worklog.app.ui.components.ChoiceChip
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.ThinDivider
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.launch

/** Authenticators the app lock accepts: fingerprint or face, or the phone's PIN, pattern or password. */
const val APP_LOCK_AUTHENTICATORS =
    BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL

/** VAT and mileage settings. Simple by default: VAT fields show only for VAT-registered users. */
@Composable
fun TaxSettingsCard(vm: WorkLogViewModel, onMessage: (String) -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var seeded by rememberSaveable { mutableStateOf(false) }
    var vatRegistered by rememberSaveable { mutableStateOf(false) }
    var vatNumber by rememberSaveable { mutableStateOf("") }
    var vatRateText by rememberSaveable { mutableStateOf("20") }
    var unitName by rememberSaveable { mutableStateOf(DistanceUnit.MI.name) }
    var mileageRateText by rememberSaveable { mutableStateOf("0.45") }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(settings, seeded) {
        if (!seeded) {
            vatRegistered = settings.vatRegistered
            vatNumber = settings.vatNumber
            vatRateText = decimalToInput(settings.vatRatePercent)
            unitName = DistanceUnit.fromName(settings.distanceUnit).name
            mileageRateText = moneyToInput(settings.mileageRateMinor)
            seeded = true
        }
    }

    fun save() {
        val rate = parseDecimalInput(vatRateText)?.toDouble()
        if (vatRegistered && (rate == null || rate < 0.0 || rate > 100.0)) {
            onMessage(context.getString(R.string.error_invalid_vat_rate))
            return
        }
        val mileage = if (mileageRateText.isBlank()) 0L else parseMoneyToMinor(mileageRateText)
        if (mileage == null || mileage < 0L) {
            onMessage(context.getString(R.string.error_invalid_mileage_rate))
            return
        }
        saving = true
        scope.launch {
            vm.saveSettings(
                settings.copy(
                    vatRegistered = vatRegistered,
                    vatNumber = vatNumber.trim(),
                    vatRatePercent = rate ?: settings.vatRatePercent,
                    distanceUnit = unitName,
                    mileageRateMinor = mileage,
                ),
            ).onSuccess { onMessage(context.getString(R.string.settings_saved)) }
                .onFailure { onMessage(context.getString(appErrorRes(it.toAppError()))) }
            saving = false
        }
    }

    SectionCard {
        SwitchRow(
            title = stringResource(R.string.tax_vat_registered),
            subtitle = stringResource(R.string.tax_vat_registered_hint),
            checked = vatRegistered,
            onCheckedChange = { vatRegistered = it },
        )
        if (vatRegistered) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                AppTextField(
                    label = stringResource(R.string.tax_vat_number),
                    value = vatNumber,
                    onValueChange = { vatNumber = it },
                    modifier = Modifier.weight(1.4f),
                )
                AppTextField(
                    label = stringResource(R.string.tax_vat_rate),
                    value = vatRateText,
                    onValueChange = { vatRateText = it },
                    keyboardType = KeyboardType.Decimal,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        ThinDivider()
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.tax_mileage_title), style = MaterialTheme.typography.titleSmall)
        Text(
            text = stringResource(R.string.tax_mileage_hint),
            style = MaterialTheme.typography.bodySmall,
            color = extra.secondaryText,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ChoiceChip(
                label = stringResource(R.string.tax_unit_miles),
                selected = unitName == DistanceUnit.MI.name,
                onClick = { unitName = DistanceUnit.MI.name },
                modifier = Modifier.weight(1f),
            )
            ChoiceChip(
                label = stringResource(R.string.tax_unit_km),
                selected = unitName == DistanceUnit.KM.name,
                onClick = { unitName = DistanceUnit.KM.name },
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(10.dp))
        AppTextField(
            label = stringResource(
                if (unitName == DistanceUnit.KM.name) R.string.tax_mileage_rate_km else R.string.tax_mileage_rate_mi,
                settings.currency,
            ),
            value = mileageRateText,
            onValueChange = { mileageRateText = it },
            keyboardType = KeyboardType.Decimal,
            supportingText = stringResource(
            R.string.tax_mileage_rate_hint,
            formatMoney(45, "GBP", locale),
            formatMoney(28, "GBP", locale),
        ),
        )
        Spacer(Modifier.height(12.dp))
        PrimaryButton(
            text = stringResource(R.string.tax_save),
            onClick = { save() },
            loading = saving,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** On/off switch for the app lock. It turns on only when the phone has a screen lock. */
@Composable
fun AppLockSwitch(enabled: Boolean, onChange: (Boolean) -> Unit, onUnavailable: () -> Unit) {
    val context = LocalContext.current
    SwitchRow(
        title = stringResource(R.string.app_lock_title),
        subtitle = stringResource(R.string.app_lock_desc),
        checked = enabled,
        onCheckedChange = { checked ->
            if (!checked) {
                onChange(false)
            } else if (BiometricManager.from(context).canAuthenticate(APP_LOCK_AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS) {
                onChange(true)
            } else {
                onUnavailable()
            }
        },
    )
}
