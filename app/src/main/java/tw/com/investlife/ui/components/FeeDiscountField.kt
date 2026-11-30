package tw.com.investlife.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull
import java.math.BigDecimal

private data class FeeDiscountPreset(
    val value: BigDecimal,
    val inputText: String,
    val labelRes: Int,
)

private val FEE_DISCOUNT_PRESETS = listOf(
    FeeDiscountPreset(BigDecimal("0.28"), "0.28", R.string.fee_discount_chip_28),
    FeeDiscountPreset(BigDecimal("0.6"), "0.6", R.string.fee_discount_chip_60),
    FeeDiscountPreset(BigDecimal("1"), "1", R.string.fee_discount_chip_none),
)

/**
 * 手續費折數輸入欄（含常用折數快選 Chip 與即時實際費率換算提示）。
 */
@Composable
fun FeeDiscountField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = stringResource(R.string.editor_fee_discount_label),
    errorText: String? = null,
    imeAction: ImeAction = ImeAction.Next,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val colors = InvestLifeTheme.colors
    val parsed = value.toDecimalInputOrNull()
    val isValidDiscount = errorText == null &&
        parsed != null &&
        parsed > BigDecimal.ZERO &&
        parsed <= BigDecimal.ONE

    val supportingContent: (@Composable () -> Unit)? = when {
        errorText != null -> {
            { Text(errorText) }
        }
        isValidDiscount -> {
            val effectiveRatePct = FinancialConstants.TW_FEE_RATE
                .multiply(FinancialConstants.HUNDRED)
                .multiply(parsed!!)
                .stripTrailingZeros()
                .toPlainString()
            val discountText = parsed.stripTrailingZeros().toPlainString()
            val formattedText = stringResource(
                R.string.fee_discount_effective_rate_format,
                effectiveRatePct,
                discountText,
            )
            val content: @Composable () -> Unit = {
                Text(
                    text = formattedText,
                    color = colors.textSecondary,
                )
            }
            content
        }
        else -> null
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = imeAction,
            ),
            keyboardActions = keyboardActions,
            isError = errorText != null,
            supportingText = supportingContent,
            modifier = Modifier.fillMaxWidth(),
        )

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(FEE_DISCOUNT_PRESETS, key = { it.inputText }) { preset ->
                FilterChip(
                    selected = parsed != null && parsed.compareTo(preset.value) == 0,
                    onClick = { onValueChange(preset.inputText) },
                    label = {
                        Text(
                            text = stringResource(preset.labelRes),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    },
                )
            }
        }
    }
}

@Preview(name = "Dark", showBackground = true)
@Composable
private fun FeeDiscountFieldDarkPreview() {
    InvestLifeTheme(darkTheme = true) {
        Surface(color = InvestLifeTheme.colors.cardBackground) {
            FeeDiscountField(
                value = "0.28",
                onValueChange = {},
            )
        }
    }
}

@Preview(name = "Light", showBackground = true)
@Composable
private fun FeeDiscountFieldLightPreview() {
    InvestLifeTheme(darkTheme = false) {
        Surface(color = InvestLifeTheme.colors.cardBackground) {
            FeeDiscountField(
                value = "0.6",
                onValueChange = {},
            )
        }
    }
}
