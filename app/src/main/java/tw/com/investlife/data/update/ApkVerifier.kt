package tw.com.investlife.data.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import dagger.hilt.android.qualifiers.ApplicationContext
import tw.com.investlife.domain.update.AppUpdateFailure
import java.io.File
import javax.inject.Inject

/**
 * 安裝前先確認 APK 能覆蓋目前安裝的 App，以便說明原因；真正的把關仍由系統安裝程式負責。
 */
class ApkVerifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    /** 可以安裝時回傳 `null` */
    fun findProblem(apk: File): AppUpdateFailure? {
        val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
        val packageManager = context.packageManager
        val archive = packageManager.getPackageArchiveInfo(apk.path, flags) ?: return AppUpdateFailure.CORRUPTED
        val installed = packageManager.getPackageInfo(context.packageName, flags)
        if (archive.packageName != installed.packageName || archive.longVersionCode <= installed.longVersionCode) {
            return AppUpdateFailure.NOT_AN_UPDATE
        }
        val archiveSigners = archive.signers()
        // 讀不到 APK 簽章時交給系統安裝程式判斷
        if (archiveSigners.isNotEmpty() && archiveSigners.intersect(installed.signers()).isEmpty()) {
            return AppUpdateFailure.SIGNATURE_MISMATCH
        }
        return null
    }

    private fun PackageInfo.signers(): Set<Signature> {
        val info = signingInfo ?: return emptySet()
        val signatures = if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        return signatures.orEmpty().toSet()
    }
}
