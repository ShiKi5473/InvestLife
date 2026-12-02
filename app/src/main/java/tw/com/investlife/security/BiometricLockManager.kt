package tw.com.investlife.security

import android.content.Intent
import android.provider.Settings
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import tw.com.investlife.R

/**
 * Poco F7 Ultra 螢幕下超音波指紋 + 系統 PIN 驗證整合管理器（fail-closed）
 */
class BiometricLockManager(
    private val activity: FragmentActivity,
) {
    private val allowedAuthenticators: Int =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL

    fun canAuthenticateStatus(): Int =
        BiometricManager.from(activity).canAuthenticate(allowedAuthenticators)

    fun checkAvailability(): LockAvailability =
        BiometricLockPolicy.availabilityFromStatus(canAuthenticateStatus())

    fun canAuthenticate(): Boolean =
        checkAvailability() == LockAvailability.Available

    fun buildEnrollIntent(): Intent = Intent(Settings.ACTION_BIOMETRIC_ENROLL).apply {
        putExtra(Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED, allowedAuthenticators)
    }

    fun authenticate(
        title: String = activity.getString(R.string.biometric_prompt_title),
        subtitle: String = activity.getString(R.string.biometric_prompt_subtitle),
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
        onHint: (String) -> Unit = {},
    ): LockAvailability {
        val availability = checkAvailability()
        if (availability != LockAvailability.Available) {
            return availability
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                onError(errString.toString())
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                // 單次辨識未通過並非終止事件，僅顯示提示讓使用者重試
                onHint(activity.getString(R.string.biometric_prompt_failed_hint))
            }
        }

        val prompt = BiometricPrompt(activity, executor, callback)
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(allowedAuthenticators)
            .build()

        prompt.authenticate(promptInfo)
        return LockAvailability.Available
    }
}
