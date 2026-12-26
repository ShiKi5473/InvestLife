package tw.com.investlife.ui.components

import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import tw.com.investlife.R
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * 統一的 LocalDate 日期選擇器對話框（內部固定以 ZoneOffset.UTC 換算 epochMillis，避免時區偏移一天）。
 *
 * @param maxDate 可選的最後一天；null 表示不限
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalDatePickerDialog(
    initialDate: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate) -> Unit,
    maxDate: LocalDate? = null,
) {
    val startDate = if (maxDate != null && initialDate.isAfter(maxDate)) maxDate else initialDate
    val state = rememberDatePickerState(
        initialSelectedDateMillis = startDate.toUtcMillis(),
        selectableDates = remember(maxDate) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                    maxDate == null || utcTimeMillis <= maxDate.toUtcMillis()

                override fun isSelectableYear(year: Int): Boolean = maxDate == null || year <= maxDate.year
            }
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val picked = state.selectedDateMillis?.let { millis ->
                        Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                    } ?: startDate
                    onConfirm(picked)
                },
            ) {
                Text(stringResource(R.string.common_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    ) {
        DatePicker(state = state)
    }
}

private fun LocalDate.toUtcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

@Preview(name = "Dark", showBackground = true)
@Composable
private fun LocalDatePickerDialogDarkPreview() {
    InvestLifeTheme(darkTheme = true) {
        LocalDatePickerDialog(
            initialDate = LocalDate.of(2026, 11, 30),
            onDismiss = {},
            onConfirm = {},
        )
    }
}

@Preview(name = "Light", showBackground = true)
@Composable
private fun LocalDatePickerDialogLightPreview() {
    InvestLifeTheme(darkTheme = false) {
        LocalDatePickerDialog(
            initialDate = LocalDate.of(2026, 11, 30),
            onDismiss = {},
            onConfirm = {},
        )
    }
}
