package tw.com.investlife.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import tw.com.investlife.R

/** 儲存或刪除失敗等需要使用者處理的訊息。表單 sheet 會蓋住 Snackbar，因此以對話框顯示在最上層。 */
@Composable
fun ActionErrorDialog(message: String?, onDismiss: () -> Unit) {
    // 關閉後立刻隱藏，不必等訊息清除；載入失敗這類清不掉的訊息也不會卡住畫面
    var isDismissed by remember(message) { mutableStateOf(false) }
    if (message == null || isDismissed) return
    val dismiss = {
        isDismissed = true
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = dismiss,
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = dismiss) { Text(stringResource(R.string.common_confirm)) }
        },
    )
}
