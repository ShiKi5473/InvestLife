package tw.com.investlife.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.ui.theme.InvestLifeTheme

/**
 * InvestLife 品牌圓形徽章圖示（呈現黑曜灰底與香檳刷金漸進柱體 Logo）。
 */
@Composable
fun BrandLogoBadge(
    size: Dp = 32.dp,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    Image(
        painter = painterResource(id = R.drawable.brand_logo),
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .border(
                width = 0.8.dp,
                color = colors.heroBorder,
                shape = CircleShape,
            ),
    )
}

@Preview(name = "Dark", showBackground = true)
@Composable
private fun BrandLogoBadgeDarkPreview() {
    InvestLifeTheme(darkTheme = true) {
        BrandLogoBadge(size = 48.dp)
    }
}

@Preview(name = "Light", showBackground = true)
@Composable
private fun BrandLogoBadgeLightPreview() {
    InvestLifeTheme(darkTheme = false) {
        BrandLogoBadge(size = 48.dp)
    }
}
