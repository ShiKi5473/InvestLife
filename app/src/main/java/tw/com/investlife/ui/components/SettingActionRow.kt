package tw.com.investlife.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import tw.com.investlife.ui.theme.InvestLifeTheme

/** 設定頁的操作列：整列可按，文字再長也不會像並排按鈕那樣折斷。 */
@Composable
fun SettingActionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleColor: Color = Color.Unspecified,
    enabled: Boolean = true,
    isDestructive: Boolean = false,
) {
    val colors = InvestLifeTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = when {
                !enabled -> colors.textMuted
                isDestructive -> colors.danger
                else -> colors.brandAccent
            },
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = if (subtitleColor != Color.Unspecified) subtitleColor else colors.textSecondary,
            )
        }
    }
}
