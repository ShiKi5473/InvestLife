package tw.com.investlife.security

import androidx.biometric.BiometricManager

/**
 * 裝置生物辨識與螢幕鎖定驗證可用狀態。
 */
sealed interface LockAvailability {
    data object Available : LockAvailability
    data object NoCredentialEnrolled : LockAvailability
    data object TemporarilyUnavailable : LockAvailability
    data object Unsupported : LockAvailability
}

/**
 * 主畫面安全鎖閘門顯示狀態（開啟鎖定時絕不 fail-open）。
 */
sealed interface LockGateState {
    data object Unlocked : LockGateState
    data object ReadyToAuthenticate : LockGateState
    data object NeedsEnrollment : LockGateState
    data object TemporarilyUnavailable : LockGateState
    data object Unsupported : LockGateState

    val isLocked: Boolean
        get() = this != Unlocked
}

/**
 * 生物辨識鎖定狀態判定純函式（供 MainActivity、SettingsScreen 與單元測試共用）。
 */
object BiometricLockPolicy {

    fun availabilityFromStatus(canAuthenticateStatus: Int): LockAvailability = when (canAuthenticateStatus) {
        BiometricManager.BIOMETRIC_SUCCESS -> LockAvailability.Available
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> LockAvailability.NoCredentialEnrolled
        BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
        BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED -> LockAvailability.Unsupported
        BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE,
        BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED,
        BiometricManager.BIOMETRIC_STATUS_UNKNOWN -> LockAvailability.TemporarilyUnavailable
        else -> LockAvailability.TemporarilyUnavailable
    }

    /** App 離開前景滿 [timeoutMillis] 後回來需重新驗證 */
    fun hasBackgroundTimeoutElapsed(
        backgroundedAtElapsedMillis: Long?,
        nowElapsedMillis: Long,
        timeoutMillis: Long,
    ): Boolean = backgroundedAtElapsedMillis != null &&
        nowElapsedMillis - backgroundedAtElapsedMillis >= timeoutMillis

    fun resolveGateState(
        biometricLockEnabled: Boolean,
        canAuthenticateStatus: Int,
    ): LockGateState {
        if (!biometricLockEnabled) return LockGateState.Unlocked
        return when (availabilityFromStatus(canAuthenticateStatus)) {
            LockAvailability.Available -> LockGateState.ReadyToAuthenticate
            LockAvailability.NoCredentialEnrolled -> LockGateState.NeedsEnrollment
            LockAvailability.TemporarilyUnavailable -> LockGateState.TemporarilyUnavailable
            LockAvailability.Unsupported -> LockGateState.Unsupported
        }
    }
}
