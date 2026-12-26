package tw.com.investlife.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// =============================================================================
// 黑金私銀深色主題色票（預設，取樣自品牌 Logo 霧面黑曜灰與溫潤象牙白，針對 AMOLED 避免純黑拖影）
// =============================================================================
val DarkBackground = Color(0xFF101114)
val DarkCardBackground = Color(0xFF18191E)
val DarkCardHeroTop = Color(0xFF23201B)
val DarkSurfaceElevated = Color(0xFF202227)
val DarkSurfaceVariant = Color(0xFF2A2B31)
val DarkOutline = Color(0xFF3E3A32)
val DarkCardBorder = Color(0xFF2B2924)
val DarkHeroBorder = Color(0x52C8B07D)

val DarkTextPrimary = Color(0xFFF5EFE6)
val DarkTextSecondary = Color(0xFFA8A196)
val DarkTextMuted = Color(0xFF9A9488)

// =============================================================================
// 溫潤象牙白與古銅金淺色主題色票（對應品牌 Logo 左側礦物白柱體質感）
// =============================================================================
val LightBackground = Color(0xFFF6F2EA)
val LightCardBackground = Color(0xFFFFFDF9)
val LightCardHeroTop = Color(0xFFF9F3E6)
val LightSurfaceElevated = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFECE6DA)
val LightOutline = Color(0xFFD2C8B8)
val LightCardBorder = Color(0xFFE4DDD0)
val LightHeroBorder = Color(0x4D8C6F39)

val LightTextPrimary = Color(0xFF191816)
val LightTextSecondary = Color(0xFF615B51)
val LightTextMuted = Color(0xFF6D665B)

// =============================================================================
// 品牌強調色（香檳刷金 Champagne Brass & 古銅金 Antique Brass）& 警告色
// =============================================================================
val BrandGoldDark = Color(0xFFC8B07D)
val BrandGoldHighlight = Color(0xFFE5D3AA)
val BrandGoldDarkContainer = BrandGoldDark.copy(alpha = 0.15f)
val OnBrandGoldDark = Color(0xFF17140E)
val DarkSecondaryContainer = Color(0xFF332D22)
val OnDarkSecondaryContainer = Color(0xFFEAD9B5)

val BrandGoldLight = Color(0xFF8C6F39)
val BrandGoldLightContainer = BrandGoldLight.copy(alpha = 0.12f)
val OnBrandGoldLight = Color(0xFFFFFFFF)
val LightSecondaryContainer = Color(0xFFF0E6D2)
val OnLightSecondaryContainer = Color(0xFF3B2E14)

// 相容別名
val BrandBlue = BrandGoldDark
val BrandBlueContainer = BrandGoldDarkContainer
val OnBrandBlue = OnBrandGoldDark

val WarningAmberDark = Color(0xFFE59934)
val WarningAmberDarkContainer = WarningAmberDark.copy(alpha = 0.14f)
val WarningAmberLight = Color(0xFFC27112)
val WarningAmberLightContainer = WarningAmberLight.copy(alpha = 0.12f)

// =============================================================================
// 台股語意色（紅漲綠跌，調校以融入黑曜灰與香檳金視覺階層）
// =============================================================================
val StockUpDark = Color(0xFFF05A5A)
val StockUpDarkContainer = StockUpDark.copy(alpha = 0.13f)
val StockUpLight = Color(0xFFC62828)
val StockUpLightContainer = StockUpLight.copy(alpha = 0.12f)

val StockDownDark = Color(0xFF18B87A)
val StockDownDarkContainer = StockDownDark.copy(alpha = 0.13f)
val StockDownLight = Color(0xFF1E7E4E)
val StockDownLightContainer = StockDownLight.copy(alpha = 0.12f)

val StockFlatDark = Color(0xFF9E9689)
val StockFlatDarkContainer = StockFlatDark.copy(alpha = 0.12f)
val StockFlatLight = Color(0xFF756E63)
val StockFlatLightContainer = StockFlatLight.copy(alpha = 0.12f)

// =============================================================================
// 系統狀態與危險操作語意色（與台股紅漲綠跌分離，避免「綠＝斷頭／危險＝獲利」混淆）
// =============================================================================
val StatusDangerDark = Color(0xFFE5484D)
val OnStatusDangerDark = Color(0xFF1C0406)
val StatusDangerDarkContainer = StatusDangerDark.copy(alpha = 0.14f)
val StatusDangerLight = Color(0xFFB3261E)
val StatusDangerLightContainer = StatusDangerLight.copy(alpha = 0.12f)

val StatusSafeDark = Color(0xFF2ECC8B)
val StatusSafeDarkContainer = StatusSafeDark.copy(alpha = 0.14f)
val StatusSafeLight = Color(0xFF1B7F4E)
val StatusSafeLightContainer = StatusSafeLight.copy(alpha = 0.12f)

// =============================================================================
// 圖表專用色票（與台股紅漲綠跌分離，兼顧深淺主題對比度與色覺友善）
// =============================================================================
val ChartNeutralDark = Color(0xFF9EB0C2)
val ChartNeutralLight = Color(0xFF5A6B7C)

// 相鄰色在紅綠色覺異常下仍可分辨（OKLab ΔE ≥ 12），改動順序或色碼時需重新驗證
val DarkChartPalette = listOf(
    Color(0xFFC4912A), // 金
    Color(0xFFE24D8B), // 桃紅
    Color(0xFF338CED), // 藍
    Color(0xFF00A888), // 青綠
    Color(0xFF9887EF), // 紫
    Color(0xFFE76624), // 橘
    Color(0xFF8E9AAF), // 冷灰藍（其他）
)

val LightChartPalette = listOf(
    Color(0xFFA67C00), // 金
    Color(0xFFD6408A), // 桃紅
    Color(0xFF257DE0), // 藍
    Color(0xFF00876C), // 青綠
    Color(0xFF6A4CE2), // 紫
    Color(0xFFD9541E), // 橘
    Color(0xFF64748B), // 岩板灰（其他）
)

/**
 * 金融語意色系統（透過 CompositionLocal 提供，確保深淺主題、黑金品牌識別與台股紅漲綠跌一致）
 */
@Immutable
data class FinancialSemanticColors(
    val isDark: Boolean,
    val background: Color,
    val cardBackground: Color,
    val cardHeroTop: Color,
    val surfaceElevated: Color,
    val cardBorder: Color,
    val heroBorder: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val profit: Color,
    val profitContainer: Color,
    val loss: Color,
    val lossContainer: Color,
    val flat: Color,
    val flatContainer: Color,
    val brandAccent: Color,
    val brandHighlight: Color,
    val brandAccentContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val danger: Color,
    val dangerContainer: Color,
    val safe: Color,
    val safeContainer: Color,
    val chartNeutral: Color,
    val chartPalette: List<Color>,
)

val DarkFinancialColors = FinancialSemanticColors(
    isDark = true,
    background = DarkBackground,
    cardBackground = DarkCardBackground,
    cardHeroTop = DarkCardHeroTop,
    surfaceElevated = DarkSurfaceElevated,
    cardBorder = DarkCardBorder,
    heroBorder = DarkHeroBorder,
    textPrimary = DarkTextPrimary,
    textSecondary = DarkTextSecondary,
    textMuted = DarkTextMuted,
    profit = StockUpDark,
    profitContainer = StockUpDarkContainer,
    loss = StockDownDark,
    lossContainer = StockDownDarkContainer,
    flat = StockFlatDark,
    flatContainer = StockFlatDarkContainer,
    brandAccent = BrandGoldDark,
    brandHighlight = BrandGoldHighlight,
    brandAccentContainer = BrandGoldDarkContainer,
    warning = WarningAmberDark,
    warningContainer = WarningAmberDarkContainer,
    danger = StatusDangerDark,
    dangerContainer = StatusDangerDarkContainer,
    safe = StatusSafeDark,
    safeContainer = StatusSafeDarkContainer,
    chartNeutral = ChartNeutralDark,
    chartPalette = DarkChartPalette,
)

val LightFinancialColors = FinancialSemanticColors(
    isDark = false,
    background = LightBackground,
    cardBackground = LightCardBackground,
    cardHeroTop = LightCardHeroTop,
    surfaceElevated = LightSurfaceElevated,
    cardBorder = LightCardBorder,
    heroBorder = LightHeroBorder,
    textPrimary = LightTextPrimary,
    textSecondary = LightTextSecondary,
    textMuted = LightTextMuted,
    profit = StockUpLight,
    profitContainer = StockUpLightContainer,
    loss = StockDownLight,
    lossContainer = StockDownLightContainer,
    flat = StockFlatLight,
    flatContainer = StockFlatLightContainer,
    brandAccent = BrandGoldLight,
    brandHighlight = BrandGoldDark,
    brandAccentContainer = BrandGoldLightContainer,
    warning = WarningAmberLight,
    warningContainer = WarningAmberLightContainer,
    danger = StatusDangerLight,
    dangerContainer = StatusDangerLightContainer,
    safe = StatusSafeLight,
    safeContainer = StatusSafeLightContainer,
    chartNeutral = ChartNeutralLight,
    chartPalette = LightChartPalette,
)

val LocalFinancialColors = staticCompositionLocalOf { DarkFinancialColors }
