package tw.com.investlife.domain.ocr

import kotlin.math.abs
import kotlin.math.max

/**
 * OCR 辨識出的單行文字與邊界框座標。
 */
data class OcrTextBox(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val centerY: Int
        get() = (top + bottom) / 2

    val height: Int
        get() = (bottom - top).coerceAtLeast(1)
}

/**
 * 依 boundingBox 的 Y 座標進行列聚類，並於同列依 X (`left`) 排序還原成券商成交單表格列。
 */
object OcrLineRowClusterer {

    private const val MIN_ROW_TOLERANCE_PX = 12
    private const val HEIGHT_TOLERANCE_RATIO = 0.6

    private data class MutableRow(
        var centerYSum: Long,
        var heightSum: Long,
        val boxes: MutableList<OcrTextBox>,
    ) {
        val avgCenterY: Int
            get() = (centerYSum / boxes.size).toInt()

        val avgHeight: Int
            get() = (heightSum / boxes.size).toInt()

        fun add(box: OcrTextBox) {
            boxes.add(box)
            centerYSum += box.centerY.toLong()
            heightSum += box.height.toLong()
        }
    }

    fun clusterIntoRows(boxes: List<OcrTextBox>): List<String> {
        val cleaned = boxes.filter { it.text.isNotBlank() }
            .sortedWith(compareBy<OcrTextBox> { it.centerY }.thenBy { it.left })
        if (cleaned.isEmpty()) return emptyList()

        val rows = mutableListOf<MutableRow>()
        for (box in cleaned) {
            var bestRow: MutableRow? = null
            var bestDistance = Int.MAX_VALUE
            for (row in rows) {
                val tolerance = max(
                    MIN_ROW_TOLERANCE_PX,
                    (row.avgHeight * HEIGHT_TOLERANCE_RATIO).toInt(),
                )
                val distance = abs(box.centerY - row.avgCenterY)
                if (distance <= tolerance && distance < bestDistance) {
                    bestDistance = distance
                    bestRow = row
                }
            }
            if (bestRow != null) {
                bestRow.add(box)
            } else {
                rows += MutableRow(
                    centerYSum = box.centerY.toLong(),
                    heightSum = box.height.toLong(),
                    boxes = mutableListOf(box),
                )
            }
        }

        return rows
            .sortedBy { it.avgCenterY }
            .map { row ->
                row.boxes
                    .sortedBy { it.left }
                    .joinToString(separator = "  ") { it.text.trim() }
            }
    }

    fun clusterToText(boxes: List<OcrTextBox>): String =
        clusterIntoRows(boxes).joinToString(separator = "\n")
}
