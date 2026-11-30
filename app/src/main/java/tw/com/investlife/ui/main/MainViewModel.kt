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
import javax.inject.Inject

@Immutable
data class MainUiState(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val isPrivacyMode: Boolean = false,
    val preventRecentsScreenshot: Boolean = true,
    val keepScreenOn: Boolean = false,
    val biometricLockEnabled: Boolean = false,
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
