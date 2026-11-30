package tw.com.investlife.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import tw.com.investlife.R
import tw.com.investlife.ui.theme.InvestLifeTheme

/**
 * 全站共用頂部導覽列（樣式以帳戶明細頁為準）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InvestLifeTopAppBar(
    title: String,
    modifier: Modifier = Modifier,
    onNavigateBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = InvestLifeTheme.colors
    TopAppBar(
        modifier = modifier,
        navigationIcon = {
            if (onNavigateBack != null) {
                IconButton(onClick = onNavigateBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.common_back),
                        tint = colors.textPrimary,
                    )
                }
            }
        },
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
    )
}

@Preview(name = "Dark", showBackground = true)
@Composable
private fun InvestLifeTopAppBarDarkPreview() {
    InvestLifeTheme(darkTheme = true) {
        InvestLifeTopAppBar(
            title = "InvestLife",
            onNavigateBack = {},
        )
    }
}

@Preview(name = "Light", showBackground = true)
@Composable
private fun InvestLifeTopAppBarLightPreview() {
    InvestLifeTheme(darkTheme = false) {
        InvestLifeTopAppBar(
            title = "InvestLife",
            onNavigateBack = {},
        )
    }
}
