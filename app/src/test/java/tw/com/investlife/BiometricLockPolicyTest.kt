package tw.com.investlife

import androidx.biometric.BiometricManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.security.BiometricLockPolicy
import tw.com.investlife.security.LockAvailability
import tw.com.investlife.security.LockGateState

class BiometricLockPolicyTest {

    @Test
    fun hasBackgroundTimeoutElapsed_relocksOnlyAfterTimeoutInBackground() {
        fun elapsed(backgroundedAt: Long?, now: Long) = BiometricLockPolicy.hasBackgroundTimeoutElapsed(
            backgroundedAtElapsedMillis = backgroundedAt,
            nowElapsedMillis = now,
            timeoutMillis = 30_000L,
        )
        assertFalse(elapsed(backgroundedAt = null, now = 100_000L))
        assertFalse(elapsed(backgroundedAt = 100_000L, now = 129_999L))
        assertTrue(elapsed(backgroundedAt = 100_000L, now = 130_000L))
    }

    @Test
    fun availabilityFromStatus_mapsEveryBiometricErrorCode() {
        assertEquals(
            LockAvailability.Available,
            BiometricLockPolicy.availabilityFromStatus(BiometricManager.BIOMETRIC_SUCCESS),
        )
        assertEquals(
            LockAvailability.NoCredentialEnrolled,
            BiometricLockPolicy.availabilityFromStatus(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED),
        )
        assertEquals(
            LockAvailability.Unsupported,
            BiometricLockPolicy.availabilityFromStatus(BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE),
        )
        assertEquals(
            LockAvailability.Unsupported,
            BiometricLockPolicy.availabilityFromStatus(BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED),
        )
        assertEquals(
            LockAvailability.TemporarilyUnavailable,
            BiometricLockPolicy.availabilityFromStatus(BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE),
        )
        assertEquals(
            LockAvailability.TemporarilyUnavailable,
            BiometricLockPolicy.availabilityFromStatus(BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED),
        )
        assertEquals(
            LockAvailability.TemporarilyUnavailable,
            BiometricLockPolicy.availabilityFromStatus(BiometricManager.BIOMETRIC_STATUS_UNKNOWN),
        )
        assertEquals(
            LockAvailability.TemporarilyUnavailable,
            BiometricLockPolicy.availabilityFromStatus(9999),
        )
    }

    @Test
    fun resolveGateState_neverFailsOpenWhenLockEnabled() {
        val allCodes = listOf(
            BiometricManager.BIOMETRIC_SUCCESS,
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE,
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED,
            BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED,
            BiometricManager.BIOMETRIC_STATUS_UNKNOWN,
            -999,
        )

        for (code in allCodes) {
            val disabledState = BiometricLockPolicy.resolveGateState(biometricLockEnabled = false, canAuthenticateStatus = code)
            assertEquals(LockGateState.Unlocked, disabledState)
            assertFalse(disabledState.isLocked)

            val enabledState = BiometricLockPolicy.resolveGateState(biometricLockEnabled = true, canAuthenticateStatus = code)
            assertTrue("code=$code must remain locked when enabled", enabledState.isLocked)
        }

        assertEquals(
            LockGateState.ReadyToAuthenticate,
            BiometricLockPolicy.resolveGateState(true, BiometricManager.BIOMETRIC_SUCCESS),
        )
        assertEquals(
            LockGateState.NeedsEnrollment,
            BiometricLockPolicy.resolveGateState(true, BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED),
        )
        assertEquals(
            LockGateState.Unsupported,
            BiometricLockPolicy.resolveGateState(true, BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE),
        )
        assertEquals(
            LockGateState.Unsupported,
            BiometricLockPolicy.resolveGateState(true, BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED),
        )
        assertEquals(
            LockGateState.TemporarilyUnavailable,
            BiometricLockPolicy.resolveGateState(true, BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE),
        )
        assertEquals(
            LockGateState.TemporarilyUnavailable,
            BiometricLockPolicy.resolveGateState(true, BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED),
        )
        assertEquals(
            LockGateState.TemporarilyUnavailable,
            BiometricLockPolicy.resolveGateState(true, BiometricManager.BIOMETRIC_STATUS_UNKNOWN),
        )
    }
}
