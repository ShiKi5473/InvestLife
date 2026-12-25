package tw.com.investlife.ui.tools.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.data.backup.ValidatedBackup
import tw.com.investlife.ui.theme.InvestLifeTheme

@Composable
internal fun ExportProblemDialog(message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_backup_problem_title)) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_confirm))
            }
        },
    )
}

@Composable
internal fun RestoreBackupDialog(
    validated: ValidatedBackup,
    isBusy: Boolean,
    onConfirm: () -> Unit,
    onBackupFirst: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    AlertDialog(
        onDismissRequest = { if (!isBusy) onCancel() },
        title = { Text(stringResource(R.string.settings_restore_dialog_title)) },
        text = {
            val message = stringResource(
                R.string.settings_restore_dialog_msg_format,
                validated.schemaVersion,
                validated.exportedAt,
                validated.accountCount,
                validated.transactionCount,
                validated.dividendCount,
            )
            val droppedNote = if (validated.droppedScheduleCount > 0) {
                "\n\n" + stringResource(
                    R.string.settings_restore_dropped_schedules_format,
                    validated.droppedScheduleCount,
                )
            } else {
                ""
            }
            Text(message + droppedNote)
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.danger,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(stringResource(R.string.settings_restore_confirm_button))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = onBackupFirst,
                    enabled = !isBusy,
                ) {
                    Text(stringResource(R.string.settings_restore_backup_first_button))
                }
                TextButton(
                    onClick = onCancel,
                    enabled = !isBusy,
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        },
    )
}

@Composable
internal fun DeleteModelDialog(
    fileName: String,
    isBusy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text(stringResource(R.string.settings_ai_delete_dialog_title)) },
        text = {
            Text(stringResource(R.string.settings_ai_delete_dialog_msg_format, fileName))
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.danger,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(stringResource(R.string.settings_ai_delete_confirm_button))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isBusy,
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
internal fun WipeDataDialog(isBusy: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val colors = InvestLifeTheme.colors
    var confirmText by remember { mutableStateOf("") }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text(stringResource(R.string.settings_wipe_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_wipe_dialog_msg))
                OutlinedTextField(
                    value = confirmText,
                    onValueChange = { confirmText = it },
                    label = { Text(stringResource(R.string.settings_wipe_input_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
                enabled = !isBusy && confirmText.trim() == "DELETE",
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.danger,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(stringResource(R.string.settings_wipe_confirm_button))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
