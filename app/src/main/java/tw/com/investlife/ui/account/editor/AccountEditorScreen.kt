package tw.com.investlife.ui.account.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.ui.components.ErrorStateCard
import tw.com.investlife.ui.components.LoadingStateCard
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountEditorScreen(
    uiState: AccountEditorUiState,
    onNavigateBack: () -> Unit,
    onNameChange: (String) -> Unit,
    onNoteChange: (String) -> Unit,
    onInitialCapitalChange: (String) -> Unit,
    onInitialDateChange: (java.time.LocalDate) -> Unit,
    onIncludeInSummaryChange: (Boolean) -> Unit,
    onFeeDiscountChange: (String) -> Unit,
    onMinFeeRegularChange: (String) -> Unit,
    onMinFeeOddLotChange: (String) -> Unit,
    onMarginRateChange: (String) -> Unit,
    onShortRateChange: (String) -> Unit,
    onShortFeeRateChange: (String) -> Unit,
    onMarginLoanRatioChange: (String) -> Unit = {},
    onShortDepositRatioChange: (String) -> Unit = {},
    onSave: () -> Unit,
    onRetryLoad: () -> Unit = {},
    onClearError: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(uiState.isSaved) {
        if (uiState.isSaved) {
            onNavigateBack()
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(uiState.errorMessage) {
        val message = uiState.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        onClearError()
    }

    var showDatePicker by remember { mutableStateOf(false) }
    var showDiscardDialog by remember { mutableStateOf(false) }
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    val handleBackAttempt = {
        if (uiState.isDirty && !uiState.isSaving) {
            showDiscardDialog = true
        } else if (!uiState.isSaving) {
            onNavigateBack()
        }
    }

    BackHandler(enabled = uiState.isDirty && !uiState.isSaving) {
        showDiscardDialog = true
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = handleBackAttempt) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                            tint = colors.textPrimary,
                        )
                    }
                },
                title = {
                    Text(
                        text = stringResource(if (uiState.isEditMode) R.string.editor_title_edit else R.string.editor_title_add),
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
        },
        bottomBar = {
            if (!uiState.notFound && !uiState.loadFailed && !uiState.isLoading) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(horizontal = spacing.screenHorizontal, vertical = spacing.elementSpacing),
                ) {
                    Button(
                        onClick = onSave,
                        enabled = uiState.canSave && !uiState.isLoading && !uiState.isSaving,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        if (uiState.isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Text(
                                text = stringResource(if (uiState.isEditMode) R.string.editor_save_edit else R.string.editor_save_add),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        if (uiState.isLoading) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = spacing.screenHorizontal, vertical = spacing.elementSpacing),
            ) {
                LoadingStateCard()
            }
        } else if (uiState.notFound || uiState.loadFailed) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = spacing.screenHorizontal, vertical = spacing.elementSpacing),
            ) {
                ErrorStateCard(
                    title = stringResource(
                        if (uiState.loadFailed) R.string.common_error_title else R.string.editor_account_not_found_title,
                    ),
                    message = if (uiState.loadFailed) {
                        uiState.errorMessage ?: stringResource(R.string.common_error_title)
                    } else {
                        stringResource(R.string.editor_account_not_found_msg)
                    },
                    actionLabel = stringResource(if (uiState.loadFailed) R.string.common_retry else R.string.common_back),
                    onAction = if (uiState.loadFailed) onRetryLoad else onNavigateBack,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.screenHorizontal, vertical = spacing.elementSpacing),
                verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
            ) {
            // 第一段：基本設定
            MetricCard(title = stringResource(R.string.editor_section_basic)) {
                OutlinedTextField(
                    value = uiState.name,
                    onValueChange = onNameChange,
                    label = { Text("帳戶名稱 *") },
                    placeholder = { Text("例如：元大主力戶") },
                    singleLine = true,
                    isError = uiState.nameError != null,
                    supportingText = uiState.nameError?.let { err -> { Text(err) } },
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = uiState.note,
                    onValueChange = onNoteChange,
                    label = { Text("帳戶備註") },
                    placeholder = { Text("交割銀行或用途說明") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = uiState.initialCapitalInput,
                    onValueChange = onInitialCapitalChange,
                    label = { Text("初始投入本金（TWD）*") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = uiState.initialCapitalError != null,
                    supportingText = uiState.initialCapitalError?.let { err -> { Text(err) } },
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedButton(
                    onClick = { showDatePicker = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Rounded.CalendarMonth, contentDescription = null)
                    Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                    Text("開戶／初始日期：${uiState.initialDate.format(dateFormatter)}")
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "計入首頁總覽彙總",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "關閉後仍可獨立查帳，但不納入首頁總現值統計",
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                    }
                    Switch(
                        checked = uiState.includeInSummary,
                        onCheckedChange = onIncludeInSummaryChange,
                    )
                }
            }

            // 第二段：券商費率設定
            MetricCard(title = stringResource(R.string.editor_section_rates)) {
                OutlinedTextField(
                    value = uiState.feeDiscountInput,
                    onValueChange = onFeeDiscountChange,
                    label = { Text("手續費折數（如 28 折請填 0.28）*") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = uiState.feeDiscountError != null,
                    supportingText = uiState.feeDiscountError?.let { err -> { Text(err) } },
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
                ) {
                    OutlinedTextField(
                        value = uiState.minFeeRegularInput,
                        onValueChange = onMinFeeRegularChange,
                        label = { Text("整股低消 (元)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = uiState.minFeeRegularError != null,
                        supportingText = uiState.minFeeRegularError?.let { err -> { Text(err) } },
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = uiState.minFeeOddLotInput,
                        onValueChange = onMinFeeOddLotChange,
                        label = { Text("零股低消 (元)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = uiState.minFeeOddLotError != null,
                        supportingText = uiState.minFeeOddLotError?.let { err -> { Text(err) } },
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
                ) {
                    OutlinedTextField(
                        value = uiState.marginRatePercentInput,
                        onValueChange = onMarginRateChange,
                        label = { Text("融資年利率 (%)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = uiState.marginRateError != null,
                        supportingText = uiState.marginRateError?.let { err -> { Text(err) } },
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = uiState.shortRatePercentInput,
                        onValueChange = onShortRateChange,
                        label = { Text("融券保證金利率 (%)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = uiState.shortRateError != null,
                        supportingText = uiState.shortRateError?.let { err -> { Text(err) } },
                        modifier = Modifier.weight(1f),
                    )
                }

                OutlinedTextField(
                    value = uiState.shortFeeRatePercentInput,
                    onValueChange = onShortFeeRateChange,
                    label = { Text("融券借券費率 (%)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = uiState.shortFeeRateError != null,
                    supportingText = uiState.shortFeeRateError?.let { err -> { Text(err) } },
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
                ) {
                    OutlinedTextField(
                        value = uiState.marginLoanRatioPercentInput,
                        onValueChange = onMarginLoanRatioChange,
                        label = { Text("融資成數 (%)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = uiState.marginLoanRatioError != null,
                        supportingText = uiState.marginLoanRatioError?.let { err -> { Text(err) } },
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = uiState.shortDepositRatioPercentInput,
                        onValueChange = onShortDepositRatioChange,
                        label = { Text("融券保證金成數 (%)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = uiState.shortDepositRatioError != null,
                        supportingText = uiState.shortDepositRatioError?.let { err -> { Text(err) } },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text(stringResource(R.string.editor_discard_title)) },
            text = { Text(stringResource(R.string.editor_discard_msg)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        onNavigateBack()
                    },
                ) {
                    Text(stringResource(R.string.common_discard), color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) {
                    Text(stringResource(R.string.common_keep_editing))
                }
            },
        )
    }

    if (showDatePicker) {
        val initialMillis = uiState.initialDate
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            val picked = Instant.ofEpochMilli(millis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                            onInitialDateChange(picked)
                        }
                        showDatePicker = false
                    },
                ) {
                    Text(stringResource(R.string.common_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
}
