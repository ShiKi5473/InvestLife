package tw.com.investlife.ui.tools.calculator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.ui.components.FeeDiscountField
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.GridMetric
import tw.com.investlife.ui.components.InvestLifeTopAppBar
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.MetricGrid
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.ThousandsSeparatorVisualTransformation

@Composable
fun ProfitCalculatorScreen(
    uiState: ProfitCalculatorUiState,
    onSelectAccount: (Long?) -> Unit,
    onSymbolChange: (String) -> Unit,
    onSharesChange: (String) -> Unit,
    onBuyPriceChange: (String) -> Unit,
    onSellPriceChange: (String) -> Unit,
    onDiscountChange: (String) -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scrollState = rememberScrollState()

    val discountErrorText = if (!uiState.discountValid) {
        stringResource(R.string.calculator_discount_error)
    } else {
        null
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            InvestLifeTopAppBar(
                title = stringResource(R.string.calculator_title),
                onNavigateBack = onNavigateBack,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scrollState)
                .padding(horizontal = spacing.screenHorizontal, vertical = spacing.elementSpacing),
            verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
        ) {
            MetricCard(title = stringResource(R.string.calculator_input_card_title)) {
                if (uiState.accounts.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.calculator_fee_source_label),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item(key = "custom_discount") {
                            FilterChip(
                                selected = uiState.selectedAccountId == null,
                                onClick = { onSelectAccount(null) },
                                label = { Text(stringResource(R.string.calculator_custom_source)) },
                            )
                        }
                        items(uiState.accounts, key = { it.id }) { account ->
                            FilterChip(
                                selected = uiState.selectedAccountId == account.id,
                                onClick = { onSelectAccount(account.id) },
                                label = { Text(account.name) },
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = uiState.symbolInput,
                    onValueChange = onSymbolChange,
                    label = { Text(stringResource(R.string.calculator_symbol_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                val selectedAccount = uiState.selectedAccount
                if (selectedAccount != null) {
                    val roundingLabel = when (uiState.feeRoundingMode) {
                        FeeRoundingMode.FLOOR -> stringResource(R.string.common_rounding_floor)
                        FeeRoundingMode.HALF_UP -> stringResource(R.string.common_rounding_half_up)
                        FeeRoundingMode.CEILING -> stringResource(R.string.common_rounding_ceiling)
                    }
                    Text(
                        text = stringResource(
                            R.string.calculator_account_applied_format,
                            selectedAccount.feeDiscount.stripTrailingZeros().toPlainString(),
                            selectedAccount.minFeeRegular.toPlainString(),
                            selectedAccount.minFeeOddLot.toPlainString(),
                            roundingLabel,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                } else {
                    FeeDiscountField(
                        value = uiState.discountInput,
                        onValueChange = onDiscountChange,
                        label = stringResource(R.string.calculator_discount_label),
                        errorText = discountErrorText,
                        imeAction = ImeAction.Next,
                    )
                }

                OutlinedTextField(
                    value = uiState.sharesInput,
                    onValueChange = onSharesChange,
                    label = { Text(stringResource(R.string.calculator_shares_label)) },
                    singleLine = true,
                    visualTransformation = ThousandsSeparatorVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Next,
                    ),
                    isError = uiState.showsSharesError,
                    supportingText = if (uiState.showsSharesError) {
                        { Text(stringResource(R.string.calculator_shares_error)) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = uiState.buyPriceInput,
                        onValueChange = onBuyPriceChange,
                        label = { Text(stringResource(R.string.calculator_buy_price_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Decimal,
                            imeAction = ImeAction.Next,
                        ),
                        visualTransformation = ThousandsSeparatorVisualTransformation(),
                        isError = uiState.showsBuyError,
                        supportingText = priceErrorText(uiState.showsBuyError),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = uiState.sellPriceInput,
                        onValueChange = onSellPriceChange,
                        label = { Text(stringResource(R.string.calculator_sell_price_label)) },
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
                        visualTransformation = ThousandsSeparatorVisualTransformation(),
                        isError = uiState.showsSellError,
                        supportingText = priceErrorText(uiState.showsSellError),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            CalculatorResultCard(uiState)
        }
    }
}

private fun priceErrorText(isError: Boolean): (@Composable () -> Unit)? =
    if (isError) ({ Text(stringResource(R.string.calculator_price_error)) }) else null

@Composable
private fun CalculatorResultCard(uiState: ProfitCalculatorUiState) {
    val colors = InvestLifeTheme.colors
    val style = InvestLifeTheme.financialTypography.primaryAsset
    MetricCard(title = stringResource(R.string.calculator_net_pnl_label), featured = true) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            val netPnl = uiState.netPnl
            if (netPnl == null) {
                Text(text = "—", style = style, color = colors.textSecondary)
            } else {
                FinancialText(amount = netPnl, style = style, trendColoring = true, prefix = "NT$ ")
            }
            uiState.returnRatePercent?.let { ProfitLossBadge(value = it, isMasked = false) }
        }
        val metrics = buildList {
            uiState.breakevenPrice?.let {
                add(GridMetric(stringResource(R.string.calculator_breakeven_label), it, scale = 2))
            }
            uiState.buyCost?.let { add(GridMetric(stringResource(R.string.calculator_buy_total_label), it.netAmount)) }
            uiState.sellCost?.let { add(GridMetric(stringResource(R.string.calculator_sell_net_label), it.netAmount)) }
        }
        val costs = buildList {
            uiState.buyCost?.let { add(GridMetric(stringResource(R.string.calculator_buy_fee_label), it.fee)) }
            uiState.sellCost?.let {
                add(GridMetric(stringResource(R.string.calculator_sell_fee_label), it.fee))
                add(GridMetric(stringResource(R.string.calculator_tax_label), it.tax))
            }
        }
        if (metrics.isNotEmpty()) {
            HorizontalDivider(color = colors.cardBorder)
            MetricGrid(items = metrics, isMasked = false)
            MetricGrid(items = costs, isMasked = false)
        }
    }
}
