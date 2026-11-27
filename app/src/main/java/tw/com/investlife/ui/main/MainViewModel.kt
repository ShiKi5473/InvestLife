package tw.com.investlife.ui.main

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tw.com.investlife.domain.model.ThemeMode
import tw.com.investlife.domain.repository.UserPreferencesRepository
import java.math.BigDecimal
import javax.inject.Inject

@Immutable
data class PreviewHoldingRow(
    val symbol: String,
    val name: String,
    val shares: BigDecimal,
    val marketValue: BigDecimal,
    val unrealizedPnl: BigDecimal,
    val returnRatePercent: BigDecimal,
    val isOddLotWarning: Boolean = false,
)

@Immutable
data class MainUiState(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val isPrivacyMode: Boolean = false,
    val preventRecentsScreenshot: Boolean = true,
    val keepScreenOn: Boolean = false,
    val biometricLockEnabled: Boolean = false,
    val totalAssetValue: BigDecimal = BigDecimal("1842650"),
    val totalUnrealizedPnl: BigDecimal = BigDecimal("196420"),
    val totalReturnRatePercent: BigDecimal = BigDecimal("11.93"),
    val todayPnl: BigDecimal = BigDecimal("18450"),
    val todayReturnRatePercent: BigDecimal = BigDecimal("1.01"),
    val holdings: List<PreviewHoldingRow> = defaultPreviewHoldings(),
)

private fun defaultPreviewHoldings(): List<PreviewHoldingRow> = listOf(
    PreviewHoldingRow(
        symbol = "2330",
        name = "台積電",
        shares = BigDecimal("1000"),
        marketValue = BigDecimal("1055000"),
        unrealizedPnl = BigDecimal("162000"),
        returnRatePercent = BigDecimal("18.14"),
    ),
    PreviewHoldingRow(
        symbol = "0050",
        name = "元大台灣50",
        shares = BigDecimal("3000"),
        marketValue = BigDecimal("594000"),
        unrealizedPnl = BigDecimal("43200"),
        returnRatePercent = BigDecimal("7.84"),
    ),
    PreviewHoldingRow(
        symbol = "2454",
        name = "聯發科",
        shares = BigDecimal("150"),
        marketValue = BigDecimal("193650"),
        unrealizedPnl = BigDecimal("-8780"),
        returnRatePercent = BigDecimal("-4.34"),
        isOddLotWarning = true,
    ),
)

@HiltViewModel
class MainViewModel @Inject constructor(
    private val userPreferencesRepository: UserPreferencesRepository,
) : ViewModel() {

    val uiState: StateFlow<MainUiState> = userPreferencesRepository.preferencesFlow
        .map { prefs ->
            MainUiState(
                themeMode = prefs.themeMode,
                isPrivacyMode = prefs.privacyMaskEnabled,
                preventRecentsScreenshot = prefs.preventRecentsScreenshot,
                keepScreenOn = prefs.keepScreenOn,
                biometricLockEnabled = prefs.biometricLockEnabled,
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = MainUiState(),
        )

    fun toggleThemeMode() {
        viewModelScope.launch {
            userPreferencesRepository.toggleThemeMode()
        }
    }

    fun togglePrivacyMode() {
        viewModelScope.launch {
            userPreferencesRepository.togglePrivacyMask()
        }
    }
}
