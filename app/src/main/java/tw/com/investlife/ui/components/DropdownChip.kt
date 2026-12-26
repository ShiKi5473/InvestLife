package tw.com.investlife.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import tw.com.investlife.R

@Immutable
data class DropdownOption<T>(val value: T, val label: String)

/** 選項較多或不常切換時，用一個籤展開選單，取代整排選項。 */
@Composable
fun <T> DropdownChip(
    label: String,
    options: List<DropdownOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    isHighlighted: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        FilterChip(
            selected = isHighlighted,
            onClick = { expanded = true },
            label = { Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingIcon = { Icon(Icons.Rounded.ArrowDropDown, contentDescription = contentDescription) },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label) },
                    trailingIcon = if (option.value == selected) {
                        { Icon(Icons.Rounded.Check, contentDescription = stringResource(R.string.common_selected)) }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        onSelect(option.value)
                    },
                )
            }
        }
    }
}
