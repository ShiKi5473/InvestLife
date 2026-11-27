package tw.com.investlife

import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import tw.com.investlife.domain.model.ThemeMode
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.security.BiometricLockManager
import tw.com.investlife.ui.components.BrandLogoBadge
import tw.com.investlife.ui.main.MainAppShell
import tw.com.investlife.ui.main.MainViewModel
import tw.com.investlife.ui.theme.InvestLifeTheme
import javax.inject.Inject

/**
 * 單一 Activity 進入點（Poco F7 Ultra / Android 16 / API 36）：
 * - Edge-to-Edge 全螢幕顯示
 * - 背景多工毛玻璃與品牌隱私遮罩（避免系統預設全黑畫面）
 * - 生物辨識與系統 PIN 鎖定（背景超過 30 秒自動上鎖）
 * - 螢幕恆亮旗標控制 (FLAG_KEEP_SCREEN_ON)
 */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject
    lateinit var userPreferencesRepository: UserPreferencesRepository

    private lateinit var biometricLockManager: BiometricLockManager

    private var isLocked by mutableStateOf(false)
    private var lockError by mutableStateOf<String?>(null)
    private var isInRecentsOrPaused by mutableStateOf(false)
    private var backgroundedAtElapsedMillis: Long? = null
    private var hasPerformedInitialAuth = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setRecentsScreenshotEnabled(true)

        val initialPrefs = runBlocking { userPreferencesRepository.preferencesFlow.first() }

        biometricLockManager = BiometricLockManager(this)
        if (savedInstanceState == null &&
            initialPrefs.biometricLockEnabled &&
            biometricLockManager.canAuthenticate()
        ) {
            isLocked = true
            hasPerformedInitialAuth = true
            requestUnlock()
        }

        setContent {
            val viewModel: MainViewModel = hiltViewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle(
                minActiveState = Lifecycle.State.CREATED,
            )

            LaunchedEffect(uiState.keepScreenOn) {
                if (uiState.keepScreenOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            InvestLifeTheme(
                darkTheme = uiState.themeMode == ThemeMode.DARK,
                isPrivacyMode = uiState.isPrivacyMode,
            ) {
                if (isLocked) {
                    BiometricGateOverlay(
                        errorMessage = lockError,
                        onUnlockClick = { requestUnlock() },
                    )
                } else {
                    val showRecentsCover = isInRecentsOrPaused && uiState.preventRecentsScreenshot
                    Box(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .blur(if (showRecentsCover) 24.dp else 0.dp),
                        ) {
                            MainAppShell()
                        }
                        if (showRecentsCover) {
                            RecentsPrivacyOverlay(
                                isDark = uiState.themeMode == ThemeMode.DARK,
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isInRecentsOrPaused = false
    }

    override fun onPause() {
        super.onPause()
        if (!isChangingConfigurations) {
            isInRecentsOrPaused = true
            window.decorView.postInvalidateOnAnimation()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            backgroundedAtElapsedMillis = SystemClock.elapsedRealtime()
        }
    }

    override fun onStart() {
        super.onStart()
        val backgroundAt = backgroundedAtElapsedMillis ?: return
        backgroundedAtElapsedMillis = null

        val elapsed = SystemClock.elapsedRealtime() - backgroundAt
        val prefs = runBlocking { userPreferencesRepository.preferencesFlow.first() }
        if (prefs.biometricLockEnabled &&
            elapsed >= BACKGROUND_RELOCK_TIMEOUT_MS &&
            biometricLockManager.canAuthenticate()
        ) {
            isLocked = true
            lockError = null
            requestUnlock()
        } else if (!hasPerformedInitialAuth &&
            prefs.biometricLockEnabled &&
            isLocked &&
            biometricLockManager.canAuthenticate()
        ) {
            hasPerformedInitialAuth = true
            requestUnlock()
        }
    }

    private fun requestUnlock() {
        biometricLockManager.authenticate(
            onSuccess = {
                isLocked = false
                lockError = null
            },
            onError = { message ->
                lockError = message
            },
        )
    }

    companion object {
        private const val BACKGROUND_RELOCK_TIMEOUT_MS = 30_000L
    }
}

@Composable
private fun BiometricGateOverlay(
    errorMessage: String?,
    onUnlockClick: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            BrandLogoBadge(
                size = 84.dp,
                contentDescription = "InvestLife 品牌標誌",
            )
            Icon(
                imageVector = Icons.Rounded.Fingerprint,
                contentDescription = "生物辨識鎖定",
                tint = colors.brandAccent,
                modifier = Modifier.size(40.dp),
            )
            Text(
                text = "InvestLife 已鎖定",
                style = MaterialTheme.typography.headlineSmall,
                color = colors.textPrimary,
            )
            Text(
                text = errorMessage ?: "為保護資產隱私，請透過指紋或裝置密碼解鎖",
                style = MaterialTheme.typography.bodyMedium,
                color = if (errorMessage != null) colors.profit else colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            Button(
                onClick = onUnlockClick,
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("立即驗證解鎖")
            }
        }
    }
}

@Composable
private fun RecentsPrivacyOverlay(
    isDark: Boolean,
) {
    val colors = InvestLifeTheme.colors
    val scrimBrush = if (isDark) {
        Brush.verticalGradient(
            listOf(
                Color(0xFF2B2720).copy(alpha = 0.78f),
                Color(0xFF1B1F27).copy(alpha = 0.84f),
            ),
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color(0xFFFBF9F4).copy(alpha = 0.78f),
                Color(0xFFEDE8DC).copy(alpha = 0.84f),
            ),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(scrimBrush)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = colors.surfaceElevated.copy(alpha = 0.94f),
            border = BorderStroke(1.dp, colors.heroBorder),
            tonalElevation = 6.dp,
            shadowElevation = 12.dp,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BrandLogoBadge(
                    size = 72.dp,
                    contentDescription = "InvestLife 品牌標誌",
                )
                Text(
                    text = "InvestLife",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = colors.brandAccent,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "多工預覽已隱藏 · 資產隱私保護中",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}
