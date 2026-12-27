package tw.com.investlife.ui.account.detail

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import tw.com.investlife.R
import tw.com.investlife.domain.input.DraftField
import tw.com.investlife.domain.input.LedgerIntentParser
import tw.com.investlife.domain.input.ParseResult
import tw.com.investlife.domain.input.StockLookupEntry
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.input.OnDeviceSpeechAvailability
import tw.com.investlife.ui.input.OnDeviceSpeechSession
import tw.com.investlife.ui.input.OnDeviceSpeechState
import tw.com.investlife.ui.input.SpeechModelDownload
import tw.com.investlife.ui.input.SpeechProblem
import tw.com.investlife.ui.input.rememberOnDeviceSpeechState
import tw.com.investlife.ui.input.speechDownloadMessage
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.time.format.DateTimeFormatter

/**
 * 依據帳戶目前庫存的開倉批次類型，將泛用賣出草稿（SELL_CASH）沿用 P3 lotOriginTypeById 邏輯調整為實際類型（如帳戶只有融資庫存則轉為 SELL_MARGIN）。
 */
fun resolveTradeDraftForAccount(
    draft: LedgerDraft.TradeDraft,
    needsLotCheck: Boolean,
    sellableHoldings: List<SellableHoldingOption>,
): LedgerDraft.TradeDraft {
    val symbol = draft.stockSymbol?.trim()?.takeIf { it.isNotEmpty() } ?: return draft
    // 先買後賣當沖：若帳戶目前沒有「先賣後買」待回補部位，改以現股買進開倉（同日賣出自動適用當沖稅率）
    if (draft.tradeType == TradeType.DAY_TRADE_BUY_FIRST) {
        val hasSellFirstLot = sellableHoldings
            .firstOrNull { it.stockSymbol.equals(symbol, ignoreCase = true) }
            ?.lotOriginTypeById
            ?.values
            ?.any { it == TradeType.DAY_TRADE_SELL_FIRST } == true
        return if (hasSellFirstLot) draft else draft.copy(tradeType = TradeType.BUY_CASH)
    }
    if (!needsLotCheck || draft.tradeType != TradeType.SELL_CASH) return draft
    val sellable = sellableHoldings.firstOrNull { it.stockSymbol.equals(symbol, ignoreCase = true) }
        ?: return draft
    val resolvedType = resolveInitialCloseTradeType(sellable, isShortPosition = false)
    return if (resolvedType != draft.tradeType) {
        draft.copy(tradeType = resolvedType)
    } else {
        draft
    }
}

/**
 * 判斷交易草稿應帶入開倉表單（AddBuyTradeBottomSheet）或平倉表單（AddSellTradeBottomSheet）。
 */
fun isOpenTradeSheetType(type: TradeType?): Boolean = when (type) {
    TradeType.BUY_CASH,
    TradeType.BUY_MARGIN,
    TradeType.SELL_SHORT,
    TradeType.DAY_TRADE_SELL_FIRST,
    null -> true

    TradeType.SELL_CASH,
    TradeType.SELL_MARGIN,
    TradeType.BUY_SHORT,
    TradeType.DAY_TRADE_BUY_FIRST,
    TradeType.DAY_TRADE_MARGIN_BUY,
    TradeType.DAY_TRADE_SHORT_SELL,
    TradeType.STOCK_DIVIDEND -> false
}

sealed interface QuickEntryTarget {
    data class BuyTrade(val draft: LedgerDraft.TradeDraft) : QuickEntryTarget
    data class SellTrade(val draft: LedgerDraft.TradeDraft) : QuickEntryTarget
    data class Dividend(val draft: LedgerDraft.DividendDraft) : QuickEntryTarget
    data class CashFlow(val draft: LedgerDraft.CashFlowDraft) : QuickEntryTarget
}

private data class SpeechFailure(val problem: SpeechProblem, val errorCode: Int = 0)

/** 說明語音不能用的原因；能在 App 內解決的（下載語音包、開啟權限）附上按鈕 */
@Composable
private fun SpeechFailureHint(failure: SpeechFailure, speech: OnDeviceSpeechState) {
    val context = LocalContext.current
    val canDownload = failure.problem == SpeechProblem.LANGUAGE_MISSING &&
        (speech.download == null || speech.download == SpeechModelDownload.Failed)
    val text = when (failure.problem) {
        SpeechProblem.LANGUAGE_MISSING -> speechDownloadMessage(speech.download)
            ?: stringResource(R.string.voice_language_missing)
        SpeechProblem.PERMISSION_DENIED -> stringResource(R.string.voice_permission_denied)
        SpeechProblem.NO_RECOGNIZER -> stringResource(R.string.voice_no_recognizer)
        SpeechProblem.BUSY -> stringResource(R.string.voice_busy)
        SpeechProblem.NO_SPEECH -> stringResource(R.string.quick_entry_voice_no_match)
        SpeechProblem.OTHER -> stringResource(R.string.quick_entry_voice_error_format, failure.errorCode)
    }
    Column {
        Text(
            text = text,
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = InvestLifeTheme.colors.warning,
        )
        if (canDownload) {
            TextButton(onClick = speech::startDownload) { Text(stringResource(R.string.voice_download_button)) }
        }
        if (failure.problem == SpeechProblem.PERMISSION_DENIED) {
            TextButton(onClick = { context.openAppSettings() }) { Text(stringResource(R.string.voice_open_app_settings)) }
        }
    }
}

private fun Context.openAppSettings() {
    runCatching {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun QuickLedgerEntryBottomSheet(
    stockDirectory: List<StockSuggestionUiModel>,
    sellableHoldings: List<SellableHoldingOption>,
    onDismissRequest: () -> Unit,
    onApplyDraft: (QuickEntryTarget) -> Unit,
    onRecordFailedParse: (ParseResult) -> Unit,
) {
    val context = LocalContext.current
    val colors = InvestLifeTheme.colors
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    var inputText by remember { mutableStateOf("") }
    var selectedAmbiguityChoice by remember { mutableStateOf<StockLookupEntry?>(null) }
    var lastLoggedInput by remember { mutableStateOf<String?>(null) }

    val speech = rememberOnDeviceSpeechState()
    var isListening by remember { mutableStateOf(false) }
    var speechFailure by remember { mutableStateOf<SpeechFailure?>(null) }

    val catalog = remember(stockDirectory) {
        if (stockDirectory.isEmpty()) {
            LedgerIntentParser.defaultCatalog()
        } else {
            stockDirectory.map { StockLookupEntry(it.symbol, it.name, it.lastPrice) }
        }
    }

    var parseResult by remember {
        mutableStateOf(LedgerIntentParser.parse(input = "", catalog = emptyList()))
    }

    LaunchedEffect(inputText, catalog) {
        selectedAmbiguityChoice = null
        if (inputText.isBlank()) {
            parseResult = LedgerIntentParser.parse(input = "", catalog = catalog)
            return@LaunchedEffect
        }
        delay(120L)
        parseResult = withContext(Dispatchers.Default) {
            LedgerIntentParser.parse(input = inputText, catalog = catalog)
        }
    }

    val effectiveDraft = remember(parseResult, selectedAmbiguityChoice, sellableHoldings) {
        val choice = selectedAmbiguityChoice
        val patched = when (val d = parseResult.draft) {
            is LedgerDraft.TradeDraft -> {
                val withChoice = if (choice != null && d.stockSymbol == null) {
                    d.copy(stockSymbol = choice.symbol, stockName = choice.name)
                } else {
                    d
                }
                resolveTradeDraftForAccount(withChoice, parseResult.needsLotCheck, sellableHoldings)
            }
            is LedgerDraft.DividendDraft -> {
                if (choice != null && d.stockSymbol == null) {
                    d.copy(stockSymbol = choice.symbol, stockName = choice.name)
                } else {
                    d
                }
            }
            is LedgerDraft.CashFlowDraft -> d
            null -> null
        }
        patched
    }

    val effectiveMissingFields = remember(parseResult, selectedAmbiguityChoice) {
        if (selectedAmbiguityChoice != null) {
            parseResult.missingFields.filter { it != DraftField.STOCK_SYMBOL }
        } else {
            parseResult.missingFields
        }
    }

    fun logFailureIfNeeded(result: ParseResult) {
        if (result.rawInput != inputText) return
        val trimmed = result.rawInput.trim()
        if (trimmed.length <= 1) return
        if (result.isFailureForLogging && trimmed != lastLoggedInput) {
            lastLoggedInput = trimmed
            onRecordFailedParse(result)
        }
    }

    val speechSession = remember(context) {
        OnDeviceSpeechSession(
            context = context,
            onPartialText = { partial ->
                speechFailure = null
                inputText = partial
            },
            onFinalText = { finalText ->
                speechFailure = null
                inputText = finalText
                val voiceParsed = LedgerIntentParser.parse(input = finalText, catalog = catalog)
                logFailureIfNeeded(voiceParsed)
            },
            onListeningChanged = { listening ->
                isListening = listening
            },
            onProblem = { problem, errorCode -> speechFailure = SpeechFailure(problem, errorCode) },
        )
    }

    DisposableEffect(speechSession) {
        onDispose {
            speechSession.destroy()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            speechFailure = null
            speechSession.startListening(speech.support.languageTags)
        } else {
            speechFailure = SpeechFailure(SpeechProblem.PERMISSION_DENIED)
            isListening = false
        }
    }

    fun onMicClick() {
        if (isListening) {
            speechSession.stopListening()
            return
        }
        // 已知不能用時說明原因，並重新檢查一次（語音包可能剛下載完）
        val knownProblem = when (speech.support.availability) {
            OnDeviceSpeechAvailability.LANGUAGE_NOT_INSTALLED,
            OnDeviceSpeechAvailability.DOWNLOADING,
            -> SpeechProblem.LANGUAGE_MISSING

            OnDeviceSpeechAvailability.UNAVAILABLE -> SpeechProblem.NO_RECOGNIZER
            OnDeviceSpeechAvailability.CHECKING,
            OnDeviceSpeechAvailability.AVAILABLE,
            OnDeviceSpeechAvailability.UNKNOWN,
            -> null
        }
        speechFailure = knownProblem?.let { SpeechFailure(it) }
        if (knownProblem != null) {
            speech.refresh()
            return
        }
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            speechSession.startListening(speech.support.languageTags)
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    AppBottomSheet(
        onDismissRequest = {
            logFailureIfNeeded(parseResult)
            onDismissRequest()
        },
        title = stringResource(R.string.quick_entry_title),
        subtitle = stringResource(R.string.quick_entry_subtitle),
    ) {
        OutlinedTextField(
            value = inputText,
            onValueChange = {
                inputText = it
                speechFailure = null
            },
            label = { Text(stringResource(R.string.quick_entry_input_label)) },
            placeholder = { Text(stringResource(R.string.quick_entry_input_placeholder)) },
            minLines = 2,
            maxLines = 3,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    logFailureIfNeeded(parseResult)
                },
            ),
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (inputText.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                inputText = ""
                                speechFailure = null
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.quick_entry_clear_desc),
                            )
                        }
                    }
                    IconButton(onClick = ::onMicClick) {
                        Icon(
                            imageVector = if (isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                            contentDescription = stringResource(
                                if (isListening) R.string.quick_entry_mic_stop_desc else R.string.quick_entry_mic_start_desc,
                            ),
                            tint = if (isListening) colors.danger else colors.brandAccent,
                        )
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )

        if (isListening) {
            Text(
                text = stringResource(R.string.quick_entry_listening_hint),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.brandAccent,
            )
        }
        speechFailure?.let { SpeechFailureHint(failure = it, speech = speech) }

        if (inputText.isNotBlank()) {
            MetricCard(
                title = stringResource(R.string.quick_entry_preview_title),
                headerTrailing = {
                    val hasAllFields = effectiveDraft != null &&
                        effectiveMissingFields.isEmpty() &&
                        (parseResult.ambiguities.isEmpty() || selectedAmbiguityChoice != null) &&
                        (effectiveDraft as? LedgerDraft.DividendDraft)?.let { it.exDate == null } != true
                    val (badgeTone, badgeLabel) = when {
                        parseResult.rejectionMessage != null -> BadgeTone.DANGER to R.string.quick_entry_badge_unsupported
                        !hasAllFields -> BadgeTone.WARNING to R.string.quick_entry_badge_incomplete
                        parseResult.warnings.isNotEmpty() -> BadgeTone.WARNING to R.string.quick_entry_badge_check
                        else -> BadgeTone.BRAND to R.string.quick_entry_badge_ready
                    }
                    ProfitLossBadge(text = stringResource(badgeLabel), tone = badgeTone)
                },
            ) {
                val rejectionMessage = parseResult.rejectionMessage
                if (rejectionMessage != null) {
                    Text(
                        text = rejectionMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.danger,
                    )
                } else if (effectiveDraft == null) {
                    Text(
                        text = stringResource(R.string.quick_entry_unrecognized_intent),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.danger,
                    )
                } else {
                    if (parseResult.ambiguities.isNotEmpty() && selectedAmbiguityChoice == null) {
                        val firstAmbiguity = parseResult.ambiguities.first()
                        Text(
                            text = stringResource(R.string.quick_entry_ambiguity_prompt, firstAmbiguity.rawText),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.warning,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            firstAmbiguity.candidates.forEach { candidate ->
                                FilterChip(
                                    selected = selectedAmbiguityChoice?.symbol == candidate.symbol,
                                    onClick = { selectedAmbiguityChoice = candidate },
                                    label = { Text("${candidate.symbol} ${candidate.name}") },
                                )
                            }
                        }
                        HorizontalDivider(color = colors.cardBorder)
                    }

                    when (effectiveDraft) {
                        is LedgerDraft.TradeDraft -> {
                            val originalTrade = parseResult.draft as? LedgerDraft.TradeDraft
                            val lotAdjustedToMargin = parseResult.needsLotCheck &&
                                originalTrade?.tradeType == TradeType.SELL_CASH &&
                                effectiveDraft.tradeType == TradeType.SELL_MARGIN
                            PreviewFieldRow(
                                label = stringResource(R.string.quick_entry_field_action),
                                value = effectiveDraft.tradeType?.toQuickLabel(),
                                isMissing = DraftField.TRADE_TYPE in effectiveMissingFields,
                            )
                            if (lotAdjustedToMargin) {
                                Text(
                                    text = stringResource(R.string.quick_entry_lot_check_margin_hint),
                                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                                    color = colors.brandAccent,
                                )
                            }
                            PreviewFieldRow(
                                label = stringResource(R.string.quick_entry_field_stock),
                                value = effectiveDraft.stockSymbol?.let { sym ->
                                    listOfNotNull(sym, effectiveDraft.stockName).joinToString(" ")
                                },
                                isMissing = DraftField.STOCK_SYMBOL in effectiveMissingFields,
                            )
                            PreviewFieldRow(
                                label = stringResource(R.string.quick_entry_field_shares),
                                value = effectiveDraft.shares?.let { "${it.stripTrailingZeros().toPlainString()} 股" },
                                isMissing = DraftField.SHARES in effectiveMissingFields,
                            )
                            PreviewFieldRow(
                                label = stringResource(R.string.quick_entry_field_price),
                                value = effectiveDraft.price?.let { "NT$ ${it.stripTrailingZeros().toPlainString()}" },
                                isMissing = DraftField.PRICE in effectiveMissingFields,
                            )
                            PreviewFieldRow(
                                label = stringResource(R.string.quick_entry_field_date),
                                value = effectiveDraft.date?.format(dateFormatter),
                                isMissing = DraftField.DATE in effectiveMissingFields,
                            )
                        }

                        is LedgerDraft.DividendDraft -> {
                            PreviewFieldRow(
                                label = stringResource(R.string.quick_entry_field_action),
                                value = stringResource(R.string.quick_entry_action_dividend),
                                isMissing = false,
                            )
                            PreviewFieldRow(
                                label = stringResource(R.string.quick_entry_field_stock),
                                value = effectiveDraft.stockSymbol?.let { sym ->
                                    listOfNotNull(sym, effectiveDraft.stockName).joinToString(" ")
                                },
                                isMissing = DraftField.STOCK_SYMBOL in effectiveMissingFields,
                            )
                            PreviewFieldRow(
                                label = stringResource(R.string.quick_entry_field_cash_per_share),
                                value = effectiveDraft.cashPerShare?.let { "${it.stripTrailingZeros().toPlainString()} 元" },
                                isMissing = DraftField.CASH_PER_SHARE in effectiveMissingFields && effectiveDraft.stockPerShare == null,
                            )
                            effectiveDraft.stockPerShare?.let { sps ->
                                PreviewFieldRow(
                                    label = stringResource(R.string.quick_entry_field_stock_per_share),
                                    value = "${sps.stripTrailingZeros().toPlainString()} 股/元",
                                    isMissing = false,
                                )
                            }
                            effectiveDraft.heldShares?.let { held ->
                                PreviewFieldRow(
                                    label = stringResource(R.string.quick_entry_field_shares),
                                    value = "${held.stripTrailingZeros().toPlainString()} 股",
                                    isMissing = false,
                                )
                            }
                            PreviewFieldRow(
                                label = stringResource(R.string.quick_entry_field_ex_date),
                                value = effectiveDraft.exDate?.format(dateFormatter),
                                isMissing = false,
                            )
                        }

                        is LedgerDraft.CashFlowDraft -> {
                            PreviewFieldRow(
                                label = stringResource(R.string.quick_entry_field_action),
                                value = effectiveDraft.type?.toQuickLabel(),
                                isMissing = DraftField.CASH_FLOW_TYPE in effectiveMissingFields,
                            )
                            PreviewFieldRow(
                                label = stringResource(R.string.quick_entry_field_amount),
                                value = effectiveDraft.amount?.let { "NT$ ${it.stripTrailingZeros().toPlainString()}" },
                                isMissing = DraftField.AMOUNT in effectiveMissingFields,
                            )
                            PreviewFieldRow(
                                label = stringResource(R.string.quick_entry_field_date),
                                value = effectiveDraft.date?.format(dateFormatter),
                                isMissing = DraftField.DATE in effectiveMissingFields,
                            )
                        }
                    }
                    parseResult.warnings.forEach { warning ->
                        Text(
                            text = warning,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.warning,
                        )
                    }
                }
            }
        }

        val canApply = effectiveDraft != null &&
            parseResult.rejectionMessage == null &&
            parseResult.rawInput == inputText
        Button(
            onClick = {
                val targetDraft = effectiveDraft ?: return@Button
                logFailureIfNeeded(parseResult)
                val target = when (targetDraft) {
                    is LedgerDraft.TradeDraft -> if (isOpenTradeSheetType(targetDraft.tradeType)) {
                        QuickEntryTarget.BuyTrade(targetDraft)
                    } else {
                        QuickEntryTarget.SellTrade(targetDraft)
                    }
                    is LedgerDraft.DividendDraft -> QuickEntryTarget.Dividend(targetDraft)
                    is LedgerDraft.CashFlowDraft -> QuickEntryTarget.CashFlow(targetDraft)
                }
                onApplyDraft(target)
                onDismissRequest()
            },
            enabled = canApply,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(stringResource(R.string.quick_entry_apply_button))
        }
    }
}

@Composable
private fun PreviewFieldRow(
    label: String,
    value: String?,
    isMissing: Boolean,
) {
    val colors = InvestLifeTheme.colors
    val missingText = stringResource(R.string.quick_entry_field_missing)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = if (isMissing) colors.danger else colors.textSecondary,
        )
        Text(
            text = value ?: missingText,
            style = InvestLifeTheme.financialTypography.listValue,
            color = if (isMissing || value == null) colors.danger else colors.textPrimary,
        )
    }
}

@Composable
internal fun TradeType.toQuickLabel(): String = when (this) {
    TradeType.BUY_CASH -> stringResource(R.string.inventory_buy_type_cash_short)
    TradeType.BUY_MARGIN -> stringResource(R.string.inventory_buy_type_margin_short)
    TradeType.SELL_SHORT -> stringResource(R.string.inventory_buy_type_short_sell)
    TradeType.DAY_TRADE_SELL_FIRST -> stringResource(R.string.inventory_buy_type_day_sell_first)
    TradeType.SELL_CASH -> stringResource(R.string.trade_type_sell_cash)
    TradeType.SELL_MARGIN -> stringResource(R.string.trade_type_sell_margin)
    TradeType.BUY_SHORT -> stringResource(R.string.realized_type_buy_short_cover)
    TradeType.DAY_TRADE_BUY_FIRST -> stringResource(R.string.realized_type_day_trade_buy)
    TradeType.DAY_TRADE_MARGIN_BUY -> stringResource(R.string.trade_type_day_trade_margin_buy)
    TradeType.DAY_TRADE_SHORT_SELL -> stringResource(R.string.trade_type_day_trade_short_sell)
    TradeType.STOCK_DIVIDEND -> stringResource(R.string.quick_entry_action_dividend)
}

@Composable
internal fun CashFlowType.toQuickLabel(): String = when (this) {
    CashFlowType.ADD_CAPITAL -> stringResource(R.string.funds_type_add_capital)
    CashFlowType.REPLENISH -> stringResource(R.string.funds_type_replenish)
    CashFlowType.WITHDRAW_PROFIT -> stringResource(R.string.funds_type_withdraw_profit_first)
    CashFlowType.WITHDRAW_CAPITAL -> stringResource(R.string.funds_type_withdraw_capital)
}
