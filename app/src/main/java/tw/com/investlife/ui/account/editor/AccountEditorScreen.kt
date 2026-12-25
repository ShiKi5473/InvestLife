package tw.com.investlife.ui.account.editor

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import tw.com.investlife.R
import tw.com.investlife.ui.components.ErrorStateCard
import tw.com.investlife.ui.components.FeeDiscountField
import tw.com.investlife.ui.components.InvestLifeTopAppBar
import tw.com.investlife.ui.components.LoadingStateCard
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.SettingSwitchRow
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.ThousandsSeparatorVisualTransformation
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
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(uiState.isSaved) {
        if (uiState.isSaved) {
            // 不在 RESUMED 時導覽會被忽略，等解鎖後再返回
            lifecycleOwner.lifecycle.withResumed { onNavigateBack() }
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
            InvestLifeTopAppBar(
                title = stringResource(if (uiState.isEditMode) R.string.editor_title_edit else R.string.editor_title_add),
                onNavigateBack = handleBackAttempt,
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
            val focusManager = LocalFocusManager.current
            val keyboardController = LocalSoftwareKeyboardController.current
            val doneActions = KeyboardActions(
                onDone = {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                },
            )
            val amountTransformation = remember { ThousandsSeparatorVisualTransformation() }
            val hasCreditError = uiState.marginRateError != null ||
                uiState.shortRateError != null ||
                uiState.shortFeeRateError != null ||
                uiState.marginLoanRatioError != null ||
                uiState.shortDepositRatioError != null
            var creditExpanded by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(hasCreditError) {
                if (hasCreditError) {
                    creditExpanded = true
                }
            }
            val isCreditVisible = creditExpanded || hasCreditError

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
                    label = { Text(stringResource(R.string.editor_name_label)) },
                    placeholder = { Text(stringResource(R.string.editor_name_placeholder)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    isError = uiState.nameError != null,
                    supportingText = uiState.nameError?.let { err -> { Text(err) } },
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = uiState.note,
                    onValueChange = onNoteChange,
                    label = { Text(stringResource(R.string.editor_note_label)) },
                    placeholder = { Text(stringResource(R.string.editor_note_placeholder)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = uiState.initialCapitalInput,
                    onValueChange = onInitialCapitalChange,
                    label = { Text(stringResource(R.string.editor_initial_capital_label)) },
                    singleLine = true,
                    visualTransformation = amountTransformation,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Next,
                    ),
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
                    Text(stringResource(R.string.editor_initial_date_format, uiState.initialDate.format(dateFormatter)))
                }

                SettingSwitchRow(
                    title = stringResource(R.string.editor_include_summary_title),
                    subtitle = stringResource(R.string.editor_include_summary_subtitle),
                    checked = uiState.includeInSummary,
                    onCheckedChange = onIncludeInSummaryChange,
                )
            }

            // 第二段：券商費率設定
            MetricCard(title = stringResource(R.string.editor_section_rates)) {
                FeeDiscountField(
                    value = uiState.feeDiscountInput,
                    onValueChange = onFeeDiscountChange,
                    errorText = uiState.feeDiscountError,
                    imeAction = ImeAction.Next,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
                ) {
                    OutlinedTextField(
                        value = uiState.minFeeRegularInput,
                        onValueChange = onMinFeeRegularChange,
                        label = { Text(stringResource(R.string.editor_min_fee_regular_label)) },
                        singleLine = true,
                        visualTransformation = amountTransformation,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Decimal,
                            imeAction = ImeAction.Next,
                        ),
                        isError = uiState.minFeeRegularError != null,
                        supportingText = uiState.minFeeRegularError?.let { err -> { Text(err) } },
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = uiState.minFeeOddLotInput,
                        onValueChange = onMinFeeOddLotChange,
                        label = { Text(stringResource(R.string.editor_min_fee_odd_lot_label)) },
                        singleLine = true,
                        visualTransformation = amountTransformation,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Decimal,
                            imeAction = if (isCreditVisible) ImeAction.Next else ImeAction.Done,
                        ),
                        keyboardActions = if (isCreditVisible) KeyboardActions.Default else doneActions,
                        isError = uiState.minFeeOddLotError != null,
                        supportingText = uiState.minFeeOddLotError?.let { err -> { Text(err) } },
                        modifier = Modifier.weight(1f),
                    )
                }

                TextButton(
                    onClick = { creditExpanded = !creditExpanded },
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    val headerText = if (hasCreditError) {
                        "${stringResource(R.string.editor_section_credit_advanced)}（${stringResource(R.string.editor_credit_has_error)}）"
                    } else {
                        stringResource(R.string.editor_section_credit_advanced)
                    }
                    Text(
                        text = headerText,
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = if (hasCreditError) colors.danger else colors.brandAccent,
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = if (isCreditVisible) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = if (hasCreditError) colors.danger else colors.brandAccent,
                        modifier = Modifier.size(18.dp),
                    )
                }

                AnimatedVisibility(visible = isCreditVisible) {
                    Column(verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
                        ) {
                            OutlinedTextField(
                                value = uiState.marginRatePercentInput,
                                onValueChange = onMarginRateChange,
                                label = { Text(stringResource(R.string.editor_margin_rate_label)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Decimal,
                                    imeAction = ImeAction.Next,
                                ),
                                isError = uiState.marginRateError != null,
                                supportingText = uiState.marginRateError?.let { err -> { Text(err) } },
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = uiState.shortRatePercentInput,
                                onValueChange = onShortRateChange,
                                label = { Text(stringResource(R.string.editor_short_rate_label)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Decimal,
                                    imeAction = ImeAction.Next,
                                ),
                                isError = uiState.shortRateError != null,
                                supportingText = uiState.shortRateError?.let { err -> { Text(err) } },
                                modifier = Modifier.weight(1f),
                            )
                        }

                        OutlinedTextField(
                            value = uiState.shortFeeRatePercentInput,
                            onValueChange = onShortFeeRateChange,
                            label = { Text(stringResource(R.string.editor_short_fee_rate_label)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal,
                                imeAction = ImeAction.Next,
                            ),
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
                                label = { Text(stringResource(R.string.editor_margin_loan_ratio_label)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Decimal,
                                    imeAction = ImeAction.Next,
                                ),
                                isError = uiState.marginLoanRatioError != null,
                                supportingText = uiState.marginLoanRatioError?.let { err -> { Text(err) } },
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = uiState.shortDepositRatioPercentInput,
                                onValueChange = onShortDepositRatioChange,
                                label = { Text(stringResource(R.string.editor_short_deposit_ratio_label)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Decimal,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = doneActions,
                                isError = uiState.shortDepositRatioError != null,
                                supportingText = uiState.shortDepositRatioError?.let { err -> { Text(err) } },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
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
        LocalDatePickerDialog(
            initialDate = uiState.initialDate,
            onDismiss = { showDatePicker = false },
            onConfirm = { picked ->
                onInitialDateChange(picked)
                showDatePicker = false
            },
        )
    }
}
