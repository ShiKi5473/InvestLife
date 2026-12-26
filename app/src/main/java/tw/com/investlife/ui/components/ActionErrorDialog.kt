package tw.com.investlife.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import tw.com.investlife.R

/** 儲存或刪除失敗等需要使用者處理的訊息。表單 sheet 會蓋住 Snackbar，因此以對話框顯示在最上層。 */
@Composable
fun ActionErrorDialog(message: String?, onDismiss: () -> Unit) {
    if (message == null) return
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_confirm)) }
        },
    )
}
