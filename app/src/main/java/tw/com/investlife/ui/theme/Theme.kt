package tw.com.investlife.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val DarkColorScheme = darkColorScheme(
    primary = BrandGoldDark,
    onPrimary = OnBrandGoldDark,
    primaryContainer = DarkSecondaryContainer,
    onPrimaryContainer = BrandGoldHighlight,
    secondary = BrandGoldDark,
    onSecondary = OnBrandGoldDark,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = OnDarkSecondaryContainer,
    tertiary = WarningAmberDark,
    onTertiary = OnBrandGoldDark,
    tertiaryContainer = WarningAmberDarkContainer,
    onTertiaryContainer = WarningAmberDark,
    background = DarkBackground,
    onBackground = DarkTextPrimary,
    surface = DarkBackground,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkTextSecondary,
    surfaceContainerLowest = DarkBackground,
    surfaceContainerLow = DarkCardBackground,
    surfaceContainer = DarkCardBackground,
    surfaceContainerHigh = DarkSurfaceElevated,
    surfaceContainerHighest = DarkSurfaceVariant,
    outline = DarkOutline,
    outlineVariant = DarkCardBorder,
    error = StatusDangerDark,
    onError = OnStatusDangerDark,
    errorContainer = StatusDangerDarkContainer,
    onErrorContainer = StatusDangerDark,
)

private val LightColorScheme = lightColorScheme(
    primary = BrandGoldLight,
    onPrimary = OnBrandGoldLight,
    primaryContainer = LightSecondaryContainer,
    onPrimaryContainer = OnLightSecondaryContainer,
    secondary = BrandGoldLight,
    onSecondary = OnBrandGoldLight,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = OnLightSecondaryContainer,
    tertiary = WarningAmberLight,
    onTertiary = Color.White,
    tertiaryContainer = WarningAmberLightContainer,
    onTertiaryContainer = WarningAmberLight,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightBackground,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerLowest = LightCardBackground,
    surfaceContainerLow = LightCardBackground,
    surfaceContainer = LightCardBackground,
    surfaceContainerHigh = LightSurfaceElevated,
    surfaceContainerHighest = LightSurfaceVariant,
    outline = LightOutline,
    outlineVariant = LightCardBorder,
    error = StatusDangerLight,
    onError = Color.White,
    errorContainer = StatusDangerLightContainer,
    onErrorContainer = StatusDangerLight,
)

val InvestLifeShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/**
 * 規範化的頁面留白與元件間距系統
 * - 卡片圓角 16dp、內部元件間距 12dp、頁面左右邊距 16dp
 */
@Immutable
data class InvestLifeSpacing(
    val screenHorizontal: Dp = 16.dp,
    val cardCornerRadius: Dp = 16.dp,
    val cardPadding: Dp = 16.dp,
    val elementSpacing: Dp = 12.dp,
    val compactSpacing: Dp = 8.dp,
    val microSpacing: Dp = 4.dp,
)

val LocalInvestLifeSpacing = staticCompositionLocalOf { InvestLifeSpacing() }

/**
 * 全域隱私模式狀態：true 時金額元件自動遮罩為 "••••••"
 */
val LocalPrivacyMode = compositionLocalOf { false }

/**
 * InvestLife 設計系統統一存取入口
 */
object InvestLifeTheme {
    val colors: FinancialSemanticColors
        @Composable
        @ReadOnlyComposable
        get() = LocalFinancialColors.current

    val financialTypography: FinancialTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalFinancialTypography.current

    val spacing: InvestLifeSpacing
        @Composable
        @ReadOnlyComposable
        get() = LocalInvestLifeSpacing.current

    val isPrivacyMode: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalPrivacyMode.current
}

/**
 * 台股記帳 App 主題容器
 * - 預設啟用針對 AMOLED 調校的黑金私銀深色主題 (#101114 / #18191E / #C8B07D)
 * - 不使用桌布動態配色，確保品牌黑金質感與紅漲綠跌語意色精準穩定
 */
@Composable
fun InvestLifeTheme(
    darkTheme: Boolean = true,
    isPrivacyMode: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val financialColors = if (darkTheme) DarkFinancialColors else LightFinancialColors

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(
        LocalFinancialColors provides financialColors,
        LocalFinancialTypography provides FinancialTypography(),
        LocalInvestLifeSpacing provides InvestLifeSpacing(),
        LocalPrivacyMode provides isPrivacyMode,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = InvestLifeTypography,
            shapes = InvestLifeShapes,
            content = content,
        )
    }
}
