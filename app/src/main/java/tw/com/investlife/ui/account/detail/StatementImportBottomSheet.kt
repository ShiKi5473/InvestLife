package tw.com.investlife.ui.account.detail

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.ai.LlmLedgerDraftMapper
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.ocr.StatementImportCandidate
import tw.com.investlife.domain.ocr.StatementImportParseOutcome
import tw.com.investlife.domain.ocr.StatementParseSource
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.time.format.DateTimeFormatter

@Immutable
data class StatementImportUiState(
    val isScanning: Boolean = false,
    val isImporting: Boolean = false,
    val hasOnDeviceModel: Boolean = false,
    val outcome: StatementImportParseOutcome? = null,
    val errorMessage: String? = null,
    /** 已用單筆表單存檔的候選，不再列入批次匯入 */
    val recordedCandidateIds: Set<String> = emptySet(),
) {
    fun withCandidateToggled(candidateId: String): StatementImportUiState =
        if (candidateId in recordedCandidateIds) {
            this
        } else {
            mapCandidates { if (it.id == candidateId) it.copy(selected = !it.selected) else it }
        }

    fun withCandidateRecorded(candidateId: String): StatementImportUiState =
        mapCandidates { if (it.id == candidateId) it.copy(selected = false) else it }
            .copy(recordedCandidateIds = recordedCandidateIds + candidateId)

    /**
     * 匯入前再查一次重複：辨識之後才記進帳本的項目取消勾選並標示，讓使用者重新確認。
     * 辨識當下就標過重複、使用者仍勾選的項目不再攔。沒有新的重複時回傳 null。
     */
    fun withNewDuplicatesUnselected(duplicateHintOf: (LedgerDraft) -> String?): StatementImportUiState? {
        val newHints = outcome?.candidates.orEmpty()
            .filter { it.selected && !it.isSuspectedDuplicate }
            .mapNotNull { candidate -> duplicateHintOf(candidate.draft)?.let { candidate.id to it } }
            .toMap()
        if (newHints.isEmpty()) return null
        return mapCandidates { candidate ->
            newHints[candidate.id]?.let { hint ->
                candidate.copy(isSuspectedDuplicate = true, duplicateHint = hint, selected = false)
            } ?: candidate
        }.copy(
            errorMessage = "有 ${newHints.size} 筆在辨識之後已經記進帳本，已取消勾選。請確認清單後再匯入一次",
        )
    }

    private fun mapCandidates(
        transform: (StatementImportCandidate) -> StatementImportCandidate,
    ): StatementImportUiState = copy(
        outcome = outcome?.let { it.copy(candidates = it.candidates.map(transform)) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatementImportBottomSheet(
    state: StatementImportUiState,
    sellableHoldings: List<SellableHoldingOption>,
    onDismissRequest: () -> Unit,
    onPickImageUri: (android.net.Uri, Boolean) -> Unit,
    onToggleCandidate: (String) -> Unit,
    onConfirmBatchImport: () -> Unit,
    onEditCandidateInSingleSheet: (String, QuickEntryTarget) -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    var useOnDeviceLlm by remember(state.hasOnDeviceModel) {
        mutableStateOf(state.hasOnDeviceModel)
    }
    var showRawOcrText by remember { mutableStateOf(false) }

    val pickImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            onPickImageUri(uri, useOnDeviceLlm && state.hasOnDeviceModel)
        }
    }

    val isBusy = state.isScanning || state.isImporting

    AppBottomSheet(
        onDismissRequest = { if (!isBusy) onDismissRequest() },
        title = stringResource(R.string.statement_import_title),
        subtitle = stringResource(R.string.statement_import_subtitle),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.statement_import_use_llm_title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                )
                Text(
                    text = stringResource(
                        if (state.hasOnDeviceModel) {
                            R.string.statement_import_use_llm_subtitle_ready
                        } else {
                            R.string.statement_import_use_llm_subtitle_no_model
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Switch(
                checked = useOnDeviceLlm && state.hasOnDeviceModel,
                onCheckedChange = { useOnDeviceLlm = it },
                enabled = !isBusy && state.hasOnDeviceModel,
            )
        }

        OutlinedButton(
            onClick = {
                pickImageLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            },
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Icon(Icons.Rounded.DocumentScanner, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.statement_import_pick_image_button))
        }

        if (state.isScanning) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text(
                text = stringResource(R.string.statement_import_scanning),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }

        if (state.isImporting) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text(
                text = stringResource(R.string.statement_import_importing),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }

        // 有清單時錯誤改顯示在匯入按鈕旁，否則清單一長就看不到
        if (state.outcome == null) {
            state.errorMessage?.let { ImportErrorText(it) }
        }

        state.outcome?.let { outcome ->
            if (outcome.rejectedReason != null) {
                val rejectedText = if (outcome.rejectedReason == LlmLedgerDraftMapper.REJECTION_DAY_TRADE_SHORT_SELL) {
                    stringResource(R.string.statement_import_rejected_day_trade_short_sell)
                } else {
                    outcome.rejectedReason
                }
                Text(
                    text = rejectedText,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                )
            }

            if (outcome.rawOcrText.isNotBlank()) {
                Text(
                    text = stringResource(
                        when {
                            outcome.source == StatementParseSource.ON_DEVICE_LLM && outcome.isVerified ->
                                R.string.statement_import_source_llm
                            outcome.source == StatementParseSource.ON_DEVICE_LLM ->
                                R.string.statement_import_source_llm_unverified
                            else -> R.string.statement_import_source_rule
                        },
                    ),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = if (outcome.source == StatementParseSource.ON_DEVICE_LLM && !outcome.isVerified) {
                        colors.warning
                    } else {
                        colors.brandAccent
                    },
                )
                TextButton(
                    onClick = { showRawOcrText = !showRawOcrText },
                ) {
                    Text(
                        stringResource(
                            if (showRawOcrText) {
                                R.string.statement_import_raw_ocr_toggle_hide
                            } else {
                                R.string.statement_import_raw_ocr_toggle_show
                            },
                        ),
                    )
                }
                if (showRawOcrText) {
                    val spacing = InvestLifeTheme.spacing
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(spacing.cardCornerRadius),
                        color = colors.cardBackground,
                        border = BorderStroke(1.dp, colors.cardBorder),
                    ) {
                        Text(
                            text = outcome.rawOcrText,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(spacing.cardPadding),
                        )
                    }
                }
            }

            outcome.warnings.forEach { warn ->
                Text(
                    text = warn,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.warning,
                )
            }

            if (outcome.unrecognizedLines.isNotEmpty()) {
                var showUnrecognized by remember(outcome.unrecognizedLines) { mutableStateOf(false) }
                TextButton(onClick = { showUnrecognized = !showUnrecognized }) {
                    Text(
                        stringResource(
                            R.string.statement_import_unrecognized_header_format,
                            outcome.unrecognizedLines.size,
                        ),
                        color = colors.warning,
                    )
                }
                if (showUnrecognized) {
                    val spacing = InvestLifeTheme.spacing
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(spacing.cardCornerRadius),
                        color = colors.cardBackground,
                        border = BorderStroke(1.dp, colors.cardBorder),
                    ) {
                        Text(
                            text = outcome.unrecognizedLines.joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(spacing.cardPadding),
                        )
                    }
                }
            }

            if (outcome.candidates.isEmpty() && outcome.rejectedReason == null) {
                Text(
                    text = stringResource(R.string.statement_import_no_candidates),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                outcome.candidates.forEach { candidate ->
                    StatementCandidateCard(
                        candidate = candidate,
                        dateFormatter = dateFormatter,
                        enabled = !isBusy,
                        isRecorded = candidate.id in state.recordedCandidateIds,
                        onToggle = { onToggleCandidate(candidate.id) },
                        onEditInSingleSheet = {
                            val target = toQuickEntryTarget(candidate, sellableHoldings)
                            onEditCandidateInSingleSheet(candidate.id, target)
                        },
                    )
                }

                state.errorMessage?.let { ImportErrorText(it) }
                val selectedCount = outcome.candidates.count { it.selected }
                Button(
                    onClick = onConfirmBatchImport,
                    enabled = !isBusy && selectedCount > 0,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(stringResource(R.string.statement_import_confirm_batch_format, selectedCount))
                }
            }
        }
    }
}

@Composable
private fun ImportErrorText(message: String) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = InvestLifeTheme.colors.danger,
    )
}

@Composable
private fun StatementCandidateCard(
    candidate: StatementImportCandidate,
    dateFormatter: DateTimeFormatter,
    enabled: Boolean,
    isRecorded: Boolean,
    onToggle: () -> Unit,
    onEditInSingleSheet: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(spacing.cardCornerRadius),
        color = colors.cardBackground,
        border = BorderStroke(1.dp, colors.cardBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.cardPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Checkbox(
                checked = candidate.selected,
                onCheckedChange = { onToggle() },
                enabled = enabled && !isRecorded,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when (val d = candidate.draft) {
                    is LedgerDraft.TradeDraft -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${d.stockSymbol.orEmpty()} ${d.stockName.orEmpty()}".trim(),
                                style = InvestLifeTheme.financialTypography.listValue,
                                color = colors.textPrimary,
                            )
                            Text(
                                text = d.tradeType?.toQuickLabel().orEmpty(),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.brandAccent,
                            )
                        }
                        Text(
                            text = "${d.shares?.stripTrailingZeros()?.toPlainString() ?: "-"} 股 @ NT$ ${d.price?.stripTrailingZeros()?.toPlainString() ?: "-"} · ${d.date?.format(dateFormatter) ?: "-"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }

                    is LedgerDraft.DividendDraft -> {
                        Text(
                            text = "${d.stockSymbol.orEmpty()} ${d.stockName.orEmpty()} · ${stringResource(R.string.quick_entry_action_dividend)}".trim(),
                            style = InvestLifeTheme.financialTypography.listValue,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "現金 ${d.cashPerShare?.stripTrailingZeros()?.toPlainString() ?: "0"} / 持有 ${d.heldShares?.stripTrailingZeros()?.toPlainString() ?: "-"} 股 · 除息 ${d.exDate?.format(dateFormatter) ?: "-"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }

                    is LedgerDraft.CashFlowDraft -> {
                        Text(
                            text = d.type?.toQuickLabel().orEmpty(),
                            style = InvestLifeTheme.financialTypography.listValue,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "NT$ ${d.amount?.stripTrailingZeros()?.toPlainString() ?: "-"} · ${d.date?.format(dateFormatter) ?: "-"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }

                if (isRecorded) {
                    ProfitLossBadge(
                        text = stringResource(R.string.statement_import_recorded_badge),
                        tone = BadgeTone.BRAND,
                    )
                } else {
                    if (candidate.isSuspectedDuplicate) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ProfitLossBadge(
                                text = stringResource(R.string.statement_import_duplicate_badge),
                                tone = BadgeTone.WARNING,
                            )
                            candidate.duplicateHint?.let { hint ->
                                Text(
                                    text = stringResource(R.string.statement_import_duplicate_hint_format, hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.warning,
                                )
                            }
                        }
                    }

                    candidate.numericWarnings.forEach { warn ->
                        Text(
                            text = warn,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.warning,
                        )
                    }

                    HorizontalDivider(color = colors.cardBorder)
                    TextButton(
                        onClick = onEditInSingleSheet,
                        enabled = enabled,
                    ) {
                        Text(stringResource(R.string.statement_import_edit_single_button))
                    }
                }
            }
        }
    }
}

private fun toQuickEntryTarget(
    candidate: StatementImportCandidate,
    sellableHoldings: List<SellableHoldingOption>,
): QuickEntryTarget = when (val d = candidate.draft) {
    is LedgerDraft.TradeDraft -> {
        val resolved = resolveTradeDraftForAccount(
            draft = d,
            needsLotCheck = candidate.needsLotCheck,
            sellableHoldings = sellableHoldings,
        )
        if (isOpenTradeSheetType(resolved.tradeType)) {
            QuickEntryTarget.BuyTrade(resolved)
        } else {
            QuickEntryTarget.SellTrade(resolved)
        }
    }

    is LedgerDraft.DividendDraft -> QuickEntryTarget.Dividend(d)
    is LedgerDraft.CashFlowDraft -> QuickEntryTarget.CashFlow(d)
}
