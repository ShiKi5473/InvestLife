package tw.com.investlife.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import tw.com.investlife.ui.theme.InvestLifeTheme

@Immutable
data class OverflowMenuItem(
    val label: String,
    val icon: ImageVector? = null,
    val isDestructive: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/** 收納不常用操作的「⋮」選單，讓卡片與頂欄只留下主要資訊。 */
@Composable
fun OverflowMenu(
    contentDescription: String,
    items: List<OverflowMenuItem>,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = contentDescription,
                tint = colors.textSecondary,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEach { item ->
                val color = if (item.isDestructive) colors.danger else colors.textPrimary
                DropdownMenuItem(
                    text = { Text(item.label) },
                    enabled = item.enabled,
                    leadingIcon = item.icon?.let { icon -> { Icon(imageVector = icon, contentDescription = null) } },
                    colors = MenuDefaults.itemColors(
                        textColor = color,
                        leadingIconColor = if (item.isDestructive) colors.danger else colors.textSecondary,
                    ),
                    onClick = {
                        expanded = false
                        item.onClick()
                    },
                )
            }
        }
    }
}
