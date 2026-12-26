package tw.com.investlife.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import tw.com.investlife.ui.theme.InvestLifeTheme

/**
 * 表單的日期欄位。[text] 為 null 代表還沒選日期，改以警示色顯示 [missingText]，不替使用者填今天。
 */
@Composable
fun DateFieldButton(
    text: String?,
    missingText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = if (text == null) {
            ButtonDefaults.outlinedButtonColors(contentColor = InvestLifeTheme.colors.warning)
        } else {
            ButtonDefaults.outlinedButtonColors()
        },
    ) {
        Icon(Icons.Rounded.CalendarMonth, contentDescription = null)
        Text(text ?: missingText)
    }
}
