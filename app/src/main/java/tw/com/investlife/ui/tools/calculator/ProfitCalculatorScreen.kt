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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.InvestLifeTopAppBar
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull
import java.math.BigDecimal

@Composable
fun ProfitCalculatorScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val costCalculator = remember { CalculateTradeCostUseCase() }
    var symbolInput by remember { mutableStateOf("2330") }
    var sharesInput by remember { mutableStateOf("1000") }
    var buyPriceInput by remember { mutableStateOf("100") }
    var sellPriceInput by remember { mutableStateOf("110") }
    var discountInput by remember { mutableStateOf("0.28") }

    val shares = sharesInput.toDecimalInputOrNull()
    val buyPrice = buyPriceInput.toDecimalInputOrNull()
    val sellPrice = sellPriceInput.toDecimalInputOrNull()
    val discount = discountInput.toDecimalInputOrNull()

    val sharesValid = shares != null &&
        shares > BigDecimal.ZERO &&
        shares.stripTrailingZeros().scale() <= 0
    val buyValid = buyPrice != null && buyPrice > BigDecimal.ZERO
    val sellValid = sellPrice != null && sellPrice > BigDecimal.ZERO
    val discountValid = discount != null && discount > BigDecimal.ZERO && discount <= BigDecimal.ONE

    val buyCost = if (sharesValid && buyValid && discountValid) {
        costCalculator(shares!!, buyPrice!!, TradeType.BUY_CASH, discount!!, stockSymbol = symbolInput)
    } else {
        null
    }
    val sellCost = if (sharesValid && sellValid && discountValid) {
        costCalculator(shares!!, sellPrice!!, TradeType.SELL_CASH, discount!!, stockSymbol = symbolInput)
    } else {
        null
    }
    val netPnl = if (buyCost != null && sellCost != null) {
        sellCost.netAmount.subtract(buyCost.netAmount)
    } else {
        BigDecimal.ZERO
    }

    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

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
                .padding(horizontal = spacing.screenHorizontal, vertical = spacing.elementSpacing),
            verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
        ) {
            MetricCard(title = "輸入成交條件") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = symbolInput,
                        onValueChange = { symbolInput = it },
                        label = { Text("代號 (00開頭為ETF)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            imeAction = ImeAction.Next,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = discountInput,
                        onValueChange = { discountInput = it },
                        label = { Text("券商折數") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Decimal,
                            imeAction = ImeAction.Next,
                        ),
                        isError = !discountValid,
                        supportingText = if (!discountValid) { { Text("折數須介於 0.01 ～ 1.00") } } else null,
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = sharesInput,
                    onValueChange = { sharesInput = it },
                    label = { Text("股數") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Next,
                    ),
                    isError = !sharesValid,
                    supportingText = if (!sharesValid) { { Text("股數須為正整數") } } else null,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = buyPriceInput,
                        onValueChange = { buyPriceInput = it },
                        label = { Text("買進價") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Decimal,
                            imeAction = ImeAction.Next,
                        ),
                        isError = !buyValid,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = sellPriceInput,
                        onValueChange = { sellPriceInput = it },
                        label = { Text("賣出價") },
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
                        isError = !sellValid,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            MetricCard(title = "試算結果") {
                FinancialText(
                    amount = netPnl,
                    style = InvestLifeTheme.financialTypography.primaryAsset,
                    trendColoring = true,
                    prefix = "預估淨損益 NT$ ",
                )
                if (buyCost != null && sellCost != null) {
                    FinancialText(
                        text = "買進手續費 ${buyCost.fee.toPlainString()} · 賣出手續費 ${sellCost.fee.toPlainString()} · 證交稅 ${sellCost.tax.toPlainString()}",
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }
}
