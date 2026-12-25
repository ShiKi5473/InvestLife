package tw.com.investlife.ui.update

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tw.com.investlife.BuildConfig
import tw.com.investlife.R
import tw.com.investlife.domain.update.AppRelease
import tw.com.investlife.domain.update.AppUpdateFailure
import tw.com.investlife.domain.update.AppUpdateState

/** 有新版本、下載中、可安裝與下載失敗時的對話框；其他狀態不顯示 */
@Composable
fun AppUpdateDialog(
    state: AppUpdateState,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onSkipVersion: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    when (state) {
        AppUpdateState.Idle, AppUpdateState.Checking, AppUpdateState.UpToDate -> Unit

        is AppUpdateState.Available -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.update_available_title_format, state.release.version.toString())) },
            text = { ReleaseDetails(state.release) },
            confirmButton = {
                TextButton(onClick = onDownload) { Text(stringResource(R.string.update_action_download)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = onSkipVersion) { Text(stringResource(R.string.update_action_skip)) }
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.update_action_later)) }
                }
            },
        )

        is AppUpdateState.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.update_downloading_title_format, state.release.version.toString())) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LinearProgressIndicator(
                        progress = { state.downloadedBytes.toFloat() / state.release.apkSizeBytes },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        stringResource(
                            R.string.update_download_progress_format,
                            Formatter.formatShortFileSize(context, state.downloadedBytes),
                            Formatter.formatShortFileSize(context, state.release.apkSizeBytes),
                        ),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onCancelDownload) { Text(stringResource(R.string.update_action_cancel_download)) }
            },
        )

        is AppUpdateState.ReadyToInstall -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.update_ready_title_format, state.release.version.toString())) },
            text = { Text(stringResource(R.string.update_ready_message)) },
            confirmButton = {
                TextButton(onClick = { context.openApkInstaller(state.apk) }) {
                    Text(stringResource(R.string.update_action_install))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.update_action_later)) }
            },
        )

        is AppUpdateState.Failed -> if (state.release != null) {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.update_failed_title)) },
                text = { Text(updateFailureMessage(state.reason)) },
                confirmButton = {
                    if (state.reason == AppUpdateFailure.DOWNLOAD_FAILED || state.reason == AppUpdateFailure.CORRUPTED) {
                        TextButton(onClick = onDownload) { Text(stringResource(R.string.update_action_retry)) }
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.update_action_close)) }
                },
            )
        }
    }
}

@Composable
private fun ReleaseDetails(release: AppRelease) {
    Column(
        modifier = Modifier
            .heightIn(max = 320.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(
                R.string.update_available_summary_format,
                BuildConfig.VERSION_NAME,
                Formatter.formatShortFileSize(LocalContext.current, release.apkSizeBytes),
            ),
        )
        if (release.notes.isNotEmpty()) Text(release.notes)
    }
}

@Composable
internal fun updateFailureMessage(reason: AppUpdateFailure): String = stringResource(
    when (reason) {
        AppUpdateFailure.CHECK_FAILED -> R.string.update_failure_check
        AppUpdateFailure.DOWNLOAD_FAILED -> R.string.update_failure_download
        AppUpdateFailure.CORRUPTED -> R.string.update_failure_corrupted
        AppUpdateFailure.SIGNATURE_MISMATCH -> R.string.update_failure_signature
        AppUpdateFailure.NOT_AN_UPDATE -> R.string.update_failure_not_an_update
    },
)
