package tw.com.investlife.ui.tools.splits

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import tw.com.investlife.R
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.InvestLifeTopAppBar
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.launchCatching
import tw.com.investlife.util.toDecimalInputOrNull
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.inject.Inject

@Immutable
data class StockSplitManageUiState(
    val splits: List<StockSplit> = emptyList(),
    val latestCloseDateBySymbol: Map<String, LocalDate> = emptyMap(),
    val statusMessage: String? = null,
)

@HiltViewModel
class StockSplitManageViewModel @Inject constructor(
    private val splitRepository: StockSplitRepository,
    private val transactionRepository: TransactionRepository,
) : ViewModel() {
    private val statusMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<StockSplitManageUiState> = combine(
        splitRepository.observeAllSplits(),
        transactionRepository.observeAll(),
        statusMessage,
    ) { splits, transactions, message ->
        val latestCloseMap = transactions
            .asSequence()
            .filter { it.realizedPnl != null }
            .groupBy { it.stockSymbol.trim().uppercase() }
            .mapValues { (_, list) -> list.maxOf { it.date } }

        StockSplitManageUiState(
            splits = splits,
            latestCloseDateBySymbol = latestCloseMap,
            statusMessage = message,
        )
    }.catch { e ->
        if (e is CancellationException) throw e
        emit(StockSplitManageUiState(statusMessage = e.message ?: "載入分割資料失敗"))
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = StockSplitManageUiState(),
    )

    fun addSplit(symbol: String, numerator: BigDecimal, denominator: BigDecimal, date: LocalDate) {
        val normSymbol = symbol.trim().uppercase()
        if (normSymbol.isBlank()) {
            statusMessage.value = "請輸入股票代號"
            return
        }
        if (numerator <= BigDecimal.ZERO || denominator <= BigDecimal.ZERO) {
            statusMessage.value = "分割比例分子與分母皆須大於 0"
            return
        }
        if (numerator.compareTo(denominator) == 0) {
            statusMessage.value = "分割比例為 1 : 1，股數與均價不會異動，無需新增"
            return
        }
        val currentState = uiState.value
        val duplicateExists = currentState.splits.any {
            it.stockSymbol.trim().uppercase() == normSymbol && it.effectiveDate == date
        }
        if (duplicateExists) {
            statusMessage.value = "$normSymbol 於 $date 已存在分割／反分割紀錄，請先刪除原紀錄再新增"
            return
        }

        launchCatching {
            splitRepository.upsert(
                StockSplit(
                    stockSymbol = normSymbol,
                    effectiveDate = date,
                    numerator = numerator,
                    denominator = denominator,
                ),
            )
            val latestClose = currentState.latestCloseDateBySymbol[normSymbol]
            val kindLabel = if (numerator > denominator) "正向分割" else "反分割／減資"
            statusMessage.value = if (latestClose != null && !latestClose.isBefore(date)) {
                "已儲存 $normSymbol $kindLabel。注意：$date 之後已有已結算賣出紀錄，歷史已實現損益維持原交割金額不變。"
            } else {
                "已新增 $normSymbol $kindLabel 事件（生效日 $date）"
            }
        }
    }

    fun deleteSplit(id: Long) {
        launchCatching {
            splitRepository.deleteById(id)
            statusMessage.value = "已刪除分割／反分割紀錄"
        }
    }

    fun clearStatusMessage() {
        statusMessage.value = null
    }

    private fun launchCatching(block: suspend () -> Unit) {
        viewModelScope.launchCatching(
            onError = { e -> statusMessage.value = e.message ?: "操作失敗" },
        ) {
            block()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StockSplitManageScreen(
    uiState: StockSplitManageUiState,
    onAddSplit: (String, BigDecimal, BigDecimal, LocalDate) -> Unit,
    onDeleteSplit: (Long) -> Unit = {},
    onDismissMessage: () -> Unit = {},
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showAddSheet by remember { mutableStateOf(false) }
    var splitPendingDelete by remember { mutableStateOf<StockSplit?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    LaunchedEffect(uiState.statusMessage) {
        val message = uiState.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        onDismissMessage()
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            InvestLifeTopAppBar(
                title = stringResource(R.string.splits_title),
                onNavigateBack = onNavigateBack,
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddSheet = true },
                containerColor = colors.brandAccent,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(16.dp),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "新增分割／反分割事件")
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                start = spacing.screenHorizontal,
                top = spacing.elementSpacing,
                end = spacing.screenHorizontal,
                bottom = 88.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
        ) {
            if (uiState.splits.isEmpty()) {
                item(key = "splits_empty") {
                    MetricCard(title = "尚無股票分割／反分割紀錄") {
                        Text(
                            text = "支援正向分割（如 0050 一拆四：換發新股 4 / 原股數 1）與反分割／減資換股（如 2 併 1：換發新股 1 / 原股數 2）。系統依生效日動態還原歷史持股與均價。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                    }
                }
            } else {
                items(uiState.splits, key = { it.id }) { split ->
                    val isReverse = split.numerator < split.denominator
                    val kindTag = if (isReverse) "反分割／減資" else "正向分割"
                    val nStr = split.numerator.stripTrailingZeros().toPlainString()
                    val dStr = split.denominator.stripTrailingZeros().toPlainString()
                    val detailText = if (isReverse) {
                        "換股比例：原 $dStr 股併為新 $nStr 股（畸零股捨去至整數股）"
                    } else {
                        "分割比例：原 $dStr 股拆為新 $nStr 股"
                    }
                    MetricCard(title = "${split.stockSymbol} · $kindTag · 生效日 ${split.effectiveDate.format(dateFormatter)}") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                FinancialText(
                                    text = "比例 $nStr : $dStr",
                                    style = InvestLifeTheme.financialTypography.cardMetric,
                                )
                                Text(
                                    text = detailText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                            IconButton(onClick = { splitPendingDelete = split }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteForever,
                                    contentDescription = "刪除此分割紀錄",
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    splitPendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { splitPendingDelete = null },
            title = { Text("確認刪除分割紀錄") },
            text = {
                Text(
                    "確定刪除 ${target.stockSymbol}（生效日 ${target.effectiveDate.format(dateFormatter)}，比例 ${target.numerator.stripTrailingZeros().toPlainString()} : ${target.denominator.stripTrailingZeros().toPlainString()}）？刪除後未平倉持股股數與均價將立即依剩餘規則重算。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteSplit(target.id)
                        splitPendingDelete = null
                    },
                ) {
                    Text(stringResource(R.string.common_confirm_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { splitPendingDelete = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    if (showAddSheet) {
        var symbol by remember { mutableStateOf("0050") }
        var isReverseSplitMode by remember { mutableStateOf(false) }
        var numerator by remember { mutableStateOf("4") }
        var denominator by remember { mutableStateOf("1") }
        var effectiveDate by remember { mutableStateOf(LocalDate.now()) }
        var showDatePicker by remember { mutableStateOf(false) }

        val normSymbol = symbol.trim().uppercase()
        val parsedN = numerator.toDecimalInputOrNull()
        val parsedD = denominator.toDecimalInputOrNull()
        val hasValidRatio = parsedN != null && parsedD != null &&
            parsedN > BigDecimal.ZERO && parsedD > BigDecimal.ZERO &&
            parsedN.compareTo(parsedD) != 0
        val duplicateExists = normSymbol.isNotBlank() && uiState.splits.any {
            it.stockSymbol.trim().uppercase() == normSymbol && it.effectiveDate == effectiveDate
        }
        val latestCloseDate = uiState.latestCloseDateBySymbol[normSymbol]
        val hasRetroactiveClose = latestCloseDate != null && !latestCloseDate.isBefore(effectiveDate)
        val focusManager = LocalFocusManager.current
        val keyboardController = LocalSoftwareKeyboardController.current

        AppBottomSheet(
            onDismissRequest = { showAddSheet = false },
            title = "新增股票分割／反分割事件",
            subtitle = "規則僅套用於「買進日 < 生效日」的持股批次",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = !isReverseSplitMode,
                    onClick = {
                        isReverseSplitMode = false
                        numerator = "4"
                        denominator = "1"
                    },
                    label = { Text("正向分割（一拆多）") },
                    modifier = Modifier.weight(1f),
                )
                FilterChip(
                    selected = isReverseSplitMode,
                    onClick = {
                        isReverseSplitMode = true
                        numerator = "1"
                        denominator = "2"
                    },
                    label = { Text("反分割／減資（多併一）") },
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = symbol,
                    onValueChange = { symbol = it },
                    label = { Text("股票代號 *") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = { showDatePicker = true },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Rounded.CalendarMonth, contentDescription = null)
                    Text(" ${effectiveDate.format(dateFormatter)}")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = numerator,
                    onValueChange = { numerator = it },
                    label = { Text("換發新股數（分子）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = denominator,
                    onValueChange = { denominator = it },
                    label = { Text("原持有股數（分母）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                        },
                    ),
                    modifier = Modifier.weight(1f),
                )
            }

            if (hasValidRatio) {
                val factor = parsedN!!.divide(parsedD!!, FinancialConstants.DIVISION_CONTEXT)
                val sampleShares = BigDecimal("1000")
                val samplePrice = BigDecimal("100")
                val postSampleShares = sampleShares
                    .multiply(factor, FinancialConstants.DIVISION_CONTEXT)
                    .setScale(0, RoundingMode.FLOOR)
                val postSamplePrice = if (postSampleShares > BigDecimal.ZERO) {
                    sampleShares.multiply(samplePrice)
                        .divide(postSampleShares, 2, RoundingMode.HALF_UP)
                } else {
                    BigDecimal.ZERO
                }
                val oddLotPost = BigDecimal("105")
                    .multiply(factor, FinancialConstants.DIVISION_CONTEXT)
                    .setScale(0, RoundingMode.FLOOR)

                MetricCard(title = if (parsedN > parsedD) "試算預覽（正向分割）" else "試算預覽（反分割／減資）") {
                    FinancialText(
                        text = "1,000 股 @ 100 元（成本 NT$ 100,000）→ ${postSampleShares.toPlainString()} 股 @ ${postSamplePrice.stripTrailingZeros().toPlainString()} 元",
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                    )
                    if (parsedN < parsedD) {
                        Text(
                            text = "台股不足 1 股之畸零股將自動無條件捨去至整數股，例如 105 股 → ${oddLotPost.toPlainString()} 股，總持股成本基準不變。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            } else if (parsedN != null && parsedD != null && parsedN.compareTo(parsedD) == 0) {
                Text(
                    text = "分子與分母相等（1 : 1）不會改變股數與均價，請輸入實際分割或反分割比例。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (duplicateExists) {
                Text(
                    text = "$normSymbol 於 ${effectiveDate.format(dateFormatter)} 已有一筆事件，請先刪除舊紀錄再重新建立，避免重複累乘股數。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else if (hasRetroactiveClose) {
                Text(
                    text = "提醒：$normSymbol 在 ${latestCloseDate?.format(dateFormatter)} 已有已結算賣出紀錄。新增此回溯事件只會還原「尚未平倉」的剩餘庫存，歷史已實現損益維持原交割金額。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.brandAccent,
                )
            }

            Button(
                onClick = {
                    val n = parsedN ?: return@Button
                    val d = parsedD ?: return@Button
                    if (normSymbol.isNotBlank() && hasValidRatio && !duplicateExists) {
                        onAddSplit(normSymbol, n, d, effectiveDate)
                        showAddSheet = false
                    }
                },
                enabled = normSymbol.isNotBlank() && hasValidRatio && !duplicateExists,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text("儲存分割／反分割事件")
            }
        }

        if (showDatePicker) {
            LocalDatePickerDialog(
                initialDate = effectiveDate,
                onDismiss = { showDatePicker = false },
                onConfirm = { picked ->
                    effectiveDate = picked
                    showDatePicker = false
                },
            )
        }
    }
}
