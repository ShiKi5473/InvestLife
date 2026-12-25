package tw.com.investlife.ui.account.detail.tabs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import tw.com.investlife.R
import tw.com.investlife.ui.account.detail.InventoryHoldingUiModel
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.util.toDecimalInputOrNull

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateQuotePriceBottomSheet(
    holding: InventoryHoldingUiModel,
    onDismissRequest: () -> Unit,
    onConfirm: (newPrice: BigDecimal, dailyChange: BigDecimal, dividendYieldPercent: BigDecimal) -> Unit,
) {
    var priceInput by remember { mutableStateOf(holding.currentPrice.stripTrailingZeros().toPlainString()) }
    var changeInput by remember { mutableStateOf(holding.dailyChangeAmount.stripTrailingZeros().toPlainString()) }
    var yieldInput by remember { mutableStateOf(holding.dividendYieldPercent.stripTrailingZeros().toPlainString()) }

    val parsedPrice = priceInput.toDecimalInputOrNull()
    val priceError = if (priceInput.isBlank() || parsedPrice == null || parsedPrice <= BigDecimal.ZERO) {
        stringResource(R.string.inventory_quote_price_positive_error)
    } else {
        null
    }

    val changeTrimmed = changeInput.trim()
    val parsedChange = if (changeTrimmed.isEmpty()) BigDecimal.ZERO else changeInput.toDecimalInputOrNull()
    val changeError = if (changeTrimmed.isNotEmpty() && parsedChange == null) {
        stringResource(R.string.common_invalid_number)
    } else {
        null
    }

    val yieldTrimmed = yieldInput.trim()
    val parsedYield = if (yieldTrimmed.isEmpty()) BigDecimal.ZERO else yieldInput.toDecimalInputOrNull()
    val yieldError = if (yieldTrimmed.isNotEmpty() && (parsedYield == null || parsedYield < BigDecimal.ZERO)) {
        stringResource(R.string.inventory_quote_yield_error)
    } else {
        null
    }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    AppBottomSheet(
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.inventory_quote_sheet_title),
        subtitle = "${holding.stockSymbol} ${holding.stockName}",
    ) {
        OutlinedTextField(
            value = priceInput,
            onValueChange = { priceInput = it },
            label = { Text(stringResource(R.string.inventory_quote_price_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Next,
            ),
            isError = priceError != null,
            supportingText = priceError?.let { err -> { Text(err) } },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = changeInput,
                onValueChange = { changeInput = it },
                label = { Text(stringResource(R.string.inventory_quote_daily_change_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
                isError = changeError != null,
                supportingText = changeError?.let { err -> { Text(err) } },
                trailingIcon = {
                    TextButton(
                        onClick = {
                            val trimmed = changeInput.trim()
                            changeInput = if (trimmed.startsWith("-")) {
                                trimmed.removePrefix("-")
                            } else if (trimmed.isEmpty()) {
                                "-"
                            } else {
                                "-$trimmed"
                            }
                        },
                    ) {
                        Text("±")
                    }
                },
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = yieldInput,
                onValueChange = { yieldInput = it },
                label = { Text(stringResource(R.string.inventory_quote_yield_label)) },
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
                isError = yieldError != null,
                supportingText = yieldError?.let { err -> { Text(err) } },
                modifier = Modifier.weight(1f),
            )
        }
        Button(
            onClick = {
                val validPrice = parsedPrice ?: return@Button
                val validChange = parsedChange ?: return@Button
                val validYield = parsedYield ?: return@Button
                onConfirm(validPrice, validChange, validYield)
                onDismissRequest()
            },
            enabled = priceError == null && changeError == null && yieldError == null,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(stringResource(R.string.inventory_quote_submit_button))
        }
    }
}
