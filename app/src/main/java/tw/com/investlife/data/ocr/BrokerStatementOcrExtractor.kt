package tw.com.investlife.data.ocr

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import tw.com.investlife.domain.ocr.OcrLineRowClusterer
import tw.com.investlife.domain.ocr.OcrTextBox
import tw.com.investlife.util.runSuspendCatching
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 基於 ML Kit 中文離線辨識（bundled 版 `text-recognition-chinese`）之券商成交單截圖 OCR 擷取器：
 * - 透過 Uri 即時串流讀取圖片，不保存原始截圖檔案至本機或備份。
 * - 提取所有 `Text.Line` 之 boundingBox 後交由 [OcrLineRowClusterer] 還原表格列。
 */
@Singleton
class BrokerStatementOcrExtractor @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {

    suspend fun extractTextFromUri(uri: Uri): Result<String> = runSuspendCatching {
        withContext(Dispatchers.Default) {
            val image = InputImage.fromFilePath(context, uri)
            val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            try {
                val visionText = recognizeText(recognizer, image)
                val boxes = extractLineBoxes(visionText)
                if (boxes.isEmpty()) {
                    visionText.text.trim()
                } else {
                    OcrLineRowClusterer.clusterToText(boxes)
                }
            } finally {
                runCatching { recognizer.close() }
            }
        }
    }

    private suspend fun recognizeText(
        recognizer: com.google.mlkit.vision.text.TextRecognizer,
        image: InputImage,
    ): Text = suspendCancellableCoroutine { continuation ->
        recognizer.process(image)
            .addOnSuccessListener { result ->
                if (continuation.isActive) {
                    continuation.resume(result)
                }
            }
            .addOnFailureListener { error ->
                if (continuation.isActive) {
                    continuation.resumeWithException(error)
                }
            }
            .addOnCanceledListener {
                if (continuation.isActive) {
                    continuation.cancel()
                }
            }
    }

    private fun extractLineBoxes(visionText: Text): List<OcrTextBox> {
        val boxes = mutableListOf<OcrTextBox>()
        var fallbackIndex = 0
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val rawText = line.text.trim()
                if (rawText.isEmpty()) continue
                val rect = line.boundingBox
                if (rect != null) {
                    boxes += OcrTextBox(
                        text = rawText,
                        left = rect.left,
                        top = rect.top,
                        right = rect.right,
                        bottom = rect.bottom,
                    )
                } else {
                    val top = fallbackIndex * 30
                    boxes += OcrTextBox(
                        text = rawText,
                        left = 0,
                        top = top,
                        right = 100,
                        bottom = top + 24,
                    )
                    fallbackIndex++
                }
            }
        }
        return boxes
    }
}
