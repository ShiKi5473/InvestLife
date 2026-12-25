package tw.com.investlife.ui.tools.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import tw.com.investlife.R
import tw.com.investlife.domain.ai.LlmEngineState
import tw.com.investlife.domain.ai.OnDeviceModelInfo
import tw.com.investlife.ui.components.CollapsibleCard
import tw.com.investlife.ui.components.SettingActionRow
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal
import java.math.RoundingMode

@Composable
internal fun OnDeviceModelSection(isBusy: Boolean, viewModel: SettingsViewModel) {
    val context = LocalContext.current
    val colors = InvestLifeTheme.colors
    val installedModels by viewModel.installedModels.collectAsStateWithLifecycle()
    val llmEngineState by viewModel.llmEngineState.collectAsStateWithLifecycle()
    val benchmarkProgress by viewModel.benchmarkProgress.collectAsStateWithLifecycle()
    val benchmarkReport by viewModel.benchmarkReport.collectAsStateWithLifecycle()
    var pendingDelete by remember { mutableStateOf<OnDeviceModelInfo?>(null) }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let { viewModel.importOnDeviceModelFromUri(context.contentResolver, it) } }
    val engineStatusText = when (val s = llmEngineState) {
        LlmEngineState.Unloaded ->
            stringResource(R.string.settings_ai_engine_status_unloaded)
        is LlmEngineState.Loading ->
            stringResource(R.string.settings_ai_engine_status_loading_format, s.modelName)
        is LlmEngineState.Ready ->
            stringResource(R.string.settings_ai_engine_status_ready_format, s.modelName, s.activeBackend)
        is LlmEngineState.Running ->
            stringResource(R.string.settings_ai_engine_status_running_format, s.modelName, s.activeBackend)
        is LlmEngineState.Error ->
            stringResource(R.string.settings_ai_engine_status_error_format, s.message)
    }

    CollapsibleCard(title = stringResource(R.string.settings_card_on_device_ai), summary = engineStatusText) {
        Text(
            text = stringResource(R.string.settings_ai_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
        if (installedModels.isEmpty()) {
            Text(
                text = stringResource(R.string.settings_ai_no_model_installed),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        } else {
            installedModels.forEach { model ->
                val sizeMb = remember(model.sizeBytes) {
                    BigDecimal(model.sizeBytes)
                        .divide(BigDecimal(1024 * 1024), 1, RoundingMode.HALF_UP)
                        .toPlainString()
                }
                val isLoadedThis = (llmEngineState as? LlmEngineState.Ready)?.modelPath == model.absolutePath
                HorizontalDivider(color = colors.cardBorder)
                Text(
                    text = stringResource(R.string.settings_ai_model_item_format, model.fileName, sizeMb),
                    style = InvestLifeTheme.financialTypography.listValue,
                    color = colors.textPrimary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            if (isLoadedThis) {
                                viewModel.unloadOnDeviceModel()
                            } else {
                                viewModel.loadOnDeviceModel(model)
                            }
                        },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            stringResource(
                                if (isLoadedThis) {
                                    R.string.settings_ai_unload_model_button
                                } else {
                                    R.string.settings_ai_load_model_button
                                },
                            ),
                        )
                    }
                    OutlinedButton(
                        onClick = { pendingDelete = model },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.danger),
                    ) {
                        Icon(Icons.Rounded.DeleteForever, contentDescription = null)
                        Text(stringResource(R.string.settings_ai_delete_model_button))
                    }
                }
                Button(
                    onClick = { viewModel.runOnDeviceBenchmark(model) },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(stringResource(R.string.settings_ai_run_benchmark_button))
                }
            }
        }

        benchmarkProgress?.let { progress ->
            LinearProgressIndicator(
                progress = {
                    if (progress.totalSteps > 0) {
                        progress.currentStep.toFloat() / progress.totalSteps.toFloat()
                    } else {
                        0f
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = stringResource(
                    R.string.settings_ai_benchmark_progress_format,
                    progress.phaseLabel,
                    progress.currentStep,
                    progress.totalSteps,
                ),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
        }

        benchmarkReport?.let { report ->
            val passText = stringResource(R.string.settings_ai_gate_pass)
            val failText = stringResource(R.string.settings_ai_gate_fail)
            HorizontalDivider(color = colors.cardBorder)
            Text(
                text = stringResource(
                    R.string.settings_ai_benchmark_summary_title,
                    report.modelName,
                    report.activeBackend,
                ),
                style = InvestLifeTheme.financialTypography.listValue,
                color = if (report.allGatesPassed) colors.brandAccent else colors.warning,
            )
            Text(
                text = stringResource(
                    R.string.settings_ai_benchmark_accuracy_format,
                    report.passedCases,
                    report.totalCases,
                    report.jsonAccuracyPercent.toPlainString(),
                    if (report.passedAccuracyGate) passText else failText,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textPrimary,
            )
            Text(
                text = stringResource(
                    R.string.settings_ai_benchmark_ttft_format,
                    report.medianTtftMillis,
                    report.p90TtftMillis,
                    if (report.passedTtftGate) passText else failText,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textPrimary,
            )
            Text(
                text = stringResource(
                    R.string.settings_ai_benchmark_tps_format,
                    report.baselineTps.toPlainString(),
                    report.tailTps.toPlainString(),
                    report.tpsDegradationPercent.toPlainString(),
                    if (report.passedTpsDegradationGate) passText else failText,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textPrimary,
            )
            Text(
                text = stringResource(
                    R.string.settings_ai_benchmark_memory_format,
                    report.peakMemoryMb.toPlainString(),
                    if (report.passedMemoryGate) passText else failText,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textPrimary,
            )
            val failedCases = report.outcomes.filterNot { it.passed }
            if (failedCases.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.settings_ai_benchmark_failed_cases_title),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.warning,
                )
                failedCases.forEach { item ->
                    Text(
                        text = stringResource(
                            R.string.settings_ai_benchmark_failed_case_format,
                            item.caseId,
                            item.errorReason ?: "未通過",
                            item.rawOutputPreview ?: "-",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }
        }

        SettingActionRow(
            title = stringResource(R.string.settings_ai_import_model_button),
            enabled = !isBusy,
            onClick = { importLauncher.launch(arrayOf("*/*")) },
        )
    }

    pendingDelete?.let { model ->
        DeleteModelDialog(
            fileName = model.fileName,
            isBusy = isBusy,
            onConfirm = {
                viewModel.deleteOnDeviceModel(model)
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null },
        )
    }
}
