package tw.com.investlife

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.rememberLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import tw.com.investlife.domain.model.ThemeMode
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.security.BiometricLockManager
import tw.com.investlife.security.BiometricLockPolicy
import tw.com.investlife.security.LockAvailability
import tw.com.investlife.security.LockGateState
import tw.com.investlife.security.SecondaryWindowHider
import tw.com.investlife.ui.components.BrandLogoBadge
import tw.com.investlife.ui.main.MainAppShell
import tw.com.investlife.ui.main.MainViewModel
import tw.com.investlife.ui.theme.InvestLifeTheme
import javax.inject.Inject

/**
 * 單一 Activity 進入點（Poco F7 Ultra / Android 16 / API 36）：
 * - Edge-to-Edge 全螢幕顯示
 * - 背景毛玻璃與品牌隱私遮罩，並禁止系統保存畫面快照（多工縮圖改為純色）
 * - 生物辨識與系統 PIN 鎖定（背景超過 30 秒自動上鎖）
 * - 螢幕恆亮旗標控制 (FLAG_KEEP_SCREEN_ON)
 */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject
    lateinit var userPreferencesRepository: UserPreferencesRepository

    private lateinit var biometricLockManager: BiometricLockManager
    private val secondaryWindowHider = SecondaryWindowHider()

    private var isLocked by mutableStateOf(true)

    /** 本次 Activity 是否曾解鎖。解鎖過才建立主畫面，之後重新上鎖只遮蔽、不移除，以保留填寫中的內容 */
    private var hasUnlockedOnce by mutableStateOf(false)
    private var isBiometricLockEnabled = false
    private var isAuthStateResolved by mutableStateOf(false)
    private var lockGateState by mutableStateOf<LockGateState>(LockGateState.ReadyToAuthenticate)
    private var lockError by mutableStateOf<String?>(null)
    private var isInRecentsOrPaused by mutableStateOf(false)
    private var backgroundedAtElapsedMillis: Long? = null
    private var hasPerformedInitialAuth = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 系統會在毛玻璃遮罩畫出前就保存畫面快照，並用於多工縮圖與返回時的啟動畫面；讀到設定前先不保存
        setRecentsScreenshotEnabled(false)

        biometricLockManager = BiometricLockManager(this)
        if (savedInstanceState != null) {
            isLocked = savedInstanceState.getBoolean(KEY_IS_LOCKED, true)
            val savedBackgroundAt = savedInstanceState.getLong(KEY_BACKGROUNDED_AT_ELAPSED, -1L)
            backgroundedAtElapsedMillis = if (savedBackgroundAt >= 0L) savedBackgroundAt else null
            hasPerformedInitialAuth = savedInstanceState.getBoolean(KEY_HAS_PERFORMED_INITIAL_AUTH, false)
        }

        lifecycleScope.launch {
            userPreferencesRepository.preferencesFlow.collect {
                isBiometricLockEnabled = it.biometricLockEnabled
                setRecentsScreenshotEnabled(!it.preventRecentsScreenshot)
            }
        }

        // fail-closed：於非同步讀取偏好設定完成前維持鎖定狀態，避免啟動或重建時閃現帳務內容
        lifecycleScope.launch {
            val prefs = userPreferencesRepository.preferencesFlow.first()
            val resolvedGate = BiometricLockPolicy.resolveGateState(
                biometricLockEnabled = prefs.biometricLockEnabled,
                canAuthenticateStatus = biometricLockManager.canAuthenticateStatus(),
            )
            lockGateState = resolvedGate
            when (resolvedGate) {
                LockGateState.Unlocked -> {
                    markUnlocked()
                    hasPerformedInitialAuth = true
                    isAuthStateResolved = true
                }
                LockGateState.ReadyToAuthenticate -> {
                    if (savedInstanceState == null || isLocked) {
                        markLocked()
                        hasPerformedInitialAuth = true
                        isAuthStateResolved = true
                        requestUnlock()
                    } else {
                        markUnlocked()
                        isAuthStateResolved = true
                    }
                }
                LockGateState.NeedsEnrollment,
                LockGateState.TemporarilyUnavailable,
                LockGateState.Unsupported -> {
                    markLocked(gateErrorMessage(resolvedGate))
                    hasPerformedInitialAuth = true
                    isAuthStateResolved = true
                }
            }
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

            val isDarkTheme = when (uiState.themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }

            InvestLifeTheme(
                darkTheme = isDarkTheme,
                isPrivacyMode = uiState.isPrivacyMode,
            ) {
                val isGateVisible = !isAuthStateResolved || isLocked
                if (hasUnlockedOnce) {
                    // 上鎖期間主畫面停在 CREATED：停止收集資料、自動刷新與返回鍵處理
                    val shellLifecycleOwner = rememberLifecycleOwner(
                        maxLifecycle = if (isGateVisible) Lifecycle.State.CREATED else Lifecycle.State.RESUMED,
                    )
                    CompositionLocalProvider(LocalLifecycleOwner provides shellLifecycleOwner) {
                        LaunchedEffect(shellLifecycleOwner, uiState.autoRefreshQuotesEnabled) {
                            if (!uiState.autoRefreshQuotesEnabled) return@LaunchedEffect
                            shellLifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                                viewModel.refreshQuotesSmartly()
                                while (isActive) {
                                    delay(60_000L)
                                    viewModel.refreshQuotesSmartly()
                                }
                            }
                        }
                        val showRecentsCover = isInRecentsOrPaused && uiState.preventRecentsScreenshot
                        Box(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .blur(if (showRecentsCover) 24.dp else 0.dp)
                                    .placedWhen(!isGateVisible),
                            ) {
                                MainAppShell()
                            }
                            if (showRecentsCover) {
                                RecentsPrivacyOverlay(
                                    isDark = isDarkTheme,
                                )
                            }
                        }
                    }
                }
                if (isGateVisible) {
                    val focusManager = LocalFocusManager.current
                    LaunchedEffect(Unit) {
                        // 主畫面的輸入框若保有焦點，鍵盤輸入仍會寫入
                        focusManager.clearFocus(force = true)
                    }
                    // 上鎖後主畫面仍可能開出新的對話框（例如選完備份檔返回後的還原確認），一出現就隱藏
                    // 解鎖與移除此區塊之間仍可能執行到這裡，須再確認 isLocked，否則剛恢復的視窗會一直隱藏
                    SideEffect { if (isLocked) secondaryWindowHider.hide() }
                    LaunchedEffect(Unit) {
                        repeatOnLifecycle(Lifecycle.State.STARTED) {
                            while (isActive) {
                                delay(LOCKED_WINDOW_CHECK_INTERVAL_MS)
                                if (isLocked) secondaryWindowHider.hide()
                            }
                        }
                    }
                    BackHandler { moveTaskToBack(true) }
                    BiometricGateOverlay(
                        gateState = lockGateState,
                        errorMessage = lockError,
                        onUnlockClick = { if (isAuthStateResolved) recheckAndUnlock() },
                        onOpenEnrollClick = { openBiometricEnrollment() },
                    )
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

    override fun onDestroy() {
        // 同一程序可能還有另一個 MainActivity，不能讓它的視窗一直隱藏
        secondaryWindowHider.restore()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_IS_LOCKED, isLocked)
        outState.putLong(KEY_BACKGROUNDED_AT_ELAPSED, backgroundedAtElapsedMillis ?: -1L)
        outState.putBoolean(KEY_HAS_PERFORMED_INITIAL_AUTH, hasPerformedInitialAuth)
    }

    override fun onStart() {
        super.onStart()
        val timedOut = BiometricLockPolicy.hasBackgroundTimeoutElapsed(
            backgroundedAtElapsedMillis = backgroundedAtElapsedMillis,
            nowElapsedMillis = SystemClock.elapsedRealtime(),
            timeoutMillis = BACKGROUND_RELOCK_TIMEOUT_MS,
        )
        backgroundedAtElapsedMillis = null
        // 必須在第一個畫面繪出前上鎖；等下方非同步讀完設定才上鎖會先閃過帳務內容。設定尚未讀到時視為需上鎖
        if (timedOut && (isBiometricLockEnabled || !isAuthStateResolved)) {
            markLocked()
        }

        lifecycleScope.launch {
            val prefs = userPreferencesRepository.preferencesFlow.first()
            val resolvedGate = BiometricLockPolicy.resolveGateState(
                biometricLockEnabled = prefs.biometricLockEnabled,
                canAuthenticateStatus = biometricLockManager.canAuthenticateStatus(),
            )
            lockGateState = resolvedGate
            when (resolvedGate) {
                LockGateState.Unlocked -> {
                    markUnlocked()
                    isAuthStateResolved = true
                }
                LockGateState.ReadyToAuthenticate -> {
                    isAuthStateResolved = true
                    if (timedOut || isLocked) {
                        markLocked()
                        requestUnlock()
                    }
                }
                LockGateState.NeedsEnrollment,
                LockGateState.TemporarilyUnavailable,
                LockGateState.Unsupported -> {
                    markLocked(gateErrorMessage(resolvedGate))
                    isAuthStateResolved = true
                }
            }
        }
    }

    private fun markLocked(error: String? = null) {
        isLocked = true
        lockError = error
        secondaryWindowHider.hide()
    }

    private fun markUnlocked() {
        isLocked = false
        lockError = null
        hasUnlockedOnce = true
        secondaryWindowHider.restore()
    }

    private fun recheckAndUnlock() {
        lifecycleScope.launch {
            val prefs = userPreferencesRepository.preferencesFlow.first()
            val resolvedGate = BiometricLockPolicy.resolveGateState(
                biometricLockEnabled = prefs.biometricLockEnabled,
                canAuthenticateStatus = biometricLockManager.canAuthenticateStatus(),
            )
            lockGateState = resolvedGate
            when (resolvedGate) {
                LockGateState.Unlocked -> markUnlocked()
                LockGateState.ReadyToAuthenticate -> {
                    lockError = null
                    requestUnlock()
                }
                LockGateState.NeedsEnrollment,
                LockGateState.TemporarilyUnavailable,
                LockGateState.Unsupported -> {
                    markLocked(gateErrorMessage(resolvedGate))
                }
            }
        }
    }

    private fun openBiometricEnrollment() {
        val enrollIntent = biometricLockManager.buildEnrollIntent()
        val fallbackIntent = Intent(Settings.ACTION_SECURITY_SETTINGS)
        runCatching {
            startActivity(enrollIntent)
        }.onFailure {
            runCatching { startActivity(fallbackIntent) }
        }
    }

    private fun gateErrorMessage(gateState: LockGateState): String? = when (gateState) {
        LockGateState.NeedsEnrollment -> getString(R.string.biometric_error_none_enrolled)
        LockGateState.TemporarilyUnavailable -> getString(R.string.biometric_error_temporarily_unavailable)
        LockGateState.Unsupported -> getString(R.string.biometric_error_unsupported)
        LockGateState.Unlocked, LockGateState.ReadyToAuthenticate -> null
    }

    private fun requestUnlock() {
        val availability = biometricLockManager.authenticate(
            onSuccess = { markUnlocked() },
            onError = { message ->
                lockError = message
            },
            onHint = { message ->
                lockError = message
            },
        )
        if (availability != LockAvailability.Available) {
            val fallbackGate = BiometricLockPolicy.resolveGateState(
                biometricLockEnabled = true,
                canAuthenticateStatus = biometricLockManager.canAuthenticateStatus(),
            )
            lockGateState = fallbackGate
            markLocked(gateErrorMessage(fallbackGate))
        }
    }

    companion object {
        private const val BACKGROUND_RELOCK_TIMEOUT_MS = 30_000L
        private const val LOCKED_WINDOW_CHECK_INTERVAL_MS = 100L
        private const val KEY_IS_LOCKED = "key_is_locked"
        private const val KEY_BACKGROUNDED_AT_ELAPSED = "key_backgrounded_at_elapsed"
        private const val KEY_HAS_PERFORMED_INITIAL_AUTH = "key_has_performed_initial_auth"
    }
}

/** 不放置時不會繪製、不接收觸控也不提供無障礙內容，但仍保留在 composition 內 */
private fun Modifier.placedWhen(isPlaced: Boolean): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) {
        if (isPlaced) placeable.place(0, 0)
    }
}

@Composable
private fun BiometricGateOverlay(
    gateState: LockGateState,
    errorMessage: String?,
    onUnlockClick: () -> Unit,
    onOpenEnrollClick: () -> Unit,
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
                contentDescription = stringResource(R.string.main_brand_logo_desc),
            )
            Icon(
                imageVector = Icons.Rounded.Fingerprint,
                contentDescription = stringResource(R.string.main_biometric_icon_desc),
                tint = colors.brandAccent,
                modifier = Modifier.size(40.dp),
            )
            Text(
                text = stringResource(R.string.main_locked_title),
                style = MaterialTheme.typography.headlineSmall,
                color = colors.textPrimary,
            )
            Text(
                text = errorMessage ?: stringResource(R.string.main_locked_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = if (errorMessage != null) colors.profit else colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            when (gateState) {
                LockGateState.NeedsEnrollment -> {
                    Button(
                        onClick = onOpenEnrollClick,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(stringResource(R.string.biometric_action_enroll))
                    }
                    OutlinedButton(
                        onClick = onUnlockClick,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(stringResource(R.string.biometric_action_retry))
                    }
                }
                LockGateState.TemporarilyUnavailable,
                LockGateState.Unsupported -> {
                    Button(
                        onClick = onUnlockClick,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(stringResource(R.string.biometric_action_retry))
                    }
                }
                LockGateState.ReadyToAuthenticate,
                LockGateState.Unlocked -> {
                    Button(
                        onClick = onUnlockClick,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(stringResource(R.string.main_unlock_button))
                    }
                }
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
                    contentDescription = stringResource(R.string.main_brand_logo_desc),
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
                        text = stringResource(R.string.main_recents_hidden_label),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}
