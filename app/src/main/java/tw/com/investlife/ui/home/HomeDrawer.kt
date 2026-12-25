package tw.com.investlife.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.ui.components.BrandLogoBadge
import tw.com.investlife.ui.theme.InvestLifeTheme

@Immutable
internal data class HomeDrawerItem(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

/** 首頁側邊選單；[onItemSelected] 在切換頁面前收合選單。 */
@Composable
internal fun HomeDrawer(items: List<HomeDrawerItem>, onItemSelected: () -> Unit) {
    val colors = InvestLifeTheme.colors
    ModalDrawerSheet(drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BrandLogoBadge(size = 46.dp, contentDescription = null)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                )
                Text(
                    text = stringResource(R.string.home_drawer_subtitle),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.brandAccent,
                )
            }
        }
        HorizontalDivider(color = colors.cardBorder)
        Spacer(modifier = Modifier.height(8.dp))
        items.forEach { item ->
            NavigationDrawerItem(
                label = { Text(item.label) },
                selected = false,
                icon = { Icon(item.icon, contentDescription = null) },
                onClick = {
                    onItemSelected()
                    item.onClick()
                },
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
    }
}
