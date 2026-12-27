package tw.com.investlife.ui.tools.settings

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import tw.com.investlife.BuildConfig
import tw.com.investlife.R
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.ThemeMode
import tw.com.investlife.domain.update.AppUpdateState
import tw.com.investlife.security.BiometricLockManager
import tw.com.investlife.security.LockAvailability
import tw.com.investlife.ui.components.CollapsibleCard
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.SettingActionRow
import tw.com.investlife.ui.components.SettingSwitchRow
import tw.com.investlife.ui.input.OnDeviceSpeechAvailability
import tw.com.investlife.ui.input.SpeechModelDownload
import tw.com.investlife.ui.input.rememberOnDeviceSpeechState
import tw.com.investlife.ui.input.speechDownloadMessage
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.ui.update.updateFailureMessage
import java.time.format.DateTimeFormatter

@Composable
internal fun DisplaySection(prefs: AppPreferences, viewModel: SettingsViewModel) {
    MetricCard(title = stringResource(R.string.settings_card_display)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ThemeMode.entries) { mode ->
                val labelRes = when (mode) {
                    ThemeMode.DARK -> R.string.settings_theme_dark
                    ThemeMode.LIGHT -> R.string.settings_theme_light
                    ThemeMode.SYSTEM -> R.string.settings_theme_system
                }
                FilterChip(
                    selected = prefs.themeMode == mode,
                    onClick = { viewModel.setThemeMode(mode) },
                    label = { Text(stringResource(labelRes)) },
                )
            }
        }
        SettingSwitchRow(
            title = stringResource(R.string.settings_show_home_xirr),
            checked = prefs.showHomeAnnualizedReturn,
            onCheckedChange = viewModel::setShowHomeAnnualized,
        )
        SettingSwitchRow(
            title = stringResource(R.string.settings_pin_inventory_bar),
            checked = prefs.pinInventorySummaryBar,
            onCheckedChange = viewModel::setPinInventorySummaryBar,
        )
        SettingSwitchRow(
            title = stringResource(R.string.settings_keep_screen_on),
            checked = prefs.keepScreenOn,
            onCheckedChange = viewModel::setKeepScreenOn,
        )
    }
}

@Composable
internal fun SecuritySection(prefs: AppPreferences, viewModel: SettingsViewModel) {
    val context = LocalContext.current
    MetricCard(title = stringResource(R.string.settings_card_security)) {
        SettingSwitchRow(
            title = stringResource(R.string.settings_global_privacy_mask),
            checked = prefs.privacyMaskEnabled,
            onCheckedChange = viewModel::setPrivacyMask,
        )
        SettingSwitchRow(
            title = stringResource(R.string.settings_prevent_recents_title),
            subtitle = stringResource(R.string.settings_prevent_recents_subtitle),
            checked = prefs.preventRecentsScreenshot,
            onCheckedChange = viewModel::setPreventRecentsScreenshot,
        )
        val fragmentActivity = context as? FragmentActivity
        val lockManager = remember(fragmentActivity) {
            fragmentActivity?.let { BiometricLockManager(it) }
        }
        val noCredentialMsg = stringResource(R.string.biometric_error_none_enrolled)
        val unsupportedMsg = stringResource(R.string.biometric_error_unsupported)
        val tempUnavailableMsg = stringResource(R.string.biometric_error_temporarily_unavailable)
        val disablePromptSubtitle = stringResource(R.string.biometric_prompt_disable_subtitle)
        val disableCancelledMsg = stringResource(R.string.biometric_disable_cancelled)
        fun availabilityErrorMessage(availability: LockAvailability): String = when (availability) {
            LockAvailability.NoCredentialEnrolled -> noCredentialMsg
            LockAvailability.Unsupported -> unsupportedMsg
            LockAvailability.TemporarilyUnavailable,
            LockAvailability.Available -> tempUnavailableMsg
        }
        val enableUnavailableNoCred = stringResource(
            R.string.biometric_enable_unavailable_format,
            noCredentialMsg,
        )
        val enableUnavailableUnsupported = stringResource(
            R.string.biometric_enable_unavailable_format,
            unsupportedMsg,
        )
        val enableUnavailableTemp = stringResource(
            R.string.biometric_enable_unavailable_format,
            tempUnavailableMsg,
        )
        SettingSwitchRow(
            title = stringResource(R.string.settings_biometric_title),
            subtitle = stringResource(R.string.settings_biometric_subtitle),
            checked = prefs.biometricLockEnabled,
            onCheckedChange = { wantEnabled ->
                val manager = lockManager
                if (manager == null) {
                    viewModel.showMessage(tempUnavailableMsg)
                } else if (wantEnabled) {
                    val availability = manager.checkAvailability()
                    when (availability) {
                        LockAvailability.Available -> viewModel.setBiometricLock(true)
                        LockAvailability.NoCredentialEnrolled -> viewModel.showMessage(enableUnavailableNoCred)
                        LockAvailability.Unsupported -> viewModel.showMessage(enableUnavailableUnsupported)
                        LockAvailability.TemporarilyUnavailable -> viewModel.showMessage(enableUnavailableTemp)
                    }
                } else {
                    val availability = manager.authenticate(
                        subtitle = disablePromptSubtitle,
                        onSuccess = { viewModel.setBiometricLock(false) },
                        onError = { viewModel.showMessage(disableCancelledMsg) },
                    )
                    if (availability != LockAvailability.Available) {
                        viewModel.showMessage(availabilityErrorMessage(availability))
                    }
                }
            },
        )
    }
}

@Composable
internal fun AccountingSection(prefs: AppPreferences, viewModel: SettingsViewModel) {
    val colors = InvestLifeTheme.colors
    MetricCard(title = stringResource(R.string.settings_card_accounting)) {
        SettingSwitchRow(
            title = stringResource(R.string.settings_adjust_div_inventory),
            checked = prefs.adjustCostWithDividendInventory,
            onCheckedChange = viewModel::setAdjustDividendInventory,
        )
        SettingSwitchRow(
            title = stringResource(R.string.settings_adjust_div_realized),
            checked = prefs.adjustCostWithDividendRealized,
            onCheckedChange = viewModel::setAdjustDividendRealized,
        )
        SettingSwitchRow(
            title = stringResource(R.string.settings_include_fee_unrealized),
            checked = prefs.includeFeeDiscountInUnrealized,
            onCheckedChange = viewModel::setIncludeFeeDiscountUnrealized,
        )
        SettingSwitchRow(
            title = stringResource(R.string.settings_manual_lot_title),
            subtitle = stringResource(R.string.settings_manual_lot_subtitle),
            checked = prefs.manualLotSelectionEnabled,
            onCheckedChange = viewModel::setManualLotSelection,
        )
        Text(
            text = stringResource(R.string.settings_fee_rounding_label),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(FeeRoundingMode.entries) { mode ->
                val labelRes = when (mode) {
                    FeeRoundingMode.FLOOR -> R.string.common_rounding_floor
                    FeeRoundingMode.HALF_UP -> R.string.common_rounding_half_up
                    FeeRoundingMode.CEILING -> R.string.common_rounding_ceiling
                }
                FilterChip(
                    selected = prefs.feeRoundingMode == mode,
                    onClick = { viewModel.setFeeRoundingMode(mode) },
                    label = { Text(stringResource(labelRes)) },
                )
            }
        }
    }
}

@Composable
internal fun MarketDataSection(prefs: AppPreferences, isBusy: Boolean, viewModel: SettingsViewModel) {
    val colors = InvestLifeTheme.colors
    val isBundleStale by viewModel.isBundleStale.collectAsStateWithLifecycle()
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    val latestEod = prefs.latestBundleEodDate

    MetricCard(title = stringResource(R.string.settings_card_market_data)) {
        SettingSwitchRow(
            title = stringResource(R.string.settings_auto_refresh_quotes_title),
            subtitle = stringResource(R.string.settings_auto_refresh_quotes_subtitle),
            checked = prefs.autoRefreshQuotesEnabled,
            onCheckedChange = viewModel::setAutoRefreshQuotes,
        )
        SettingSwitchRow(
            title = stringResource(R.string.settings_static_bundle_title),
            subtitle = stringResource(R.string.settings_static_bundle_subtitle),
            checked = prefs.staticBundleEnabled,
            onCheckedChange = viewModel::setStaticBundleEnabled,
        )
        if (prefs.staticBundleEnabled) {
            SettingActionRow(
                title = stringResource(R.string.settings_static_bundle_sync_now_button),
                subtitle = if (latestEod != null) {
                    stringResource(R.string.settings_static_bundle_latest_eod_format, latestEod.format(dateFormatter))
                } else {
                    stringResource(R.string.settings_static_bundle_never_synced)
                },
                enabled = !isBusy,
                onClick = viewModel::syncStaticBundleNow,
            )
            if (isBundleStale) {
                Text(
                    text = stringResource(R.string.settings_static_bundle_stale_warning),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.danger,
                )
            }
        }
        NotificationPermissionRow()
    }
}

/** 尚未允許通知時才出現。 */
@Composable
private fun NotificationPermissionRow() {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }
    var hasRequested by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasPermission = NotificationManagerCompat.from(context).areNotificationsEnabled()
        hasRequested = true
    }
    LifecycleResumeEffect(Unit) {
        hasPermission = NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose { }
    }
    if (hasPermission) return

    // 系統已不再顯示授權對話框時，改開通知設定頁
    val activity = context as? Activity
    val mustOpenSettings = hasRequested && activity != null &&
        !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
    SettingActionRow(
        title = stringResource(
            if (mustOpenSettings) {
                R.string.settings_open_notification_settings
            } else {
                R.string.settings_request_notification_permission
            },
        ),
        subtitle = stringResource(R.string.settings_notification_permission_subtitle),
        onClick = {
            if (mustOpenSettings) {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            } else {
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        },
    )
}

@Composable
internal fun BackupSection(
    isBusy: Boolean,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onWipe: () -> Unit,
) {
    MetricCard(title = stringResource(R.string.settings_card_backup)) {
        if (isBusy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        SettingActionRow(
            title = stringResource(R.string.settings_export_backup),
            subtitle = stringResource(R.string.settings_export_backup_subtitle),
            enabled = !isBusy,
            onClick = onExport,
        )
        SettingActionRow(
            title = stringResource(R.string.settings_import_backup),
            subtitle = stringResource(R.string.settings_import_backup_subtitle),
            enabled = !isBusy,
            onClick = onImport,
        )
        SettingActionRow(
            title = stringResource(R.string.settings_wipe_all_button),
            enabled = !isBusy,
            isDestructive = true,
            onClick = onWipe,
        )
    }
}

@Composable
internal fun UpdateSection(
    prefs: AppPreferences,
    viewModel: SettingsViewModel,
    updateState: AppUpdateState,
    onCheckForUpdate: () -> Unit,
) {
    val isChecking = updateState == AppUpdateState.Checking
    val versionText = stringResource(R.string.settings_current_version_format, BuildConfig.VERSION_NAME)
    val isFailed = updateState is AppUpdateState.Failed && updateState.release == null
    val statusSubtitle = when {
        updateState == AppUpdateState.UpToDate ->
            "$versionText · ${stringResource(R.string.settings_update_up_to_date)}"
        isFailed ->
            "$versionText · ${updateFailureMessage(updateState.reason)}"
        else -> versionText
    }
    MetricCard(title = stringResource(R.string.settings_card_app_update)) {
        SettingActionRow(
            title = stringResource(
                if (isChecking) R.string.settings_update_checking else R.string.settings_check_update_button,
            ),
            subtitle = statusSubtitle,
            subtitleColor = if (isFailed) InvestLifeTheme.colors.danger else InvestLifeTheme.colors.textSecondary,
            enabled = !isChecking,
            onClick = onCheckForUpdate,
        )
        SettingSwitchRow(
            title = stringResource(R.string.settings_auto_update_check_title),
            subtitle = stringResource(R.string.settings_auto_update_check_subtitle),
            checked = prefs.autoUpdateCheckEnabled,
            onCheckedChange = viewModel::setAutoUpdateCheckEnabled,
        )
    }
}

/** 平常用不到的資料維護操作。 */
@Composable
internal fun MaintenanceSection(prefs: AppPreferences, isBusy: Boolean, viewModel: SettingsViewModel) {
    val context = LocalContext.current
    CollapsibleCard(
        title = stringResource(R.string.settings_card_maintenance),
        summary = stringResource(R.string.settings_card_maintenance_summary),
    ) {
        SettingSwitchRow(
            title = stringResource(R.string.settings_yahoo_fallback_title),
            subtitle = stringResource(R.string.settings_yahoo_fallback_subtitle),
            checked = prefs.yahooFallbackEnabled,
            onCheckedChange = viewModel::setYahooFallbackEnabled,
        )
        SettingActionRow(
            title = stringResource(R.string.settings_sync_now_button),
            subtitle = stringResource(R.string.settings_sync_now_subtitle),
            onClick = viewModel::triggerImmediateClosingSync,
        )
        SettingActionRow(
            title = stringResource(R.string.settings_rebuild_snapshots_button),
            subtitle = stringResource(R.string.settings_rebuild_snapshots_subtitle),
            enabled = !isBusy,
            onClick = viewModel::triggerManualSnapshotRebuild,
        )
        SettingActionRow(
            title = stringResource(R.string.settings_advanced_backfill_button),
            subtitle = stringResource(R.string.settings_advanced_backfill_subtitle),
            enabled = !isBusy,
            onClick = viewModel::triggerPerSymbolBackfill,
        )
        SettingActionRow(
            title = stringResource(R.string.settings_app_info_button),
            subtitle = stringResource(R.string.settings_app_info_subtitle),
            onClick = {
                context.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null),
                    ),
                )
            },
        )
    }
}

@Composable
internal fun VoiceSection(prefs: AppPreferences, isBusy: Boolean, viewModel: SettingsViewModel) {
    val context = LocalContext.current
    val failedParseLogCount by viewModel.failedParseLogCount.collectAsStateWithLifecycle()
    val speech = rememberOnDeviceSpeechState()
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri -> uri?.let { viewModel.exportFailedParseLogToUri(context.contentResolver, it) } }
    val voiceStatusText = when (speech.support.availability) {
        OnDeviceSpeechAvailability.CHECKING ->
            stringResource(R.string.settings_voice_status_checking)
        OnDeviceSpeechAvailability.AVAILABLE ->
            stringResource(R.string.settings_voice_status_ready)
        OnDeviceSpeechAvailability.LANGUAGE_NOT_INSTALLED ->
            stringResource(R.string.settings_voice_status_not_installed)
        OnDeviceSpeechAvailability.DOWNLOADING ->
            stringResource(R.string.settings_voice_status_downloading)
        OnDeviceSpeechAvailability.UNKNOWN ->
            stringResource(R.string.settings_voice_status_unknown)
        OnDeviceSpeechAvailability.UNAVAILABLE ->
            stringResource(R.string.settings_voice_status_unavailable)
    }

    val canDownload = speech.support.availability == OnDeviceSpeechAvailability.LANGUAGE_NOT_INSTALLED ||
        speech.support.availability == OnDeviceSpeechAvailability.UNKNOWN
    val installedLanguages = speech.support.installedLanguages.joinToString("、")

    CollapsibleCard(title = stringResource(R.string.settings_card_quick_entry_voice), summary = voiceStatusText) {
        if (canDownload) {
            SettingActionRow(
                title = stringResource(R.string.settings_voice_download_title),
                subtitle = speechDownloadMessage(speech.download)
                    ?: installedLanguages.takeIf { it.isNotEmpty() }
                        ?.let { stringResource(R.string.settings_voice_installed_languages_format, it) },
                enabled = speech.download !is SpeechModelDownload.InProgress,
                onClick = speech::startDownload,
            )
        }
        SettingActionRow(
            title = stringResource(R.string.settings_voice_open_language_settings),
            subtitle = stringResource(R.string.settings_voice_offline_pack_desc),
            onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_LOCALE_SETTINGS)) }
                    .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
            },
        )
        SettingSwitchRow(
            title = stringResource(R.string.settings_failed_parse_log_title),
            subtitle = stringResource(R.string.settings_failed_parse_log_subtitle),
            checked = prefs.failedParseLogEnabled,
            onCheckedChange = viewModel::setFailedParseLogEnabled,
        )
        if (failedParseLogCount > 0) {
            SettingActionRow(
                title = stringResource(R.string.settings_failed_parse_export_button),
                subtitle = stringResource(R.string.settings_failed_parse_log_count_format, failedParseLogCount),
                enabled = !isBusy,
                onClick = { exportLauncher.launch(viewModel.defaultFailedParseLogFileName()) },
            )
            SettingActionRow(
                title = stringResource(R.string.settings_failed_parse_clear_button),
                enabled = !isBusy,
                isDestructive = true,
                onClick = viewModel::clearFailedParseLog,
            )
        }
    }
}
