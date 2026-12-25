package tw.com.investlife.ui.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import tw.com.investlife.data.update.AppUpdateManager
import tw.com.investlife.domain.update.AppUpdateState
import java.io.File
import javax.inject.Inject

@HiltViewModel
class AppUpdateViewModel @Inject constructor(
    private val updateManager: AppUpdateManager,
) : ViewModel() {

    val state: StateFlow<AppUpdateState> = updateManager.state

    fun checkIfDue() = updateManager.checkIfDue()

    fun checkNow() = updateManager.checkNow()

    fun download() = updateManager.download()

    fun cancelDownload() = updateManager.cancelDownload()

    fun dismiss() = updateManager.dismiss()

    fun skipAvailableVersion() = updateManager.skipAvailableVersion()
}

/** 開啟系統安裝程式；尚未允許本 App 安裝應用程式時，系統會引導使用者開啟權限 */
internal fun Context.openApkInstaller(apk: File) {
    val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apk)
    startActivity(
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
    )
}
