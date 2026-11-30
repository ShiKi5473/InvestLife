package tw.com.investlife.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import tw.com.investlife.ui.theme.InvestLifeTheme

/**
 * 統一的切換列元件：整列可點擊並具備無障礙 Role.Switch 語意。
 */
@Composable
fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    val colors = InvestLifeTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
        )
    }
}

@Preview(name = "Dark", showBackground = true)
@Composable
private fun SettingSwitchRowDarkPreview() {
    InvestLifeTheme(darkTheme = true) {
        Surface(color = InvestLifeTheme.colors.cardBackground) {
            SettingSwitchRow(
                title = "Summary Inclusion",
                subtitle = "Include this account in home totals",
                checked = true,
                onCheckedChange = {},
            )
        }
    }
}

@Preview(name = "Light", showBackground = true)
@Composable
private fun SettingSwitchRowLightPreview() {
    InvestLifeTheme(darkTheme = false) {
        Surface(color = InvestLifeTheme.colors.cardBackground) {
            SettingSwitchRow(
                title = "Summary Inclusion",
                subtitle = "Include this account in home totals",
                checked = false,
                onCheckedChange = {},
            )
        }
    }
}
