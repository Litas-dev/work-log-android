package com.worklog.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.R
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.toAppError
import com.worklog.app.localisation.formatDate
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.BannerTone
import com.worklog.app.ui.components.ConfirmDialog
import com.worklog.app.ui.components.DangerButton
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.KeyValueRow
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.SectionHeading
import com.worklog.app.ui.theme.LocalWorkLogColors
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// Backup and restore
// ---------------------------------------------------------------------------

@Composable
fun BackupScreen(
    vm: WorkLogViewModel,
    onBack: () -> Unit,
) {
    val extra = LocalWorkLogColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var busy by remember { mutableStateOf(false) }
    var showRestoreConfirm by remember { mutableStateOf(false) }

    fun showError(error: Throwable) {
        scope.launch { snackbar.showSnackbar(context.getString(appErrorRes(error.toAppError()))) }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                vm.exportBackup(uri)
                    .onSuccess { snackbar.showSnackbar(context.getString(R.string.backup_export_done)) }
                    .onFailure { showError(it) }
                busy = false
            }
        }
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                vm.restoreBackup(uri)
                    .onSuccess { restored ->
                        snackbar.showSnackbar(
                            context.getString(R.string.backup_restore_done, restored.clients, restored.jobs, restored.invoices),
                        )
                    }
                    .onFailure { showError(it) }
                busy = false
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        topBar = { AppTopBar(title = stringResource(R.string.backup_title), onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InfoBanner(text = stringResource(R.string.backup_intro))
            SectionCard {
                Text(stringResource(R.string.backup_drive_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.backup_drive_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = extra.secondaryText,
                )
                Spacer(Modifier.height(12.dp))
                PrimaryButton(
                    text = stringResource(R.string.backup_drive_save_button),
                    onClick = { exportLauncher.launch(vm.backupFileName()) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                SecondaryButton(
                    text = stringResource(R.string.backup_drive_restore_button),
                    onClick = { showRestoreConfirm = true },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            SectionCard {
                Text(stringResource(R.string.backup_export_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.backup_export_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = extra.secondaryText,
                )
                Spacer(Modifier.height(12.dp))
                PrimaryButton(
                    text = stringResource(R.string.backup_export_button),
                    onClick = { exportLauncher.launch(vm.backupFileName()) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            SectionCard {
                Text(stringResource(R.string.backup_restore_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.backup_restore_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = extra.secondaryText,
                )
                Spacer(Modifier.height(10.dp))
                InfoBanner(text = stringResource(R.string.backup_restore_warning), tone = BannerTone.WARNING)
                Spacer(Modifier.height(12.dp))
                DangerButton(
                    text = stringResource(R.string.backup_restore_button),
                    onClick = { showRestoreConfirm = true },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (busy) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.backup_working), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                }
            }
            InfoBanner(text = stringResource(R.string.backup_format_note))
        }
    }

    if (showRestoreConfirm) {
        ConfirmDialog(
            title = stringResource(R.string.backup_restore_confirm_title),
            text = stringResource(R.string.backup_restore_confirm_message),
            confirmLabel = stringResource(R.string.backup_restore_confirm_button),
            destructive = true,
            onDismiss = { showRestoreConfirm = false },
            onConfirm = {
                showRestoreConfirm = false
                restoreLauncher.launch(arrayOf("*/*"))
            },
        )
    }
}

// ---------------------------------------------------------------------------
// GitHub updates
// ---------------------------------------------------------------------------

@Composable
fun UpdateScreen(
    vm: WorkLogViewModel,
    onBack: () -> Unit,
) {
    val state by vm.updateState.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val latest = state.latestRelease
    val phase = state.phase
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.refreshUpdateEnvironment()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) { vm.refreshUpdateEnvironment() }

    val sizeText = remember(latest?.apkSizeBytes, locale) {
        latest?.apkSizeBytes?.takeIf { it > 0L }?.let { String.format(locale, "%.1f", it / 1048576.0) }
    }
    val publishedText = remember(latest?.publishedAt) {
        latest?.publishedAt?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { Instant.parse(raw).atZone(ZoneId.systemDefault()).toLocalDate() }.getOrNull()
                ?.let { formatDate(it.toEpochDay(), DateFormatOption.SYSTEM, locale) }
                ?: raw.take(10)
        }
    }

    fun canOpenInstallerFromError(): Boolean =
        state.error == AppError.INSTALLER_UNAVAILABLE && latest != null

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        topBar = { AppTopBar(title = stringResource(R.string.update_title), onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard {
                Text(stringResource(R.string.update_status_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                KeyValueRow(stringResource(R.string.update_current_version), state.currentVersionName)
                if (latest != null) {
                    KeyValueRow(stringResource(R.string.update_latest_version), latest.versionName)
                    if (sizeText != null) {
                        KeyValueRow(stringResource(R.string.update_download_size), stringResource(R.string.update_size_mb, sizeText))
                    }
                    if (publishedText != null) {
                        KeyValueRow(stringResource(R.string.update_published), publishedText)
                    }
                }
            }

            PrimaryButton(
                text = stringResource(R.string.update_check_button),
                onClick = { vm.checkForUpdates(true) },
                loading = phase == UpdatePhase.CHECKING,
                enabled = phase !in setOf(
                    UpdatePhase.CHECKING,
                    UpdatePhase.DOWNLOADING,
                    UpdatePhase.READY_TO_INSTALL,
                    UpdatePhase.INSTALLER_OPENED,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            when (phase) {
                UpdatePhase.IDLE -> {
                    InfoBanner(text = stringResource(R.string.update_idle_hint))
                }
                UpdatePhase.CHECKING -> {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(R.string.update_checking), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                    }
                }
                UpdatePhase.UP_TO_DATE -> {
                    InfoBanner(
                        text = latest?.let { stringResource(R.string.update_up_to_date, it.versionName) }
                            ?: stringResource(R.string.update_up_to_date_no_release),
                        tone = BannerTone.SUCCESS,
                    )
                }
                UpdatePhase.AVAILABLE -> {
                    InfoBanner(
                        text = stringResource(R.string.update_available, latest?.versionName ?: ""),
                        tone = BannerTone.INFO,
                    )
                    PrimaryButton(
                        text = stringResource(R.string.update_download_button),
                        onClick = { vm.downloadAndInstallUpdate() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                UpdatePhase.DOWNLOADING -> {
                    SectionCard {
                        Text(stringResource(R.string.update_downloading), style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { state.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(8.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.update_progress, (state.progress * 100f).roundToInt()),
                            style = MaterialTheme.typography.bodySmall,
                            color = extra.secondaryText,
                        )
                    }
                }
                UpdatePhase.READY_TO_INSTALL -> {
                    if (!state.canInstallPackages) {
                        InfoBanner(text = stringResource(R.string.error_install_permission_required), tone = BannerTone.WARNING)
                        PrimaryButton(
                            text = stringResource(R.string.update_allow_install),
                            onClick = { vm.openInstallPermissionSettings() },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        InfoBanner(text = stringResource(R.string.update_ready_hint), tone = BannerTone.SUCCESS)
                        PrimaryButton(
                            text = stringResource(R.string.update_install_button),
                            onClick = { vm.installUpdate() },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                UpdatePhase.INSTALLER_OPENED -> {
                    InfoBanner(text = stringResource(R.string.update_installer_opened), tone = BannerTone.INFO)
                    SecondaryButton(
                        text = stringResource(R.string.update_open_installer_again),
                        onClick = { vm.installUpdate() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                UpdatePhase.ERROR -> {
                    InfoBanner(
                        text = state.error?.let { appErrorMessage(it) } ?: stringResource(R.string.error_unknown),
                        tone = BannerTone.ERROR,
                    )
                    when {
                        state.error == AppError.INSTALL_PERMISSION_REQUIRED -> {
                            PrimaryButton(
                                text = stringResource(R.string.update_allow_install),
                                onClick = { vm.openInstallPermissionSettings() },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        canOpenInstallerFromError() -> {
                            PrimaryButton(
                                text = stringResource(R.string.update_open_installer),
                                onClick = { vm.installUpdate() },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            SecondaryButton(
                                text = stringResource(R.string.update_download_button),
                                onClick = { vm.downloadAndInstallUpdate() },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        state.isUpdateAvailable && latest != null -> {
                            PrimaryButton(
                                text = stringResource(R.string.update_download_button),
                                onClick = { vm.downloadAndInstallUpdate() },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            if (latest != null && latest.notes.isNotBlank()) {
                SectionCard {
                    Text(stringResource(R.string.update_release_notes), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(latest.notes, style = MaterialTheme.typography.bodyMedium)
                }
            }
            SectionHeading(text = stringResource(R.string.update_how_title))
            InfoBanner(text = stringResource(R.string.update_permission_explainer))
            InfoBanner(text = stringResource(R.string.update_prerelease_note))
            InfoBanner(text = stringResource(R.string.update_data_note), tone = BannerTone.SUCCESS)
        }
    }
}
