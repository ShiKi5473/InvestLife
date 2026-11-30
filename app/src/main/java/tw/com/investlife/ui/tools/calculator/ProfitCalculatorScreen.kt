package tw.com.investlife.ui.tools.calculator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import tw.com.investlife.ui.components.InvestLifeTopAppBar
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.ThousandsSeparatorVisualTransformation
import java.math.BigDecimal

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
                            selectedAccount.name,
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
                    isError = !uiState.sharesValid,
                    supportingText = if (!uiState.sharesValid) {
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
                        isError = !uiState.buyValid,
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
                        isError = !uiState.sellValid,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            MetricCard(title = stringResource(R.string.calculator_result_card_title)) {
                FinancialText(
                    amount = uiState.netPnl,
                    style = InvestLifeTheme.financialTypography.primaryAsset,
                    trendColoring = true,
                    prefix = stringResource(R.string.calculator_net_pnl_prefix),
                )
                HorizontalDivider(color = colors.cardBorder)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.calculator_return_rate_label),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        val rateText = uiState.returnRatePercent?.let { rate ->
                            val sign = if (rate.signum() > 0) "+" else ""
                            "$sign${rate.toPlainString()}%"
                        } ?: "—"
                        val rateColor = when {
                            uiState.returnRatePercent == null -> colors.textSecondary
                            uiState.returnRatePercent.signum() > 0 -> colors.profit
                            uiState.returnRatePercent.signum() < 0 -> colors.loss
                            else -> colors.textPrimary
                        }
                        Text(
                            text = rateText,
                            style = InvestLifeTheme.financialTypography.cardMetric,
                            color = rateColor,
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.End,
                    ) {
                        Text(
                            text = stringResource(R.string.calculator_breakeven_label),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        Text(
                            text = uiState.breakevenPrice?.let {
                                stringResource(R.string.calculator_price_unit_format, it.toPlainString())
                            } ?: "—",
                            style = InvestLifeTheme.financialTypography.cardMetric,
                            color = colors.textPrimary,
                        )
                    }
                }
                if (uiState.buyCost != null && uiState.sellCost != null) {
                    val buyCost = uiState.buyCost
                    val sellCost = uiState.sellCost
                    FinancialText(
                        text = stringResource(
                            R.string.calculator_fee_tax_breakdown_format,
                            buyCost.fee.toPlainString(),
                            sellCost.fee.toPlainString(),
                            sellCost.tax.toPlainString(),
                        ),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                }
                if (uiState.buyCost != null) {
                    val totalCost = uiState.buyCost.netAmount.setScale(0)
                    FinancialText(
                        text = stringResource(
                            R.string.calculator_total_cost_format,
                            totalCost.toPlainString(),
                        ),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }
}
